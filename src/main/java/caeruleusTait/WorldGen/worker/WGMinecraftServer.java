// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.worker;

import caeruleusTait.WorldGen.adapters.PlayerListAdapter;
import net.minecraft.SystemReport;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.server.notifications.NotificationManager;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.resources.ResourceKey;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.Executor;

public class WGMinecraftServer extends MinecraftServer {
    private final WGMain main;
    private final WGChunkProgressListener chunkProgressListener;

    public WGMinecraftServer(
            WGMain main,
            WGChunkProgressListener chunkProgressListener
    ) {
        super(
                main.mainThread(),
                main.levelStorageAccess(),
                main.packRepository(),
                main.worldStem(),
                Optional.empty(),
                main.minecraft().getProxy(),
                main.dataFixer(),
                main.minecraft().services(),
                new NoopLevelLoadListener(),
                false,
                new NotificationManager()
        );

        this.main = main;
        this.chunkProgressListener = chunkProgressListener;
        this.setPlayerList(new PlayerListAdapter(this, this.registries(), this.playerDataStorage));
    }

    public WGChunkProgressListener chunkProgressListener() {
        return chunkProgressListener;
    }

    @Override
    protected boolean initServer() throws IOException {
        return true;
    }

    @Override
    public void close() {
        // super.close();
    }

    public Executor executor() {
        return Runnable::run;
    }

    @Override
    public boolean isDedicatedServer() {
        return false;
    }

    @Override
    public boolean scheduleExecutables() {
        return false;
    }

    @Override
    public int getMaxPlayers() {
        return 1;
    }

    @Override
    public boolean isTickTimeLoggingEnabled() {
        return false;
    }

    private static class NoopLevelLoadListener implements LevelLoadListener {
        @Override
        public void start(Stage stage, int totalChunks) {
        }

        @Override
        public void update(Stage stage, int currentChunks, int totalChunks) {
        }

        @Override
        public void finish(Stage stage) {
        }

        @Override
        public void updateFocus(ResourceKey<Level> dimension, ChunkPos chunkPos) {
        }
    }

    //  =================
    // === NyI Section ===
    //  =================

    @Override
    public LevelBasedPermissionSet operatorUserPermissions() {
        throw new RuntimeException("NyI");
    }

    @Override
    public PermissionSet getFunctionCompilationPermissions() {
        throw new RuntimeException("NyI");
    }

    @Override
    public boolean shouldRconBroadcast() {
        throw new RuntimeException("NyI");
    }

    @Override
    protected SampleLogger getTickTimeLogger() {
        throw new RuntimeException("NyI");
    }

    @Override
    public SystemReport fillServerSystemReport(SystemReport systemReport) {
        throw new RuntimeException("NyI");
    }

    @Override
    public int getRateLimitPacketsPerSecond() {
        throw new RuntimeException("NyI");
    }

    @Override
    public int getCommandSpamThresholdSeconds() {
        throw new RuntimeException("NyI");
    }

    @Override
    public int getChatSpamThresholdSeconds() {
        throw new RuntimeException("NyI");
    }

    @Override
    public boolean useNativeTransport() {
        throw new RuntimeException("NyI");
    }

    @Override
    public boolean isPublished() {
        throw new RuntimeException("NyI");
    }

    @Override
    public boolean shouldInformAdmins() {
        throw new RuntimeException("NyI");
    }

    @Override
    public boolean isSingleplayerOwner(NameAndId nameAndId) {
        throw new RuntimeException("NyI");
    }
}
