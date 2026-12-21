// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.adapters;

import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.world.level.storage.PlayerDataStorage;

public class PlayerListAdapter extends net.minecraft.server.players.PlayerList {
    public PlayerListAdapter(
            MinecraftServer minecraftServer,
            LayeredRegistryAccess<RegistryLayer> registries,
            PlayerDataStorage playerDataStorage
    ) {
        super(minecraftServer, registries, playerDataStorage, minecraftServer.notificationManager());
    }

    @Override
    public int getViewDistance() {
        return 12;
    }

    @Override
    public int getSimulationDistance() {
        return 12;
    }
}
