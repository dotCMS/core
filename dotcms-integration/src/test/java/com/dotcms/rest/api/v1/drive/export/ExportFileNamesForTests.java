package com.dotcms.rest.api.v1.drive.export;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Compares export file names without their date, so an assertion cannot fail because the run
 * crossed midnight between building the file and building the expected name. The date format
 * itself is pinned with literals by {@code ExportFileNamesTest}.
 */
public final class ExportFileNamesForTests {

    /** The {@code _M_d_yyyy} part of a CSV or zip name, before an optional {@code -N} and the extension. */
    private static final Pattern DATE = Pattern.compile("_\\d{1,2}_\\d{1,2}_\\d{4}(?=(-\\d+)?\\.(csv|zip))");

    private ExportFileNamesForTests() {
    }

    /**
     * Replaces the date in every export file name in the text with {@code _DATE}. Works on a bare
     * name and on a whole {@code Content-Disposition} header, which holds the name twice.
     *
     * @param text a file name or a header holding file names
     * @return the text with each date replaced
     */
    public static String withoutDate(final String text) {
        return text == null ? null : DATE.matcher(text).replaceAll("_DATE");
    }

    /**
     * The same map with the date taken out of each key, in the same order.
     *
     * @param byName values keyed by export file name
     * @return the values keyed by the name without its date
     */
    public static <V> Map<String, V> keysWithoutDate(final Map<String, V> byName) {
        final Map<String, V> result = new LinkedHashMap<>();
        byName.forEach((name, value) -> result.put(withoutDate(name), value));
        return result;
    }
}
