package com.dotcms.observability.logviewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.Test;

/**
 * Tests {@link LogDownloadWriter}: the line format of {@code contracts/log-viewer-api.md}, the time with its offset
 * from UTC in the given zone, refusal of an invalid zone id, control characters replaced, continuation lines
 * indented, the file name, and every entry given written (FR-051).
 */
public class LogDownloadWriterTest {

    private static final long WINTER = Instant.parse("2026-12-09T14:00:01.512Z").toEpochMilli();
    private static final long SUMMER = Instant.parse("2026-07-01T14:00:01.512Z").toEpochMilli();
    private static final String NODE = "dotcms-node-1";

    private static LogEntry entry(final long time, final String message, final String thrown) {
        return LogEntry.of(time, "ERROR", "com.example.Auth", "http-nio-8080-exec-7", message, thrown);
    }

    /**
     * Given an entry with a two-line message and a stack trace, in Europe/Paris in winter,
     * When it is formatted,
     * Then the first line carries the time with milliseconds and +01:00, level, thread, node, logger and message;
     *      the second message line is indented by two spaces; the stack trace follows as written.
     */
    @Test
    public void format_contractLayout() {
        final LogDownloadWriter writer = new LogDownloadWriter(ZoneId.of("Europe/Paris"), NODE);

        final String text = writer.format(entry(WINTER, "Assertion rejected\nsecond line",
                "java.lang.IllegalStateException: boom\n\tat com.example.Auth.check(Auth.java:42)"));

        assertEquals("2026-12-09T15:00:01.512+01:00 ERROR [http-nio-8080-exec-7] dotcms-node-1 com.example.Auth"
                + " - Assertion rejected\n"
                + "  second line\n"
                + "java.lang.IllegalStateException: boom\n"
                + "\tat com.example.Auth.check(Auth.java:42)\n", text);
    }

    /**
     * Given UTC and a zone with daylight saving time,
     * When entries are formatted,
     * Then UTC is written as +00:00 and the summer offset of America/New_York as -04:00.
     */
    @Test
    public void format_offsetInTheGivenZone() {
        assertEquals("2026-12-09T14:00:01.512+00:00 ", new LogDownloadWriter(ZoneOffset.UTC, NODE)
                .format(entry(WINTER, "m", null)).substring(0, 30));
        assertEquals("2026-07-01T10:00:01.512-04:00 ", new LogDownloadWriter(ZoneId.of("America/New_York"), NODE)
                .format(entry(SUMMER, "m", null)).substring(0, 30));
    }

    /**
     * Given control characters other than tab and newline in the message, logger, thread and stack trace,
     * When the entry is formatted,
     * Then each is replaced by a question mark, tabs are kept, and markup is written as it is.
     */
    @Test
    public void format_replacesControlCharacters() {
        final LogEntry entry = LogEntry.of(WINTER, "WARN", "a\u0007b", "t\u001b1", "x\u0000y\rz\tw <b>bold</b>",
                "trace\u0008end");

        final String text = new LogDownloadWriter(ZoneOffset.UTC, NODE).format(entry);

        assertEquals("2026-12-09T14:00:01.512+00:00 WARN [t?1] dotcms-node-1 a?b - x?y?z\tw <b>bold</b>\n"
                + "trace?end\n", text);
    }

    /**
     * Given three entries,
     * When they are written,
     * Then the output holds all three, in the order given.
     */
    @Test
    public void write_everyEntryInOrder() throws IOException {
        final LogDownloadWriter writer = new LogDownloadWriter(ZoneOffset.UTC, NODE);
        final List<LogEntry> entries = List.of(entry(WINTER, "first", null), entry(WINTER + 1, "second", null),
                entry(WINTER + 2, "third", "t"));
        final StringWriter out = new StringWriter();

        writer.write(entries, out);

        assertEquals(writer.format(entries.get(0)) + writer.format(entries.get(1)) + writer.format(entries.get(2)),
                out.toString());
    }

    /**
     * Given no zone, an empty zone and an IANA zone id,
     * When the zone parameter is read,
     * Then the first two are UTC and the third is that zone.
     */
    @Test
    public void parseZone_defaultsToUtc() {
        assertEquals(ZoneOffset.UTC, LogDownloadWriter.parseZone(null));
        assertEquals(ZoneOffset.UTC, LogDownloadWriter.parseZone(""));
        assertEquals(ZoneId.of("Asia/Kolkata"), LogDownloadWriter.parseZone("Asia/Kolkata"));
    }

    /**
     * Given zone ids that do not exist or are not zone ids,
     * When the zone parameter is read,
     * Then each is refused with INVALID_TIME_ZONE on the tz field.
     */
    @Test
    public void parseZone_invalid_refused() {
        for (final String tz : List.of("Mars/Olympus", "not a zone", "../etc")) {
            final InvalidLogFilterException refusal = assertThrows(InvalidLogFilterException.class,
                    () -> LogDownloadWriter.parseZone(tz));
            assertEquals("INVALID_TIME_ZONE", refusal.errorCode());
            assertEquals("tz", refusal.fieldName());
        }
    }

    /**
     * Given a node name with characters that do not belong in a file name,
     * When the file name is built in Europe/Paris,
     * Then it is dotcms-log-, the node name with those characters replaced, and the local time stamp.
     */
    @Test
    public void fileName() {
        final LogDownloadWriter writer = new LogDownloadWriter(ZoneId.of("Europe/Paris"), "node 1/\"a\"");

        assertEquals("dotcms-log-node-1--a--20261209-150001.txt", writer.fileName(Instant.ofEpochMilli(WINTER)));
    }
}
