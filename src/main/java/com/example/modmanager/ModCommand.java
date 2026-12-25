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
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class ModCommand {
    private ModCommand() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher,
                                ModRepository repository, RuntimeHooks hooks, PendingChanges pending) {
        dispatcher.register(literal("mod")
                .executes(context -> list(context.getSource(), repository, null))
                .then(literal("list")
                        .executes(context -> list(context.getSource(), repository, null))
                        .then(literal("all")
                                .executes(context -> list(context.getSource(), repository, null)))
                        .then(literal("on")
                                .executes(context -> list(context.getSource(), repository, true)))
                        .then(literal("off")
                                .executes(context -> list(context.getSource(), repository, false))))
                .then(literal("op")
                        .then(argument("mod_id", StringArgumentType.word())
                                .suggests((context, builder) ->
                                        SharedSuggestionProvider.suggest(repository.ids(), builder))
                                // "attended" stops server-sent click events from toggling mods silently.
                                .then(literal("on")
                                        .requires(FabricClientCommandSource::attended)
                                        .executes(context -> toggle(context.getSource(), repository, hooks, pending,
                                                StringArgumentType.getString(context, "mod_id"), true)))
                                .then(literal("off")
                                        .requires(FabricClientCommandSource::attended)
                                        .executes(context -> toggle(context.getSource(), repository, hooks, pending,
                                                StringArgumentType.getString(context, "mod_id"), false))))));
    }

    private static boolean isInstant(ModJar mod) {
        return FallingTreeSwitch.handles(mod.id())
                || mod.dataOnly() && FabricLoader.getInstance().isModLoaded(mod.id());
    }

    private static boolean isOn(ModRepository repository, ModJar mod) {
        return FallingTreeSwitch.handles(mod.id()) ? FallingTreeSwitch.isEnabled() : repository.isEnabled(mod);
    }

    /** @param filter null for all mods, true for ON only, false for OFF only */
    private static int list(FabricClientCommandSource source, ModRepository repository, Boolean filter) {
        List<ModJar> mods = repository.scan().values().stream()
                .filter(m -> ModRepository.isVisible(m.id()))
                .filter(m -> filter == null || isOn(repository, m) == filter)
                .toList();
        String title = filter == null ? "All mods" : filter ? "Mods that are ON" : "Mods that are OFF";
        source.sendFeedback(prefix().append(Component.literal("v6 - " + title + " (" + mods.size() + ")")
                .withStyle(ChatFormatting.YELLOW)));
        for (ModJar mod : mods) {
            boolean enabled = isOn(repository, mod);
            MutableComponent line = Component.literal(" • ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(Component.literal(repository.alias(mod.id()) + " ").withStyle(ChatFormatting.WHITE))
                    .append(state(enabled));
            if (isInstant(mod)) {
                line.append(Component.literal(" (instant)").withStyle(ChatFormatting.AQUA));
            } else if (enabled != FabricLoader.getInstance().isModLoaded(mod.id())) {
                line.append(Component.literal(" (restart required)").withStyle(ChatFormatting.GOLD));
            }
            source.sendFeedback(line);
        }
        return mods.size();
    }

    private static int toggle(FabricClientCommandSource source, ModRepository repository, RuntimeHooks hooks,
                              PendingChanges pending, String input, boolean enable) {
        Map<String, ModJar> mods = repository.scan();
        ModJar mod = repository.find(input, mods);
        if (mod == null || !ModRepository.isVisible(mod.id())) {
            return fail(source, "Unknown or protected mod: " + input);
        }
        // Mods that depend on each other are switched together.
        Set<ModJar> changes = new LinkedHashSet<>();
        collect(repository, mods, mod, enable, new HashSet<>(), changes);
        int result = 0;
        for (ModJar change : changes) {
            result += apply(source, repository, hooks, pending, change, enable);
        }
        return result;
    }

    private static void collect(ModRepository repository, Map<String, ModJar> mods, ModJar mod, boolean enable,
                                Set<String> visited, Set<ModJar> changes) {
        if (!visited.add(mod.id())) return;
        List<String> linked = enable
                ? repository.missingDependencies(mod, mods)
                : repository.dependents(mod, mods);
        for (String id : linked) {
            ModJar other = mods.get(id);
            if (other != null && ModRepository.isVisible(id)) {
                collect(repository, mods, other, enable, visited, changes);
            }
        }
        changes.add(mod);
    }

    private static int apply(FabricClientCommandSource source, ModRepository repository, RuntimeHooks hooks,
                             PendingChanges pending, ModJar mod, boolean enable) {
        String id = mod.id();
        String name = repository.alias(id);
        if (FallingTreeSwitch.handles(id)) return toggleLive(source, repository, pending, id, enable);
        if (mod.dataOnly() && FabricLoader.getInstance().isModLoaded(id)) {
            return toggleData(source, repository, pending, id, enable);
        }
        try {
            repository.store().set(id, enable);
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot save state", e);
            return fail(source, "Could not save the config, " + name + " is unchanged.");
        }
        if (!pending.refresh()) {
            return fail(source, "Saved, but the helper that renames the jar could not start. Check latest.log.");
        }
        boolean live = hooks.apply(id, enable);
        confirm(source, name, enable);
        if (enable != FabricLoader.getInstance().isModLoaded(id)) {
            String note = live
                    ? "Live effect applied. The jar changes after you close the game."
                    : "Restart required: close the game, then open it again.";
            source.sendFeedback(prefix().append(Component.literal(note).withStyle(ChatFormatting.GOLD)));
        }
        return 1;
    }

    private static void confirm(FabricClientCommandSource source, String name, boolean enable) {
        source.sendFeedback(prefix().append(Component.literal(name + " is now ")
                .withStyle(enable ? ChatFormatting.GREEN : ChatFormatting.RED)).append(state(enable)));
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
        confirm(source, repository.alias(id), enable);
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
        confirm(source, repository.alias(id), enable);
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
