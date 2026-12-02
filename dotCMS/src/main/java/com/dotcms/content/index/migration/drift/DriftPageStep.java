package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import java.util.List;

/**
 * The database-to-index direction of a walk. One iteration reads one window of
 * {@code contentlet_version_info} in primary key order, keeps the rows the slot and the filters
 * select, and looks them up in the index by document id. A row with no document is
 * {@link IndexDriftRow.Status#MISSING}; a document holding another inode is
 * {@link IndexDriftRow.Status#STALE}.
 */
public class DriftPageStep {

    /** Database keys read per iteration. */
    public static final int WINDOW = 1000;

    private final DriftDatabase database;
    private final DriftIndex index;

    /**
     * Creates the step.
     *
     * @param database the database statements
     * @param index    the index requests
     */
    public DriftPageStep(final DriftDatabase database, final DriftIndex index) {
        this.database = database;
        this.index = index;
    }

    /**
     * The outcome of one iteration.
     *
     * @param rows        the drifting rows found, at most the {@code remaining} asked for
     * @param resumeAfter the key the next iteration starts after
     * @param exhausted   true when the table has no rows after this window
     */
    public record Iteration(List<IndexDriftRow> rows, DbKey resumeAfter, boolean exhausted) {}

    /**
     * Runs one iteration.
     *
     * @param slot      the slot being walked
     * @param osIndex   the slot's physical OpenSearch index
     * @param after     the last key already scanned or returned, or null to start
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the iteration's rows and where to resume
     */
    public Iteration next(final DriftSlot slot, final String osIndex, final DbKey after,
            final DriftFilters filters, final int remaining) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
