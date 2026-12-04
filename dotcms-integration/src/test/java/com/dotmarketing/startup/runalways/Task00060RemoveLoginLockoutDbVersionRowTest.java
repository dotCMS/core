package com.dotmarketing.startup.runalways;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.util.Config;
import java.util.Date;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Tests {@link Task00060RemoveLoginLockoutDbVersionRow}, the run-always task that removes the
 * {@code db_version} row 261104 recorded by LTS 25.07.10 v28 and v29.
 */
public class Task00060RemoveLoginLockoutDbVersionRowTest {

    private static final int LOGIN_LOCKOUT = Task00060RemoveLoginLockoutDbVersionRow.LOGIN_LOCKOUT_TASK_ID;
    private static final int LATER_RELEASE = LOGIN_LOCKOUT + 1;

    private static int originalDbVersion;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        originalDbVersion = Config.DB_VERSION;
    }

    @Before
    public void cleanRows() {
        deleteRow(LOGIN_LOCKOUT);
        deleteRow(LATER_RELEASE);
    }

    @AfterClass
    public static void restore() {
        deleteRow(LOGIN_LOCKOUT);
        deleteRow(LATER_RELEASE);
        Config.DB_VERSION = originalDbVersion;
    }

    /**
     * Given a database whose highest version is the login lockout row, as after LTS v28 or v29,
     * When the task runs,
     * Then the row is removed and the version held in memory goes back to the highest one left.
     */
    @Test
    public void removesTheRowWhenNothingLaterIsRecorded() throws Exception {
        final int highestKept = highestVersion();
        insertRow(LOGIN_LOCKOUT);
        final Task00060RemoveLoginLockoutDbVersionRow task = new Task00060RemoveLoginLockoutDbVersionRow();

        assertTrue(task.forceRun());
        task.executeUpgrade();

        assertEquals(0, count(LOGIN_LOCKOUT));
        assertEquals(highestKept, Config.DB_VERSION);
        assertFalse("the task must be a no-op once the row is gone", task.forceRun());
    }

    /**
     * Given a database that already recorded a later version, so it has started a later release,
     * When the task is asked whether it must run,
     * Then it does not, and the row stays.
     */
    @Test
    public void leavesTheRowWhenALaterVersionIsRecorded() throws Exception {
        insertRow(LOGIN_LOCKOUT);
        insertRow(LATER_RELEASE);
        final Task00060RemoveLoginLockoutDbVersionRow task = new Task00060RemoveLoginLockoutDbVersionRow();

        assertFalse(task.forceRun());
        task.executeUpgrade();

        assertEquals(1, count(LOGIN_LOCKOUT));
    }

    /**
     * Given a database without the row,
     * When the task is asked whether it must run,
     * Then it does not.
     */
    @Test
    public void doesNothingWithoutTheRow() {
        assertFalse(new Task00060RemoveLoginLockoutDbVersionRow().forceRun());
    }

    private static int highestVersion() throws Exception {
        return new DotConnect().setSQL("SELECT max(db_version) AS test FROM db_version").getInt("test");
    }

    private static int count(final int version) throws Exception {
        return new DotConnect().setSQL("SELECT count(*) AS total FROM db_version WHERE db_version = ?")
                .addParam(version).getInt("total");
    }

    private static void insertRow(final int version) throws Exception {
        new DotConnect().setSQL("INSERT INTO db_version (db_version, date_update) VALUES (?, ?)")
                .addParam(version).addParam(new Date()).loadResult();
    }

    private static void deleteRow(final int version) {
        try {
            new DotConnect().setSQL("DELETE FROM db_version WHERE db_version = ?").addParam(version).loadResult();
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
