package com.dotmarketing.startup.runonce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.exception.DotDataException;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Verifies that {@link Task261208AddPushedByColumnToPublishingBundle} adds the nullable
 * {@code publishing_bundle.pushed_by varchar(100)} column that records who last pushed or retried
 * a bundle (#38074), and that running it again does nothing.
 */
public class Task261208AddPushedByColumnToPublishingBundleTest {

    private static final String TABLE = "publishing_bundle";
    private static final String COLUMN = "pushed_by";

    /**
     * Starts the dotCMS services the startup task needs.
     */
    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Leaves the column in place, the state a current schema has, even if a test failed halfway
     * through: every bundle insert writes it.
     */
    @AfterClass
    public static void restoreColumn() throws Exception {
        new Task261208AddPushedByColumnToPublishingBundle().executeUpgrade();
    }

    /**
     * Method to Test: {@link Task261208AddPushedByColumnToPublishingBundle#executeUpgrade()}
     * Given: a database without {@code publishing_bundle.pushed_by}
     * When:  the task runs
     * Should: add it as a nullable {@code varchar(100)}, and no longer ask to run.
     */
    @Test
    public void test_executeUpgrade_addsNullablePushedByColumn() throws Exception {
        dropColumn();
        final Task261208AddPushedByColumnToPublishingBundle task =
                new Task261208AddPushedByColumnToPublishingBundle();
        assertFalse(new DotDatabaseMetaData().hasColumn(TABLE, COLUMN));
        assertTrue("the task must run while the column is missing", task.forceRun());

        task.executeUpgrade();

        assertTrue(new DotDatabaseMetaData().hasColumn(TABLE, COLUMN));
        final Map<String, Object> info = columnInfo();
        assertEquals("character varying", info.get("data_type"));
        assertEquals("100", String.valueOf(info.get("character_maximum_length")));
        assertEquals("existing and older rows have no pusher", "YES", info.get("is_nullable"));
        assertFalse("the task must not run again once the column exists", task.forceRun());
    }

    /**
     * Method to Test: {@link Task261208AddPushedByColumnToPublishingBundle#executeUpgrade()}
     * Given: a database that already has the column
     * When:  the task runs again
     * Should: not fail.
     */
    @Test
    public void test_executeUpgrade_twice_doesNotFail() throws Exception {
        dropColumn();
        final Task261208AddPushedByColumnToPublishingBundle task =
                new Task261208AddPushedByColumnToPublishingBundle();

        task.executeUpgrade();
        task.executeUpgrade();

        assertTrue(new DotDatabaseMetaData().hasColumn(TABLE, COLUMN));
    }

    /**
     * Removes the column, so the task has something to do.
     */
    private static void dropColumn() throws SQLException {
        new DotConnect().executeStatement("ALTER TABLE " + TABLE + " DROP COLUMN IF EXISTS " + COLUMN);
    }

    /**
     * The type, length and nullability of the column, from {@code information_schema}.
     *
     * @return the column's row
     */
    private static Map<String, Object> columnInfo() throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT data_type, character_maximum_length, is_nullable "
                        + "FROM information_schema.columns WHERE table_name = ? AND column_name = ?")
                .addParam(TABLE)
                .addParam(COLUMN)
                .loadObjectResults();
        assertEquals(1, rows.size());
        return rows.get(0);
    }
}
