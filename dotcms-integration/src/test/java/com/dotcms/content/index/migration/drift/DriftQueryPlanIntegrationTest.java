package com.dotcms.content.index.migration.drift;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.IntegrationTestBase;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * A drift statement must never scan {@code contentlet_version_info} from end to end: on a
 * production table that is the load the report is forbidden to put on the database (SC-004).
 *
 * <p>Each statement exactly as {@link PostgresDriftDatabase} runs it is {@code EXPLAIN}ed with
 * sequential scans disabled for the transaction. A small test table would otherwise make the planner
 * prefer a sequential scan even when an index path exists; with them disabled, a {@code Seq Scan} in
 * the plan means no index path exists at all. The queue lookup is checked the same way against
 * {@code dist_reindex_journal}, which a busy reindex can fill.</p>
 */
public class DriftQueryPlanIntegrationTest extends IntegrationTestBase {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /** Runs EXPLAIN on the statement with the given parameters and returns the plan text. */
    private static String explain(final String sql, final Object... params) throws Exception {
        return LocalTransaction.wrapReturn(() -> {
            new DotConnect().executeStatement("SET LOCAL enable_seqscan = off");
            final DotConnect dc = new DotConnect().setSQL("EXPLAIN " + sql);
            for (final Object p : params) {
                dc.addObject(p);
            }
            final List<Map<String, Object>> plan = dc.loadObjectResults();
            // DotConnect adds its own keys (rownumber, oddoreven) to every row: keep only the plan line.
            return plan.stream().map(r -> r.entrySet().stream()
                            .filter(e -> !"rownumber".equals(e.getKey()) && !"oddoreven".equals(e.getKey()))
                            .map(e -> String.valueOf(e.getValue()))
                            .collect(Collectors.joining(" ")))
                    .collect(Collectors.joining("\n"));
        });
    }

    private static void assertNoFullScan(final String plan) {
        assertFalse("sequential scan on contentlet_version_info:\n" + plan,
                plan.contains("Seq Scan on contentlet_version_info"));
        assertTrue("the plan must read contentlet_version_info:\n" + plan,
                plan.contains("contentlet_version_info"));
    }

    /**
     * A window reads {@code identifier} once per row it returns, never by walking the identifier
     * index alongside it. A merge join walks that index from its start up to the window's key, so its
     * cost grows with the cursor's position: on 300,000 rows a window took 31 ms at the start and
     * 1,650 ms near the end.
     */
    private static void assertPerRowIdentifierLookup(final String plan) {
        assertFalse("a merge join makes the window's cost grow with the cursor's position:\n" + plan,
                plan.contains("Merge"));
        assertTrue("identifier must be read once per window row:\n" + plan,
                plan.contains("SubPlan"));
    }

    /** The first window of a walk reads the table in primary key order through its index. */
    @Test
    public void firstWindow_usesPrimaryKey() throws Exception {
        final String plan = explain(PostgresDriftDatabase.WINDOW_FROM_START_SQL, DriftPageStep.WINDOW);
        assertNoFullScan(plan);
        assertPerRowIdentifierLookup(plan);
    }

    /** A later window starts from the cursor's key through the primary key index. */
    @Test
    public void nextWindow_usesPrimaryKey() throws Exception {
        final String plan = explain(PostgresDriftDatabase.WINDOW_AFTER_SQL,
                "SYSTEM_HOST", 1L, "DEFAULT", DriftPageStep.WINDOW);
        assertNoFullScan(plan);
        assertPerRowIdentifierLookup(plan);
    }

    /** The reverse lookup finds rows by primary key. */
    @Test
    public void reverseLookup_usesPrimaryKey() throws Exception {
        assertNoFullScan(explain(PostgresDriftDatabase.byKeysSql(3),
                "SYSTEM_HOST", 1L, "DEFAULT",
                "aaaaaaaa-0000-4000-8000-000000000001", 1L, "DEFAULT",
                "bbbbbbbb-0000-4000-8000-000000000002", 2L, "my_variant"));
    }

    /**
     * The queue lookup of a page reads {@code dist_reindex_journal} through its {@code ident_to_index}
     * index, never by scanning the queue.
     */
    @Test
    public void journalLookup_usesIdentifierIndex() throws Exception {
        final String plan = explain(PostgresDriftDatabase.journalSql(2),
                "aaaaaaaa-0000-4000-8000-000000000001", "bbbbbbbb-0000-4000-8000-000000000002");
        assertFalse("sequential scan on dist_reindex_journal:\n" + plan,
                plan.contains("Seq Scan on dist_reindex_journal"));
        assertTrue("the plan must read dist_reindex_journal:\n" + plan,
                plan.contains("dist_reindex_journal"));
    }
}
