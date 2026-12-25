package com.example.modmanager;

import java.nio.file.Path;
import java.util.Set;

/**
 * A mod jar in the mods folder.
 *
 * @param provides its own id, aliases and the ids of nested (jar-in-jar) mods
 * @param depends  required ids of the jar and its nested mods
 */
public record ModJar(String id, String name, String version, Path path, boolean activeOnDisk,
                     Set<String> provides, Set<String> depends, boolean dataOnly) {
}
