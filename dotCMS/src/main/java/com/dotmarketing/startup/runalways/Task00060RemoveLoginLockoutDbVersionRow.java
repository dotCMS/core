package com.dotmarketing.startup.runalways;

import com.dotcms.business.WrapInTransaction;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;

/**
 * Removes the {@code db_version} row {@value #LOGIN_LOCKOUT_TASK_ID} that LTS 25.07.10 v28 and v29
 * recorded when they ran {@code Task261104CreateLoginLockoutTable} as a run-once task.
 * <p>
 * A run-once task only runs when its id is above the highest {@code db_version}. That row raised the
 * highest version of every LTS database from 250113 to 261104, so the first Evergreen start skipped
 * every run-once task numbered in between, and never recorded them. The task now lives in
 * {@link com.dotmarketing.util.TaskLocatorUtil#getBackportedUpgradeTaskClasses()}, which leaves
 * {@code db_version} alone; this task cleans up the databases that already hold the row.
 * <p>
 * It runs on every start, because a run-once task would be skipped by the same gate it repairs, and
 * it does nothing unless the row is there. A database that already holds a version above
 * {@value #LOGIN_LOCKOUT_TASK_ID}, which means it has started a later release, is left alone: for it
 * the row is a real record.
 */
public class Task00060RemoveLoginLockoutDbVersionRow implements StartupTask {

    static final int LOGIN_LOCKOUT_TASK_ID = 261104;

    private static final String ROW_CONDITION = " FROM db_version WHERE db_version = ?"
            + " AND NOT EXISTS (SELECT 1 FROM db_version WHERE db_version > ?)";

    private static final String COUNT_ROW = "SELECT count(*) AS total" + ROW_CONDITION;

    private static final String DELETE_ROW = "DELETE" + ROW_CONDITION;

    private static final String MAX_VERSION = "SELECT max(db_version) AS test FROM db_version";

    @Override
    public boolean forceRun() {
        try {
            return new DotConnect().setSQL(COUNT_ROW)
                    .addParam(LOGIN_LOCKOUT_TASK_ID)
                    .addParam(LOGIN_LOCKOUT_TASK_ID)
                    .getInt("total") > 0;
        } catch (final Exception e) {
            Logger.warn(this, "Could not check the db_version table for the login lockout row: "
                    + e.getMessage());
            return false;
        }
    }

    @Override
    @WrapInTransaction
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        new DotConnect().setSQL(DELETE_ROW)
                .addParam(LOGIN_LOCKOUT_TASK_ID)
                .addParam(LOGIN_LOCKOUT_TASK_ID)
                .loadResult();
        // The version was read before the startup tasks ran, so it still counts the removed row.
        Config.DB_VERSION = new DotConnect().setSQL(MAX_VERSION).getInt("test");
        Logger.info(this, "Removed db_version " + LOGIN_LOCKOUT_TASK_ID
                + ", recorded by an earlier LTS release; database version is now " + Config.DB_VERSION);
    }
}
