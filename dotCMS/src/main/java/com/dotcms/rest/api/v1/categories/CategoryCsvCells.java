package com.dotcms.rest.api.v1.categories;

/**
 * Writes and reads the text cells (name, key and variable) of the category CSV file, so that a file
 * written by the export opens in a spreadsheet as plain text and is read back by the import with
 * the original values.
 */
public final class CategoryCsvCells {

    /**
     * First characters that spreadsheet applications read as the start of an expression rather
     * than text.
     */
    private static final String SIGN_CHARACTERS = "=+-@\t\r";

    private static final char APOSTROPHE = '\'';

    private CategoryCsvCells() {
        // static helpers only
    }

    /**
     * Returns the CSV cell for a value: the value between quotation marks, each quotation mark in
     * it written twice (RFC 4180). A value that starts with {@code =}, {@code +}, {@code -},
     * {@code @}, a tab or a carriage return gets a leading apostrophe, so a spreadsheet shows it as
     * text. So does a value that starts with an apostrophe followed by one of those characters or
     * by another apostrophe, so that {@link #fromCell(String)} gives every value back unchanged.
     *
     * @param value the value, may be {@code null} (written as an empty cell)
     * @return the cell text
     */
    public static String toCell(final String value) {
        final String text = value == null ? "" : value;
        final String prefix = needsPrefix(text) ? String.valueOf(APOSTROPHE) : "";
        return "\"" + prefix + text.replace("\"", "\"\"") + "\"";
    }

    /**
     * Returns the value of a cell read from a category CSV file: one leading apostrophe is
     * dropped when {@link #toCell(String)} added it; any other cell is returned as it is.
     *
     * @param cell the cell text as the CSV reader returns it, may be {@code null}
     * @return the value
     */
    public static String fromCell(final String cell) {
        return cell != null && hasPrefix(cell) ? cell.substring(1) : cell;
    }

    /**
     * Tells whether {@link #toCell(String)} puts an apostrophe before the value.
     *
     * @param value the value
     * @return {@code true} when the value starts with a sign character, or with an apostrophe that
     *         {@link #fromCell(String)} would otherwise drop
     */
    private static boolean needsPrefix(final String value) {
        return startsWithSign(value) || hasPrefix(value);
    }

    /**
     * Tells whether a cell starts with an apostrophe followed by a sign character or by another
     * apostrophe, which is the shape {@link #toCell(String)} writes when it adds one.
     *
     * @param cell the cell text
     * @return {@code true} when the first character is an added apostrophe
     */
    private static boolean hasPrefix(final String cell) {
        return cell.length() > 1 && cell.charAt(0) == APOSTROPHE
                && (cell.charAt(1) == APOSTROPHE || startsWithSign(cell.substring(1)));
    }

    /**
     * Tells whether a value starts with one of {@link #SIGN_CHARACTERS}.
     *
     * @param value the value
     * @return {@code true} when its first character is one of them
     */
    private static boolean startsWithSign(final String value) {
        return !value.isEmpty() && SIGN_CHARACTERS.indexOf(value.charAt(0)) >= 0;
    }
}
