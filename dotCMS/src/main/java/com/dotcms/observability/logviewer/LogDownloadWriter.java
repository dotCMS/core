package com.dotcms.observability.logviewer;

import java.io.IOException;
import java.io.Writer;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Writes held entries as the Log viewer's download file (FR-051). Each entry starts with its time, with the offset
 * from UTC in the administrator's zone, then the level, thread, node and logger, then the message; further message
 * lines are indented by two spaces and the stack trace follows as written. Control characters other than tab and
 * newline are replaced with {@code ?}.
 */
public class LogDownloadWriter {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxxx");
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss");

    private final ZoneId zone;
    private final String nodeName;

    /**
     * Makes a writer for a time zone and a node.
     *
     * @param zone the zone to write times in
     * @param nodeName the node's readable name
     */
    public LogDownloadWriter(final ZoneId zone, final String nodeName) {
        this.zone = zone;
        this.nodeName = nodeName == null ? "" : nodeName;
    }

    /**
     * Parses the {@code tz} parameter.
     *
     * @param tz an IANA zone id; {@code null} or blank means UTC
     * @return the zone
     * @throws InvalidLogFilterException with {@code INVALID_TIME_ZONE} when the id is not a known zone
     */
    public static ZoneId parseZone(final String tz) {
        if (tz == null || tz.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(tz.trim());
        } catch (final DateTimeException e) {
            throw new InvalidLogFilterException("INVALID_TIME_ZONE", "tz");
        }
    }

    /**
     * Formats one entry, ending with a newline.
     *
     * @param entry the entry
     * @return its lines in the download
     */
    public String format(final LogEntry entry) {
        final StringBuilder out = new StringBuilder(entry.message().length() + 128);
        out.append(TIME.format(Instant.ofEpochMilli(entry.timeMillis()).atZone(zone))).append(' ')
                .append(clean(entry.level())).append(" [").append(clean(entry.thread())).append("] ")
                .append(clean(nodeName)).append(' ').append(clean(entry.logger())).append(" - ")
                .append(clean(entry.message()).replace("\n", "\n  ")).append('\n');
        if (entry.thrown() != null) {
            out.append(clean(entry.thrown())).append('\n');
        }
        return out.toString();
    }

    /**
     * Writes every entry in the order given.
     *
     * @param entries the entries
     * @param out where to write
     * @throws IOException when writing fails
     */
    public void write(final Iterable<LogEntry> entries, final Writer out) throws IOException {
        for (final LogEntry entry : entries) {
            out.write(format(entry));
        }
        out.flush();
    }

    /**
     * Returns the download's file name: {@code dotcms-log-<node>-<yyyyMMdd-HHmmss>.txt}, the time in this writer's
     * zone and every character of the node name outside {@code [A-Za-z0-9._-]} replaced with {@code -}.
     *
     * @param at when the download was made
     * @return the file name
     */
    public String fileName(final Instant at) {
        return "dotcms-log-" + nodeName.replaceAll("[^A-Za-z0-9._-]", "-") + "-"
                + FILE_TIME.format(at.atZone(zone)) + ".txt";
    }

    /**
     * Replaces control characters other than tab and newline with {@code ?}.
     *
     * @param text the text
     * @return the cleaned text
     */
    private static String clean(final String text) {
        if (text == null) {
            return "";
        }
        final StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            out.append(Character.isISOControl(c) && c != '\t' && c != '\n' ? '?' : c);
        }
        return out.toString();
    }
}
