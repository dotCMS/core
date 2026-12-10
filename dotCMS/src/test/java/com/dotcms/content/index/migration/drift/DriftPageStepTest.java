package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.migration.drift.DriftCursor.DbKey;
import com.dotcms.content.index.migration.drift.DriftDatabase.WindowRow;
import com.dotcms.content.index.migration.drift.DriftPageStep.Iteration;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The page step walks the database in windows and asks the index about each row. These tests prove
 * how a row is classified (missing, stale, in sync), which rows each slot considers, that the filters
 * are applied to the window already read rather than widening what is read, and where the next
 * iteration resumes.
 */
class DriftPageStepTest {

    private static final String INDEX = "cluster_abc.working_20261127.os";
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    private DriftDatabase database;
    private DriftIndex index;
    private DriftPageStep step;
    private final Map<String, String> indexed = new HashMap<>();

    @BeforeEach
    void setUp() {
        database = mock(DriftDatabase.class);
        index = mock(DriftIndex.class);
        step = new DriftPageStep(database, index);
        when(index.indexedInodes(eq(INDEX), anyList())).thenAnswer(inv -> {
            final List<String> ids = inv.getArgument(1);
            final Map<String, String> found = new HashMap<>();
            ids.forEach(id -> {
                if (indexed.containsKey(id)) {
                    found.put(id, indexed.get(id));
                }
            });
            return found;
        });
    }

    private static WindowRow row(final String id, final String working, final String live) {
        return new WindowRow(id, 1, "DEFAULT", working, live, T0, "Blog");
    }

    private void window(final DbKey after, final List<WindowRow> rows) {
        when(database.window(after, DriftPageStep.WINDOW)).thenReturn(rows);
    }

    /** No document for the row: missing, with the database inode and no indexed inode. */
    @Test
    void noDocument_isMissing() {
        window(null, List.of(row("aaa", "W-1", null)));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(1, it.rows().size());
        final IndexDriftRow r = it.rows().get(0);
        assertEquals(Status.MISSING, r.status());
        assertEquals("aaa", r.identifier());
        assertEquals(1L, r.languageId());
        assertEquals("DEFAULT", r.variantId());
        assertEquals("W-1", r.inode());
        assertNull(r.indexedInode());
        assertNull(r.documentId());
    }

    /** The document holds another inode: stale, with both inodes. */
    @Test
    void otherInode_isStale() {
        window(null, List.of(row("aaa", "W-1", null)));
        indexed.put("aaa_1_DEFAULT", "w-0");
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(1, it.rows().size());
        assertEquals(Status.STALE, it.rows().get(0).status());
        assertEquals("W-1", it.rows().get(0).inode());
        assertEquals("w-0", it.rows().get(0).indexedInode());
    }

    /** The keyword is lower-cased by the index, so the comparison ignores case: in sync, not listed. */
    @Test
    void sameInodeDifferentCase_isInSync() {
        window(null, List.of(row("aaa", "W-1", null)));
        indexed.put("aaa_1_DEFAULT", "w-1");
        assertTrue(step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000).rows().isEmpty());
    }

    /** The live slot compares the live inode and ignores rows with no live version. */
    @Test
    void liveSlot_onlyRowsWithLiveInode_comparedToLive() {
        window(null, List.of(row("aaa", "W-2", "L-1"), row("bbb", "W-1", null)));
        indexed.put("aaa_1_DEFAULT", "w-2");
        final Iteration it = step.next(DriftSlot.LIVE, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(1, it.rows().size());
        assertEquals(Status.STALE, it.rows().get(0).status());
        assertEquals("L-1", it.rows().get(0).inode());
        final ArgumentCaptor<List<String>> ids = ArgumentCaptor.forClass(List.class);
        verify(index).indexedInodes(eq(INDEX), ids.capture());
        assertEquals(List.of("aaa_1_DEFAULT"), ids.getValue(), "a row without a live version is not looked up");
    }

    /** The working slot considers every row, archived ones included. */
    @Test
    void workingSlot_everyRow() {
        window(null, List.of(row("aaa", "W-1", "L-1"), row("bbb", "W-2", null)));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertEquals(2, it.rows().size());
    }

    /** The content type filter is applied to the window in memory, ignoring case. */
    @Test
    void contentType_filtersInMemory() {
        window(null, List.of(new WindowRow("aaa", 1, "DEFAULT", "W-1", null, T0, "Blog"),
                new WindowRow("bbb", 1, "DEFAULT", "W-2", null, T0, "News")));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null,
                new DriftFilters("blog", null), 1000);
        assertEquals(1, it.rows().size());
        assertEquals("aaa", it.rows().get(0).identifier());
        verify(database).window(null, DriftPageStep.WINDOW);
    }

    /** {@code since} keeps rows changed at or after it, again in memory. */
    @Test
    void since_filtersInMemory() {
        window(null, List.of(new WindowRow("aaa", 1, "DEFAULT", "W-1", null, T0, "Blog"),
                new WindowRow("bbb", 1, "DEFAULT", "W-2", null, T0.plusSeconds(60), "Blog")));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null,
                new DriftFilters(null, T0.plusSeconds(60)), 1000);
        assertEquals(List.of("bbb"), it.rows().stream().map(IndexDriftRow::identifier).toList());
    }

    /** A filter that keeps nothing still reads only one window and still moves the cursor on. */
    @Test
    void filterMatchingNothing_noLookup_cursorAdvances() {
        final List<WindowRow> full = new ArrayList<>();
        for (int i = 0; i < DriftPageStep.WINDOW; i++) {
            full.add(row(String.format("id%04d", i), "W", null));
        }
        window(null, full);
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null,
                new DriftFilters("NoSuchType", null), 1000);
        assertTrue(it.rows().isEmpty());
        assertEquals(full.get(full.size() - 1).key(), it.resumeAfter());
        assertFalse(it.exhausted());
        verify(index, never()).indexedInodes(anyString(), anyList());
    }

    /** A fully scanned window resumes after its last key, even when nothing drifted. */
    @Test
    void inSyncWindow_resumesAfterLastScannedKey() {
        window(null, List.of(row("aaa", "W-1", null), row("bbb", "W-2", null)));
        indexed.put("aaa_1_DEFAULT", "w-1");
        indexed.put("bbb_1_DEFAULT", "w-2");
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        assertTrue(it.rows().isEmpty());
        assertEquals(new DbKey("bbb", 1, "DEFAULT"), it.resumeAfter());
        assertTrue(it.exhausted(), "a short window is the last one");
    }

    /** More drifting rows than the call may still return: cut, and resume after the last returned. */
    @Test
    void moreRowsThanRemaining_cutAndResumeAfterLastReturned() {
        window(null, List.of(row("aaa", "W-1", null), row("bbb", "W-2", null), row("ccc", "W-3", null)));
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 2);
        assertEquals(List.of("aaa", "bbb"), it.rows().stream().map(IndexDriftRow::identifier).toList());
        assertEquals(new DbKey("bbb", 1, "DEFAULT"), it.resumeAfter());
        assertFalse(it.exhausted(), "rows after the cut were not reported yet");
    }

    /** The window is read after the cursor's key. */
    @Test
    void readsAfterTheGivenKey() {
        final DbKey after = new DbKey("mmm", 1, "DEFAULT");
        window(after, List.of());
        final Iteration it = step.next(DriftSlot.WORKING, INDEX, after, DriftFilters.NONE, 1000);
        assertTrue(it.rows().isEmpty());
        assertTrue(it.exhausted());
        assertEquals(after, it.resumeAfter());
        verify(database).window(after, DriftPageStep.WINDOW);
        verify(database, never()).findByKeys(any());
    }

    /** One index request per window, whatever its size. */
    @Test
    void oneIndexRequestPerWindow() {
        window(null, List.of(row("aaa", "W-1", null), row("bbb", "W-2", null)));
        step.next(DriftSlot.WORKING, INDEX, null, DriftFilters.NONE, 1000);
        verify(index).indexedInodes(eq(INDEX), anyList());
        verify(database).window(null, DriftPageStep.WINDOW);
    }
}
