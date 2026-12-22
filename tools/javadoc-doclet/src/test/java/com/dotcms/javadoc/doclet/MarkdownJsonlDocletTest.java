package com.dotcms.javadoc.doclet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the doclet against a tiny fixture source tree and checks the published contract.
 */
class MarkdownJsonlDocletTest {

    @TempDir
    Path output;

    private Path fixtures;

    /**
     * Locates the fixture sources next to the test classes.
     */
    @BeforeEach
    void setUp() {
        fixtures = Path.of("src/test/fixtures").toAbsolutePath();
    }

    /**
     * Runs the doclet against the fixture sources.
     */
    private void generate() {
        DocletLauncher.main(new String[] {
                "--output", output.toString(),
                "--version", "test-1",
                "--base-url", "https://example.test/javadocs",
                "--sourcepath", fixtures.toString(),
                "--classpath", fixtures.toString(),
                "--packages", "com.example.api"
        });
    }

    /**
     * Overloads, nested types, deprecation, links, inheritDoc, package visibility,
     * arrays, and varargs all appear in the generated twins.
     */
    @Test
    void writesMarkdownJsonlAndIndexesForTheFixtureCorpus() throws Exception {
        generate();
        final Path markdown = output.resolve("markdown/com/example/api/SampleApi.md");
        final Path jsonl = output.resolve("jsonl/com/example/api/SampleApi.jsonl");
        final Path nested = output.resolve("markdown/com/example/api/SampleHelper.Nested.md");
        final Path packageVisible = output.resolve("markdown/com/example/api/PackageVisible.md");

        assertTrue(Files.isRegularFile(markdown), "SampleApi.md");
        assertTrue(Files.isRegularFile(jsonl), "SampleApi.jsonl");
        assertTrue(Files.isRegularFile(nested), "nested type uses a dotted file name");
        assertTrue(Files.isRegularFile(packageVisible), "package-private type is documented");
        assertTrue(Files.isRegularFile(output.resolve("types.jsonl")));
        assertTrue(Files.isRegularFile(output.resolve("members.jsonl")));

        final String md = Files.readString(markdown);
        assertTrue(md.startsWith("---\n"));
        assertTrue(md.contains("canonical: https://example.test/javadocs/com/example/api/SampleApi.html"));
        assertTrue(md.contains("### find(String)"));
        assertTrue(md.contains("### find(String, boolean)"));
        assertTrue(md.contains("join(String[])"));
        assertTrue(md.contains("format(String...)"));
        assertFalse(md.contains("{@link"));
        assertFalse(md.toLowerCase().contains("<div"));
        assertTrue(md.contains("[SampleHelper](SampleHelper.md)") || md.contains("SampleHelper"));
        assertTrue(md.contains("docs.oracle.com/en/java/javase/25/docs/api/"));
        assertTrue(md.contains("[SampleHelper](SampleHelper.md)"));
        assertTrue(md.contains("Returns the inherited label text."));

        final List<String> rows = Files.readAllLines(jsonl).stream().filter(line -> !line.isBlank()).toList();
        assertTrue(rows.get(0).contains("\"kind\":\"type\""));
        assertTrue(rows.stream().anyMatch(row -> row.contains("\"signature\":\"find(String)\"")));
        assertTrue(rows.stream().anyMatch(row -> row.contains("\"signature\":\"find(String, boolean)\"")));
        assertTrue(rows.stream().anyMatch(row -> row.contains("find(java.lang.String)")));
        assertTrue(rows.stream().anyMatch(row -> row.contains("java.lang.String[]")));
        assertTrue(rows.stream().anyMatch(row -> row.contains("java.lang.String...")));

        final String helperJsonl = Files.readString(output.resolve("jsonl/com/example/api/SampleHelper.jsonl"));
        assertTrue(helperJsonl.contains("\"deprecated\":true"));

        final String members = Files.readString(output.resolve("members.jsonl"));
        assertTrue(members.contains("\"owner\":\"com.example.api.SampleApi\""));
        assertTrue(members.contains("\"anchor\":\"find(java.lang.String)\""));
        assertTrue(members.contains("\"anchor\":\"find(java.lang.String,boolean)\""));
        assertFalse(members.contains("\"doc\":"));
        assertFalse(members.contains("\"jsonl\":"));
        assertFalse(members.contains("\"qualified\":"));
        assertFalse(members.contains("\"version\":"));

        final String types = Files.readString(output.resolve("types.jsonl"));
        assertTrue(types.contains("com.example.api.SampleApi"));
        assertTrue(types.contains("com.example.api.SampleHelper.Nested"));
        assertTrue(types.contains("com.example.api.PackageVisible"));
    }

    /**
     * JSON helper round-trips a simple object so index lines stay parseable.
     */
    @Test
    void jsonEscapesQuotesAndNewlines() {
        final String json = Json.object(Map.of("doc", "a \"quote\"\nline"));
        assertEquals("{\"doc\":\"a \\\"quote\\\"\\nline\"}", json);
    }
}
