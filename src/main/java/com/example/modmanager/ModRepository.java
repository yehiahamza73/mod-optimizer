package com.example.modmanager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads enabled (*.jar) and disabled (*.jar.disabled) mods from the mods folder. */
public final class ModRepository {
    public static final String DISABLED_SUFFIX = ".disabled";
    /** Required libraries and this mod itself: hidden and never toggled. */
    private static final Set<String> HIDDEN = Set.of(ModManagerClient.MOD_ID, "fabric-api", "fabric");

    private final Path modsDir;
    private final ModStateStore store;

    public ModRepository(Path modsDir, ModStateStore store) {
        this.modsDir = modsDir;
        this.store = store;
    }

    public ModStateStore store() {
        return store;
    }

    public Map<String, ModJar> scan() {
        Map<String, ModJar> mods = new TreeMap<>();
        if (!Files.isDirectory(modsDir)) return mods;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(modsDir)) {
            for (Path path : files) {
                String fileName = path.getFileName().toString();
                boolean active = fileName.endsWith(".jar");
                if (!active && !fileName.endsWith(".jar" + DISABLED_SUFFIX)) continue;
                try (InputStream in = Files.newInputStream(path)) {
                    Meta meta = read(in);
                    if (meta.id == null) continue; // not a Fabric mod
                    ModJar jar = new ModJar(meta.id, meta.name, meta.version, path, active,
                            meta.provides, meta.depends);
                    // If an active and a disabled copy both exist, the active one wins.
                    mods.merge(meta.id, jar, (a, b) -> a.activeOnDisk() ? a : b);
                } catch (IOException | RuntimeException e) {
                    ModManagerClient.LOGGER.warn("Cannot read mod jar {}", fileName, e);
                }
            }
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot list {}", modsDir, e);
        }
        return mods;
    }

    public static boolean isVisible(String id) {
        return !HIDDEN.contains(id);
    }

    public boolean isEnabled(ModJar jar) {
        return !isVisible(jar.id()) || store.get(jar.id()).orElse(jar.activeOnDisk());
    }

    /** Enabled mods that would lose a required dependency if target were disabled. */
    public List<String> dependents(ModJar target, Map<String, ModJar> mods) {
        Set<String> stillProvided = new HashSet<>();
        mods.values().stream().filter(m -> !m.id().equals(target.id()) && isEnabled(m))
                .forEach(m -> stillProvided.addAll(m.provides()));
        return mods.values().stream()
                .filter(m -> !m.id().equals(target.id()) && isEnabled(m))
                .filter(m -> m.depends().stream()
                        .anyMatch(d -> target.provides().contains(d) && !stillProvided.contains(d)))
                .map(ModJar::id)
                .toList();
    }

    /** Disabled mods that must be enabled before target can be. */
    public List<String> missingDependencies(ModJar target, Map<String, ModJar> mods) {
        Set<String> provided = new HashSet<>(target.provides());
        mods.values().stream().filter(this::isEnabled).forEach(m -> provided.addAll(m.provides()));
        Map<String, String> providers = new HashMap<>();
        mods.values().forEach(m -> m.provides().forEach(id -> providers.put(id, m.id())));
        return target.depends().stream()
                .filter(d -> !provided.contains(d) && providers.containsKey(d))
                .map(providers::get)
                .distinct()
                .toList();
    }

    private static final class Meta {
        String id;
        String name;
        String version;
        final Set<String> provides = new HashSet<>();
        final Set<String> depends = new HashSet<>();
    }

    /** Reads fabric.mod.json from a jar stream, including nested jars. */
    private static Meta read(InputStream in) throws IOException {
        Map<String, byte[]> nested = new HashMap<>();
        JsonObject json = null;
        ZipInputStream zip = new ZipInputStream(in);
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
            if (entry.getName().equals("fabric.mod.json")) {
                json = JsonParser.parseReader(new InputStreamReader(
                        new ByteArrayInputStream(zip.readAllBytes()), StandardCharsets.UTF_8)).getAsJsonObject();
            } else if (entry.getName().endsWith(".jar")) {
                nested.put(entry.getName(), zip.readAllBytes());
            }
        }
        Meta meta = new Meta();
        if (json == null) return meta;
        meta.id = json.get("id").getAsString();
        meta.name = json.has("name") ? json.get("name").getAsString() : meta.id;
        meta.version = json.has("version") ? json.get("version").getAsString() : "?";
        meta.provides.add(meta.id);
        if (json.has("provides")) {
            json.getAsJsonArray("provides").forEach(e -> meta.provides.add(e.getAsString()));
        }
        if (json.has("depends")) meta.depends.addAll(json.getAsJsonObject("depends").keySet());
        if (json.has("jars")) {
            for (JsonElement element : json.getAsJsonArray("jars")) {
                byte[] bytes = nested.get(element.getAsJsonObject().get("file").getAsString());
                if (bytes == null) continue;
                Meta child = read(new ByteArrayInputStream(bytes));
                meta.provides.addAll(child.provides);
                meta.depends.addAll(child.depends);
            }
        }
        return meta;
    }
}
