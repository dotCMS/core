package com.dotcms.observability.logviewer;

import com.dotcms.observability.logging.LogLevelEngine;
import com.dotcms.observability.logviewer.LogQueryResult.LevelNote;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads pages of matching entries from a {@link LogEntryBuffer} for the Log viewer (FR-046 to FR-049).
 */
public class LogQueryService {

    /** Levels a logger can be set to, from the most detailed to writing nothing. */
    private static final List<String> EFFECTIVE_ORDER =
            List.of("ALL", "TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL", "OFF");

    private final LogEntryBuffer buffer;
    private final Function<String, String> effectiveLevelOf;

    /**
     * Makes a service over a buffer.
     *
     * @param buffer the buffer to read
     * @param effectiveLevelOf gives the effective level of a logger name, {@code ROOT} for the root logger; may
     *        answer {@code null} when the level is not known
     */
    public LogQueryService(final LogEntryBuffer buffer, final Function<String, String> effectiveLevelOf) {
        this.buffer = buffer;
        this.effectiveLevelOf = effectiveLevelOf;
    }

    /**
     * Returns the newest matching entries newer than {@code after} and, when set, older than {@code before}. A cursor
     * above the newest published sequence number, as a viewer has after the node restarted and numbered its entries
     * from 1 again, is a reset: the answer says so and is read as if {@code after} were -1.
     *
     * @param filter the filters
     * @param after only entries with a larger sequence number; -1 for every entry
     * @param before only entries with a smaller sequence number, or {@code null}
     * @param limit the most entries to return, at least 1
     * @return the page and the state of the buffer
     */
    public LogQueryResult query(final LogFilter filter, final long after, final Long before, final int limit) {
        final long published = buffer.publishedUpTo();
        final List<LogEntry> held = buffer.snapshot(published);
        final boolean reset = after > published;
        final long from = reset ? -1 : after;
        long matched = 0;
        final List<LogEntry> window = new ArrayList<>();
        for (final LogEntry entry : held) {
            if (filter.matches(entry)) {
                matched++;
                if (entry.seq() > from && (before == null || entry.seq() < before)) {
                    window.add(entry);
                }
            }
        }
        final int skipped = Math.max(0, window.size() - limit);
        final List<LogEntry> page = List.copyOf(window.subList(skipped, window.size()));
        final long oldestHeld = held.isEmpty() ? published + 1 : held.get(0).seq();
        final long missed = from >= 0 && oldestHeld > from + 1 ? oldestHeld - from - 1 : 0;
        return new LogQueryResult(page, matched, skipped, missed, published, reset,
                held.isEmpty() ? null : held.get(0).timeMillis(), held.size(), buffer.maxEntries(),
                buffer.maxBytes(), buffer.notHeld(), levelNotes(filter));
    }

    /**
     * Returns every held entry that matches, oldest first, for the download (FR-051).
     *
     * @param filter the filters
     * @return the matching entries
     */
    public List<LogEntry> matching(final LogFilter filter) {
        return buffer.snapshot().stream().filter(filter::matches).collect(Collectors.toList());
    }

    /**
     * Lists, when the minimum level asked for is more detailed than INFO, the names asked for whose effective level
     * writes less detail than it: the scoped names, or the root logger when no name filter is set. Parts of names are not checked, since they do
     * not name a logger.
     *
     * @param filter the filters
     * @return the notes, possibly empty
     */
    private List<LevelNote> levelNotes(final LogFilter filter) {
        if (filter.level() == null) {
            return List.of();
        }
        final int asked = EFFECTIVE_ORDER.indexOf(filter.level());
        if (asked >= EFFECTIVE_ORDER.indexOf("INFO")) {
            return List.of();
        }
        final List<String> names;
        if (!filter.scopedNames().isEmpty()) {
            names = filter.scopedNames();
        } else if (filter.loggerParts().isEmpty()) {
            names = List.of(LogLevelEngine.ROOT);
        } else {
            return List.of();
        }
        final List<LevelNote> notes = new ArrayList<>();
        for (final String name : names) {
            final String effective = effectiveLevelOf.apply(name);
            if (effective != null && EFFECTIVE_ORDER.indexOf(effective.toUpperCase(Locale.ROOT)) > asked) {
                notes.add(new LevelNote(name, effective.toUpperCase(Locale.ROOT)));
            }
        }
        return notes;
    }
}
