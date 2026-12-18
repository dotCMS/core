package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.migration.drift.DriftDatabase.JournalRow;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Journal;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import com.dotcms.content.index.migration.drift.JournalAnnotation.Classification;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * A drifting row says what the reindex queue knows about its identifier. These tests pin the
 * classification (parked over retrying over queued, none when there is no row, the deciding row's
 * cause) and prove the annotation reads the queue once per batch, never per row, and not at all for
 * an empty batch.
 */
class JournalAnnotationTest {

    private static JournalRow row(final int priority, final String reason, final boolean failed) {
        return new JournalRow("abc", priority, reason, failed);
    }

    private static IndexDriftRow missing(final String identifier, final long lang) {
        return new IndexDriftRow(identifier, lang, "DEFAULT", null, "W", null, Status.MISSING, null, null);
    }

    /** No queue row: none. */
    @Test
    void noRows_none() {
        assertEquals(new Classification(Journal.NONE, null), JournalAnnotation.classify(List.of()));
    }

    /** A row at a base priority, waiting its turn: queued, with no cause. */
    @Test
    void baseRow_queued() {
        assertEquals(new Classification(Journal.QUEUED, null),
                JournalAnnotation.classify(List.of(row(100, null, false))));
    }

    /** A row that failed and is being retried: retrying, with its cause. */
    @Test
    void failedRow_retrying_withReason() {
        assertEquals(new Classification(Journal.RETRYING, "mapping error"),
                JournalAnnotation.classify(List.of(row(101, "mapping error", true))));
    }

    /** A row past its retries: parked, with its cause. */
    @Test
    void parkedRow_parked_withReason() {
        assertEquals(new Classification(Journal.PARKED, "gave up"),
                JournalAnnotation.classify(List.of(row(401, "gave up", true))));
    }

    /** A parked row and a fresh one from a new save: parked wins, with the parked row's cause. */
    @Test
    void parkedAndFresh_parkedWins() {
        assertEquals(new Classification(Journal.PARKED, "gave up"),
                JournalAnnotation.classify(List.of(row(100, null, false), row(405, "gave up", true))));
    }

    /** A retrying row and a fresh one: retrying wins, with the retrying row's cause. */
    @Test
    void retryingAndFresh_retryingWins() {
        assertEquals(new Classification(Journal.RETRYING, "timeout"),
                JournalAnnotation.classify(List.of(row(300, null, false), row(302, "timeout", true))));
    }

    /** A queued row has no cause even when index_val holds something. */
    @Test
    void queuedRow_neverCarriesReason() {
        assertNull(JournalAnnotation.classify(List.of(row(0, "stale text", false))).reason());
    }

    /**
     * One statement for the whole batch, over its distinct identifiers; every language of an
     * identifier gets the identifier's state, and the rows keep their order.
     */
    @Test
    void annotate_oneStatementPerBatch() {
        final DriftDatabase database = mock(DriftDatabase.class);
        when(database.journal(any())).thenReturn(List.of(
                new JournalRow("aaa", 401, "gave up", true),
                new JournalRow("bbb", 100, null, false)));
        final List<IndexDriftRow> annotated = new JournalAnnotation(database).annotate(List.of(
                missing("aaa", 1), missing("bbb", 1), missing("aaa", 2), missing("ccc", 1)));

        final ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(database, times(1)).journal(ids.capture());
        assertEquals(3, ids.getValue().size());
        assertTrue(ids.getValue().containsAll(List.of("aaa", "bbb", "ccc")));

        assertEquals(List.of("aaa", "bbb", "aaa", "ccc"),
                annotated.stream().map(IndexDriftRow::identifier).toList());
        assertEquals(List.of(Journal.PARKED, Journal.QUEUED, Journal.PARKED, Journal.NONE),
                annotated.stream().map(IndexDriftRow::journal).toList());
        assertEquals("gave up", annotated.get(2).journalReason());
        assertNull(annotated.get(1).journalReason());
    }

    /** An empty batch reads nothing. */
    @Test
    void annotate_emptyBatch_noStatement() {
        final DriftDatabase database = mock(DriftDatabase.class);
        assertTrue(new JournalAnnotation(database).annotate(List.of()).isEmpty());
        verify(database, never()).journal(any());
    }

    /** A document without an identifier has nothing to look up: none, and it is not queried for. */
    @Test
    void annotate_rowWithoutIdentifier_none() {
        final DriftDatabase database = mock(DriftDatabase.class);
        final IndexDriftRow orphan =
                new IndexDriftRow(null, null, null, "raw", null, "i", Status.EXTRA, null, null);
        final List<IndexDriftRow> annotated = new JournalAnnotation(database).annotate(List.of(orphan));
        assertEquals(Journal.NONE, annotated.get(0).journal());
        verify(database, never()).journal(any());
    }
}
