package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.Test;

/**
 * Tests {@link LogFilter}: parsing and validating the Log viewer's filter parameters, and which entries each filter
 * matches (FR-048, {@code contracts/log-viewer-api.md}). Invalid input raises {@link InvalidLogFilterException} with
 * the error code and the field, which the resource answers as a 400.
 */
public class LogFilterTest {

    private static final long T0 = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli();

    private static LogEntry entry(final String level, final String logger, final String message,
            final String thrown, final long timeMillis) {
        return LogEntry.of(timeMillis, level, logger, "main", message, thrown);
    }

    private static LogEntry entry(final String level, final String logger) {
        return entry(level, logger, "message", null, T0);
    }

    private static LogFilter parse(final String level, final String logger, final String names, final String text,
            final String from, final String to) {
        return LogFilter.parse(level, logger, names, text, from, to);
    }

    private static InvalidLogFilterException refused(final String level, final String logger, final String names,
            final String text, final String from, final String to) {
        return assertThrows(InvalidLogFilterException.class, () -> parse(level, logger, names, text, from, to));
    }

    private static String repeat(final char c, final int count) {
        return String.valueOf(c).repeat(count);
    }

    private static String terms(final int count, final String prefix) {
        return IntStream.range(0, count).mapToObj(i -> prefix + i).collect(Collectors.joining(","));
    }

    /**
     * Given no parameter,
     * When the filter is parsed,
     * Then it matches entries of every level, logger, text and time.
     */
    @Test
    public void noParameters_matchesEverything() {
        final LogFilter filter = parse(null, null, null, null, null, null);

        assertTrue(filter.matches(entry("TRACE", "a.b")));
        assertTrue(filter.matches(entry("FATAL", "")));
        assertTrue(filter.matches(entry("INFO", "x", "anything", "trace", 0L)));
        assertTrue(LogFilter.all().matches(entry("DEBUG", "c.d")));
    }

    /**
     * Given each of TRACE, DEBUG, INFO, WARN, ERROR and FATAL,
     * When it is the minimum level,
     * Then entries at that level or more serious match and less serious ones do not.
     */
    @Test
    public void level_matchesThatLevelOrMoreSerious() {
        final List<String> order = List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");
        for (int min = 0; min < order.size(); min++) {
            final LogFilter filter = parse(order.get(min), null, null, null, null, null);
            for (int level = 0; level < order.size(); level++) {
                assertEquals(order.get(min) + " against " + order.get(level), level >= min,
                        filter.matches(entry(order.get(level), "a.b")));
            }
        }
    }

    /**
     * Given a level written in lower or mixed case,
     * When the filter is parsed,
     * Then it means the same level as its upper-case form.
     */
    @Test
    public void level_anyLetterCase_accepted() {
        for (final String level : List.of("info", "Info", "iNFO")) {
            final LogFilter filter = parse(level, null, null, null, null, null);
            assertFalse(level, filter.matches(entry("DEBUG", "a.b")));
            assertTrue(level, filter.matches(entry("INFO", "a.b")));
            assertTrue(level, filter.matches(entry("WARN", "a.b")));
        }
    }

    /**
     * Given a level outside TRACE to FATAL, and OFF or ALL in any letter case,
     * When the filter is parsed,
     * Then it is refused with INVALID_LOG_LEVEL on the level field.
     */
    @Test
    public void level_outsideTheSixLevels_refused() {
        for (final String level : List.of("VERBOSE", "off", "OFF", "ALL", "")) {
            final InvalidLogFilterException refusal = refused(level, null, null, null, null, null);
            assertEquals(level, "INVALID_LOG_LEVEL", refusal.errorCode());
            assertEquals("level", refusal.fieldName());
        }
    }

    /**
     * Given comma-separated parts of names,
     * When the filter is parsed,
     * Then a logger whose name contains any of them matches, without regard to case, and empty terms are ignored.
     */
    @Test
    public void logger_matchesAnyPart() {
        final LogFilter filter = parse(null, "auth, ,Saver", null, null, null, null);

        assertTrue(filter.matches(entry("INFO", "com.dotcms.auth.Login")));
        assertTrue(filter.matches(entry("INFO", "com.dotcms.AUTHENTICATION")));
        assertTrue(filter.matches(entry("INFO", "com.dotcms.content.saver")));
        assertFalse(filter.matches(entry("INFO", "com.dotcms.content.Loader")));
        assertEquals(List.of("auth", "Saver"), filter.loggerParts());
    }

    /**
     * Given 50 terms of 300 characters, then 51 terms, then a term of 301 characters,
     * When the filter is parsed,
     * Then the first is accepted and the other two are refused with INVALID_LOGGER_FILTER on the logger field.
     */
    @Test
    public void logger_limits() {
        final String term300 = repeat('a', 300);
        parse(null, terms(49, "p") + "," + term300, null, null, null, null);

        for (final String logger : List.of(terms(51, "p"), repeat('a', 301))) {
            final InvalidLogFilterException refusal = refused(null, logger, null, null, null, null);
            assertEquals("INVALID_LOGGER_FILTER", refusal.errorCode());
            assertEquals("logger", refusal.fieldName());
        }
    }

    /**
     * Given the scoped name com.dotcms.auth,
     * When loggers are matched,
     * Then the name itself and names below it after a dot or a dollar sign match, and com.dotcms.auth2,
     *      com.dotcms and the root logger do not.
     */
    @Test
    public void names_matchTheNameAndNamesBelowIt() {
        final LogFilter filter = parse(null, null, "com.dotcms.auth", null, null, null);

        assertTrue(filter.matches(entry("INFO", "com.dotcms.auth")));
        assertTrue(filter.matches(entry("INFO", "com.dotcms.auth.Login")));
        assertTrue(filter.matches(entry("INFO", "com.dotcms.auth$Inner")));
        assertFalse(filter.matches(entry("INFO", "com.dotcms.auth2")));
        assertFalse(filter.matches(entry("INFO", "com.dotcms.auth2.Login")));
        assertFalse(filter.matches(entry("INFO", "com.dotcms")));
        assertFalse(filter.matches(entry("INFO", "")));
        assertFalse(filter.matches(entry("INFO", "COM.DOTCMS.AUTH")));
    }

    /**
     * Given a class name with an inner class,
     * When com.dotcms.Saver is the scoped name,
     * Then com.dotcms.Saver$Inner matches.
     */
    @Test
    public void names_innerClassBelowAClass() {
        final LogFilter filter = parse(null, null, "com.dotcms.Saver", null, null, null);

        assertTrue(filter.matches(entry("INFO", "com.dotcms.Saver$Inner")));
        assertEquals(List.of("com.dotcms.Saver"), filter.scopedNames());
    }

    /**
     * Given 200 names of 300 characters, then 201 names, a name of 301 characters, and names with a space, a slash,
     * markup and a hyphen,
     * When the filter is parsed,
     * Then the first is accepted and every other one is refused with INVALID_NAMES_FILTER on the names field.
     */
    @Test
    public void names_limitsAndCharacters() {
        parse(null, null, terms(199, "n") + "," + repeat('a', 300), null, null, null);

        for (final String names : List.of(terms(201, "n"), repeat('a', 301), "com.dotcms auth", "com/dotcms",
                "<script>", "com.dot-cms")) {
            final InvalidLogFilterException refusal = refused(null, null, names, null, null, null);
            assertEquals(names, "INVALID_NAMES_FILTER", refusal.errorCode());
            assertEquals("names", refusal.fieldName());
        }
    }

    /**
     * Given a part of a name and a scoped name,
     * When loggers are matched,
     * Then a logger matching either one matches.
     */
    @Test
    public void loggerAndNames_eitherMatches() {
        final LogFilter filter = parse(null, "Saver", "com.dotcms.auth", null, null, null);

        assertTrue(filter.matches(entry("INFO", "com.dotcms.auth.Login")));
        assertTrue(filter.matches(entry("INFO", "org.other.Saver")));
        assertFalse(filter.matches(entry("INFO", "org.other.Loader")));
    }

    /**
     * Given a text,
     * When entries are matched,
     * Then it matches the message or the stack trace without regard to case, literally, never as a pattern.
     */
    @Test
    public void text_literalAndCaseInsensitive_inMessageOrStackTrace() {
        final LogFilter filter = parse(null, null, null, "Needle", null, null);

        assertTrue(filter.matches(entry("INFO", "a", "found a NEEDLE here", null, T0)));
        assertTrue(filter.matches(entry("INFO", "a", "nothing", "java.lang.IllegalStateException: needle", T0)));
        assertFalse(filter.matches(entry("INFO", "a", "nothing", null, T0)));

        final LogFilter pattern = parse(null, null, null, ".*[a-z]+", null, null);
        assertFalse(pattern.matches(entry("INFO", "a", "abc", null, T0)));
        assertTrue(pattern.matches(entry("INFO", "a", "literal .*[a-z]+ text", null, T0)));
    }

    /**
     * Given a text of 500 characters and one of 501,
     * When the filter is parsed,
     * Then the first is accepted and the second is refused with INVALID_TEXT_FILTER on the text field.
     */
    @Test
    public void text_limit() {
        parse(null, null, null, repeat('x', 500), null, null);

        final InvalidLogFilterException refusal = refused(null, null, null, repeat('x', 501), null, null);
        assertEquals("INVALID_TEXT_FILTER", refusal.errorCode());
        assertEquals("text", refusal.fieldName());
    }

    /**
     * Given a time range,
     * When entries are matched,
     * Then both ends are inclusive and entries outside it do not match.
     */
    @Test
    public void range_inclusive() {
        final LogFilter filter = parse(null, null, null, null, "2026-12-09T14:00:00Z", "2026-12-09T14:00:01Z");

        assertFalse(filter.matches(entry("INFO", "a", "m", null, T0 - 1)));
        assertTrue(filter.matches(entry("INFO", "a", "m", null, T0)));
        assertTrue(filter.matches(entry("INFO", "a", "m", null, T0 + 1000)));
        assertFalse(filter.matches(entry("INFO", "a", "m", null, T0 + 1001)));
    }

    /**
     * Given only a start, and only an end, and the same instant for both,
     * When entries are matched,
     * Then the missing end is open and an equal start and end is accepted.
     */
    @Test
    public void range_openEndsAndEqualEnds() {
        assertTrue(parse(null, null, null, null, "2026-12-09T14:00:00Z", null)
                .matches(entry("INFO", "a", "m", null, T0 + 3_600_000)));
        assertTrue(parse(null, null, null, null, null, "2026-12-09T14:00:00Z")
                .matches(entry("INFO", "a", "m", null, 0L)));
        assertTrue(parse(null, null, null, null, "2026-12-09T14:00:00Z", "2026-12-09T14:00:00Z")
                .matches(entry("INFO", "a", "m", null, T0)));
    }

    /**
     * Given a start later than the end, a time that is not ISO-8601, and ISO-8601 instants too far from 1970 to
     * count in milliseconds,
     * When the filter is parsed,
     * Then each is refused with INVALID_RANGE on the field at fault.
     */
    @Test
    public void range_refusals() {
        final InvalidLogFilterException reversed = refused(null, null, null, null, "2026-12-09T14:00:01Z",
                "2026-12-09T14:00:00Z");
        assertEquals("INVALID_RANGE", reversed.errorCode());
        assertEquals("from", reversed.fieldName());

        final InvalidLogFilterException badFrom = refused(null, null, null, null, "yesterday", null);
        assertEquals("INVALID_RANGE", badFrom.errorCode());
        assertEquals("from", badFrom.fieldName());

        final InvalidLogFilterException badTo = refused(null, null, null, null, null, "2026-13-40");
        assertEquals("INVALID_RANGE", badTo.errorCode());
        assertEquals("to", badTo.fieldName());

        final InvalidLogFilterException farFrom = refused(null, null, null, null, "-999999999-01-01T00:00:00Z", null);
        assertEquals("INVALID_RANGE", farFrom.errorCode());
        assertEquals("from", farFrom.fieldName());

        final InvalidLogFilterException farTo = refused(null, null, null, null, null, "+999999999-12-31T23:59:59Z");
        assertEquals("INVALID_RANGE", farTo.errorCode());
        assertEquals("to", farTo.fieldName());
    }

    /**
     * Given a level, a scoped name, a text and a time range together,
     * When entries are matched,
     * Then only an entry meeting all of them matches.
     */
    @Test
    public void filters_combine() {
        final LogFilter filter = parse("WARN", null, "com.dotcms.auth", "denied", "2026-12-09T14:00:00Z",
                "2026-12-09T14:01:00Z");

        assertTrue(filter.matches(entry("ERROR", "com.dotcms.auth.Login", "Access denied", null, T0 + 5)));
        assertFalse(filter.matches(entry("INFO", "com.dotcms.auth.Login", "Access denied", null, T0 + 5)));
        assertFalse(filter.matches(entry("ERROR", "com.dotcms.content", "Access denied", null, T0 + 5)));
        assertFalse(filter.matches(entry("ERROR", "com.dotcms.auth.Login", "Allowed", null, T0 + 5)));
        assertFalse(filter.matches(entry("ERROR", "com.dotcms.auth.Login", "Access denied", null, T0 + 120_000)));
    }

    /**
     * Given an entry at a custom Log4j level between WARN and INFO,
     * When it is filtered by minimum level,
     * Then it is compared by its Log4j weight: shown at TRACE and INFO, hidden at WARN.
     */
    @Test
    public void level_customLevel_comparedByItsWeight() {
        org.apache.logging.log4j.Level.forName("OBSERVABILITY_TEST_NOTICE", 350);
        final LogEntry notice = entry("OBSERVABILITY_TEST_NOTICE", "com.example.Service");

        assertTrue(parse("TRACE", null, null, null, null, null).matches(notice));
        assertTrue(parse("INFO", null, null, null, null, null).matches(notice));
        assertFalse(parse("WARN", null, null, null, null, null).matches(notice));
    }
}
