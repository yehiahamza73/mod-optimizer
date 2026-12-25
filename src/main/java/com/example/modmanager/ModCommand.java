package com.example.modmanager;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class ModCommand {
    private ModCommand() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher,
                                ModRepository repository, RuntimeHooks hooks) {
        dispatcher.register(literal("mod")
                .executes(context -> list(context.getSource(), repository))
                .then(argument("mod_id", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                repository.scan().keySet().stream().filter(ModRepository::isVisible), builder))
                        // "attended" stops server-sent click events from toggling mods silently.
                        .then(literal("on")
                                .requires(FabricClientCommandSource::attended)
                                .executes(context -> toggle(context.getSource(), repository, hooks,
                                        StringArgumentType.getString(context, "mod_id"), true)))
                        .then(literal("off")
                                .requires(FabricClientCommandSource::attended)
                                .executes(context -> toggle(context.getSource(), repository, hooks,
                                        StringArgumentType.getString(context, "mod_id"), false)))));
    }

    private static int list(FabricClientCommandSource source, ModRepository repository) {
        List<ModJar> mods = repository.scan().values().stream()
                .filter(m -> ModRepository.isVisible(m.id()))
                .toList();
        source.sendFeedback(prefix().append(Component.literal("Installed mods (" + mods.size() + ")")
                .withStyle(ChatFormatting.YELLOW)));
        for (ModJar mod : mods) {
            boolean enabled = repository.isEnabled(mod);
            MutableComponent line = Component.literal(" • ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(Component.literal(mod.id()).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" " + mod.version() + " ").withStyle(ChatFormatting.GRAY))
                    .append(state(enabled));
            if (enabled != FabricLoader.getInstance().isModLoaded(mod.id())) {
                line.append(Component.literal(" (restart required)").withStyle(ChatFormatting.GOLD));
            }
            source.sendFeedback(line);
        }
        return mods.size();
    }

    private static int toggle(FabricClientCommandSource source, ModRepository repository,
                              RuntimeHooks hooks, String id, boolean enable) {
        Map<String, ModJar> mods = repository.scan();
        ModJar mod = mods.get(id);
        if (mod == null || !ModRepository.isVisible(id)) {
            return fail(source, "Unknown or protected mod: " + id);
        }
        List<String> blockers = enable
                ? repository.missingDependencies(mod, mods)
                : repository.dependents(mod, mods);
        if (!blockers.isEmpty()) {
            return fail(source, (enable ? "Turn these on first: " : "Turn these off first (they need " + id + "): ")
                    + String.join(", ", blockers));
        }
        try {
            repository.store().set(id, enable);
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot save state", e);
            return fail(source, "Could not save the config, nothing changed.");
        }
        boolean live = hooks.apply(id, enable);
        source.sendFeedback(prefix().append(Component.literal(id + " is now ")
                .withStyle(enable ? ChatFormatting.GREEN : ChatFormatting.RED)).append(state(enable)));
        if (enable != FabricLoader.getInstance().isModLoaded(id)) {
            String note = live
                    ? "Live effect applied. The jar changes after you close the game."
                    : "Saved. Close and reopen the game to apply.";
            source.sendFeedback(prefix().append(Component.literal(note).withStyle(ChatFormatting.GOLD)));
        }
        return 1;
    }

    private static MutableComponent prefix() {
        return Component.literal("[ModManager] ").withStyle(ChatFormatting.AQUA);
    }

    private static MutableComponent state(boolean enabled) {
        return Component.literal(enabled ? "ON" : "OFF")
                .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED);
    }

    private static int fail(FabricClientCommandSource source, String message) {
        source.sendError(prefix().append(Component.literal(message)));
        return 0;
    }
}
