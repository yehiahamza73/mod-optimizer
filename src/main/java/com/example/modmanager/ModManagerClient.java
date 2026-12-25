package com.example.modmanager;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ModManagerClient implements ClientModInitializer {
    public static final String MOD_ID = "modmanager";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        FabricLoader loader = FabricLoader.getInstance();
        ModStateStore store = new ModStateStore(loader.getConfigDir().resolve("modmanager.json"));
        ModRepository repository = new ModRepository(loader.getGameDir().resolve("mods"), store);
        RuntimeHooks hooks = new RuntimeHooks();

        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> ModCommand.register(dispatcher, repository, hooks));

        // Jars are locked while the game runs, so renaming happens after the JVM exits.
        Runtime.getRuntime().addShutdownHook(new Thread(new PendingChanges(repository), "modmanager-apply"));
    }
}
