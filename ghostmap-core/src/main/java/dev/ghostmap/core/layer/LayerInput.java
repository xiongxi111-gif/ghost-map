package dev.ghostmap.core.layer;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Filesystem roots and optional wiring profiles supplied to one or more analysis layers. */
public record LayerInput(Optional<Path> sourceRoot, List<Path> classRoots, List<Path> resourceRoots,
                         List<Path> runtimeFiles, Set<String> springProfiles) {
    public LayerInput(Path sourceRoot) {
        this(Optional.of(normalize(sourceRoot)), List.of(), List.of(), List.of(), Set.of());
    }

    public LayerInput(Optional<Path> sourceRoot, List<Path> classRoots) {
        this(sourceRoot, classRoots, List.of(), List.of(), Set.of());
    }

    /** Backward-compatible source/class/resource constructor. */
    public LayerInput(Optional<Path> sourceRoot, List<Path> classRoots, List<Path> resourceRoots) {
        this(sourceRoot, classRoots, resourceRoots, List.of(), Set.of());
    }

    /** Backward-compatible source/class/resource/runtime constructor. */
    public LayerInput(Optional<Path> sourceRoot, List<Path> classRoots, List<Path> resourceRoots,
                      List<Path> runtimeFiles) {
        this(sourceRoot, classRoots, resourceRoots, runtimeFiles, Set.of());
    }

    public LayerInput {
        if (sourceRoot == null || classRoots == null || resourceRoots == null || runtimeFiles == null
                || springProfiles == null) {
            throw new NullPointerException("layer input fields must not be null");
        }
        sourceRoot = sourceRoot.map(LayerInput::normalize);
        classRoots = classRoots.stream().map(LayerInput::normalize).toList();
        resourceRoots = resourceRoots.stream().map(LayerInput::normalize).toList();
        runtimeFiles = runtimeFiles.stream().map(LayerInput::normalize).toList();
        Set<String> normalizedProfiles = new LinkedHashSet<>();
        for (String profile : springProfiles) {
            if (profile == null) {
                throw new NullPointerException("spring profile");
            }
            String trimmed = profile.strip();
            if (!trimmed.isEmpty()) {
                normalizedProfiles.add(trimmed);
            }
        }
        springProfiles = Set.copyOf(normalizedProfiles);
    }

    public static LayerInput forClassRoots(Path... classRoots) {
        if (classRoots == null) {
            throw new NullPointerException("classRoots");
        }
        return new LayerInput(Optional.empty(), Arrays.asList(classRoots), List.of(), List.of(), Set.of());
    }

    public static LayerInput forClassRoots(List<Path> classRoots) {
        return new LayerInput(Optional.empty(), classRoots, List.of(), List.of(), Set.of());
    }

    public static LayerInput forResourceRoots(Path... resourceRoots) {
        if (resourceRoots == null) {
            throw new NullPointerException("resourceRoots");
        }
        return new LayerInput(Optional.empty(), List.of(), Arrays.asList(resourceRoots), List.of(), Set.of());
    }

    public static LayerInput forResourceRoots(List<Path> resourceRoots) {
        return new LayerInput(Optional.empty(), List.of(), resourceRoots, List.of(), Set.of());
    }

    public static LayerInput forRuntimeFiles(Path... runtimeFiles) {
        if (runtimeFiles == null) {
            throw new NullPointerException("runtimeFiles");
        }
        return new LayerInput(Optional.empty(), List.of(), List.of(), Arrays.asList(runtimeFiles), Set.of());
    }

    public static LayerInput forRuntimeFiles(List<Path> runtimeFiles) {
        return new LayerInput(Optional.empty(), List.of(), List.of(), runtimeFiles, Set.of());
    }

    public Path requireSourceRoot() {
        return sourceRoot.orElseThrow(() -> new IllegalArgumentException("source root is not configured"));
    }

    private static Path normalize(Path path) {
        if (path == null) {
            throw new NullPointerException("input path");
        }
        return path.toAbsolutePath().normalize();
    }
}
