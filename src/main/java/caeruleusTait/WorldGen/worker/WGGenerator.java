// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.worker;

import caeruleusTait.WorldGen.WorldGen;
import caeruleusTait.WorldGen.adapters.ThreadedLevelLightEngineAdapter;
import caeruleusTait.WorldGen.config.WGConfigState;
import caeruleusTait.WorldGen.mixin.ChunkMapAccessor;
import caeruleusTait.WorldGen.util.SimpleClosable;
import caeruleusTait.WorldGen.worker.storage.WGChunkHolder;
import caeruleusTait.WorldGen.worker.storage.WGChunkIO;
import caeruleusTait.WorldGen.worker.storage.WGChunkStorage;
import caeruleusTait.WorldGen.worker.storage.WGGenerationChunkHolder;
import it.unimi.dsi.fastutil.longs.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.ChunkType;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.storage.TagValueInput;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

public class WGGenerator {
    private static final Logger LOGGER = LogUtils.getLogger();

    final private WGLevel level;
    final private WGMain main;

    final private ChunkMap chunkMap;
    final private Thread cleanup;
    private boolean isRunning;

    final private ChunkMapAccessor chunkMapAccessor;
    final private ThreadedLevelLightEngineAdapter fakeThreadedLightEngine;
    final private WorldGenContext worldGenContext;
    final public WGChunkStorage chunkStorage;
    final private WGChunkIO chunkIO;
    final public int maxThreads;
    final public int chunksToKeep;
    final private WGChunkProgressListener chunkProgressListener;

    final private Object IOLock = new Object();
    final private WGConfigState cfg;

    final private LongSet alreadyGenerated;

    public WGGenerator(WGLevel _level, int maxPossibleThreads) {
        level = _level;
        main = level.main();
        cfg = WGConfigState.get();

        maxThreads = Math.min(cfg.enableThreads ? cfg.maxThreads : 1, maxPossibleThreads);
        chunksToKeep = maxThreads * 1000;

        chunkStorage = new WGChunkStorage(chunksToKeep * 2);

        try (SimpleClosable c = level.genServerChunkCacheWhitelist()) {
            chunkMap = level.extractChunkMap();
        }
        chunkMapAccessor = (ChunkMapAccessor) chunkMap;
        chunkProgressListener = main.minecraftServer().chunkProgressListener();

        isRunning = true;
        cleanup = new Thread(this::cleanupWorker);
        cleanup.setName("WG-clean");
        cleanup.start();
        alreadyGenerated = LongSets.synchronize(new LongOpenHashSet());
        fakeThreadedLightEngine = new ThreadedLevelLightEngineAdapter(level);
        final WorldGenContext vanillaContext = chunkMapAccessor.getWorldGenContext();
        // Same as the vanilla context, but everything runs inline on the calling WorldGen thread
        worldGenContext = new WorldGenContext(
                level,
                vanillaContext.generator(),
                vanillaContext.structureManager(),
                fakeThreadedLightEngine,
                Runnable::run,
                chunkPos -> {}
        );
        chunkIO = new WGChunkIO(level);
    }

    private record CleanupHelper(long accessDiff, long posIDX, boolean isLocked, boolean unsaved) {
    }

    private void cleanupWorker() {
        int savedLast = -1;
        while (isRunning) {
            if (savedLast < 64) {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            final Long2ObjectMap<WGChunkHolder> allHolders = allHolders();

            if (allHolders.size() <= chunksToKeep) {
                savedLast = 0;
                continue;
            }

            List<CleanupHelper> helpers = allHolders().long2ObjectEntrySet()
                    .stream()
                    .map(x -> new CleanupHelper(
                            x.getValue().accessDiff(),
                            x.getLongKey(),
                            x.getValue().isLocked(),
                            x.getValue().isUnsaved()
                    ))
                    .sorted(Comparator.comparingLong(CleanupHelper::accessDiff).reversed())
                    .limit(allHolders.size() - chunksToKeep)
                    .filter(x -> !x.isLocked())
                    .toList();

            // First unload chunks that don't need saving
            List<Long> posList = helpers.stream().filter(x -> !x.unsaved).map(CleanupHelper::posIDX).toList();
            posList.forEach(this::unload);

            // Next save chunks with changes
            posList = helpers.stream().filter(x -> x.unsaved).map(CleanupHelper::posIDX).toList();
            posList = new ArrayList<>(posList);
            Collections.shuffle(posList);
            posList.forEach(this::unload);

            // Remember how many we have saved.
            savedLast = helpers.size();
        }
    }

    public WGChunkHolder loadOrGen(ChunkPos chunkPos, ChunkStatus chunkStatus, boolean lock) {
        final long posIDX = chunkPos.pack();
        final WGInlineLeveLightEngine lightEngine = level.getLightEngine();

        WGChunkStorage.MaybeExistingChunk maybeExistingFuture = chunkStorage.getMaxChunkHolder(posIDX, chunkStatus, lock);

        // Avoid out-of-memory scenarios by delaying loading / generating new chunks
        while (chunkStorage.numLoaded() > (chunksToKeep * 2.5)) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
        }

        // We may have an existing chunk at or below the required level
        WGChunkHolder chunkHolder;
        if (maybeExistingFuture.exactMatch()) {
            chunkHolder = maybeExistingFuture.existing();
            chunkHolder.ensureLightDataLoaded(level.getLightEngine());
            return chunkHolder;
        } else if (maybeExistingFuture.existing() != null) {
            chunkHolder = maybeExistingFuture.existing();
        } else {
            // We need to load or generate one
            ChunkAccess chunkAccess = load(chunkPos);

            // Ensure the data is actually loaded in the light engine
            if (chunkAccess.getPersistedStatus().isOrAfter(ChunkStatus.INITIALIZE_LIGHT)) {
                lightEngine.prepareLoadedChunk(chunkAccess);
            }
            chunkHolder = chunkStorage.markChunkLoaded(chunkAccess);
            if (lock) {
                chunkHolder.lock();
            }
            chunkProgressListener.onStatusChange(chunkPos, chunkAccess.getPersistedStatus());
        }

        // Do we have the desired state?
        ChunkAccess chunkAccess;
        if (chunkHolder.getStatus().isOrAfter(chunkStatus)) {
            if (chunkHolder.getStatus().isOrAfter(ChunkStatus.LIGHT)) {
                chunkHolder.storeLightData(lightEngine);
            }
            return chunkHolder;
        } else {
            // No? Then generate until we have it!
            try (WGChunkHolder.WGChunkLock c = chunkHolder.genLock()) {
                chunkAccess = c.chunkAccess();
                chunkAccess = generate(chunkAccess, chunkStatus);
            }
        }

        if (cfg.enableWorldBreakingOptions && cfg.fakeStatus != null) {
            if (chunkAccess.getPersistedStatus().isOrAfter(cfg.maxStatus)) {
                if (cfg.fakeStatus == ChunkStatus.FULL) {
                    chunkAccess = wgProtoChunkToLevelChunk(chunkAccess);
                } else {
                    if (chunkAccess instanceof ProtoChunk protoChunk && !(protoChunk instanceof ImposterProtoChunk)) {
                        protoChunk.setPersistedStatus(cfg.fakeStatus);
                    }
                }
            }
        }

        // We have loaded (or generated) a matching chunk!
        chunkProgressListener.onStatusChange(chunkPos, chunkAccess.getPersistedStatus());
        chunkHolder = chunkStorage.markChunkLoaded(chunkAccess);
        if (chunkAccess.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT)) {
            chunkHolder.storeLightData(lightEngine);
        }
        return chunkHolder;
    }

    public int unloadedChunks() {
        synchronized (chunkStorage) {
            return chunkStorage.chunkAccessMap.size();
        }
    }

    private Long2ObjectMap<WGChunkHolder> allHolders() {
        Long2ObjectMap<WGChunkHolder> holders;

        synchronized (chunkStorage) {
            holders = new Long2ObjectOpenHashMap<>(chunkStorage.chunkAccessMap);
        }

        return holders;
    }

    private void unloadAll() {
        List<Long> longList = allHolders()
                .long2ObjectEntrySet()
                .stream()
                .map(Long2ObjectMap.Entry::getLongKey)
                .toList();

        longList = new ArrayList<>(longList);
        Collections.shuffle(longList);
        longList.forEach(this::unload);

        //chunkMap.flushWorker();
    }

    private void unload(long posIDX) {
        WGChunkHolder chunkHolder;
        synchronized (chunkStorage) {
            chunkHolder = chunkStorage.chunkAccessMap.remove(posIDX);
            if (chunkHolder == null) {
                return;
            }

            if (chunkHolder.isLocked()) {
                chunkStorage.chunkAccessMap.put(posIDX, chunkHolder);
                return;
            }

            for (WGChunkStorage.StatusStorage storage : chunkStorage.storageByChunkStatus) {
                storage.isValid.remove(posIDX);
            }
        }

        try (WGChunkHolder.WGChunkLock lock = chunkHolder.genLock()) {
            // Save the chunk to disk
            save(lock.chunkAccess(), chunkHolder);

            // Light data is stored separately --> It must be unloaded separately AFTER the chunk is saved
            List<WGInlineLeveLightEngine> engines = level.getAllLightEnginesFor(chunkHolder);
            engines.forEach(x -> x.unloadChunk(chunkHolder.getPos()));
        }

        alreadyGenerated.add(posIDX);
        chunkProgressListener.onStatusChange(ChunkPos.unpack(posIDX), null);
    }

    public ChunkAccess generate(ChunkAccess chunkAccess, ChunkStatus chunkStatus) {
        if (chunkStatus.equals(ChunkStatus.EMPTY)) {
            // This should never happen, but why not be safe?
            return chunkAccess;
        }

        final ChunkStep step = ChunkPyramid.GENERATION_PYRAMID.getStepTo(chunkStatus);

        // Now ensure that all the previous steps ran on the required chunk range (recursion!!!)
        final List<WGChunkHolder> chunkSquare = getChunkSquare(chunkAccess.getPos(), step);

        SimpleClosable accessorHandle = null;
        try {
            if (chunkStatus.equals(ChunkStatus.INITIALIZE_LIGHT)) {
                // Custom logic because we don't want to use the ThreadedLevelLightEngine
                final WGInlineLeveLightEngine lightEngine = level.getLightEngine();

                chunkAccess.initializeLightSources();
                chunkAccess.setLightCorrect(false);
                ((ProtoChunk) chunkAccess).setLightEngine(lightEngine);

                if (!chunkAccess.getPersistedStatus().isOrAfter(ChunkStatus.INITIALIZE_LIGHT)) {
                    ((ProtoChunk) chunkAccess).setPersistedStatus(ChunkStatus.INITIALIZE_LIGHT);
                }

                chunkAccess = lightEngine.initializeLight(chunkAccess);

            } else if (chunkStatus.equals(ChunkStatus.LIGHT)) {
                // Custom logic because we don't want to use the ThreadedLevelLightEngine
                final WGInlineLeveLightEngine lightEngine = level.getLightEngine();

                ((ProtoChunk) chunkAccess).setLightEngine(lightEngine);

                if (!chunkAccess.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT)) {
                    ((ProtoChunk) chunkAccess).setPersistedStatus(ChunkStatus.LIGHT);
                }

                chunkAccess = lightEngine.lightChunk(chunkAccess);

            } else if (chunkStatus.equals(ChunkStatus.FULL)) {
                // Custom logic because the vanilla step requires a "real" chunk holder and the main thread
                chunkAccess = wgProtoChunkToLevelChunk(chunkAccess);

            } else {
                accessorHandle = level.genServerChunkCacheWhitelist();
                final Long2ObjectMap<ChunkAccess> byPos = new Long2ObjectOpenHashMap<>(chunkSquare.size());
                for (WGChunkHolder holder : chunkSquare) {
                    byPos.put(holder.getPos().pack(), holder.chunkAccess());
                }
                final ChunkPos center = chunkAccess.getPos();
                final StaticCache2D<GenerationChunkHolder> cache = StaticCache2D.create(
                        center.x(),
                        center.z(),
                        step.directDependencies().getRadius(),
                        (x, z) -> new WGGenerationChunkHolder(new ChunkPos(x, z), byPos.get(ChunkPos.pack(x, z)))
                );
                chunkAccess = step.apply(worldGenContext, cache, chunkAccess).get();
            }

        } catch (InterruptedException | ExecutionException e) {
            throw new RuntimeException(e);
        } finally {
            if (accessorHandle != null) {
                accessorHandle.close();
            }
            synchronized (chunkStorage) {
                chunkSquare.forEach(WGChunkHolder::unlock);
            }
        }
        return chunkAccess;
    }

    private List<WGChunkHolder> getChunkSquare(ChunkPos chunkPos, ChunkStep step) {
        final List<WGChunkHolder> res = new ArrayList<>();
        final int radius = step.directDependencies().getRadius();
        final int origX = chunkPos.x();
        final int origZ = chunkPos.z();

        for (int z = -radius; z <= radius; ++z) {
            for (int x = -radius; x <= radius; ++x) {
                final int distance = Math.max(Math.abs(x), Math.abs(z));
                final ChunkPos currPos = new ChunkPos(origX + x, origZ + z);
                // Index 0 is the parent status of the step (the center chunk), the others are the
                // directly required statuses of the neighbours. Their own requirements are resolved
                // recursively by loadOrGen.
                final ChunkStatus newStatus = step.directDependencies().get(distance);
                WGChunkHolder ch = loadOrGen(currPos, newStatus, true);
                res.add(ch);
                if (!ch.getStatus().isOrAfter(newStatus)) {
                    WorldGen.LOGGER.error(
                            "Invalid loaded status of {}: {} ({} required)",
                            ch.getPos(),
                            ch.getStatus(),
                            newStatus
                    );
                    throw new RuntimeException("Invalid loaded chunk");
                }
            }
        }

        return res;
    }

    private ChunkAccess wgProtoChunkToLevelChunk(ChunkAccess chunkAccess) {
        final ProtoChunk protoChunk = (ProtoChunk) chunkAccess;
        final LevelChunk levelChunk;
        boolean shouldSafeEntities = false;
        if (protoChunk instanceof ImposterProtoChunk imposter) {
            levelChunk = imposter.getWrapped();
        } else {
            // Besides creating the final chunk, this also has logic for
            // preparing to store the entities.
            final List<CompoundTag> wgEntities = protoChunk.getEntities();
            shouldSafeEntities = !wgEntities.isEmpty();
            levelChunk = new LevelChunk(level, protoChunk, x -> {
                if (!wgEntities.isEmpty()) {
                    try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(chunkAccess.problemPath(), LOGGER)) {
                        level.addWorldGenChunkEntities(EntityType.loadEntitiesRecursive(
                                TagValueInput.create(reporter, level.registryAccess(), wgEntities),
                                level,
                                EntitySpawnReason.LOAD
                        ));
                    }
                }
            });
        }

        levelChunk.setFullStatus(() -> FullChunkStatus.ENTITY_TICKING);
        levelChunk.runPostLoad();
        levelChunk.setLoaded(true);

        // Should not be required, since the game is not running
        // levelChunk.registerAllBlockEntitiesAfterLevelLoad();
        // levelChunk.registerTickContainerInLevel(this.level);

        // Entities are stored separately and must ONLY be saved when the corresponding
        // generation stage us run!
        if (shouldSafeEntities) {
            synchronized (IOLock) {
                level.safeEntitiesInChunk(chunkAccess.getPos().pack());
            }
        }

        return levelChunk;
    }

    public void close() {
        isRunning = false;
        try {
            cleanup.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        unloadAll();
        chunkIO.flush();
        chunkIO.close();
    }


    //  ========
    // === IO ===
    //  ========

    private void save(ChunkAccess chunkAccess, WGChunkHolder chunkHolder) {
        // level.getPoiManager().flush(chunkAccess.getPos());
        if (!chunkAccess.isUnsaved()) {
            return;
        }
        chunkAccess.tryMarkSaved();
        final ChunkPos chunkPos = chunkAccess.getPos();
        final ChunkStatus chunkStatus = chunkAccess.getPersistedStatus();
        if (chunkStatus.getChunkType() != ChunkType.LEVELCHUNK) {
            if (chunkStatus == ChunkStatus.EMPTY && chunkAccess.getAllStarts().values().stream().noneMatch(
                    StructureStart::isValid)) {
                return;
            }
        }
        // For light engine "multithreading" store the current chunk pos
        // for the ChunkSerializerMixin. NOTE: There is no synchronization
        // required on the light engine because the methods called from
        // SerializableChunkData.copyOf only access already synchronized fields.
        // TODO update: Ensure this also is the case in future versions!
        WorldGen.writeLightEngine.set(level.getLightEngineFor(chunkHolder));

        final CompoundTag compoundTag;
        try (SimpleClosable c = level.genServerChunkCacheWhitelist()) {
            compoundTag = SerializableChunkData.copyOf(level, chunkAccess).write();
        }
        chunkIO.write(chunkPos, compoundTag);
    }

    private ChunkAccess load(ChunkPos chunkPos) {
        if (cfg.enableWorldBreakingOptions && cfg.overrideExistingChunks && !alreadyGenerated.contains(chunkPos.pack())) {
            return emptyChunk(chunkPos);
        }

        final CompoundTag compoundTag = chunkIO.read(chunkPos);
        if (compoundTag == null) {
            return emptyChunk(chunkPos);
        }

        try (SimpleClosable c = level.genServerChunkCacheWhitelist()) {
            final SerializableChunkData chunkData = SerializableChunkData.parse(level, level.palettedContainerFactory(), compoundTag);
            if (chunkData == null) {
                WorldGen.LOGGER.error("Chunk file at {} is missing level data, regenerating it", chunkPos);
                return emptyChunk(chunkPos);
            }
            return chunkData.read(level, level.getPoiManager(), chunkIO.storageInfo(), chunkPos);
        }
    }

    private ProtoChunk emptyChunk(ChunkPos chunkPos) {
        return new ProtoChunk(chunkPos, UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
    }

}
