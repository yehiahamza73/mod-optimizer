package com.example.modmanager;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

import java.util.ArrayList;

/**
 * Data-only mods (datapacks packaged as jars, such as Timber) have no code, so turning
 * their data pack off and reloading is enough. The jar stays loaded and no restart is needed.
 */
public final class LiveDataMods {
    private static ModRepository repository;

    private LiveDataMods() {
    }

    static void init(ModRepository modRepository) {
        repository = modRepository;
    }

    /** Used by the mixin to keep a switched-off pack out of the world. */
    public static boolean isOff(String packId) {
        if (repository == null || repository.store().get(packId).orElse(true)) return false;
        ModJar jar = repository.scan().get(packId);
        return jar != null && jar.dataOnly();
    }

    /** Applies the saved states now. Outside singleplayer they apply on the next world load. */
    public static boolean reload() {
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return false;
        server.execute(() -> {
            var packs = server.getPackRepository();
            packs.setSelected(new ArrayList<>(packs.getSelectedIds()));
            server.reloadResources(packs.getSelectedIds()).exceptionally(e -> {
                ModManagerClient.LOGGER.error("Data pack reload failed", e);
                return null;
            });
        });
        return true;
    }
}
