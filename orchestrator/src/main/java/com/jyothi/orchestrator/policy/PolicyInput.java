package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.workspace.Diff;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Everything a policy needs, independent of git: the diff, scopes, and read access to files at the base and head.
 * Unit tests build it from fixture maps.
 *
 * @param baseMigrations       migration file paths that exist at the run's baseline ({@code v1.1-layer1})
 * @param declaredDependencies {@code groupId:artifactId}s the approved impact report declared
 */
public record PolicyInput(
        Diff diff,
        List<String> writeScope,
        List<String> allowedPaths,
        Function<String, Optional<String>> baseFile,
        Function<String, Optional<String>> headFile,
        List<String> baseMigrations,
        Set<String> declaredDependencies,
        int maxDiffLines,
        String migrationDir,
        String pomPath) {}
