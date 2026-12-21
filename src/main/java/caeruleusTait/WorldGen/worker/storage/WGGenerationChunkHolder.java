// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.worker.storage;

import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * A minimal {@link GenerationChunkHolder} that just hands out an already loaded chunk.
 * <p>
 * Since 1.21 the vanilla generation steps ({@link net.minecraft.world.level.chunk.status.ChunkStep})
 * read their neighbouring chunks from a {@code StaticCache2D<GenerationChunkHolder>}. WorldGen does
 * its own scheduling, so this adapter exposes the chunks WorldGen already loaded / generated.
 */
public class WGGenerationChunkHolder extends GenerationChunkHolder {
    private final @Nullable ChunkAccess chunk;

    public WGGenerationChunkHolder(ChunkPos pos, @Nullable ChunkAccess chunk) {
        super(pos);
        this.chunk = chunk;
    }

    @Override
    public @Nullable ChunkAccess getChunkIfPresentUnchecked(ChunkStatus status) {
        if (chunk == null || !chunk.getPersistedStatus().isOrAfter(status)) {
            return null;
        }
        return chunk;
    }

    @Override
    public @Nullable ChunkAccess getChunkIfPresent(ChunkStatus status) {
        return getChunkIfPresentUnchecked(status);
    }

    @Override
    public @Nullable ChunkAccess getLatestChunk() {
        return chunk;
    }

    @Override
    protected void addSaveDependency(CompletableFuture<?> sync) {
        // Saving is handled by WorldGen itself
    }

    @Override
    public int getTicketLevel() {
        return 0;
    }

    @Override
    public int getQueueLevel() {
        return 0;
    }
}
