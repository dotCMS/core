package com.dotcms.observability.logging;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Source-scanning checks for a log profile's names (FR-018, FR-019): each package is a directory and each class a
 * {@code .java} file under one of the source roots, each has DEBUG output, and no name is, contains or lies below a
 * protected logger. Used by {@link LogProfileDefinitionTest}; the roots are parameters so fixtures can be checked.
 */
final class LogProfileChecks {

    private static final Pattern DEBUG_OUTPUT = Pattern.compile("\\.debug\\(|\\.trace\\(|isDebugEnabled");

    private final List<Path> sourceRoots;

    LogProfileChecks(final List<Path> sourceRoots) {
        this.sourceRoots = sourceRoots;
    }

    /**
     * Lists what is wrong with a profile, empty when nothing is.
     *
     * @param profile the profile to check
     * @return one line per problem, naming the profile and the name
     */
    List<String> problems(final LogProfile profile) {
        final List<String> problems = new ArrayList<>();
        for (final String name : profile.packages()) {
            final Optional<Path> directory = locate(name.replace('.', '/'));
            if (directory.isEmpty() || !Files.isDirectory(directory.get())) {
                problems.add(profile.id() + ": package " + name + " does not exist");
            } else if (!hasDebugOutput(directory.get())) {
                problems.add(profile.id() + ": package " + name + " has no DEBUG output");
            }
            protectedOverlap(name).ifPresent(p -> problems.add(profile.id() + ": " + name + " overlaps " + p));
        }
        for (final String name : profile.classes()) {
            final Optional<Path> file = locate(name.replace('.', '/') + ".java");
            if (file.isEmpty() || !Files.isRegularFile(file.get())) {
                problems.add(profile.id() + ": class " + name + " does not exist");
            } else if (!hasDebugOutput(file.get())) {
                problems.add(profile.id() + ": class " + name + " has no DEBUG output");
            }
            protectedOverlap(name).ifPresent(p -> problems.add(profile.id() + ": " + name + " overlaps " + p));
        }
        return problems;
    }

    private Optional<Path> locate(final String relative) {
        return sourceRoots.stream().map(root -> root.resolve(relative)).filter(Files::exists).findFirst();
    }

    private static boolean hasDebugOutput(final Path path) {
        try (Stream<Path> files = Files.walk(path)) {
            return files.filter(p -> p.toString().endsWith(".java")).anyMatch(LogProfileChecks::fileHasDebugOutput);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean fileHasDebugOutput(final Path file) {
        try {
            return DEBUG_OUTPUT.matcher(Files.readString(file, StandardCharsets.UTF_8)).find();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the protected name this name is, contains, or lies below (after {@code .} or {@code $}), if any. */
    private static Optional<String> protectedOverlap(final String name) {
        return ProtectedLoggers.names().stream()
                .filter(p -> name.equals(p) || below(name, p) || below(p, name))
                .findFirst();
    }

    private static boolean below(final String name, final String ancestor) {
        return name.startsWith(ancestor + ".") || name.startsWith(ancestor + "$");
    }
}
