package com.example.modmanager;

import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Keeps a small helper process waiting to rename jars once the game has exited. */
public final class PendingChanges {
    private final ModRepository repository;

    private Process helper;

    public PendingChanges(ModRepository repository) {
        this.repository = repository;
    }

    /** Replaces the waiting helper with one that knows the latest changes. */
    public synchronized boolean refresh() {
        if (helper != null) helper.destroy();
        helper = null;
        List<String> moves = new ArrayList<>();
        for (ModJar mod : repository.scan().values()) {
            boolean wanted = repository.wantsJar(mod);
            if (wanted == mod.activeOnDisk()) continue;
            String from = mod.path().toAbsolutePath().toString();
            moves.add(from);
            moves.add(wanted
                    ? from.substring(0, from.length() - ModRepository.DISABLED_SUFFIX.length())
                    : from + ModRepository.DISABLED_SUFFIX);
        }
        if (moves.isEmpty()) return true;

        String classPath = FabricLoader.getInstance().getModContainer(ModManagerClient.MOD_ID).orElseThrow()
                .getOrigin().getPaths().stream()
                .map(Path::toString)
                .collect(Collectors.joining(File.pathSeparator));
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classPath,
                ApplyChanges.class.getName(),
                Long.toString(ProcessHandle.current().pid())));
        command.addAll(moves);
        try {
            File log = FabricLoader.getInstance().getGameDir().resolve("modmanager-apply.log").toFile();
            helper = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start();
            return true;
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot start the helper process", e);
            return false;
        }
    }
}
