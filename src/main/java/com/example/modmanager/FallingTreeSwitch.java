package com.example.modmanager;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Instant ON/OFF for FallingTree. It ignores any player carrying this tag (the same
 * tag that "/fallingtree toggle" sets), so the jar stays loaded and no restart is needed.
 */
public final class FallingTreeSwitch {
    public static final String MOD_ID = "fallingtree";
    private static final String TAG = "fallingtree-disabled";

    private FallingTreeSwitch() {
    }

    public static boolean handles(String modId) {
        return MOD_ID.equals(modId) && FabricLoader.getInstance().isModLoaded(MOD_ID);
    }

    private static ServerPlayer player() {
        Minecraft client = Minecraft.getInstance();
        IntegratedServer server = client.getSingleplayerServer();
        if (server == null || client.player == null) return null;
        return server.getPlayerList().getPlayer(client.player.getUUID());
    }

    public static boolean isEnabled() {
        ServerPlayer player = player();
        return player == null || !player.entityTags().contains(TAG);
    }

    /** @return false outside singleplayer, where only the server may change the tag */
    public static boolean set(boolean enabled) {
        ServerPlayer player = player();
        if (player == null) return false;
        Minecraft.getInstance().getSingleplayerServer().execute(() -> {
            if (enabled) player.removeTag(TAG);
            else player.addTag(TAG);
        });
        return true;
    }
}
