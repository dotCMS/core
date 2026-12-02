package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.util.List;

/**
 * The index-to-database direction of a walk. It finds {@link IndexDriftRow.Status#EXTRA} documents:
 * those whose key has no database row, or, on the live slot, whose row has no live version.
 *
 * <p>First, once per walk, the documents that have no {@code identifier_dotraw} and therefore no
 * place in the sort order are counted and up to one window of them is reported. Then the index is
 * paged with {@code search_after} on its four key fields and each page is looked up by primary key
 * in one statement.</p>
 */
public class DriftReverseStep {

    private final DriftDatabase database;
    private final DriftIndex index;

    /**
     * Creates the step.
     *
     * @param database the database statements
     * @param index    the index requests
     */
    public DriftReverseStep(final DriftDatabase database, final DriftIndex index) {
        this.database = database;
        this.index = index;
    }

    /**
     * The documents without an identifier.
     *
     * @param rows  the ones reported, at most one window and at most {@code remaining}
     * @param total how many exist
     */
    public record Orphans(List<IndexDriftRow> rows, long total) {}

    /**
     * The outcome of one reverse iteration.
     *
     * @param rows        the {@code EXTRA} rows found, at most the {@code remaining} asked for
     * @param resumeAfter the sort values the next iteration starts after
     * @param exhausted   true when the index has no documents after this page
     */
    public record Iteration(List<IndexDriftRow> rows, OsKey resumeAfter, boolean exhausted) {}

    /**
     * Reports the documents that have no {@code identifier_dotraw}.
     *
     * @param osIndex   the slot's physical OpenSearch index
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the rows reported and the total
     */
    public Orphans orphans(final String osIndex, final DriftFilters filters, final int remaining) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /**
     * Runs one reverse iteration.
     *
     * @param slot      the slot being walked
     * @param osIndex   the slot's physical OpenSearch index
     * @param after     the sort values to resume after, or null for the first page
     * @param filters   the call's filters
     * @param remaining how many more rows the call may return
     * @return the iteration's rows and where to resume
     */
    public Iteration next(final DriftSlot slot, final String osIndex, final OsKey after,
            final DriftFilters filters, final int remaining) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
