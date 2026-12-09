package com.dotcms.rest.api.v1.categories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link CategoryCsvCells}: how the category CSV file writes and reads its text
 * cells.
 */
class CategoryCsvCellsTest {

    /** An ordinary value is wrapped as it is. */
    @Test
    void plainValue_isWrappedAsIs() {
        assertEquals("\"Sports\"", CategoryCsvCells.toCell("Sports"));
    }

    /** A missing value is an empty cell. */
    @Test
    void nullValue_isEmptyCell() {
        assertEquals("\"\"", CategoryCsvCells.toCell(null));
        assertEquals("\"\"", CategoryCsvCells.toCell(""));
    }

    /** Each quotation mark in a value is written twice, as RFC 4180 asks. */
    @Test
    void quotationMarks_areWrittenTwice() {
        assertEquals("\"a\"\"b\"\"c\"", CategoryCsvCells.toCell("a\"b\"c"));
    }

    /** A value whose first character a spreadsheet reads as the start of an expression is written with a leading apostrophe. */
    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+1", "-1", "@SUM(A1)", "\tx", "\rx"})
    void leadingSignCharacter_getsApostrophePrefix(final String value) {
        assertEquals("\"'" + value + "\"", CategoryCsvCells.toCell(value));
    }

    /** A value that already starts with an apostrophe before such a character gets one more, so the import gives it back unchanged. */
    @Test
    void leadingApostropheBeforeSignCharacter_getsExtraApostrophe() {
        assertEquals("\"''=x\"", CategoryCsvCells.toCell("'=x"));
        assertEquals("\"'''x\"", CategoryCsvCells.toCell("''x"));
    }

    /** An apostrophe before an ordinary character is written as it is. */
    @Test
    void ordinaryLeadingApostrophe_isKept() {
        assertEquals("\"'abc\"", CategoryCsvCells.toCell("'abc"));
        assertEquals("\"'\"", CategoryCsvCells.toCell("'"));
    }

    /** Reading a cell the export prefixed drops exactly one apostrophe. */
    @Test
    void prefixedCell_dropsOneApostrophe() {
        assertEquals("=x", CategoryCsvCells.fromCell("'=x"));
        assertEquals("-1", CategoryCsvCells.fromCell("'-1"));
        assertEquals("'x", CategoryCsvCells.fromCell("''x"));
        assertEquals("\tx", CategoryCsvCells.fromCell("'\tx"));
    }

    /** Reading an ordinary cell keeps it as it is, a user's own leading apostrophe included. */
    @Test
    void ordinaryCell_isUnchanged() {
        assertEquals("abc", CategoryCsvCells.fromCell("abc"));
        assertEquals("'abc", CategoryCsvCells.fromCell("'abc"));
        assertEquals("'", CategoryCsvCells.fromCell("'"));
        assertEquals("", CategoryCsvCells.fromCell(""));
        assertNull(CategoryCsvCells.fromCell(null));
    }
}
