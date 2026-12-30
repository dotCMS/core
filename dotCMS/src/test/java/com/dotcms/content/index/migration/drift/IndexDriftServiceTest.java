package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.DriftCursor.Step;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Journal;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * One call of the report repeats iterations until it has {@code limit} rows, the walk ends, or its
 * deadline is reached. These tests drive the loop with fake steps and a fake clock and prove where it
 * stops, what cursor it hands back, when it refuses to answer (the slot's index changed, is missing,
 * or the phase has no OpenSearch target, or the cursor was issued for other filters), and which notices
 * it attaches.
 */
class IndexDriftServiceTest {

    private static final String INDEX = "cluster_abc.working_20261127.os";
    private static final DriftLimits LIMITS =
            new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));

    /** A clock the fake steps can move forward. */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-02T10:00:00Z");

        void advance(final Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Runs the walk directly with fixed limits. */
    private static final DriftGuard PASS_THROUGH = new DriftGuard() {
        @Override
        public <T> T run(final Function<DriftLimits, T> walk) {
            return walk.apply(LIMITS);
        }
    };

    private DriftPageStep pageStep;
    private DriftReverseStep reverseStep;
    private MutableClock clock;
    private MigrationPhase phase;
    private Optional<String> activeIndex;
    private boolean indexExists;
    private boolean fullReindex;
    private UnaryOperator<List<IndexDriftRow>> annotator;
    private final AtomicInteger annotatedBatches = new AtomicInteger();

    @BeforeEach
    void setUp() {
        pageStep = mock(DriftPageStep.class);
        reverseStep = mock(DriftReverseStep.class);
        clock = new MutableClock();
        phase = MigrationPhase.PHASE_1_DUAL_WRITE_ES_READS;
        activeIndex = Optional.of(INDEX);
        indexExists = true;
        fullReindex = false;
        annotator = rows -> {
            annotatedBatches.incrementAndGet();
            return rows.stream().map(r -> r.withJournal(Journal.NONE, null)).toList();
        };
        when(reverseStep.orphans(anyString(), any(), anyInt()))
                .thenReturn(new DriftReverseStep.Orphans(List.of(), 0));
    }

    private IndexDriftService service() {
        return new IndexDriftService(() -> phase, slot -> activeIndex, name -> indexExists,
                () -> fullReindex, pageStep, reverseStep, annotator, PASS_THROUGH, clock);
    }

    private static IndexDriftRow missing(final String id) {
        return new IndexDriftRow(id, 1L, "DEFAULT", null, "W-" + id, null, Status.MISSING, null, null);
    }

    private static IndexDriftRow extra(final String id) {
        return new IndexDriftRow(id, 1L, "DEFAULT", id + "_1_DEFAULT", null, "i", Status.EXTRA, null, null);
    }

    private static DbKey dbKey(final String id) {
        return new DbKey(id, 1, "DEFAULT");
    }

    private static OsKey osKey(final String id) {
        return new OsKey(id, 1, "default", "i");
    }

    private static IndexDriftService.Request request(final int limit, final String cursor,
            final DriftFilters filters) {
        return new IndexDriftService.Request(DriftSlot.WORKING, limit, cursor, filters);
    }

    /** A whole walk in one call: page rows, then reverse rows, then no cursor. */
    @Test
    void wholeWalk_inOneCall_endsWithoutCursor() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("a")), dbKey("z"), true));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 999))
                .thenReturn(new DriftReverseStep.Iteration(List.of(extra("q")), osKey("q"), true));

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertEquals(List.of("a", "q"), page.rows().stream().map(IndexDriftRow::identifier).toList());
        assertNull(page.cursor(), "no cursor once the walk is complete");
        assertFalse(page.stoppedOnDeadline());
        assertEquals("working", page.slot());
        assertEquals(IndexDriftPage.ENGINE, page.engine());
        assertEquals(INDEX, page.index());
        assertEquals(new IndexDriftPage.Phase(1, "PHASE_1_DUAL_WRITE_ES_READS"), page.phase());
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_POINT_IN_TIME));
    }

    /** Several windows in one call: each iteration resumes where the previous one stopped. */
    @Test
    void severalWindows_resumeFromPreviousIteration() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(), dbKey("m"), false));
        when(pageStep.next(DriftSlot.WORKING, INDEX, dbKey("m"), DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("n")), dbKey("z"), true));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 999))
                .thenReturn(new DriftReverseStep.Iteration(List.of(), null, true));

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));
        assertEquals(List.of("n"), page.rows().stream().map(IndexDriftRow::identifier).toList());
        assertNull(page.cursor());
    }

    /** The limit is reached in the page step: the call stops and the cursor resumes there. */
    @Test
    void limitReached_cursorResumesInPageStep() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 2))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("a"), missing("b")),
                        dbKey("b"), false));

        final IndexDriftPage page = service().run(request(2, null, DriftFilters.NONE));

        assertEquals(2, page.rows().size());
        assertFalse(page.stoppedOnDeadline());
        final DriftCursor next = DriftCursor.decode(page.cursor(), DriftSlot.WORKING);
        assertEquals(Step.PAGE, next.step());
        assertEquals(dbKey("b"), next.db());
        assertEquals(INDEX, next.index());
        verify(reverseStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** The deadline passes during an iteration: rows so far, a cursor, and the flag set. */
    @Test
    void deadlineReached_returnsRowsSoFarAndCursor() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftPageStep.Iteration(List.of(missing("a")), dbKey("k"), false);
        });

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertTrue(page.stoppedOnDeadline());
        assertEquals(1, page.rows().size());
        final DriftCursor next = DriftCursor.decode(page.cursor(), DriftSlot.WORKING);
        assertEquals(dbKey("k"), next.db());
        verify(pageStep, never()).next(DriftSlot.WORKING, INDEX, dbKey("k"), DriftFilters.NONE, 999);
    }

    /** A call always makes one iteration, so a walk moves forward even under a tiny budget. */
    @Test
    void atLeastOneIteration() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofMinutes(5));
            return new DriftPageStep.Iteration(List.of(), dbKey("k"), false);
        });
        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));
        assertEquals(dbKey("k"), DriftCursor.decode(page.cursor(), DriftSlot.WORKING).db());
    }

    /** The page step is exhausted: the walk moves to the reverse step, starting with the orphans. */
    @Test
    void pageExhausted_movesToReverse_orphansFirst() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(), dbKey("z"), true));
        final List<IndexDriftRow> orphanRows = new ArrayList<>();
        orphanRows.add(new IndexDriftRow(null, null, null, "raw", null, "i", Status.EXTRA, null, null));
        when(reverseStep.orphans(INDEX, DriftFilters.NONE, 1000))
                .thenReturn(new DriftReverseStep.Orphans(orphanRows, 2500));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 999)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftReverseStep.Iteration(List.of(), osKey("p"), false);
        });

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertEquals(1, page.rows().size());
        assertEquals(2500L, page.orphansWithoutIdentifier());
        final DriftCursor next = DriftCursor.decode(page.cursor(), DriftSlot.WORKING);
        assertEquals(Step.REVERSE, next.step());
        assertTrue(next.orphansDone());
        assertEquals(osKey("p"), next.os());
    }

    /**
     * The orphans do not fit in what is left of the call: the call ends before them, with a cursor
     * that still has them to report, instead of reporting part of them and skipping the rest.
     */
    @Test
    void orphansDoNotFitInRemaining_callEndsBeforeThem() {
        final List<IndexDriftRow> pageRows = new ArrayList<>();
        for (int i = 0; i < 950; i++) {
            pageRows.add(missing("m" + i));
        }
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(pageRows, dbKey("z"), true));
        when(reverseStep.orphans(INDEX, DriftFilters.NONE, 50))
                .thenReturn(new DriftReverseStep.Orphans(List.of(), 400, true));

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertEquals(950, page.rows().size());
        assertFalse(page.stoppedOnDeadline());
        final DriftCursor next = DriftCursor.decode(page.cursor(), DriftSlot.WORKING);
        assertEquals(Step.REVERSE, next.step());
        assertFalse(next.orphansDone(), "the orphans are still to be reported");
        assertNull(next.os());
        verify(reverseStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** The cursor left before the orphans: the next call reports all of them, then pages on. */
    @Test
    void cursorBeforeOrphans_nextCallReportsAllOfThem() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.REVERSE, dbKey("z"),
                null, false).encode();
        final List<IndexDriftRow> orphanRows = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            orphanRows.add(new IndexDriftRow(null, null, null, "raw-" + i, null, "i", Status.EXTRA,
                    null, null));
        }
        when(reverseStep.orphans(INDEX, DriftFilters.NONE, 1000))
                .thenReturn(new DriftReverseStep.Orphans(orphanRows, 400, false));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 600))
                .thenReturn(new DriftReverseStep.Iteration(List.of(), osKey("p"), true));

        final IndexDriftPage page = service().run(request(1000, cursor, DriftFilters.NONE));

        assertEquals(400, page.rows().size());
        assertNull(page.cursor());
    }

    /**
     * The orphans do not fit even in a call with no rows yet ({@code limit} below the block): the
     * call fails with a 400 asking for a larger limit, because no later call could report them.
     */
    @Test
    void orphansLargerThanLimit_failsAskingForLargerLimit() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.REVERSE, dbKey("z"),
                null, false).encode();
        when(reverseStep.orphans(INDEX, DriftFilters.NONE, 100))
                .thenReturn(new DriftReverseStep.Orphans(List.of(), 400, true));

        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(100, cursor, DriftFilters.NONE)));

        assertEquals(DriftException.Kind.BAD_REQUEST, e.kind());
        assertTrue(e.getMessage().contains("400"), e.getMessage());
    }

    /**
     * The existence check runs after the call's budget has started, so it gets a cancel interval
     * bounded by the deadline instead of holding the guard's transaction for the client's socket
     * timeout.
     */
    @Test
    void existenceCheck_runsInsideTheBudget() {
        final DriftBudget budget = new DriftBudget(clock);
        final List<Duration> cancels = new ArrayList<>();
        final IndexDriftService service = new IndexDriftService(() -> phase, slot -> activeIndex,
                name -> {
                    cancels.add(budget.osCancel());
                    return true;
                },
                () -> fullReindex, pageStep, reverseStep, annotator, PASS_THROUGH, clock, budget);
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(), dbKey("z"), true));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftReverseStep.Iteration(List.of(), null, true));

        service.run(request(1000, null, DriftFilters.NONE));

        assertEquals(List.of(LIMITS.osCancel()), cancels);
    }

    /** Resuming a reverse cursor whose orphans are done does not report them again. */
    @Test
    void reverseCursor_orphansDone_notRepeated() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.REVERSE, dbKey("z"),
                osKey("p"), true).encode();
        when(reverseStep.next(DriftSlot.WORKING, INDEX, osKey("p"), DriftFilters.NONE, 1000))
                .thenReturn(new DriftReverseStep.Iteration(List.of(extra("q")), osKey("q"), true));

        final IndexDriftPage page = service().run(request(1000, cursor, DriftFilters.NONE));

        assertEquals(List.of("q"), page.rows().stream().map(IndexDriftRow::identifier).toList());
        assertNull(page.cursor());
        verify(reverseStep, never()).orphans(anyString(), any(), anyInt());
        verify(pageStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** With {@code since}, the reverse step is skipped and the response says EXTRA is not reported. */
    @Test
    void since_skipsReverse_withNotice() {
        final DriftFilters since = new DriftFilters(null, Instant.parse("2026-11-01T00:00:00Z"));
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, since, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("a")), dbKey("z"), true));

        final IndexDriftPage page = service().run(request(1000, null, since));

        assertNull(page.cursor());
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_SINCE_NO_EXTRA));
        verify(reverseStep, never()).orphans(anyString(), any(), anyInt());
        verify(reverseStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** With {@code contentType}, the response says how EXTRA documents are filtered. */
    @Test
    void contentType_notice() {
        final DriftFilters byType = new DriftFilters("Blog", null);
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, byType, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftPageStep.Iteration(List.of(), dbKey("z"), false);
        });
        final IndexDriftPage page = service().run(request(1000, null, byType));
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_CONTENT_TYPE_EXTRA));
    }

    /** While a full reindex runs, the response says the report reads the active index. */
    @Test
    void fullReindex_notice() {
        fullReindex = true;
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftPageStep.Iteration(List.of(), dbKey("z"), false);
        });
        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_FULL_REINDEX));
    }

    /** Every batch of rows goes through the queue annotation. */
    @Test
    void everyBatchIsAnnotated() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("a")), dbKey("z"), true));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 999))
                .thenReturn(new DriftReverseStep.Iteration(List.of(extra("q")), osKey("q"), true));
        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));
        assertTrue(annotatedBatches.get() >= 2);
        page.rows().forEach(r -> assertEquals(Journal.NONE, r.journal()));
    }

    /** The cursor names an index that is no longer the slot's active one: restart required. */
    @Test
    void cursorForOldIndex_conflict() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, "cluster_abc.working_old.os",
                Step.PAGE, dbKey("m"), null, false).encode();
        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, cursor, DriftFilters.NONE)));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
    }

    /** Phase 0 has no OpenSearch target. */
    @Test
    void phase0_conflict() {
        phase = MigrationPhase.PHASE_0_MIGRATION_NOT_STARTED;
        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, null, DriftFilters.NONE)));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
        verify(pageStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** No index recorded for the slot. */
    @Test
    void noActiveIndex_conflict() {
        activeIndex = Optional.empty();
        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, null, DriftFilters.NONE)));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
    }

    /** The recorded index does not exist: refuse rather than report every row as missing. */
    @Test
    void activeIndexMissing_conflict() {
        indexExists = false;
        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, null, DriftFilters.NONE)));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
        verify(pageStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** A malformed cursor is a bad request and nothing is read. */
    @Test
    void malformedCursor_badRequest() {
        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, "%%%", DriftFilters.NONE)));
        assertEquals(DriftException.Kind.BAD_REQUEST, e.kind());
        verify(pageStep, never()).next(any(), anyString(), any(), any(), anyInt());
    }

    /** The cursor's position is what the first iteration resumes from. */
    @Test
    void pageCursor_resumesFromItsKey() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE, dbKey("m"),
                null, false).encode();
        when(pageStep.next(eq(DriftSlot.WORKING), eq(INDEX), eq(dbKey("m")), eq(DriftFilters.NONE),
                eq(1000))).thenAnswer(inv -> {
                    clock.advance(Duration.ofSeconds(11));
                    return new DriftPageStep.Iteration(List.of(), dbKey("n"), false);
                });
        final IndexDriftPage page = service().run(request(1000, cursor, DriftFilters.NONE));
        assertNotNull(page.cursor());
        verify(pageStep, never()).next(any(), anyString(), isNull(), any(), anyInt());
    }

    /** Runs one call that stops on its deadline after the first window, in the given phase. */
    private IndexDriftPage callIn(final MigrationPhase inPhase) {
        phase = inPhase;
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftPageStep.Iteration(List.of(), dbKey("z"), false);
        });
        return service().run(request(1000, null, DriftFilters.NONE));
    }

    /**
     * Phase 1: 'none' is what an OpenSearch write failure leaves behind, and the queue does not say
     * which engine failed.
     */
    @Test
    void phase1_journalNotice() {
        final IndexDriftPage page = callIn(MigrationPhase.PHASE_1_DUAL_WRITE_ES_READS);
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_1));
        assertFalse(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_2));
        assertFalse(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_3));
        assertEquals(new IndexDriftPage.Phase(1, "PHASE_1_DUAL_WRITE_ES_READS"), page.phase());
    }

    /** Phase 2: 'none' also covers synchronous FORCE / WAIT_FOR failures that are not retried. */
    @Test
    void phase2_journalNotice() {
        final IndexDriftPage page = callIn(MigrationPhase.PHASE_2_DUAL_WRITE_OS_READS);
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_2));
        assertFalse(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_1));
        assertEquals(new IndexDriftPage.Phase(2, "PHASE_2_DUAL_WRITE_OS_READS"), page.phase());
    }

    /** Phase 3: 'none' is a loss without trace; retrying and parked are OpenSearch failures. */
    @Test
    void phase3_journalNotice() {
        final IndexDriftPage page = callIn(MigrationPhase.PHASE_3_OPENSEARCH_ONLY);
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_3));
        assertFalse(page.notices().contains(IndexDriftService.NOTICE_JOURNAL_PHASE_2));
        assertEquals(new IndexDriftPage.Phase(3, "PHASE_3_OPENSEARCH_ONLY"), page.phase());
    }

    /**
     * A call the guard turns away has not read the index store nor asked OpenSearch anything: the slot
     * index is resolved only once the call is admitted.
     */
    @Test
    void guardBusy_noIndexResolution() {
        final AtomicInteger lookups = new AtomicInteger();
        final AtomicInteger existsChecks = new AtomicInteger();
        final DriftGuard busy = new DriftGuard() {
            @Override
            public <T> T run(final Function<DriftLimits, T> walk) {
                throw new DriftException(DriftException.Kind.BUSY, "another call");
            }
        };
        final IndexDriftService service = new IndexDriftService(() -> phase, slot -> {
            lookups.incrementAndGet();
            return activeIndex;
        }, name -> {
            existsChecks.incrementAndGet();
            return true;
        }, () -> fullReindex, pageStep, reverseStep, annotator, busy, clock);

        final DriftException e = assertThrows(DriftException.class,
                () -> service.run(request(1000, null, DriftFilters.NONE)));
        assertEquals(DriftException.Kind.BUSY, e.kind());
        assertEquals(0, lookups.get(), "the index store was read before the guard");
        assertEquals(0, existsChecks.get(), "OpenSearch was asked before the guard");
    }

    /**
     * The deadline passes while the orphans are read: the reverse page is refused, and the call returns
     * the orphans with a cursor instead of failing.
     */
    @Test
    void deadlineDuringReversePage_returnsOrphansAndCursor() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(), dbKey("z"), true));
        when(reverseStep.orphans(INDEX, DriftFilters.NONE, 1000)).thenReturn(new DriftReverseStep.Orphans(
                List.of(new IndexDriftRow(null, null, null, "raw", null, "i", Status.EXTRA, null, null)), 1));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 999))
                .thenThrow(new DriftDeadlineReached());

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertEquals(1, page.rows().size());
        assertTrue(page.stoppedOnDeadline());
        final DriftCursor next = DriftCursor.decode(page.cursor(), DriftSlot.WORKING);
        assertEquals(Step.REVERSE, next.step());
        assertTrue(next.orphansDone(), "the orphans are not reported twice");
        assertNull(next.os(), "the reverse step starts from the beginning");
    }

    /**
     * The deadline passes during the second window: the first window's rows are returned and the
     * cursor resumes where that window ended.
     */
    @Test
    void deadlineDuringSecondWindow_keepsTheFirst() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(missing("a")), dbKey("k"), false));
        when(pageStep.next(DriftSlot.WORKING, INDEX, dbKey("k"), DriftFilters.NONE, 999))
                .thenThrow(new DriftDeadlineReached());

        final IndexDriftPage page = service().run(request(1000, null, DriftFilters.NONE));

        assertEquals(List.of("a"), page.rows().stream().map(IndexDriftRow::identifier).toList());
        assertTrue(page.stoppedOnDeadline());
        assertEquals(dbKey("k"), DriftCursor.decode(page.cursor(), DriftSlot.WORKING).db());
    }

    private static final DriftFilters BLOG = new DriftFilters("Blog", null);

    /**
     * A cursor resumes the walk it was issued for. Resumed with other filters it would skip rows those
     * filters match, so the call refuses before reading anything.
     */
    @Test
    void cursorFromOtherFilters_rejectedBeforeWalking() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE, dbKey("m"),
                null, false, DriftFilters.NONE).encode();

        final DriftException e = assertThrows(DriftException.class,
                () -> service().run(request(1000, cursor, BLOG)));

        assertEquals(DriftException.Kind.BAD_REQUEST, e.kind());
        verify(pageStep, never()).next(any(), any(), any(), any(), anyInt());
    }

    /** The content type is compared ignoring case, as the filter itself is. */
    @Test
    void cursorFromSameFilters_otherCase_accepted() {
        final String cursor = new DriftCursor(1, DriftSlot.WORKING, INDEX, Step.PAGE, dbKey("m"),
                null, false, new DriftFilters("blog", null)).encode();
        when(pageStep.next(DriftSlot.WORKING, INDEX, dbKey("m"), BLOG, 1000))
                .thenReturn(new DriftPageStep.Iteration(List.of(), dbKey("z"), true));
        when(reverseStep.next(DriftSlot.WORKING, INDEX, null, BLOG, 1000))
                .thenReturn(new DriftReverseStep.Iteration(List.of(), null, true));

        assertNull(service().run(request(1000, cursor, BLOG)).cursor());
    }

    /** The cursor a call hands back records the call's filters. */
    @Test
    void cursorHandedBack_carriesFilters() {
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, BLOG, 1)).thenReturn(
                new DriftPageStep.Iteration(List.of(missing("a")), dbKey("a"), false));

        final IndexDriftPage page = service().run(request(1, null, BLOG));

        assertEquals(BLOG, DriftCursor.decode(page.cursor(), DriftSlot.WORKING).filters());
    }

    /**
     * Whether a full reindex runs is a database read inside the call's transaction. It is asked when
     * the call starts, with the whole budget ahead, rather than after the walk used it up.
     */
    @Test
    void fullReindex_askedBeforeTheWalk() {
        final Instant start = clock.instant();
        final List<Instant> asked = new ArrayList<>();
        final IndexDriftService service = new IndexDriftService(() -> phase, slot -> activeIndex,
                name -> indexExists, () -> {
                    asked.add(clock.instant());
                    return true;
                }, pageStep, reverseStep, annotator, PASS_THROUGH, clock);
        when(pageStep.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000)).thenAnswer(inv -> {
            clock.advance(Duration.ofSeconds(11));
            return new DriftPageStep.Iteration(List.of(), dbKey("z"), false);
        });

        final IndexDriftPage page = service.run(request(1000, null, DriftFilters.NONE));

        assertEquals(List.of(start), asked);
        assertTrue(page.notices().contains(IndexDriftService.NOTICE_FULL_REINDEX));
    }
}
