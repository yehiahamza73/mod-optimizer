package com.example.modmanager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Helper process. Uses only the JDK. Arguments: pid, then from/to pairs. */
public final class ApplyChanges {
    private ApplyChanges() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("Waiting for the game to close...");
        ProcessHandle.of(Long.parseLong(args[0])).ifPresent(game -> game.onExit().join());
        for (int i = 1; i + 1 < args.length; i += 2) {
            move(Path.of(args[i]), Path.of(args[i + 1]));
        }
    }

    private static void move(Path from, Path to) throws InterruptedException {
        for (int attempt = 1; attempt <= 20; attempt++) {
            try {
                Files.move(from, to); // never overwrites an existing jar
                System.out.println("Renamed " + from + " -> " + to);
                return;
            } catch (IOException e) {
                if (attempt == 20) System.out.println("Failed to rename " + from + ": " + e);
                else Thread.sleep(500);
            }
        }
    }
}
