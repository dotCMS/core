package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import com.dotcms.content.index.migration.drift.DriftDatabase.KeyRow;
import com.dotcms.content.index.migration.drift.DriftIndex.Orphan;
import com.dotcms.content.index.migration.drift.DriftReverseStep.Iteration;
import com.dotcms.content.index.migration.drift.DriftReverseStep.Orphans;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The reverse step finds what the index has and the database does not. These tests prove a document
 * is reported as extra when its key has no row (or, on the live slot, no live version), that it keeps
 * the original case of its id, that documents without an identifier are reported once with their
 * total, and that a limit never cuts through a group of documents sharing their sort values.
 */
class DriftReverseStepTest {

    private static final String INDEX = "cluster_abc.live_20261127.os";
    private static final int ASK = ReversePageAssembler.WINDOW + 1;

    private DriftDatabase database;
    private DriftIndex index;
    private DriftReverseStep step;
    private final List<KeyRow> rowsInDatabase = new ArrayList<>();

    @BeforeEach
    void setUp() {
        database = mock(DriftDatabase.class);
        index = mock(DriftIndex.class);
        step = new DriftReverseStep(database, index);
        when(database.findByKeys(anyCollection())).thenAnswer(inv -> {
            final Collection<DbKey> keys = inv.getArgument(0);
            return rowsInDatabase.stream()
                    .filter(r -> keys.contains(new DbKey(r.identifier(), r.lang(), r.variantId())))
                    .toList();
        });
    }

    private static OsHit hit(final String identifier, final String variant, final String inode) {
        return new OsHit(identifier + "_1_" + variant,
                new OsKey(identifier.toLowerCase(), 1, variant.toLowerCase(), inode));
    }

    private void page(final OsKey after, final List<OsHit> hits) {
        when(index.reversePage(INDEX, after, DriftFilters.NONE, ASK)).thenReturn(hits);
    }

    /** A document whose key has no database row is extra, with its id and indexed inode. */
    @Test
    void noRow_isExtra_withOriginalCase() {
        page(null, List.of(hit("AbC", "Spring_Sale", "77aa")));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(1, it.rows().size());
        final IndexDriftRow r = it.rows().get(0);
        assertEquals(Status.EXTRA, r.status());
        assertEquals("AbC", r.identifier());
        assertEquals(1L, r.languageId());
        assertEquals("Spring_Sale", r.variantId());
        assertEquals("AbC_1_Spring_Sale", r.documentId());
        assertEquals("77aa", r.indexedInode());
        assertNull(r.inode());
        assertTrue(it.exhausted());
    }

    /** A document whose row exists is not reported on the working slot. */
    @Test
    void rowExists_workingSlot_notReported() {
        page(null, List.of(hit("abc", "DEFAULT", "77aa")));
        rowsInDatabase.add(new KeyRow("abc", 1, "DEFAULT", null));
        assertTrue(step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000).rows().isEmpty());
    }

    /** On the live slot, content unpublished in the database but still in the live index is extra. */
    @Test
    void liveSlot_rowWithoutLiveVersion_isExtra() {
        page(null, List.of(hit("abc", "DEFAULT", "77aa"), hit("abd", "DEFAULT", "88bb")));
        rowsInDatabase.add(new KeyRow("abc", 1, "DEFAULT", null));
        rowsInDatabase.add(new KeyRow("abd", 1, "DEFAULT", "88BB"));
        final Iteration it = step.next(DriftSlot.LIVE, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(List.of("abc"), it.rows().stream().map(IndexDriftRow::identifier).toList());
    }

    /** An id that does not match its own fields cannot belong to any row: extra, by its raw id. */
    @Test
    void idNotMatchingFields_isExtra() {
        page(null, List.of(new OsHit("zzz_1_DEFAULT", new OsKey("abc", 1, "default", "77aa"))));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(1, it.rows().size());
        assertEquals(Status.EXTRA, it.rows().get(0).status());
        assertEquals("zzz_1_DEFAULT", it.rows().get(0).documentId());
    }

    /** One primary key statement per page, whatever its size. */
    @Test
    void onePrimaryKeyLookupPerPage() {
        page(null, List.of(hit("a", "DEFAULT", "1"), hit("b", "DEFAULT", "2"), hit("c", "DEFAULT", "3")));
        step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        final ArgumentCaptor<Collection<DbKey>> keys = ArgumentCaptor.forClass(Collection.class);
        verify(database, times(1)).findByKeys(keys.capture());
        assertEquals(3, keys.getValue().size());
    }

    /** The page resumes from the cursor's sort values and moves to the last one it covered. */
    @Test
    void resumesFromCursor_andAdvances() {
        final OsKey after = new OsKey("aaa", 1, "default", "0");
        final List<OsHit> hits = new ArrayList<>();
        for (int i = 0; i < ASK; i++) {
            hits.add(hit(String.format("b%04d", i), "DEFAULT", "x"));
            rowsInDatabase.add(new KeyRow(String.format("b%04d", i), 1, "DEFAULT", "x"));
        }
        page(after, hits);
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, after, DriftFilters.NONE, 1000);
        assertTrue(it.rows().isEmpty());
        assertEquals(hits.get(ReversePageAssembler.WINDOW - 1).key(), it.resumeAfter());
        assertFalse(it.exhausted());
    }

    /** More extra documents than the call may return: cut, resume after the last one returned. */
    @Test
    void moreExtraThanRemaining_cutAfterLastReturned() {
        page(null, List.of(hit("a", "DEFAULT", "1"), hit("b", "DEFAULT", "2"), hit("c", "DEFAULT", "3")));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 2);
        assertEquals(List.of("a", "b"), it.rows().stream().map(IndexDriftRow::identifier).toList());
        assertEquals(new OsKey("b", 1, "default", "2"), it.resumeAfter());
        assertFalse(it.exhausted());
    }

    /**
     * The cut would fall inside a group sharing all four sort values: the page stops before the group
     * so that resuming after it cannot skip the rest of the group.
     */
    @Test
    void cutInsideTiedGroup_stopsBeforeGroup() {
        final OsKey tied = new OsKey("b", 1, "default", "2");
        page(null, List.of(hit("a", "DEFAULT", "1"),
                new OsHit("b_1_DEFAULT", tied), new OsHit("b_1_default", tied),
                hit("c", "DEFAULT", "3")));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 2);
        assertEquals(List.of("a"), it.rows().stream().map(IndexDriftRow::identifier).toList());
        assertEquals(new OsKey("a", 1, "default", "1"), it.resumeAfter());
    }

    /** A tied group alone holds more extra documents than the limit: the call fails, naming them. */
    @Test
    void tiedGroupLargerThanLimit_fails() {
        final OsKey tied = new OsKey("b", 1, "default", "2");
        page(null, List.of(new OsHit("b_1_DEFAULT", tied), new OsHit("b_1_default", tied)));
        final DriftException e = assertThrows(DriftException.class,
                () -> step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1));
        assertEquals(DriftException.Kind.UNAVAILABLE, e.kind());
    }

    /** Documents without an identifier: counted, up to one window reported as extra by raw id. */
    @Test
    void orphans_reportedWithTotal() {
        when(index.orphanCount(INDEX, DriftFilters.NONE)).thenReturn(1500L);
        final List<Orphan> found = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            found.add(new Orphan("raw-" + i, "i" + i));
        }
        when(index.orphans(INDEX, DriftFilters.NONE, 1000)).thenReturn(found);
        final Orphans orphans = step.orphans(INDEX, DriftFilters.NONE, 1000);
        assertEquals(1500L, orphans.total());
        assertEquals(1000, orphans.rows().size());
        final IndexDriftRow r = orphans.rows().get(0);
        assertEquals(Status.EXTRA, r.status());
        assertEquals("raw-0", r.documentId());
        assertEquals("i0", r.indexedInode());
        assertNull(r.identifier());
        assertNull(r.languageId());
        assertNull(r.variantId());
    }

    /**
     * The orphans are reported as one block: when the call has fewer rows left than the block, none of
     * them is read and the step says the block was deferred, so no orphan is left out of the walk.
     */
    @Test
    void orphans_blockLargerThanRemaining_deferredWithoutReading() {
        when(index.orphanCount(INDEX, DriftFilters.NONE)).thenReturn(30L);
        final Orphans orphans = step.orphans(INDEX, DriftFilters.NONE, 10);
        assertTrue(orphans.deferred());
        assertTrue(orphans.rows().isEmpty());
        assertEquals(30L, orphans.total());
        verify(index, never()).orphans(eq(INDEX), any(), anyInt());
    }

    /** More than a window of orphans: the block is one window, so 999 rows left are not enough. */
    @Test
    void orphans_moreThanAWindow_needAWholeWindow() {
        when(index.orphanCount(INDEX, DriftFilters.NONE)).thenReturn(1500L);
        final Orphans orphans = step.orphans(INDEX, DriftFilters.NONE, 999);
        assertTrue(orphans.deferred());
        verify(index, never()).orphans(eq(INDEX), any(), anyInt());
    }

    /** A block that exactly fills the rows left is read whole and not deferred. */
    @Test
    void orphans_blockEqualToRemaining_readWhole() {
        when(index.orphanCount(INDEX, DriftFilters.NONE)).thenReturn(2L);
        when(index.orphans(INDEX, DriftFilters.NONE, 2))
                .thenReturn(List.of(new Orphan("raw-a", null), new Orphan("raw-b", null)));
        final Orphans orphans = step.orphans(INDEX, DriftFilters.NONE, 2);
        assertFalse(orphans.deferred());
        assertEquals(2, orphans.rows().size());
    }

    /** No orphans: the documents are not read at all. */
    @Test
    void noOrphans_notRead() {
        when(index.orphanCount(INDEX, DriftFilters.NONE)).thenReturn(0L);
        final Orphans orphans = step.orphans(INDEX, DriftFilters.NONE, 1000);
        assertTrue(orphans.rows().isEmpty());
        assertEquals(0L, orphans.total());
        verify(index, never()).orphans(eq(INDEX), any(), eq(1000));
    }
}
