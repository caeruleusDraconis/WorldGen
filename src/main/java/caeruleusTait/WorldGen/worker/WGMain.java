// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.worker;

import caeruleusTait.WorldGen.WorldGen;
import caeruleusTait.WorldGen.config.WGConfigState;
import caeruleusTait.WorldGen.gui.screens.WGLoadingScreen;
import caeruleusTait.WorldGen.util.WGChunkListGenerator;
import caeruleusTait.WorldGen.worker.storage.WGChunkHolder;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

public class WGMain {

    private final Minecraft minecraft;
    private final String levelID;

    final private LevelStorageSource.LevelStorageAccess levelStorageAccess;
    final private WorldStem worldStem;
    final private PackRepository packRepository;
    final private Thread mainThread;

    private WGMinecraftServer minecraftServer;
    private WGLevel level;

    private final Map<Integer, ExecutorService> executorServices;

    private final AtomicInteger genCount;
    private final WGConfigState cfg;

    private boolean aborted;
    private WGChunkGenWorkHost activeWorkHost;

    public WGMain(Minecraft _minecraft, String _levelID) throws Exception {
        minecraft = _minecraft;
        levelID = _levelID;

        cfg = WGConfigState.get();
        this.genCount = new AtomicInteger();

        levelStorageAccess = levelSource().createAccess(levelID);
        try {
            // See WorldOpenFlows.openWorldLoadLevelStem() [UPGRADE_WATCH]
            final Dynamic<?> levelDataTag = levelStorageAccess.getUnfixedDataTag(false);
            if (DataFixers.getFileFixer().requiresFileFixing(NbtUtils.getDataVersion(levelDataTag))) {
                // Upgrading the world's file structure is a job for the vanilla "open world" flow
                throw new WGWorldNeedsUpgradeException();
            }
            packRepository = ServerPacksSource.createPackRepository(levelStorageAccess);
            final WorldOpenFlows openFlows = minecraft.createWorldOpenFlows();
            worldStem = openFlows.loadWorldStem(levelStorageAccess, levelDataTag, false, packRepository);
        } catch (Exception e) {
            levelStorageAccess.safeClose();
            throw e;
        }

        /*
        // Do NOT forget this call!
        worldStem.updateGlobals();
        // Seriously, I spent hours debugging and jumping through the
        // Minecraft source code to figure out that the registry was
        // not fully initialized!
         */

        mainThread = new Thread();
        executorServices = new HashMap<>();
        activeWorkHost = null;
    }

    /**
     * Thrown when the world must first be opened (and upgraded) by the vanilla game.
     */
    public static class WGWorldNeedsUpgradeException extends Exception {
        public WGWorldNeedsUpgradeException() {
            super("The world must be opened in Minecraft once before WorldGen can work on it");
        }
    }

    /**
     * Loads the data of the singleplayer player of this world (stored in playerdata/ since 1.21.9), if any.
     */
    public Optional<CompoundTag> loadSinglePlayerTag() {
        final UUID uuid = worldData().getSinglePlayerUUID();
        if (uuid == null) {
            return Optional.empty();
        }
        final Path file = levelStorageAccess.getLevelPath(LevelResource.PLAYER_DATA_DIR).resolve(uuid + ".dat");
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            int version = NbtUtils.getDataVersion(tag);
            return Optional.of(DataFixTypes.PLAYER.updateToCurrentVersion(dataFixer(), tag, version));
        } catch (Exception e) {
            WorldGen.LOGGER.warn("Failed to load the player data of {}", uuid, e);
            return Optional.empty();
        }
    }

    public void load(WGConfigState cfg, WGChunkProgressListener listener, int maxPossibleThreads) {
        minecraftServer = new WGMinecraftServer(this, listener);
        level = new WGLevel(this, cfg.dimension, maxPossibleThreads);
        executorServices.clear();
        genCount.set(0);
        WorldGen.onFakeServerStart();
    }

    public WGLevel getWGLevel() {
        return level;
    }

    public int getGenCount() {
        return genCount.get();
    }

    public boolean isAborted() { return aborted; }

    public void generateChunk(ChunkPos pos) {
        try {
            WGChunkHolder ch = level.generator().loadOrGen(pos, cfg.maxStatus, false);
            if (!ch.getStatus().isOrAfter(cfg.maxStatus)) {
                WorldGen.LOGGER.error("FAILED TO GENERATE: {} -- {} NOT FULL", ch.getPos(), ch.getStatus());
            }
        } catch (Throwable c) {
            c.printStackTrace();
            executorServices.values().forEach(ExecutorService::shutdown);
        }
        genCount.incrementAndGet();
    }

    public void startWork(ChunkPos start, ChunkPos end, Predicate<? super ChunkPos> filter, Screen lastScreen, Screen selectWorldScreen) {
        activeWorkHost = new WGChunkGenWorkHost(this, cfg.maxThreads);
        List<WGChunkWorkUnit> workList = WGChunkListGenerator.generateChunkWorkList(activeWorkHost, WGConfigState.BLOCK_SIZE, cfg.maxThreads, start, end, filter);

        aborted = false;

        int totalCount = 0;

        for(WGChunkWorkUnit workUnit : workList) {
            totalCount += workUnit.getChunkPositions().size();
        }

        int radius = Math.max(end.z() - start.z(), end.x() - start.x()) / 2;

        WGChunkProgressListener cpl = new WGChunkProgressListener(radius, totalCount);

        load(cfg, cpl, WGChunkListGenerator.maxPossibleThreads(WGConfigState.BLOCK_SIZE, start, end, cfg.maxThreads));

        cpl.start();
        cpl.updateSpawnPos(cfg.center); // The Spawn Pos is just relevant for updating the progress bar
        final Screen loadingScreen = new WGLoadingScreen(lastScreen, selectWorldScreen, cpl, this, totalCount);

        this.minecraft.gui.setScreen(loadingScreen);

        try {
            activeWorkHost.submitWork(workList);
        } catch(RuntimeException runtimeException) {
            runtimeException.printStackTrace();
            this.minecraft.gui.setScreen(new AlertScreen(
                    this::abortWork,
                    Component.literal("Error"),
                    Component.literal(runtimeException.getMessage())
            ));
        }
    }

    public void abortWork() {
        aborted = true;
        if(activeWorkHost != null) {
            if(!activeWorkHost.isAborted()) {
                // We only want to abort and join the worker threads if this has not already been done...
                activeWorkHost.abortWork();
            }
            activeWorkHost = null;
        }
    }

    public void close() {
        abortWork();
        executorServices.values().forEach(ExecutorService::shutdown);
        executorServices.values().forEach(x -> {
            try {
                // Do nothing if this fails since this should be very unlikely. Additionally,
                // we don't want to lose or corrupt data by throwing an Exception.
                x.awaitTermination(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        executorServices.clear();

        WorldGen.onFakeServerStop();
        if (level != null) {
            try {
                level.close();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        if (minecraftServer != null) {
            minecraftServer.close();
        }
        if (worldStem != null) {
            worldStem.close();
        }
        if (levelStorageAccess != null) {
            try {
                levelStorageAccess.close();
            } catch (IOException iOException) {
                WorldGen.LOGGER.error("Failed to unlock level {} ({})", levelID, iOException);
            }
        }
    }

    public LevelStorageSource.LevelStorageAccess levelStorageAccess() {
        return levelStorageAccess;
    }

    // Convenient access functions
    public WorldData worldData() {
        return worldStem.worldDataAndGenSettings().data();
    }

    public long seed() {
        return worldStem.worldDataAndGenSettings().genSettings().options().seed();
    }

    public ResourceManager resourceManager() {
        return worldStem.resourceManager();
    }

    public LevelStorageSource levelSource() {
        return minecraft.getLevelSource();
    }

    public DataFixer dataFixer() {
        return minecraft.getFixerUpper();
    }

    public WorldStem worldStem() {
        return worldStem;
    }

    public PackRepository packRepository() {
        return packRepository;
    }

    public Minecraft minecraft() {
        return minecraft;
    }

    public WGMinecraftServer minecraftServer() {
        return minecraftServer;
    }

    public Thread mainThread() {
        return mainThread;
    }

}
