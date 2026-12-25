package com.example.modmanager;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

public final class ModManagerClient implements ClientModInitializer {
    public static final String MOD_ID = "modmanager";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        FabricLoader loader = FabricLoader.getInstance();
        ModStateStore store = new ModStateStore(loader.getConfigDir().resolve("modmanager.json"));
        ModRepository repository = new ModRepository(modDirs(loader), store);
        PendingChanges pending = new PendingChanges(repository);
        LiveDataMods.init(repository);
        RuntimeHooks hooks = new RuntimeHooks();

        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> ModCommand.register(dispatcher, repository, hooks, pending));

        // Read the jars in the background so the first /mod does not stall the game.
        new Thread(pending::refresh, "modmanager-scan").start();
    }

    /** The mods folder, plus any other folder a launcher loaded mod jars from. */
    private static Set<Path> modDirs(FabricLoader loader) {
        Set<Path> dirs = new LinkedHashSet<>();
        dirs.add(loader.getGameDir().resolve("mods").toAbsolutePath().normalize());
        for (ModContainer mod : loader.getAllMods()) {
            if (mod.getMetadata().getType().equals("builtin")
                    || mod.getMetadata().getId().equals("fabricloader")
                    || mod.getOrigin().getKind() != ModOrigin.Kind.PATH) continue;
            for (Path path : mod.getOrigin().getPaths()) {
                if (path.toString().endsWith(".jar")) dirs.add(path.toAbsolutePath().normalize().getParent());
            }
        }
        return dirs;
    }
}
