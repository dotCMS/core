package com.dotmarketing.startup.runonce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Logger;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link Task251212AddVersionColumnIndicesTable}.
 *
 * <p>To exercise the task from scratch, the tests drop the {@code index_version} column of the
 * {@code indicies} table. Dropping a column also drops its values, so the OpenSearch pointer rows
 * (tagged {@code OPENSEARCH_3X}) come back with a NULL version and look like legacy Elasticsearch
 * rows. Under OpenSearch Phase 3 that leaves the JVM with no active content index, and every later
 * test in the same suite that indexes or deletes content fails (issue #37432). The rows are
 * therefore saved before each test and written back, with their versions, after it.</p>
 */
public class Task251212AddVersionColumnIndicesTableTest {

    /** The {@code indicies} rows as they were before the current test touched the table. */
    private List<Map<String, Object>> savedIndicies;

    @BeforeClass
    public static void prepare() throws Exception {
        // Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Saves every {@code indicies} row, version included, before the test drops the column.
     *
     * @throws DotDataException if the rows cannot be read
     */
    @Before
    public void saveIndicies() throws DotDataException {
        savedIndicies = new DotConnect()
                .setSQL("SELECT index_name, index_type, index_version FROM indicies")
                .loadObjectResults();
    }

    /**
     * Puts back the {@code indicies} rows saved by {@link #saveIndicies()} and flushes the caches
     * that hold index pointers, so the next test resolves the same active indices as before.
     * The upgrade task runs first because it is idempotent and guarantees the column and the
     * {@code (index_type, index_version)} constraint exist, whatever state the test left them in.
     * Does nothing when {@link #saveIndicies()} failed, so the table is never emptied without
     * its rows to put back.
     *
     * @throws Exception if the table cannot be restored
     */
    @After
    public void restoreIndicies() throws Exception {
        // JUnit 4 runs @After even when @Before threw; with nothing saved, deleting the rows
        // would leave the table empty, which is the very state this teardown exists to prevent.
        if (savedIndicies == null) {
            return;
        }
        DbConnectionFactory.getConnection().setAutoCommit(true);
        new Task251212AddVersionColumnIndicesTable().executeUpgrade();
        new DotConnect().setSQL("DELETE FROM indicies").loadResult();
        for (final Map<String, Object> row : savedIndicies) {
            new DotConnect()
                    .setSQL("INSERT INTO indicies (index_name, index_type, index_version)"
                            + " VALUES (?, ?, ?)")
                    .addParam(row.get("index_name"))
                    .addParam(row.get("index_type"))
                    .addParam(row.get("index_version"))
                    .loadResult();
        }
        APILocator.getVersionedIndicesAPI().clearCache();
        CacheLocator.getIndiciesCache().clearCache();
    }

    private void dropColumn(final DotConnect dotConnect) {
        try {
            // Drop the new constraint first
            final String dropNewConstraintSQL = "ALTER TABLE indicies DROP CONSTRAINT IF EXISTS uq_index_type_version";
            dotConnect.executeStatement(dropNewConstraintSQL);

            // Drop the column
            final String dropColumnSQL = "ALTER TABLE indicies DROP COLUMN IF EXISTS index_version";
            dotConnect.executeStatement(dropColumnSQL);
        } catch (Exception e) {
            Logger.error(Task251212AddVersionColumnIndicesTableTest.class,
                "Failed removing index_version column or constraint. Maybe it didn't exist?");
        }
    }

    private void addOldConstraintBack(final DotConnect dotConnect) {
        try {
            final String addConstraintSQL = "ALTER TABLE indicies ADD CONSTRAINT indicies_index_type_key UNIQUE (index_type)";
            dotConnect.executeStatement(addConstraintSQL);
        } catch (Exception e) {
            Logger.error(Task251212AddVersionColumnIndicesTableTest.class,
                "Failed adding old constraint back. Maybe it already exists?");
        }
    }

    private boolean columnExists() throws SQLException {
        return new DotDatabaseMetaData().hasColumn("indicies", "index_version");
    }

    /**
     * Test scenario: Database does NOT have the index_version column
     * Expected Results:
     * - forceRun() should return true (indicating the task needs to run)
     * - After executeUpgrade(), the column should exist
     * - forceRun() should then return false (indicating the task no longer needs to run)
     *
     * @throws DotDataException
     * @throws SQLException
     */
    @Test
    public void test_UpgradeTask_WhenColumnDoesNotExist_ShouldAddColumn() throws DotDataException, SQLException {
        final DotConnect dotConnect = new DotConnect();
        Logger.debug(this, "Testing task when index_version column does not exist");

        try {
            DbConnectionFactory.getConnection().setAutoCommit(true);
        } catch (SQLException e) {
            throw new DotDataException(e.getMessage(), e);
        }

        // Ensure column doesn't exist by dropping it
        dropColumn(dotConnect);
        addOldConstraintBack(dotConnect);

        // Verify column doesn't exist
        assertFalse("Column should not exist before test", columnExists());

        final Task251212AddVersionColumnIndicesTable task = new Task251212AddVersionColumnIndicesTable();

        // Test 1: forceRun should return true when column doesn't exist
        assertTrue("forceRun() should return true when column doesn't exist", task.forceRun());

        // Execute the upgrade
        task.executeUpgrade();

        // Test 2: Column should now exist
        assertTrue("Column should exist after upgrade", columnExists());

        // Test 3: forceRun should return false when column exists
        assertFalse("forceRun() should return false when column exists", task.forceRun());

        // Verify the constraint was also created
        dotConnect.setSQL("SELECT constraint_name FROM information_schema.table_constraints " +
                         "WHERE table_name = 'indicies' AND constraint_name = 'uq_index_type_version'");
        assertTrue("Unique constraint should exist", !dotConnect.loadObjectResults().isEmpty());
    }

    /**
     * Test scenario: Database ALREADY has the index_version column
     * Expected Results:
     * - forceRun() should return false (indicating the task doesn't need to run)
     * - executeUpgrade() should not cause any errors
     * - Column should still exist after executeUpgrade()
     * - forceRun() should still return false
     *
     * @throws DotDataException
     * @throws SQLException
     */
    @Test
    public void test_UpgradeTask_WhenColumnExists_ShouldNotCreateAnything() throws DotDataException, SQLException {
        final DotConnect dotConnect = new DotConnect();
        Logger.debug(this, "Testing task when index_version column already exists");

        try {
            DbConnectionFactory.getConnection().setAutoCommit(true);
        } catch (SQLException e) {
            throw new DotDataException(e.getMessage(), e);
        }

        final Task251212AddVersionColumnIndicesTable task = new Task251212AddVersionColumnIndicesTable();

        // Ensure the column exists by running the upgrade task first
        if (!columnExists()) {
            dropColumn(dotConnect);
            addOldConstraintBack(dotConnect);
            task.executeUpgrade();
        }

        // Verify column exists before test
        assertTrue("Column should exist before test", columnExists());

        // Test 1: forceRun should return false when the column already exists
        assertFalse("forceRun() should return false when column already exists", task.forceRun());

        // Execute the upgrade again (should be idempotent)
        task.executeUpgrade();

        // Test 2: Column should still exist
        assertTrue("Column should still exist after running upgrade again", columnExists());

        // Test 3: forceRun should still return false
        assertFalse("forceRun() should still return false after running upgrade again", task.forceRun());
    }

    /**
     * Test scenario: Task should be idempotent - running multiple times shouldn't cause errors
     * Expected: Multiple executions should not cause constraint conflicts
     */
    @Test
    public void test_UpgradeTask_IdempotentExecution_ShouldNotCauseErrors() throws DotDataException, SQLException {
        final DotConnect dotConnect = new DotConnect();
        Logger.debug(this, "Testing task idempotency");

        try {
            DbConnectionFactory.getConnection().setAutoCommit(true);
        } catch (SQLException e) {
            throw new DotDataException(e.getMessage(), e);
        }

        final Task251212AddVersionColumnIndicesTable task = new Task251212AddVersionColumnIndicesTable();

        // Ensure we start clean
        dropColumn(dotConnect);
        addOldConstraintBack(dotConnect);

        // Execute the task multiple times
        task.executeUpgrade();
        task.executeUpgrade(); // Should not throw exception
        task.executeUpgrade(); // Should not throw exception

        // Verify column still exists and constraint is properly set
        assertTrue("Column should exist after multiple executions", columnExists());
        assertFalse("forceRun should return false after multiple executions", task.forceRun());

        // Verify the constraint exists exactly once
        dotConnect.setSQL("SELECT COUNT(*) as count FROM information_schema.table_constraints " +
                         "WHERE table_name = 'indicies' AND constraint_name = 'uq_index_type_version'");
        List<Map<String, Object>> results = dotConnect.loadObjectResults();
        assertEquals("Should have exactly one constraint", 1,
            Integer.parseInt(results.get(0).get("count").toString()));
    }
}