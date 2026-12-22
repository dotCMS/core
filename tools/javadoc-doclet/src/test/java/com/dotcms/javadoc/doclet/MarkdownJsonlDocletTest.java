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
                "--packages", "com.example.api,com.example.other"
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
        assertTrue(md.contains("[ImportedType](../other/ImportedType.md)")
                || md.contains("[ImportedType](../../other/ImportedType.md)"));
        assertTrue(md.contains("[#find(String)](SampleApi.md#find(java.lang.String))")
                || md.contains("[find(String)](SampleApi.md#find(java.lang.String))"));
        assertTrue(md.contains("`List<String>`"));
        assertFalse(md.contains("Returns: \n"));
        assertTrue(md.contains("**See also**"));
        assertFalse(md.contains("@see"));

        final String helperMd = Files.readString(output.resolve("markdown/com/example/api/SampleHelper.md"));
        final int constructor = helperMd.indexOf("### SampleHelper()");
        final int findHost = helperMd.indexOf("### findSystemHost()");
        assertTrue(constructor >= 0 && findHost > constructor);
        final String constructorSection = helperMd.substring(constructor, findHost);
        assertFalse(constructorSection.contains("Find the system host"));
        assertTrue(helperMd.contains("`List<String>`"));
        assertTrue(helperMd.contains("](SampleHelper.md#current())"));
        assertFalse(helperMd.contains("{@link this#current()}"));
        assertTrue(helperMd.contains("**Deprecated.** Use"));
        assertTrue(helperMd.contains("**Since:** 1.0") || helperMd.contains("**Since:**"));
        assertTrue(helperMd.contains("**See also**"));

        final String decoderMd = Files.readString(output.resolve("markdown/com/example/api/GifDecoder.md"));
        assertEquals(1, decoderMd.split("Old decoder body that must appear once.", -1).length - 1);
        assertTrue(decoderMd.contains("**Deprecated.** Use"));
        assertTrue(decoderMd.contains("[SampleHelper](SampleHelper.md)"));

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
        assertTrue(members.contains("\"summary\":"));
        assertTrue(members.contains("Finds an item by name."));

        final String types = Files.readString(output.resolve("types.jsonl"));
        assertTrue(types.contains("com.example.api.SampleApi"));
        assertTrue(types.contains("com.example.api.SampleHelper.Nested"));
        assertTrue(types.contains("com.example.api.PackageVisible"));
        assertTrue(types.contains("com.example.other.ImportedType"));
        assertTrue(types.contains("com.example.api.GifDecoder"));
    }

    /**
     * JSON helper round-trips a simple object so index lines stay parseable.
     */
    @Test
    void jsonEscapesQuotesAndNewlines() {
        final String json = Json.object(Map.of("doc", "a \"quote\"\nline"));
        assertEquals("{\"doc\":\"a \\\"quote\\\"\\nline\"}", json);
    }

    /**
     * JSONL records must escape line-separator characters that {@code splitlines()} treats as breaks.
     */
    @Test
    void jsonEscapesLineAndParagraphSeparators() {
        final String json = Json.object(Map.of("doc", "a\u2028b\u2029c"));
        assertEquals("{\"doc\":\"a\\u2028b\\u2029c\"}", json);
        assertFalse(json.contains("\u2028"));
        assertFalse(json.contains("\u2029"));
    }

    /**
     * {@code {@code List<String>}} must keep the generic after HTML conversion.
     */
    @Test
    void codeTagKeepsGenerics() {
        assertEquals("`List<String>`", HtmlCommentConverter.toMarkdown("`List<String>`"));
        assertEquals("`List<String>`", HtmlCommentConverter.toMarkdown("<code>List<String></code>"));
        assertEquals("[SampleHelper()](SampleHelper.md#<init>())",
                HtmlCommentConverter.toMarkdown("[SampleHelper()](SampleHelper.md#<init>())"));
    }
}
