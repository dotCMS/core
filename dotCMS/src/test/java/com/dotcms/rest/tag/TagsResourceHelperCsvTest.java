package com.dotcms.rest.tag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Tests how {@link TagsResourceHelper} writes a tag name into a CSV export cell, and that an
 * exported cell reads back to the same name through the import's quote removal.
 */
class TagsResourceHelperCsvTest {

    /**
     * Given a tag name whose first character is a spreadsheet operator ({@code =}, {@code +},
     * {@code -}, {@code @}), when it is written as a CSV cell, then the cell starts with a single
     * quote followed by the unchanged name.
     */
    @Test
    void leadingOperatorCharacterIsPrefixed() {
        assertEquals("'=2+5", TagsResourceHelper.toCsvCell("=2+5"));
        assertEquals("'+total", TagsResourceHelper.toCsvCell("+total"));
        assertEquals("'-draft", TagsResourceHelper.toCsvCell("-draft"));
        assertEquals("'@team", TagsResourceHelper.toCsvCell("@team"));
    }

    /**
     * Given a tag name whose first character is a tab or a carriage return, when it is written as
     * a CSV cell, then the cell starts with a single quote followed by the unchanged name.
     */
    @Test
    void leadingControlCharacterIsPrefixed() {
        assertEquals("'\tname", TagsResourceHelper.toCsvCell("\tname"));
        assertEquals("'\rname", TagsResourceHelper.toCsvCell("\rname"));
    }

    /**
     * Given a plain tag name, when it is written as a CSV cell, then it is unchanged.
     */
    @Test
    void plainNameIsUnchanged() {
        assertEquals("Marketing", TagsResourceHelper.toCsvCell("Marketing"));
    }

    /**
     * Given a tag name holding double quotes, when it is written as a CSV cell, then each double
     * quote is doubled.
     */
    @Test
    void doubleQuotesAreDoubled() {
        assertEquals("say \"\"hi\"\"", TagsResourceHelper.toCsvCell("say \"hi\""));
    }

    /**
     * Given a tag name holding an operator character after its first character, when it is
     * written as a CSV cell, then it is unchanged.
     */
    @Test
    void operatorAfterFirstCharacterIsUnchanged() {
        assertEquals("a=b", TagsResourceHelper.toCsvCell("a=b"));
        assertEquals("x-y", TagsResourceHelper.toCsvCell("x-y"));
        assertEquals("team@", TagsResourceHelper.toCsvCell("team@"));
    }

    /**
     * Given an empty or missing tag name, when it is written as a CSV cell, then the cell is
     * empty.
     */
    @Test
    void emptyAndNullGiveEmptyCell() {
        assertEquals("", TagsResourceHelper.toCsvCell(""));
        assertEquals("", TagsResourceHelper.toCsvCell(null));
    }

    /**
     * Given a tag name that starts with an operator and holds double quotes, when it is written
     * as a CSV cell, then it gets the leading single quote and its double quotes are doubled.
     */
    @Test
    void prefixedNameStillDoublesQuotes() {
        assertEquals("'=say \"\"x\"\"", TagsResourceHelper.toCsvCell("=say \"x\""));
    }

    /**
     * Given tag names written as CSV cells by the export, when each cell is read back with the
     * import's quote removal, then the original name comes back, the added prefix included.
     */
    @Test
    void exportedNameImportsBackUnchanged() {
        for (final String name : new String[] {"=2+5", "-draft", "@team", "Marketing"}) {
            final String cell = TagsResourceHelper.toCsvCell(name);
            assertEquals(name, TagsResourceHelper.removeQuotes("\"" + cell + "\""));
        }
        assertEquals("'-draft", TagsResourceHelper.toCsvCell("-draft"));
    }
}
