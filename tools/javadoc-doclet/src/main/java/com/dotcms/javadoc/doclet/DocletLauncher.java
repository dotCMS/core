package com.dotcms.javadoc.doclet;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import javax.tools.DocumentationTool;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Command-line entry point that runs {@link MarkdownJsonlDoclet} against a source tree.
 * Release and local generation use this launcher so the HTML javadoc job stays unchanged.
 */
public final class DocletLauncher {

    private DocletLauncher() {
    }

    /**
     * Runs the Markdown/JSONL doclet.
     *
     * <p>Required arguments: {@code --output}, {@code --version}, {@code --base-url},
     * {@code --sourcepath}, {@code --classpath}.
     *
     * @param args launcher arguments
     */
    public static void main(final String[] args) {
        final Arguments parsed = Arguments.parse(args);
        final DocumentationTool tool = ToolProvider.getSystemDocumentationTool();
        if (tool == null) {
            throw new IllegalStateException("This JDK does not provide the documentation tool");
        }
        try (StandardJavaFileManager files = tool.getStandardFileManager(null, Locale.ROOT, null)) {
            final List<JavaFileObject> sources = compilationUnits(files, parsed.sourcePath, parsed.packages);
            if (sources.isEmpty()) {
                throw new IllegalStateException("No Java sources found on " + parsed.sourcePath);
            }
            final List<String> options = new ArrayList<>();
            options.add("-d");
            options.add(parsed.output.toString());
            options.add("-dotcmsVersion");
            options.add(parsed.version);
            options.add("-dotcmsBaseUrl");
            options.add(parsed.baseUrl);
            options.add("-classpath");
            options.add(parsed.classpath);
            options.add("-sourcepath");
            options.add(parsed.sourcePath);
            options.add("--show-members");
            options.add("package");
            options.add("--show-types");
            options.add("package");
            options.add("-encoding");
            options.add("UTF-8");
            options.add("-quiet");
            if (parsed.packages != null && !parsed.packages.isBlank()) {
                for (final String pkg : parsed.packages.split(",")) {
                    options.add("-subpackages");
                    options.add(pkg.trim());
                }
            }
            final DocumentationTool.DocumentationTask task = tool.getTask(
                    null, files, null, MarkdownJsonlDoclet.class, options, sources);
            if (!task.call()) {
                throw new IllegalStateException("Javadoc doclet run failed");
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Collects {@code .java} files from the source path, optionally limited to packages.
     */
    private static List<JavaFileObject> compilationUnits(
            final StandardJavaFileManager files, final String sourcePath, final String packages)
            throws IOException {
        final List<java.io.File> javaFiles = new ArrayList<>();
        final List<String> packagePrefixes = packages == null || packages.isBlank()
                ? List.of()
                : Stream.of(packages.split(",")).map(String::trim).filter(value -> !value.isEmpty()).toList();
        for (final String root : sourcePath.split(java.io.File.pathSeparator)) {
            if (root.isBlank()) {
                continue;
            }
            final Path path = Path.of(root);
            if (!Files.isDirectory(path)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(path)) {
                walk.filter(candidate -> candidate.toString().endsWith(".java"))
                        .filter(candidate -> inPackages(path, candidate, packagePrefixes))
                        .forEach(candidate -> javaFiles.add(candidate.toFile()));
            }
        }
        final List<JavaFileObject> units = new ArrayList<>();
        files.getJavaFileObjectsFromFiles(javaFiles).forEach(units::add);
        return units;
    }

    /**
     * Returns whether a source file belongs to one of the requested package prefixes.
     */
    private static boolean inPackages(
            final Path root, final Path candidate, final List<String> packagePrefixes) {
        if (packagePrefixes.isEmpty()) {
            return true;
        }
        final String relative = root.relativize(candidate).toString().replace('\\', '/');
        for (final String prefix : packagePrefixes) {
            final String folder = prefix.replace('.', '/');
            if (relative.equals(folder + ".java")
                    || relative.startsWith(folder + "/")
                    || relative.contains("/" + folder + "/")) {
                return true;
            }
        }
        return false;
    }

    private record Arguments(Path output, String version, String baseUrl, String sourcePath,
                             String classpath, String packages) {
        /**
         * Parses launcher flags.
         */
        static Arguments parse(final String[] args) {
            String output = null;
            String version = null;
            String baseUrl = null;
            String sourcePath = null;
            String classpath = "";
            String packages = null;
            for (int i = 0; i < args.length; i++) {
                final String arg = args[i];
                final String value = i + 1 < args.length ? args[++i] : null;
                switch (arg) {
                    case "--output" -> output = value;
                    case "--version" -> version = value;
                    case "--base-url" -> baseUrl = value;
                    case "--sourcepath" -> sourcePath = value;
                    case "--classpath" -> classpath = value == null ? "" : value;
                    case "--packages" -> packages = value;
                    default -> throw new IllegalArgumentException("Unknown argument: " + arg);
                }
            }
            if (output == null || version == null || baseUrl == null || sourcePath == null) {
                throw new IllegalArgumentException(
                        "Usage: --output DIR --version VER --base-url URL --sourcepath PATH [--classpath PATH] [--packages a,b]");
            }
            return new Arguments(Path.of(output), version, baseUrl, sourcePath, classpath, packages);
        }
    }
}
