// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Mixin;

/**
 * WorldGen reads and writes region files from several threads (one IO thread per region), so the
 * region file cache must not be modified concurrently. Synchronizes on the storage itself, which is
 * also what WGChunkIO uses when it looks up cached region files.
 */
@Mixin(RegionFileStorage.class)
public abstract class RegionFileStorageMixin {
    @WrapMethod(method = "getRegionFile")
    private RegionFile worldGen$lockedGetRegionFile(ChunkPos chunkPos, boolean create, Operation<RegionFile> original) {
        synchronized (this) {
            return original.call(chunkPos, create);
        }
    }
}
