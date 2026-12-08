package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftDatabase.JournalRow;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Journal;
import com.dotmarketing.common.reindex.ReindexEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adds to each drifting row what the reindex queue knows about its identifier: waiting its turn,
 * being retried, parked after exhausting its retries, or absent. When several queue rows exist for
 * one identifier the most severe wins: parked, then retrying, then queued.
 *
 * <p>One statement per batch of rows, whatever its size; nothing is read when the batch is empty.</p>
 */
public class JournalAnnotation {

    private final DriftDatabase database;

    /**
     * Creates the annotation.
     *
     * @param database the database statements
     */
    public JournalAnnotation(final DriftDatabase database) {
        this.database = database;
    }

    /**
     * The queue state of one identifier and the cause that goes with it.
     *
     * @param journal the state
     * @param reason  the {@code index_val} of the deciding row; null unless retrying or parked
     */
    public record Classification(IndexDriftRow.Journal journal, String reason) {}

    /**
     * Annotates a batch of rows.
     *
     * @param rows the rows of one step
     * @return the same rows, in the same order, with {@code journal} and {@code journalReason} set
     */
    public List<IndexDriftRow> annotate(final List<IndexDriftRow> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        final Set<String> identifiers = new LinkedHashSet<>();
        rows.forEach(r -> {
            if (r.identifier() != null) {
                identifiers.add(r.identifier());
            }
        });
        final Map<String, List<JournalRow>> byIdentifier = new HashMap<>();
        if (!identifiers.isEmpty()) {
            for (final JournalRow row : database.journal(identifiers)) {
                byIdentifier.computeIfAbsent(row.identifier(), k -> new ArrayList<>()).add(row);
            }
        }
        final List<IndexDriftRow> annotated = new ArrayList<>(rows.size());
        for (final IndexDriftRow row : rows) {
            final Classification c = classify(row.identifier() == null ? List.of()
                    : byIdentifier.getOrDefault(row.identifier(), List.of()));
            annotated.add(row.withJournal(c.journal(), c.reason()));
        }
        return annotated;
    }

    /**
     * Decides the state of one identifier from its queue rows.
     *
     * @param rows every queue row of the identifier, possibly none
     * @return the most severe state and its cause
     */
    public static Classification classify(final List<JournalRow> rows) {
        JournalRow retrying = null;
        for (final JournalRow row : rows) {
            if (ReindexEntry.isParkedPriority(row.priority())) {
                return new Classification(Journal.PARKED, row.indexVal());
            }
            if (row.failed() && retrying == null) {
                retrying = row;
            }
        }
        if (retrying != null) {
            return new Classification(Journal.RETRYING, retrying.indexVal());
        }
        return new Classification(rows.isEmpty() ? Journal.NONE : Journal.QUEUED, null);
    }
}
