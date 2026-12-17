package com.dotcms.content.index.migration.drift;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.IntegrationTestBase;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Journal;
import com.dotcms.content.index.migration.drift.IndexDriftRow.Status;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueFactory;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import java.util.List;
import java.util.UUID;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * The journal annotation against real {@code dist_reindex_journal} rows: a row waiting at a base
 * priority, one being retried with a recorded cause, one parked, none at all, and a parked row next
 * to a fresh one. Each identifier is a random UUID with no content behind it.
 *
 * <p>The rows are written and read in one transaction, so they are not visible to the reindex worker
 * until after the annotation has read them. Pausing the worker is not enough: the pause is a request,
 * and a queue write elsewhere in the same JVM clears the pause marker and wakes the worker, which then
 * indexes and deletes the rows before the test reads them.</p>
 */
public class JournalAnnotationIntegrationTest extends IntegrationTestBase {

    private static final String QUEUED = UUID.randomUUID().toString();
    private static final String RETRYING = UUID.randomUUID().toString();
    private static final String PARKED = UUID.randomUUID().toString();
    private static final String NONE = UUID.randomUUID().toString();
    private static final String PARKED_AND_FRESH = UUID.randomUUID().toString();
    private static final List<String> ALL = List.of(QUEUED, RETRYING, PARKED, NONE, PARKED_AND_FRESH);

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /** Removes the rows once the worker may have seen them (they commit with the test's transaction). */
    @AfterClass
    public static void cleanup() throws Exception {
        LocalTransaction.wrap(() -> {
            for (final String identifier : ALL) {
                new DotConnect().setSQL("DELETE FROM dist_reindex_journal WHERE ident_to_index = ?")
                        .addParam(identifier).loadResult();
            }
        });
    }

    /**
     * Inserts one journal row.
     *
     * @param identifier the identifier the row queues
     * @param priority   the row's priority, which decides whether it is queued, retrying or parked
     * @param indexVal   the recorded failure cause, or {@code null} for a row that has not failed
     * @throws DotDataException if the insert fails
     */
    private static void insert(final String identifier, final int priority, final String indexVal)
            throws DotDataException {
        new DotConnect().setSQL("INSERT INTO dist_reindex_journal"
                        + " (inode_to_index, ident_to_index, priority, index_val, dist_action)"
                        + " VALUES (?, ?, ?, ?, 1)")
                .addParam(identifier).addParam(identifier).addParam(priority).addParam(indexVal)
                .loadResult();
    }

    private static IndexDriftRow missing(final String identifier) {
        return new IndexDriftRow(identifier, 1L, "DEFAULT", null, "W", null, Status.MISSING, null, null);
    }

    /** Each identifier gets the state its queue rows give it, with the deciding row's cause. */
    @Test
    public void realRows_classified() throws Exception {
        final List<IndexDriftRow> rows = LocalTransaction.wrapReturn(() -> {
            insert(QUEUED, 100, null);
            insert(RETRYING, 101, "mapping error on field x");
            insert(PARKED, 401, "gave up after retries");
            insert(PARKED_AND_FRESH, 405, "parked cause");
            insert(PARKED_AND_FRESH, 100, null);
            return new JournalAnnotation(new PostgresDriftDatabase()).annotate(
                    ALL.stream().map(JournalAnnotationIntegrationTest::missing).toList());
        });

        assertEquals(Journal.QUEUED, rows.get(0).journal());
        assertNull(rows.get(0).journalReason());
        assertEquals(Journal.RETRYING, rows.get(1).journal());
        assertEquals("mapping error on field x", rows.get(1).journalReason());
        assertEquals(Journal.PARKED, rows.get(2).journal());
        assertEquals("gave up after retries", rows.get(2).journalReason());
        assertEquals(Journal.NONE, rows.get(3).journal());
        assertNull(rows.get(3).journalReason());
        assertEquals(Journal.PARKED, rows.get(4).journal());
        assertEquals("parked cause", rows.get(4).journalReason());
    }

    /** The statement uses the queue's own failed-records predicate, not a copy of its ranges. */
    @Test
    public void statement_reusesFailedPredicate() {
        assertTrue(PostgresDriftDatabase.journalSql(3).contains(ReindexQueueFactory.FAILED_PREDICATE));
    }
}
