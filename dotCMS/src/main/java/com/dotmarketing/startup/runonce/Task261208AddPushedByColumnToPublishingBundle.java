package com.dotmarketing.startup.runonce;

import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.startup.StartupTask;
import com.dotmarketing.util.Logger;

import java.sql.SQLException;

/**
 * Adds the nullable {@code pushed_by} column to {@code publishing_bundle}: the user id of who last
 * pushed or retried a bundle, shown as "Pushed by" in the Publishing Queue. It has the type of
 * {@code owner} but no foreign key, so deleting a user needs no clean-up, and existing bundles keep
 * no value, since who pushed them was never recorded. Older versions ignore the column, so rolling
 * back is safe.
 *
 * @since Dec 8th, 2026
 */
public class Task261208AddPushedByColumnToPublishingBundle implements StartupTask {

    private static final String TABLE = "publishing_bundle";
    private static final String COLUMN = "pushed_by";

    /**
     * Runs while the column is missing.
     *
     * @return {@code true} when {@code publishing_bundle.pushed_by} does not exist yet
     */
    @Override
    public boolean forceRun() {
        try {
            return !new DotDatabaseMetaData().hasColumn(TABLE, COLUMN);
        } catch (final SQLException e) {
            Logger.warnAndDebug(this.getClass(), "Could not tell whether " + TABLE + "." + COLUMN
                    + " exists; running the task", e);
            return true;
        }
    }

    /**
     * Adds the column; does nothing when it already exists.
     *
     * @throws DotDataException if the column cannot be added
     */
    @Override
    public void executeUpgrade() throws DotDataException, DotRuntimeException {
        try {
            new DotConnect().executeStatement(
                    "ALTER TABLE " + TABLE + " ADD COLUMN IF NOT EXISTS " + COLUMN + " varchar(100)"); // nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2 -- fully hardcoded DDL, TABLE and COLUMN are constants, no user input
        } catch (final SQLException e) {
            throw new DotDataException("Could not add " + TABLE + "." + COLUMN + ": " + e.getMessage(), e);
        }
    }
}
