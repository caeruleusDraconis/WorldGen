// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.mixin;

import caeruleusTait.WorldGen.WorldGen;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Makes chunk (de)serialization use the per-thread WorldGen light engines instead of the
 * (unused) ThreadedLevelLightEngine of the fake server level.
 */
@Mixin(SerializableChunkData.class)
public class SerializableChunkDataMixin {
    @ModifyVariable(method = "read", at = @At("STORE"))
    private LevelLightEngine worldGen$readMixin(LevelLightEngine orig) {
        if (orig != null && WorldGen.currentLevel != null) {
            return WorldGen.currentLevel.getLightEngine();
        }
        return orig;
    }

    @ModifyVariable(method = "copyOf", at = @At("STORE"))
    private static LevelLightEngine worldGen$copyOfMixin(LevelLightEngine orig) {
        if (orig != null && WorldGen.currentLevel != null) {
            // Always try to return the light engine that already has
            // the light data stored. Since this happened in another thread
            // in 99% of cases, the getLightEngine() call is not enough,
            // since that one only returns the engine for the current thread.
            LevelLightEngine engine = WorldGen.writeLightEngine.get();
            return engine != null ? engine : orig;
        }
        return orig;
    }
}
