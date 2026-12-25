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
                                ModRepository repository, RuntimeHooks hooks, PendingChanges pending) {
        dispatcher.register(literal("mod")
                .executes(context -> list(context.getSource(), repository))
                .then(argument("mod_id", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(repository.ids(), builder))
                        // "attended" stops server-sent click events from toggling mods silently.
                        .then(literal("on")
                                .requires(FabricClientCommandSource::attended)
                                .executes(context -> toggle(context.getSource(), repository, hooks, pending,
                                        StringArgumentType.getString(context, "mod_id"), true)))
                        .then(literal("off")
                                .requires(FabricClientCommandSource::attended)
                                .executes(context -> toggle(context.getSource(), repository, hooks, pending,
                                        StringArgumentType.getString(context, "mod_id"), false)))));
    }

    private static int list(FabricClientCommandSource source, ModRepository repository) {
        List<ModJar> mods = repository.scan().values().stream()
                .filter(m -> ModRepository.isVisible(m.id()))
                .toList();
        source.sendFeedback(prefix().append(Component.literal("v5 - Installed mods (" + mods.size() + ")")
                .withStyle(ChatFormatting.YELLOW)));
        for (ModJar mod : mods) {
            boolean live = FallingTreeSwitch.handles(mod.id());
            boolean enabled = live ? FallingTreeSwitch.isEnabled() : repository.isEnabled(mod);
            MutableComponent line = Component.literal(" • ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(Component.literal(mod.id()).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" " + mod.version() + " ").withStyle(ChatFormatting.GRAY))
                    .append(state(enabled));
            boolean dataLive = mod.dataOnly() && FabricLoader.getInstance().isModLoaded(mod.id());
            if (live || dataLive) {
                line.append(Component.literal(" (instant)").withStyle(ChatFormatting.AQUA));
            } else {
                // "pending" means the change is saved and waits for the next game start.
                boolean waiting = enabled != FabricLoader.getInstance().isModLoaded(mod.id());
                line.append(Component.literal(waiting ? " (restart required - pending)" : " (restart required)")
                        .withStyle(waiting ? ChatFormatting.GOLD : ChatFormatting.DARK_GRAY));
            }
            source.sendFeedback(line);
        }
        return mods.size();
    }

    private static int toggle(FabricClientCommandSource source, ModRepository repository,
                              RuntimeHooks hooks,
                              PendingChanges pending, String id, boolean enable) {
        Map<String, ModJar> mods = repository.scan();
        ModJar mod = mods.get(id);
        if (mod == null || !ModRepository.isVisible(id)) {
            return fail(source, "Unknown or protected mod: " + id);
        }
        if (FallingTreeSwitch.handles(id)) return toggleLive(source, repository, pending, id, enable);
        if (mod.dataOnly() && FabricLoader.getInstance().isModLoaded(id)) {
            return toggleData(source, repository, pending, id, enable);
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
        if (!pending.refresh()) {
            return fail(source, "Saved, but the helper that renames the jar could not start. Check latest.log.");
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

    private static int toggleData(FabricClientCommandSource source, ModRepository repository,
                                  PendingChanges pending, String id, boolean enable) {
        try {
            repository.store().set(id, enable);
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot save state", e);
            return fail(source, "Could not save the config, nothing changed.");
        }
        pending.refresh();
        source.sendFeedback(prefix().append(Component.literal(id + " is now ")
                .withStyle(enable ? ChatFormatting.GREEN : ChatFormatting.RED)).append(state(enable)));
        if (!LiveDataMods.reload()) {
            source.sendFeedback(prefix().append(Component.literal("Saved for singleplayer. Servers are not affected.")
                    .withStyle(ChatFormatting.GOLD)));
        }
        return 1;
    }

    private static int toggleLive(FabricClientCommandSource source, ModRepository repository,
                                  PendingChanges pending, String id, boolean enable) {
        if (!FallingTreeSwitch.set(enable)) {
            return fail(source, "On a server, use /fallingtree toggle instead.");
        }
        try {
            repository.store().set(id, true); // the jar must stay loaded
            pending.refresh();
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot save state", e);
        }
        source.sendFeedback(prefix().append(Component.literal(id + " is now ")
                .withStyle(enable ? ChatFormatting.GREEN : ChatFormatting.RED)).append(state(enable)));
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
