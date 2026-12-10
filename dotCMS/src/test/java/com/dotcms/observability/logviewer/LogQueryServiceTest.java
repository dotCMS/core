package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.logviewer.LogQueryResult.LevelNote;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link LogQueryService} over a known set of 20,000 entries of typical size: each filter and combinations
 * return exactly the expected entries, stack traces included, within 2 seconds (SC-012); the {@code after} cursor,
 * {@code limit} with {@code skipped}, {@code missed} for evicted entries, the cursor advancing when nothing matched,
 * {@code before} paging, and level notes (FR-048, FR-049, {@code contracts/log-viewer-api.md}).
 *
 * <p>Entry {@code i} (0 to 19,999) gets sequence {@code i + 1}. The expected sequences are computed from the rules
 * that built the data set, not from the filter under test.</p>
 */
public class LogQueryServiceTest {

    private static final int COUNT = 20_000;
    private static final long T0 = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli();
    private static final List<String> LEVELS = List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");
    private static final List<String> LOGGERS = List.of("com.dotcms.auth.Login", "com.dotcms.auth2.Other",
            "com.dotcms.content.Saver$Inner", "org.apache.Foo");
    /** Pads each message so message and stack trace average about 1,000 characters (typical size, FR-046). */
    private static final String PADDING = "x".repeat(900);
    private static final long SC_012_MILLIS = 2_000;

    private LogEntryBuffer buffer;
    private LogQueryService service;

    private static String level(final int i) {
        return LEVELS.get(i % LEVELS.size());
    }

    private static String logger(final int i) {
        return LOGGERS.get(i % LOGGERS.size());
    }

    private static boolean hasThrown(final int i) {
        return i % 100 == 7;
    }

    private static String thrown(final int i) {
        return "java.lang.IllegalStateException: NeedleFailure " + i + "\n\tat com.example.Thing.run(Thing.java:"
                + i + ")";
    }

    private static long time(final int i) {
        return T0 + i * 10L;
    }

    private static LogEntry entry(final int i) {
        return LogEntry.of(time(i), level(i), logger(i), "worker-" + (i % 8), "entry " + i + " " + PADDING,
                hasThrown(i) ? thrown(i) : null);
    }

    private static List<Long> expectedSeqs(final IntPredicate rule) {
        return IntStream.range(0, COUNT).filter(rule).mapToObj(i -> (long) i + 1).collect(Collectors.toList());
    }

    private static List<Long> seqs(final LogQueryResult result) {
        return result.entries().stream().map(LogEntry::seq).collect(Collectors.toList());
    }

    private static LogFilter filter(final String level, final String logger, final String names, final String text,
            final String from, final String to) {
        return LogFilter.parse(level, logger, names, text, from, to);
    }

    /**
     * Fills a buffer of the default caps with the 20,000 entries and serves it with fixed effective levels.
     */
    @Before
    public void setUp() {
        buffer = new LogEntryBuffer(25_000, 48L * 1024 * 1024);
        for (int i = 0; i < COUNT; i++) {
            buffer.add(entry(i));
        }
        service = new LogQueryService(buffer, Map.of("com.dotcms.auth", "INFO", "com.dotcms.content", "DEBUG",
                "ROOT", "WARN")::get);
    }

    /**
     * Runs a query for every held match and checks it against the expected sequences within SC-012's 2 seconds.
     */
    private LogQueryResult assertAllMatches(final LogFilter filter, final IntPredicate rule) {
        final long start = System.nanoTime();
        final LogQueryResult result = service.query(filter, -1, null, 25_000);
        final long tookMillis = (System.nanoTime() - start) / 1_000_000;

        final List<Long> expected = expectedSeqs(rule);
        assertEquals(expected, seqs(result));
        assertEquals(expected.size(), result.matched());
        assertEquals(0, result.skipped());
        assertTrue("took " + tookMillis + " ms", tookMillis < SC_012_MILLIS);
        for (final LogEntry entry : result.entries()) {
            final int i = (int) entry.seq() - 1;
            assertEquals(hasThrown(i) ? thrown(i) : null, entry.thrown());
        }
        return result;
    }

    /**
     * Given 20,000 held entries,
     * When the section opens with no filter (after -1, the default limit of 2,000),
     * Then the newest 2,000 come back oldest first, with the exact total, how many were left out, the cursor and the
     *      buffer's state.
     */
    @Test
    public void open_newestPage() {
        final LogQueryResult result = service.query(LogFilter.all(), -1, null, 2_000);

        assertEquals(range(18_001, 20_000), seqs(result));
        assertEquals(COUNT, result.matched());
        assertEquals(18_000, result.skipped());
        assertEquals(0, result.missed());
        assertEquals(20_000, result.cursor());
        assertEquals(COUNT, result.heldEntries());
        assertEquals(Long.valueOf(T0), result.earliestTimeMillis());
        assertEquals(25_000, result.maxEntries());
        assertEquals(48L * 1024 * 1024, result.maxBytes());
        assertEquals(0, result.notHeld().count());
        assertEquals(List.of(), result.levelNotes());
    }

    /** Minimum level WARN: WARN, ERROR and FATAL entries. */
    @Test
    public void filter_level() {
        assertAllMatches(filter("WARN", null, null, null, null, null), i -> i % 6 >= 3);
    }

    /** Part of a name: only com.dotcms.auth2.Other contains "auth2". */
    @Test
    public void filter_loggerPart() {
        assertAllMatches(filter(null, "auth2", null, null, null, null), i -> i % 4 == 1);
    }

    /** Scoped name com.dotcms.auth: com.dotcms.auth.Login, not com.dotcms.auth2.Other. */
    @Test
    public void filter_scopedName() {
        assertAllMatches(filter(null, null, "com.dotcms.auth", null, null, null), i -> i % 4 == 0);
    }

    /** Scoped class name com.dotcms.content.Saver: its inner class matches. */
    @Test
    public void filter_scopedClassName_innerClass() {
        assertAllMatches(filter(null, null, "com.dotcms.content.Saver", null, null, null), i -> i % 4 == 2);
    }

    /** Text in the stack trace, in another case: only the entries with a stack trace, each with it. */
    @Test
    public void filter_textInStackTrace() {
        assertAllMatches(filter(null, null, null, "needlefailure", null, null), LogQueryServiceTest::hasThrown);
    }

    /** Text in the message: "entry 1234 " matches exactly one entry. */
    @Test
    public void filter_textInMessage() {
        assertAllMatches(filter(null, null, null, "ENTRY 1234 ", null, null), i -> i == 1234);
    }

    /** Time range, both ends inclusive: entries 1,000 to 2,000. */
    @Test
    public void filter_timeRange() {
        assertAllMatches(filter(null, null, null, null, Instant.ofEpochMilli(time(1_000)).toString(),
                Instant.ofEpochMilli(time(2_000)).toString()), i -> i >= 1_000 && i <= 2_000);
    }

    /** Level, scoped name and text together. */
    @Test
    public void filter_combination_levelNameText() {
        assertAllMatches(filter("ERROR", null, "com.dotcms.auth", "needlefailure", null, null),
                i -> i % 6 >= 4 && i % 4 == 0 && hasThrown(i));
    }

    /** A part of a name or a scoped name, with a level and a time range. */
    @Test
    public void filter_combination_namesEitherWithLevelAndRange() {
        assertAllMatches(filter("INFO", "Foo", "com.dotcms.auth", null, Instant.ofEpochMilli(time(5_000)).toString(),
                null), i -> i % 6 >= 2 && (i % 4 == 3 || i % 4 == 0) && i >= 5_000);
    }

    /**
     * Given a cursor 10 below the newest entry,
     * When polled with it,
     * Then only the 10 newer entries come back, none skipped or missed, and the cursor is the newest sequence.
     */
    @Test
    public void after_returnsOnlyNewerEntries() {
        final LogQueryResult result = service.query(LogFilter.all(), 19_990, null, 2_000);

        assertEquals(range(19_991, 20_000), seqs(result));
        assertEquals(0, result.skipped());
        assertEquals(0, result.missed());
        assertEquals(20_000, result.cursor());
        assertEquals(COUNT, result.matched());
    }

    /**
     * Given 100 matches newer than the cursor and a limit of 10,
     * When polled,
     * Then the newest 10 come back and 90 are counted as skipped.
     */
    @Test
    public void limit_returnsNewestAndCountsSkipped() {
        final LogQueryResult result = service.query(LogFilter.all(), 19_900, null, 10);

        assertEquals(range(19_991, 20_000), seqs(result));
        assertEquals(90, result.skipped());
    }

    /**
     * Given a filter nothing new matches, and five new entries,
     * When polled from the newest cursor,
     * Then no entry comes back and the cursor still advances to the newest sequence scanned.
     */
    @Test
    public void cursor_advancesWhenNothingMatched() {
        for (int i = 0; i < 5; i++) {
            buffer.add(LogEntry.of(time(COUNT + i), "INFO", "org.apache.Foo", "main", "later", null));
        }

        final LogQueryResult result = service.query(filter(null, null, null, "no-such-text", null, null), 20_000,
                null, 2_000);

        assertEquals(List.of(), result.entries());
        assertEquals(20_005, result.cursor());
        assertEquals(0, result.skipped());
    }

    /**
     * Given a buffer of 100 entries read up to sequence 100, and 150 more written before the next poll,
     * When polled from cursor 100,
     * Then the 100 still held come back and the 50 evicted unread are counted as missed.
     */
    @Test
    public void missed_countsEntriesEvictedBeforeTheyWereRead() {
        final LogEntryBuffer small = new LogEntryBuffer(100, 48L * 1024 * 1024);
        final LogQueryService smallService = new LogQueryService(small, name -> "INFO");
        for (int i = 0; i < 100; i++) {
            small.add(entry(i));
        }
        assertEquals(100, smallService.query(LogFilter.all(), -1, null, 100).cursor());
        for (int i = 100; i < 250; i++) {
            small.add(entry(i));
        }

        final LogQueryResult result = smallService.query(LogFilter.all(), 100, null, 100);

        assertEquals(range(151, 250), seqs(result));
        assertEquals(50, result.missed());
        assertEquals(0, result.skipped());
        assertEquals(250, result.cursor());
    }

    /**
     * Given the newest page loaded (from sequence 18,001),
     * When the next older page is asked for with before 18,001,
     * Then the 2,000 entries below it come back, oldest first, and the 16,000 older ones are counted as skipped.
     */
    @Test
    public void before_loadsTheNextOlderPage() {
        final LogQueryResult result = service.query(LogFilter.all(), -1, 18_001L, 2_000);

        assertEquals(range(16_001, 18_000), seqs(result));
        assertEquals(16_000, result.skipped());
        assertEquals(COUNT, result.matched());
    }

    /**
     * Given scoped names com.dotcms.auth (writing INFO) and com.dotcms.content (writing DEBUG),
     * When DEBUG is asked for,
     * Then a note says com.dotcms.auth writes only INFO; com.dotcms.content needs none.
     */
    @Test
    public void levelNotes_forNamesWritingLessDetail() {
        final LogQueryResult result = service.query(filter("DEBUG", null, "com.dotcms.auth,com.dotcms.content", null,
                null, null), -1, null, 2_000);

        assertEquals(List.of(new LevelNote("com.dotcms.auth", "INFO")), result.levelNotes());
    }

    /**
     * Given no name filter and the root logger writing WARN,
     * When TRACE is asked for,
     * Then the note is about the root logger.
     */
    @Test
    public void levelNotes_rootWhenNoNameFilter() {
        final LogQueryResult result = service.query(filter("TRACE", null, null, null, null, null), -1, null, 2_000);

        assertEquals(List.of(new LevelNote("ROOT", "WARN")), result.levelNotes());
    }

    /**
     * Given INFO or a less detailed level asked for, or only parts of names,
     * When the entries are read,
     * Then there are no level notes: INFO is not more detailed than INFO, and a part of a name is not a logger.
     */
    @Test
    public void levelNotes_noneForInfoOrForPartsOnly() {
        assertEquals(List.of(), service.query(filter("INFO", null, "com.dotcms.auth", null, null, null), -1, null,
                2_000).levelNotes());
        assertEquals(List.of(), service.query(filter("DEBUG", "auth", null, null, null, null), -1, null, 2_000)
                .levelNotes());
    }

    /**
     * Given entries the node could not hold,
     * When the entries are read,
     * Then the answer reports how many and when.
     */
    @Test
    public void notHeld_isReported() {
        buffer.recordNotHeld(T0 + 1);
        buffer.recordNotHeld(T0 + 9);

        final LogQueryResult result = service.query(LogFilter.all(), 20_000, null, 2_000);

        assertEquals(2, result.notHeld().count());
        assertEquals(T0 + 1, result.notHeld().firstTimeMillis());
        assertEquals(T0 + 9, result.notHeld().lastTimeMillis());
    }

    /**
     * Given an empty buffer,
     * When the section opens,
     * Then no entry, no earliest time, nothing held, and a cursor of 0.
     */
    @Test
    public void emptyBuffer() {
        final LogQueryService empty = new LogQueryService(new LogEntryBuffer(20_000, 1024L * 1024), name -> "INFO");

        final LogQueryResult result = empty.query(LogFilter.all(), -1, null, 2_000);

        assertEquals(List.of(), result.entries());
        assertNull(result.earliestTimeMillis());
        assertEquals(0, result.heldEntries());
        assertEquals(0, result.cursor());
    }

    /**
     * Given 20,000 held entries,
     * When every match is asked for (the download),
     * Then every matching entry comes back oldest first, not only one page.
     */
    @Test
    public void matching_returnsEveryMatch() {
        final List<LogEntry> all = service.matching(filter("DEBUG", null, null, null, null, null));

        assertEquals(expectedSeqs(i -> i % 6 >= 1), all.stream().map(LogEntry::seq).collect(Collectors.toList()));
        assertNotNull(all.get(0).message());
    }

    /** The sequence numbers from first to last, inclusive. */
    private static List<Long> range(final long first, final long last) {
        return LongStream.rangeClosed(first, last).boxed().collect(Collectors.toList());
    }

    /**
     * Given a writer that has taken sequence number 2 but not yet stored its entry, between entries 1 and 3,
     * When the viewer polls, and polls again after the entry lands,
     * Then the first answer stops at entry 1 with cursor 1, and the second returns entries 2 and 3, so no entry is
     * skipped.
     */
    @Test
    public void cursor_neverPassesAnEntryStillBeingWritten() {
        final LogEntryBuffer small = new LogEntryBuffer(100, Long.MAX_VALUE);
        final LogQueryService smallService = new LogQueryService(small, name -> "INFO");
        small.add(entry(1));
        final long pending = small.reserve();
        small.add(entry(3));

        final LogQueryResult first = smallService.query(LogFilter.all(), -1, null, 100);
        assertEquals(List.of(1L), seqs(first));
        assertEquals(1, first.cursor());

        small.place(pending, entry(2));
        final LogQueryResult second = smallService.query(LogFilter.all(), first.cursor(), null, 100);

        assertEquals(List.of(2L, 3L), seqs(second));
        assertEquals(3, second.cursor());
        assertEquals(0, second.missed());
    }

    /**
     * Given a cursor above the newest sequence number held, as after the node restarted and numbered from 1 again,
     * When the viewer polls with it,
     * Then the answer says the buffer started over and returns the newest page, with the cursor at the newest entry.
     */
    @Test
    public void after_beyondTheNewestEntry_isAReset() {
        final LogEntryBuffer small = new LogEntryBuffer(100, Long.MAX_VALUE);
        final LogQueryService smallService = new LogQueryService(small, name -> "INFO");
        for (int i = 0; i < 5; i++) {
            small.add(entry(i));
        }

        final LogQueryResult result = smallService.query(LogFilter.all(), 20_000, null, 3);

        assertTrue(result.reset());
        assertEquals(List.of(3L, 4L, 5L), seqs(result));
        assertEquals(2, result.skipped());
        assertEquals(0, result.missed());
        assertEquals(5, result.cursor());
        assertFalse(smallService.query(LogFilter.all(), 5, null, 3).reset());
    }
}
