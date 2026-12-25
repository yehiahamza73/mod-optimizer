package com.example.modmanager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Persists the wanted ON/OFF state: {"mods": {"sodium": false}}. */
public final class ModStateStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private final Map<String, Boolean> states = new TreeMap<>();

    public ModStateStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized Optional<Boolean> get(String modId) {
        return Optional.ofNullable(states.get(modId));
    }

    public synchronized void set(String modId, boolean enabled) throws IOException {
        Boolean previous = states.put(modId, enabled);
        try {
            save();
        } catch (IOException e) {
            if (previous == null) states.remove(modId);
            else states.put(modId, previous);
            throw e;
        }
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            root.getAsJsonObject("mods").entrySet()
                    .forEach(e -> states.put(e.getKey(), e.getValue().getAsBoolean()));
        } catch (IOException | RuntimeException e) {
            states.clear();
            ModManagerClient.LOGGER.error("Invalid config, backing it up: {}", file, e);
            try {
                Files.move(file, file.resolveSibling(file.getFileName() + ".broken"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                ModManagerClient.LOGGER.warn("Could not back up {}", file);
            }
        }
    }

    private void save() throws IOException {
        JsonObject root = new JsonObject();
        root.add("mods", GSON.toJsonTree(states));
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, GSON.toJson(root));
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
