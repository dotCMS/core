package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.DriftCursor.Step;
import com.dotcms.content.index.migration.drift.DriftException.Kind;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
 * <p>Each iteration reads at most one window in each direction. The call's {@link DriftBudget} is
 * consulted before every statement and every OpenSearch request, from the first one: work refused
 * past the deadline ends the call at the last finished step, with its rows and a cursor that resumes
 * there. A call that runs out of time before finishing any step returns no rows and the cursor it
 * was given, with {@code stoppedOnDeadline} set.</p>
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

    /** Phase 1: what the journal can and cannot tell. */
    public static final String NOTICE_JOURNAL_PHASE_1 =
            "Phase 1: journal 'none' is the expected outcome of an OpenSearch write failure (the shadow"
            + " write is fire-and-forget and only logged); 'retrying' and 'parked' do not say which"
            + " engine failed.";
    /** Phase 2: what the journal can and cannot tell. */
    public static final String NOTICE_JOURNAL_PHASE_2 =
            "Phase 2: journal 'none' also covers a FORCE or WAIT_FOR save whose synchronous OpenSearch"
            + " write failed (reported to the saving user, never retried); 'retrying' and 'parked' do"
            + " not say which engine failed.";
    /** Phase 3: what the journal can and cannot tell. */
    public static final String NOTICE_JOURNAL_PHASE_3 =
            "Phase 3: journal 'none' is a loss without trace or an error only the saving user saw;"
            + " 'retrying' and 'parked' are OpenSearch failures.";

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
    private final DriftBudget budget;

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
        this(phase, activeOsIndex, indexExists, fullReindexInProgress, pageStep, reverseStep, annotator,
                guard, clock, new DriftBudget(clock));
    }

    /**
     * Creates the service with the budget its database and index adapters consult before each piece
     * of work.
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
     * @param budget                the call's time budget, shared with the adapters
     */
    public IndexDriftService(final Supplier<MigrationPhase> phase,
            final Function<DriftSlot, Optional<String>> activeOsIndex,
            final Predicate<String> indexExists,
            final BooleanSupplier fullReindexInProgress,
            final DriftPageStep pageStep,
            final DriftReverseStep reverseStep,
            final UnaryOperator<List<IndexDriftRow>> annotator,
            final DriftGuard guard,
            final Clock clock,
            final DriftBudget budget) {
        this.phase = phase;
        this.activeOsIndex = activeOsIndex;
        this.indexExists = indexExists;
        this.fullReindexInProgress = fullReindexInProgress;
        this.pageStep = pageStep;
        this.reverseStep = reverseStep;
        this.annotator = annotator;
        this.guard = guard;
        this.clock = clock;
        this.budget = budget;
    }

    /**
     * Runs one call.
     *
     * @param request the validated request
     * @return the page of drifting rows and the next cursor
     * @throws DriftException when the call cannot answer; its kind decides the HTTP status
     */
    public IndexDriftPage run(final Request request) {
        // Only checks that touch nothing run before the guard: a call it turns away must not have
        // read the index store or asked OpenSearch anything.
        final DriftCursor resume = request.cursor() == null ? null
                : DriftCursor.decode(request.cursor(), request.slot());
        if (resume != null && !resume.issuedFor(request.filters())) {
            throw new DriftException(Kind.BAD_REQUEST, "The cursor was issued for other filters;"
                    + " send the same contentType and since, or start a new walk without a cursor.");
        }
        final MigrationPhase current = phase.get();
        if (current.isMigrationNotStarted()) {
            throw new DriftException(Kind.CONFLICT,
                    "The migration has not started, so there is no OpenSearch index to compare.");
        }
        return guard.run(limits -> {
            // The budget starts before the index is resolved, so the existence check is bounded too.
            final Instant deadline = budget.start(limits);
            final DriftCursor start;
            try {
                start = startingPoint(request, resume);
            } catch (DriftDeadlineReached e) {
                throw new DriftException(Kind.UNAVAILABLE,
                        "The time limit was reached before the walk could start; try again.");
            }
            // A database read: asked now, with the whole budget ahead, not after the walk used it.
            final boolean reindexing = fullReindexInProgress.getAsBoolean();
            return walk(request, current, start, deadline, reindexing);
        });
    }

    /** Resolves the slot's index and checks that the cursor, if any, still belongs to it. */
    private DriftCursor startingPoint(final Request request, final DriftCursor resume) {
        final String osIndex = activeOsIndex.apply(request.slot()).orElseThrow(() ->
                new DriftException(Kind.CONFLICT, "No OpenSearch index is recorded for the "
                        + request.slot().wireName() + " slot."));
        if (!indexExists.test(osIndex)) {
            throw new DriftException(Kind.CONFLICT, "The " + request.slot().wireName()
                    + " slot points to " + osIndex + ", which does not exist in OpenSearch.");
        }
        if (resume != null && !resume.index().equals(osIndex)) {
            throw new DriftException(Kind.CONFLICT, "The " + request.slot().wireName()
                    + " slot now points to another index; start a new walk without a cursor.");
        }
        return resume != null ? resume : DriftCursor.start(request.slot(), osIndex);
    }

    /**
     * Repeats iterations from {@code start} until the limit, the end of the walk or the deadline. The
     * documents without {@code identifier_dotraw} are reported as one block: when it does not fit in
     * what is left of the call, the call ends before it and the cursor keeps it for the next call; when
     * it would not fit even in an empty call, the call fails asking for a larger limit.
     *
     * @param reindexing whether a full reindex was running when the call started
     */
    private IndexDriftPage walk(final Request request, final MigrationPhase current,
            final DriftCursor start, final Instant deadline, final boolean reindexing) {
        final DriftSlot slot = request.slot();
        final String osIndex = start.index();
        final DriftFilters filters = request.filters();
        final List<IndexDriftRow> rows = new ArrayList<>();

        Step step = start.step();
        DbKey db = start.db();
        OsKey os = start.os();
        boolean orphansDone = start.orphansDone();
        Long orphanTotal = null;
        int orphanRows = 0;
        boolean complete = false;
        boolean stoppedOnDeadline = false;

        while (true) {
            try {
                if (step == Step.PAGE) {
                    final DriftPageStep.Iteration it =
                            pageStep.next(slot, osIndex, db, filters, request.limit() - rows.size());
                    final List<IndexDriftRow> annotated = annotator.apply(it.rows());
                    rows.addAll(annotated);
                    db = it.resumeAfter();
                    if (it.exhausted()) {
                        step = Step.REVERSE;
                        os = null;
                        orphansDone = false;
                        // EXTRA documents have no version timestamp, so 'since' ends the walk here.
                        complete = filters.hasSince();
                    }
                } else if (filters.hasSince()) {
                    complete = true;
                } else {
                    if (!orphansDone) {
                        final DriftReverseStep.Orphans orphans =
                                reverseStep.orphans(osIndex, filters, request.limit() - rows.size());
                        if (orphans.deferred()) {
                            if (rows.isEmpty()) {
                                // Not even a call with no rows can hold the block, so no later call
                                // with this limit could report it either.
                                throw new DriftException(Kind.BAD_REQUEST, "The index has "
                                        + orphans.total() + " documents without identifier_dotraw, "
                                        + "which are reported together; ask again with a limit of at "
                                        + "least " + Math.min(orphans.total(), ReversePageAssembler.WINDOW)
                                        + ".");
                            }
                            // End the call before the block; the cursor keeps it to report next.
                            break;
                        }
                        final List<IndexDriftRow> annotated = annotator.apply(orphans.rows());
                        rows.addAll(annotated);
                        orphanRows = orphans.rows().size();
                        orphanTotal = orphans.total();
                        orphansDone = true;
                    }
                    if (rows.size() < request.limit()) {
                        final DriftReverseStep.Iteration it = reverseStep.next(slot, osIndex, os,
                                filters, request.limit() - rows.size());
                        final List<IndexDriftRow> annotated = annotator.apply(it.rows());
                        rows.addAll(annotated);
                        os = it.resumeAfter();
                        complete = it.exhausted();
                    }
                }
            } catch (DriftDeadlineReached e) {
                // A statement or request was refused past the deadline: the state still holds the
                // last finished step, so the cursor resumes exactly there.
                stoppedOnDeadline = true;
                break;
            }
            if (complete || rows.size() >= request.limit()) {
                break;
            }
            if (!clock.instant().isBefore(deadline)) {
                stoppedOnDeadline = true;
                break;
            }
        }

        final String cursor = complete ? null
                : new DriftCursor(DriftCursor.VERSION, slot, osIndex, step, db, os, orphansDone,
                        filters).encode();
        return new IndexDriftPage(slot.wireName(), IndexDriftPage.ENGINE, osIndex,
                new IndexDriftPage.Phase(current.ordinal(), current.name()), notices(current, filters, reindexing),
                orphanTotal != null && orphanTotal > orphanRows ? orphanTotal : null,
                List.copyOf(rows), stoppedOnDeadline, cursor);
    }

    private static List<String> notices(final MigrationPhase current, final DriftFilters filters,
            final boolean reindexing) {
        final List<String> notices = new ArrayList<>(5);
        notices.add(NOTICE_POINT_IN_TIME);
        switch (current) {
            case PHASE_1_DUAL_WRITE_ES_READS -> notices.add(NOTICE_JOURNAL_PHASE_1);
            case PHASE_2_DUAL_WRITE_OS_READS -> notices.add(NOTICE_JOURNAL_PHASE_2);
            case PHASE_3_OPENSEARCH_ONLY -> notices.add(NOTICE_JOURNAL_PHASE_3);
            default -> {
                // Phase 0 never reaches a walk.
            }
        }
        if (reindexing) {
            notices.add(NOTICE_FULL_REINDEX);
        }
        if (filters.hasContentType()) {
            notices.add(NOTICE_CONTENT_TYPE_EXTRA);
        }
        if (filters.hasSince()) {
            notices.add(NOTICE_SINCE_NO_EXTRA);
        }
        return notices;
    }
}
