package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Runs one call of the drift report: resolves the slot's OpenSearch index, resumes the walk from the
 * cursor, and repeats iterations of the page step and then the reverse step until it has
 * {@code limit} rows, the walk ends, or the call's deadline is reached.
 *
 * <p>Each iteration reads at most one window in each direction. The deadline is checked between
 * iterations, never by interrupting one, and every call makes at least one iteration so that a walk
 * always moves forward.</p>
 */
public class IndexDriftService {

    /** Always present: what a page is and is not. */
    public static final String NOTICE_POINT_IN_TIME =
            "Each page is a point-in-time view of the rows it read, not a snapshot of the whole slot.";
    /** Present while a full reindex runs. */
    public static final String NOTICE_FULL_REINDEX =
            "A full reindex is in progress: the report reads the slot's active index, not the one being rebuilt.";
    /** Present when {@code contentType} is set. */
    public static final String NOTICE_CONTENT_TYPE_EXTRA =
            "EXTRA documents are filtered by the document's own contenttype, since they have no database row.";
    /** Present when {@code since} is set. */
    public static final String NOTICE_SINCE_NO_EXTRA =
            "EXTRA documents are not reported when 'since' is set: they have no database row and no version timestamp.";

    /**
     * One call's input, already validated.
     *
     * @param slot    the slot to walk
     * @param limit   the most rows to return, 1 to 1000
     * @param cursor  the cursor of the previous call, or null to start a walk
     * @param filters the optional filters
     */
    public record Request(DriftSlot slot, int limit, String cursor, DriftFilters filters) {}

    private final Supplier<MigrationPhase> phase;
    private final Function<DriftSlot, Optional<String>> activeOsIndex;
    private final Predicate<String> indexExists;
    private final BooleanSupplier fullReindexInProgress;
    private final DriftPageStep pageStep;
    private final DriftReverseStep reverseStep;
    private final UnaryOperator<List<IndexDriftRow>> annotator;
    private final DriftGuard guard;
    private final Clock clock;

    /**
     * Creates the service from its collaborators.
     *
     * @param phase                 the current migration phase
     * @param activeOsIndex         the slot's active OpenSearch index name, empty when none is recorded
     * @param indexExists           whether a physical index exists
     * @param fullReindexInProgress whether a full reindex is running
     * @param pageStep              the database-to-index step
     * @param reverseStep           the index-to-database step
     * @param annotator             adds what the reindex queue knows to a batch of rows
     * @param guard                 runs the walk under the call's limits
     * @param clock                 the clock the deadline is measured with
     */
    public IndexDriftService(final Supplier<MigrationPhase> phase,
            final Function<DriftSlot, Optional<String>> activeOsIndex,
            final Predicate<String> indexExists,
            final BooleanSupplier fullReindexInProgress,
            final DriftPageStep pageStep,
            final DriftReverseStep reverseStep,
            final UnaryOperator<List<IndexDriftRow>> annotator,
            final DriftGuard guard,
            final Clock clock) {
        this.phase = phase;
        this.activeOsIndex = activeOsIndex;
        this.indexExists = indexExists;
        this.fullReindexInProgress = fullReindexInProgress;
        this.pageStep = pageStep;
        this.reverseStep = reverseStep;
        this.annotator = annotator;
        this.guard = guard;
        this.clock = clock;
    }

    /**
     * Runs one call.
     *
     * @param request the validated request
     * @return the page of drifting rows and the next cursor
     * @throws DriftException when the call cannot answer; its kind decides the HTTP status
     */
    public IndexDriftPage run(final Request request) {
        throw new UnsupportedOperationException("not implemented yet");
    }
}
