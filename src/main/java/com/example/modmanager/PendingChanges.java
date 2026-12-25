package com.example.modmanager;

import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** On shutdown, starts a small helper process that renames jars once the game has exited. */
public final class PendingChanges implements Runnable {
    private final ModRepository repository;

    public PendingChanges(ModRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run() {
        List<String> moves = new ArrayList<>();
        for (ModJar mod : repository.scan().values()) {
            boolean wanted = repository.isEnabled(mod);
            if (wanted == mod.activeOnDisk()) continue;
            String from = mod.path().toAbsolutePath().toString();
            moves.add(from);
            moves.add(wanted
                    ? from.substring(0, from.length() - ModRepository.DISABLED_SUFFIX.length())
                    : from + ModRepository.DISABLED_SUFFIX);
        }
        if (moves.isEmpty()) return;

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
            new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start();
        } catch (IOException e) {
            ModManagerClient.LOGGER.error("Cannot start the helper process", e);
        }
    }
}
