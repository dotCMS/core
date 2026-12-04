package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.VersionedIndices;
import com.dotcms.content.index.migration.ContentSlotIndices.Lookup;
import com.dotcms.content.index.migration.ContentSlotIndices.SlotPointers;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Whether a full reindex is running only decides one notice on the page, so a failed check must not
 * fail the call. But it must not vanish either: a silent "no reindex" makes differences seen during a
 * rebuild read as real drift. These tests prove a failed check is reported and read as "not running",
 * and that a working check is passed through without reporting anything.
 *
 * <p>The index the report walks must be the one production reads, which the OpenSearch store records.
 * A switchover whose best-effort copy to that store failed leaves it disagreeing with the name derived
 * from the Elasticsearch store; the report then refuses with 409 instead of walking either index.</p>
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
                derived(W_NEW, L_NEW), () -> osStore(W_NEW, L_NEW), DriftSlot.WORKING));
    }

    /**
     * The switchover copied to the Elasticsearch store but not to the OpenSearch one: production reads
     * the old index, so the report refuses with 409 naming both instead of walking the new one.
     */
    @Test
    void storesDisagree_working_conflictNamingBoth() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        () -> osStore(W_OLD, L_NEW), DriftSlot.WORKING));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
        assertTrue(e.getMessage().contains(W_NEW) && e.getMessage().contains(W_OLD), e.getMessage());
    }

    /** The same check holds for the live slot. */
    @Test
    void storesDisagree_live_conflict() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW),
                        () -> osStore(W_NEW, L_OLD), DriftSlot.LIVE));
        assertEquals(DriftException.Kind.CONFLICT, e.kind());
    }

    /** The OpenSearch store has no name for the slot: the name derived from Elasticsearch is used. */
    @Test
    void osStoreEmpty_usesDerivedName() {
        assertEquals(Optional.of(W_NEW), IndexDriftServiceFactory.activeOsIndex(
                derived(W_NEW, L_NEW), () -> osStore(null, null), DriftSlot.WORKING));
        assertEquals(Optional.of(L_NEW), IndexDriftServiceFactory.activeOsIndex(
                derived(W_NEW, L_NEW), Optional::empty, DriftSlot.LIVE));
    }

    /** The OpenSearch store cannot be read: the call fails rather than guess which index to walk. */
    @Test
    void osStoreUnreadable_unavailable() {
        final DriftException e = assertThrows(DriftException.class,
                () -> IndexDriftServiceFactory.activeOsIndex(derived(W_NEW, L_NEW), () -> {
                    throw new IllegalStateException("db down");
                }, DriftSlot.WORKING));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
    }
}
