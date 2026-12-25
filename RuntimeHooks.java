package com.example.modmanager;

import net.fabricmc.loader.api.FabricLoader;

import java.util.HashMap;
import java.util.Map;

/**
 * Optional live effects for mods that expose a runtime switch.
 * To support another mod, add an entry to the map that calls its public API.
 */
public final class RuntimeHooks {
    @FunctionalInterface
    private interface Hook {
        void apply(boolean enabled) throws ReflectiveOperationException;
    }

    private final Map<String, Hook> hooks = new HashMap<>();
    private Boolean shadersBefore;

    public RuntimeHooks() {
        hooks.put("iris", this::toggleShaders);
    }

    /** @return true if a live effect was applied */
    public boolean apply(String modId, boolean enabled) {
        Hook hook = hooks.get(modId);
        if (hook == null || !FabricLoader.getInstance().isModLoaded(modId)) return false;
        try {
            hook.apply(enabled);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ModManagerClient.LOGGER.warn("Runtime hook failed for {}", modId, e);
            return false;
        }
    }

    /** Iris public API, via reflection so Iris is not a build dependency. */
    private void toggleShaders(boolean enabled) throws ReflectiveOperationException {
        Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
        Class<?> configClass = Class.forName("net.irisshaders.iris.api.v0.IrisApiConfig");
        Object api = apiClass.getMethod("getInstance").invoke(null);
        Object config = apiClass.getMethod("getConfig").invoke(api);
        if (!enabled && shadersBefore == null) {
            shadersBefore = (Boolean) configClass.getMethod("areShadersEnabled").invoke(config);
        }
        boolean shaders = enabled && (shadersBefore == null || shadersBefore);
        configClass.getMethod("setShadersEnabledAndApply", boolean.class).invoke(config, shaders);
        if (enabled) shadersBefore = null;
    }
}
