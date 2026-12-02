package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftDatabase.JournalRow;
import java.util.List;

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
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Decides the state of one identifier from its queue rows.
     *
     * @param rows every queue row of the identifier, possibly none
     * @return the most severe state and its cause
     */
    public static Classification classify(final List<JournalRow> rows) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
