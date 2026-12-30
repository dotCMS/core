package com.dotcms.contenttype.business;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.UnitTestBase;
import com.dotcms.tiptap.TiptapMarkdown;
import com.dotmarketing.util.Config;
import java.util.function.Supplier;
import org.junit.Test;

/**
 * Unit tests for {@link StoryBlockAPIImpl#toStoryBlockValue(String, String, Supplier)}, the one
 * place that turns a submitted Block Editor value (Tiptap JSON, HTML or Markdown) into the
 * document the field stores. The REST content API and the CSV import both call it.
 */
public class StoryBlockAPIImplConversionTest extends UnitTestBase {

    private static final String FIELD = "body";

    private static final String TEXT_DOC = "{\"type\":\"doc\",\"content\":[{\"type\":"
            + "\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"keep me\"}]}]}";

    private static final String RICH_DOC = "{\"type\":\"doc\",\"content\":[{\"type\":"
            + "\"dotContent\",\"attrs\":{\"data\":{\"identifier\":\"emb-1\",\"languageId\":1,"
            + "\"title\":\"Embedded\"}}}]}";

    /** Stands for a stored value that must not be asked for. */
    private static final Supplier<String> STORED_VALUE_NOT_READ = () -> {
        throw new AssertionError("The stored value must not be read");
    };

    private final StoryBlockAPIImpl storyBlockAPI = new StoryBlockAPIImpl();

    /**
     * A value that is already JSON is returned as the very same text, with no warning, and
     * without reading the stored value.
     */
    @Test
    public void jsonValue_isReturnedUnchanged() {
        final String json = "  " + TEXT_DOC;

        final StoryBlockConversion result =
                storyBlockAPI.toStoryBlockValue(FIELD, json, STORED_VALUE_NOT_READ);

        assertEquals(json, result.value());
        assertTrue(result.warnings().isEmpty());
    }

    /**
     * An empty or blank value clears the field: it is not turned into an empty document, and the
     * stored value is not read.
     */
    @Test
    public void blankValue_isReturnedUnchanged() {
        for (final String blank : new String[]{"", "   ", "\n"}) {
            final StoryBlockConversion result =
                    storyBlockAPI.toStoryBlockValue(FIELD, blank, STORED_VALUE_NOT_READ);

            assertEquals(blank, result.value());
            assertTrue(result.warnings().isEmpty());
        }
    }

    /** Markdown becomes a Tiptap document. */
    @Test
    public void markdownValue_isConverted() {
        final StoryBlockConversion result =
                storyBlockAPI.toStoryBlockValue(FIELD, "## Title\n\nHello **world**.", () -> null);

        assertTrue(result.value(), TiptapMarkdown.isTiptapDoc(result.value()));
        assertTrue(result.value(), result.value().contains("\"heading\""));
        assertTrue(result.value(), result.value().contains("\"bold\""));
        assertTrue(result.warnings().isEmpty());
    }

    /** A value that opens with an HTML tag becomes a Tiptap document. */
    @Test
    public void htmlValue_isConverted() {
        final StoryBlockConversion result = storyBlockAPI.toStoryBlockValue(FIELD,
                "<h2>Title</h2><p>Hello <strong>world</strong>.</p>", () -> null);

        assertTrue(result.value(), TiptapMarkdown.isTiptapDoc(result.value()));
        assertTrue(result.value(), result.value().contains("\"heading\""));
        assertTrue(result.value(), result.value().contains("\"bold\""));
        assertFalse(result.value(), result.value().contains("<p>"));
        assertTrue(result.warnings().isEmpty());
    }

    /** A Markdown autolink starts with {@code <} but is not HTML: it stays a link. */
    @Test
    public void markdownAutolink_isNotTakenForHtml() {
        final StoryBlockConversion result =
                storyBlockAPI.toStoryBlockValue(FIELD, "<https://dotcms.com>", () -> null);

        assertTrue(result.value(), result.value().contains("\"link\""));
        assertTrue(result.value(), result.value().contains("https://dotcms.com"));
    }

    /**
     * A value that converts to an empty document must not empty a field that has content: the
     * stored document is kept and a warning says so.
     */
    @Test
    public void valueThatConvertsToEmptyDocument_keepsStoredDocumentAndWarns() {
        final StoryBlockConversion result = storyBlockAPI.toStoryBlockValue(FIELD,
                "<iframe src=\"https://evil.example\"></iframe>", () -> TEXT_DOC);

        assertEquals(TEXT_DOC, result.value());
        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0), result.warnings().get(0).contains("empty document"));
        assertTrue(result.warnings().get(0), result.warnings().get(0).contains(FIELD));
    }

    /** With nothing stored there is nothing to protect: the empty document is the result. */
    @Test
    public void valueThatConvertsToEmptyDocument_withNothingStored_givesNoWarning() {
        final StoryBlockConversion result = storyBlockAPI.toStoryBlockValue(FIELD,
                "<iframe src=\"https://evil.example\"></iframe>", () -> null);

        assertTrue(result.value(), TiptapMarkdown.isTiptapDoc(result.value()));
        assertTrue(result.warnings().isEmpty());
    }

    /**
     * Markdown or HTML replaces the whole stored document. When that drops a rich block (here a
     * reference to another content) the value is still applied, and a warning names the block.
     */
    @Test
    public void valueThatDropsRichBlock_isAppliedWithWarning() {
        for (final String value : new String[]{"Rewritten as **Markdown**",
                "<p>Rewritten as HTML</p>"}) {
            final StoryBlockConversion result =
                    storyBlockAPI.toStoryBlockValue(FIELD, value, () -> RICH_DOC);

            assertTrue(result.value(), result.value().contains("Rewritten as "));
            assertFalse(result.value(), result.value().contains("dotContent"));
            assertEquals(1, result.warnings().size());
            assertTrue(result.warnings().get(0), result.warnings().get(0).contains("emb-1"));
        }
    }

    /**
     * With the protection property on, Markdown or HTML sent to a document holding rich blocks is
     * ignored: the stored document is kept and a warning says so.
     */
    @Test
    public void protectProperty_keepsStoredRichDocumentAndWarns() {
        final boolean previous =
                Config.getBooleanProperty(StoryBlockAPI.RICH_OVERWRITE_PROTECT_PROP, false);
        Config.setProperty(StoryBlockAPI.RICH_OVERWRITE_PROTECT_PROP, true);
        try {
            final StoryBlockConversion result = storyBlockAPI.toStoryBlockValue(FIELD,
                    "Rewritten as **Markdown**", () -> RICH_DOC);

            assertEquals(RICH_DOC, result.value());
            assertEquals(1, result.warnings().size());
            assertTrue(result.warnings().get(0),
                    result.warnings().get(0).contains(StoryBlockAPI.RICH_OVERWRITE_PROTECT_PROP));
        } finally {
            Config.setProperty(StoryBlockAPI.RICH_OVERWRITE_PROTECT_PROP, previous);
        }
    }
}
