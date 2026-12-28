package com.dotcms.javadoc.doclet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes UTF-8 files, creating parent directories as needed.
 */
final class Utf8Files {

    private Utf8Files() {
    }

    /**
     * Writes {@code content} to {@code path} as UTF-8.
     *
     * @param path destination file
     * @param content text to write
     * @throws IOException if the file cannot be written
     */
    static void write(final Path path, final String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }
}
