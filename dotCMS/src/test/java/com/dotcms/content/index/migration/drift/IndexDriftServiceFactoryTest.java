package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.VersionedIndices;
import com.dotcms.content.index.migration.ContentSlotIndices.Lookup;
import com.dotcms.content.index.migration.ContentSlotIndices.SlotPointers;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Whether a full reindex is running only decides one notice on the page, so a failed check must not
 * fail the call. But it must not vanish either: a silent "no reindex" makes differences seen during a
 * rebuild read as real drift. These tests prove a failed check is reported and read as "not running",
 * and that a working check is passed through without reporting anything.
 *
 * <p>The index the report walks must be the one production reads, which the OpenSearch store records.
 * A switchover whose best-effort copy to that store failed leaves it disagreeing with the name derived
 * from the Elasticsearch store; the report then refuses with 409 instead of walking either index. Once
 * production reads from OpenSearch, a store with no name for the slot is refused the same way, since
 * production cannot search that slot at all.</p>
 *
 * <p>Both store reads are database statements inside the drift transaction, so each one asks the
 * budget first: once the deadline has passed, no further read starts.</p>
 */
class IndexDriftServiceFactoryTest {

    /** A check that throws is reported once and read as "no full reindex in progress". */
    @Test
    void failedCheck_reported_andReadAsNotRunning() {
        final IllegalStateException failure = new IllegalStateException("index store unreachable");
        final List<Throwable> reported = new ArrayList<>();

        final boolean running = IndexDriftServiceFactory.fullReindexInProgress(() -> {
            throw failure;
        }, reported::add);

        assertFalse(running);
        assertTrue(reported.size() == 1, reported.toString());
        assertSame(failure, reported.get(0));
    }

    /** A check that answers is passed through and nothing is reported. */
    @Test
    void workingCheck_passedThrough_nothingReported() {
        final List<Throwable> reported = new ArrayList<>();

        assertTrue(IndexDriftServiceFactory.fullReindexInProgress(() -> true, reported::add));
        assertFalse(IndexDriftServiceFactory.fullReindexInProgress(() -> false, reported::add));
        assertTrue(reported.isEmpty(), reported.toString());
    }

    private static final MigrationPhase OS_READS = MigrationPhase.PHASE_2_DUAL_WRITE_OS_READS;
    private static final String W_NEW = "cluster_abc.working_20261204120000.os";
    private static final String W_OLD = "cluster_abc.working_20261127120000.os";
    private static final String L_NEW = "cluster_abc.live_20261204120000.os";
    private static final String L_OLD = "cluster_abc.live_20261127120000.os";

    /** The pointers the Elasticsearch store implies for both slots. */
    private static Lookup derived(final String working, final String live) {
        return new Lookup(new SlotPointers(null, working), new SlotPointers(null, live), null);
    }

    private static Optional<VersionedIndices> osStore(final String working, final String live) {
        final VersionedIndices store = mock(VersionedIndices.class);
        when(store.working()).thenReturn(Optional.ofNullable(working));
        when(store.live()).thenReturn(Optional.ofNullable(live));
        return Optional.of(store);
    }

    /** Both stores agree: the report walks that index. */
    @Test
    void storesAgree_walksThatIndex() {
        assertEquals(Optional.of(W_NEW), IndexDriftServiceFactory.activeOsIndex(
                derived(W_NEW, L_NEW), () -> osStore(W_NEW, L_NEW), DriftSlot.WORKING, OS_READS));
    }

    /**
     * The switchover copied to the Elasticsearch store but not to the OpenSearch one: production reads
     * the old index, so the report refuses with 409 naming both instead of walking the new one.
     */
    @Test
    void storesDisagree_working_conflictNamingBoth() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        () -> osStore(W_OLD, L_NEW), DriftSlot.WORKING, OS_READS));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
        assertTrue(e.getMessage().contains(W_NEW) && e.getMessage().contains(W_OLD), e.getMessage());
    }

    /** The same check holds for the live slot. */
    @Test
    void storesDisagree_live_conflict() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        () -> osStore(W_NEW, L_OLD), DriftSlot.LIVE, OS_READS));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
    }

    /**
     * Before production reads from OpenSearch, a store with no name for the slot is not an error: writes
     * target the name derived from the Elasticsearch store, so the report walks that one.
     */
    @Test
    void osStoreEmpty_esReads_usesDerivedName() {
        final MigrationPhase esReads = MigrationPhase.PHASE_1_DUAL_WRITE_ES_READS;
        assertEquals(Optional.of(W_NEW), IndexDriftServiceFactory.activeOsIndex(
                derived(W_NEW, L_NEW), () -> osStore(null, null), DriftSlot.WORKING, esReads));
        assertEquals(Optional.of(L_NEW), IndexDriftServiceFactory.activeOsIndex(
                derived(W_NEW, L_NEW), Optional::empty, DriftSlot.LIVE, esReads));
    }

    /**
     * Once production reads from OpenSearch, a store with no name for the slot leaves production unable
     * to search it; walking the derived name could report a clean index nobody reads, so the call
     * refuses with 409.
     */
    @ParameterizedTest
    @EnumSource(value = MigrationPhase.class, names = {"PHASE_2_DUAL_WRITE_OS_READS", "PHASE_3_OPENSEARCH_ONLY"})
    void osStoreMissingSlot_osReads_conflict(final MigrationPhase phase) {
        final DriftException working = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        () -> osStore(null, L_NEW), DriftSlot.WORKING, phase));
        assertEquals(DriftException.Kind.CONFLICT, working.kind());

        final DriftException noStore = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        Optional::empty, DriftSlot.LIVE, phase));
        assertEquals(DriftException.Kind.CONFLICT, noStore.kind());
    }

    /** The OpenSearch store cannot be read: the call fails rather than guess which index to walk. */
    @Test
    void osStoreUnreadable_unavailable() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW), () -> {
                    throw new IllegalStateException("db down");
                }, DriftSlot.WORKING, OS_READS));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
    }

    /** The deadline has already passed when the index is resolved: neither store is read. */
    @Test
    void deadlineReachedBeforeStart_noStoreRead() {
        final AtomicInteger reads = new AtomicInteger();
        assertThrows(DriftDeadlineReached.class, () -> IndexDriftServiceFactory.activeOsIndex(
                () -> {
                    reads.incrementAndGet();
                    return derived(W_NEW, L_NEW);
                },
                () -> {
                    reads.incrementAndGet();
                    return osStore(W_NEW, L_NEW);
                },
                DriftSlot.WORKING, OS_READS, () -> {
                    throw new DriftDeadlineReached();
                }));
        assertEquals(0, reads.get());
    }

    /**
     * The Elasticsearch store read used up the deadline: the OpenSearch store read does not start, and
     * the deadline reaches the walk as itself rather than as an unreadable store.
     */
    @Test
    void deadlineReachedAfterEsStore_osStoreNotRead() {
        final AtomicInteger budgetAsked = new AtomicInteger();
        final AtomicInteger osReads = new AtomicInteger();
        assertThrows(DriftDeadlineReached.class, () -> IndexDriftServiceFactory.activeOsIndex(
                () -> derived(W_NEW, L_NEW),
                () -> {
                    osReads.incrementAndGet();
                    return osStore(W_NEW, L_NEW);
                },
                DriftSlot.WORKING, OS_READS, () -> {
                    if (budgetAsked.incrementAndGet() > 1) {
                        throw new DriftDeadlineReached();
                    }
                }));
        assertEquals(0, osReads.get());
    }
}
