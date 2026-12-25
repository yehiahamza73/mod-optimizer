package com.example.modmanager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** Reads enabled (*.jar) and disabled (*.jar.disabled) mods from the mods folder. */
public final class ModRepository {
    public static final String DISABLED_SUFFIX = ".disabled";
    /** Required libraries and this mod itself: hidden and never toggled. */
    private static final Set<String> HIDDEN = Set.of(ModManagerClient.MOD_ID, "fabric-api", "fabric",
            "fabricloader", "minecraft", "java", "mixinextras");

    private record Cached(long size, long modified, ModJar jar) {
    }

    private final Set<Path> modDirs;
    private final ModStateStore store;
    private final Map<Path, Cached> cache = new HashMap<>();
    private volatile List<String> ids = List.of();
    private volatile Map<String, String> aliases = Map.of();

    public ModRepository(Set<Path> modDirs, ModStateStore store) {
        this.modDirs = modDirs;
        this.store = store;
    }

    public ModStateStore store() {
        return store;
    }

    /** Only new or changed jars are opened; everything else comes from the cache. */
    public synchronized Map<String, ModJar> scan() {
        Map<String, ModJar> mods = new TreeMap<>();
        for (Path dir : modDirs) {
            if (!Files.isDirectory(dir)) continue;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                for (Path path : files) {
                    String fileName = path.getFileName().toString();
                    boolean active = fileName.endsWith(".jar");
                    if (!active && !fileName.endsWith(".jar" + DISABLED_SUFFIX)) continue;
                    ModJar jar = load(path, active);
                    // If an active and a disabled copy both exist, the active one wins.
                    if (jar != null) mods.merge(jar.id(), jar, (a, b) -> a.activeOnDisk() ? a : b);
                }
            } catch (IOException e) {
                ModManagerClient.LOGGER.error("Cannot list {}", dir, e);
            }
        }
        updateNames(mods);
        return mods;
    }

    /** A friendly name from the mod's title ("mr_timber_strike" is shown as "timber"), if unique. */
    private void updateNames(Map<String, ModJar> mods) {
        Map<String, Long> uses = new HashMap<>();
        mods.values().forEach(m -> uses.merge(slug(m.name()), 1L, Long::sum));
        Map<String, String> names = new HashMap<>();
        for (ModJar mod : mods.values()) {
            String slug = slug(mod.name());
            boolean usable = !slug.isEmpty() && uses.get(slug) == 1
                    && (slug.equals(mod.id()) || !mods.containsKey(slug));
            names.put(mod.id(), usable ? slug : mod.id());
        }
        aliases = names;
        ids = mods.keySet().stream().filter(ModRepository::isVisible).map(this::alias).sorted().toList();
    }

    private static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replace("'", "")
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    public String alias(String id) {
        return aliases.getOrDefault(id, id);
    }

    /** Accepts either the friendly name or the real mod id. */
    public ModJar find(String input, Map<String, ModJar> mods) {
        ModJar byId = mods.get(input);
        if (byId != null) return byId;
        return mods.values().stream().filter(m -> alias(m.id()).equalsIgnoreCase(input)).findFirst().orElse(null);
    }

    /** For Tab completion: the last scanned ids, without touching the disk while typing. */
    public List<String> ids() {
        return ids;
    }

    private ModJar load(Path path, boolean active) {
        try {
            long size = Files.size(path);
            long modified = Files.getLastModifiedTime(path).toMillis();
            Cached cached = cache.get(path);
            if (cached != null && cached.size == size && cached.modified == modified) return cached.jar;
            ModJar jar = null;
            try (ZipFile zip = new ZipFile(path.toFile())) {
                ZipEntry entry = zip.getEntry("fabric.mod.json");
                if (entry != null) { // otherwise not a Fabric mod
                    Meta meta = parse(zip.getInputStream(entry).readAllBytes(), name -> {
                        ZipEntry nested = zip.getEntry(name);
                        return nested == null ? null : zip.getInputStream(nested).readAllBytes();
                    });
                    jar = new ModJar(meta.id, meta.name, meta.version, path, active, meta.provides, meta.depends,
                            meta.noCode && zip.stream().anyMatch(e -> e.getName().startsWith("data/")));
                }
            }
            cache.put(path, new Cached(size, modified, jar));
            return jar;
        } catch (IOException | RuntimeException e) {
            ModManagerClient.LOGGER.warn("Cannot read mod jar {}", path, e);
            return null;
        }
    }

    public static boolean isVisible(String id) {
        return !HIDDEN.contains(id);
    }

    public boolean isEnabled(ModJar jar) {
        return !isVisible(jar.id()) || store.get(jar.id()).orElse(jar.activeOnDisk());
    }

    /** Data-only mods stay loaded even when off; their data pack is switched off instead. */
    public boolean wantsJar(ModJar jar) {
        return jar.dataOnly() || isEnabled(jar);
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
        boolean noCode;
        final Set<String> provides = new HashSet<>();
        final Set<String> depends = new HashSet<>();
    }

    @FunctionalInterface
    private interface EntryReader {
        byte[] read(String name) throws IOException;
    }

    private static Meta parse(byte[] bytes, EntryReader reader) throws IOException {
        JsonObject json = JsonParser.parseReader(new InputStreamReader(
                new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)).getAsJsonObject();
        Meta meta = new Meta();
        meta.id = json.get("id").getAsString();
        meta.name = json.has("name") ? json.get("name").getAsString() : meta.id;
        meta.version = json.has("version") ? json.get("version").getAsString() : "?";
        meta.provides.add(meta.id);
        meta.noCode = !hasContent(json, "entrypoints") && !hasContent(json, "mixins") && !hasContent(json, "jars")
                && !json.has("accessWidener") && !json.has("classTweaker");
        if (json.has("provides")) {
            json.getAsJsonArray("provides").forEach(e -> meta.provides.add(e.getAsString()));
        }
        if (json.has("depends")) meta.depends.addAll(json.getAsJsonObject("depends").keySet());
        if (json.has("jars")) {
            for (JsonElement element : json.getAsJsonArray("jars")) {
                byte[] nested = reader.read(element.getAsJsonObject().get("file").getAsString());
                if (nested == null) continue;
                Meta child = readNested(nested);
                if (child == null) continue;
                meta.provides.addAll(child.provides);
                meta.depends.addAll(child.depends);
            }
        }
        return meta;
    }

    private static boolean hasContent(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value == null) return false;
        return value.isJsonArray() ? !value.getAsJsonArray().isEmpty() : !value.getAsJsonObject().isEmpty();
    }

    /** A jar inside a jar can only be read sequentially, so load its entries we may need. */
    private static Meta readNested(byte[] jar) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar));
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
            String name = entry.getName();
            if (name.equals("fabric.mod.json") || name.endsWith(".jar")) entries.put(name, zip.readAllBytes());
        }
        byte[] json = entries.get("fabric.mod.json");
        return json == null ? null : parse(json, entries::get);
    }
}
