package com.dotcms.content.index.migration.drift;

import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.util.Logger;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The drift transaction on PostgreSQL. Its first statements are, in order:
 * {@code SET TRANSACTION READ ONLY}; {@code pg_try_advisory_xact_lock(DRIFT_LOCK_CLASS, DRIFT_LOCK_ID)},
 * whose {@code false} means another call runs; a read of {@code idle_in_transaction_session_timeout},
 * which shortens the deadline and the statement limit; and the transaction-local
 * {@code statement_timeout}, set to that shortened limit, and {@code application_name}. The lock is released by PostgreSQL on commit, rollback or a lost connection, so
 * nothing is left on a pooled connection.
 */
public class PostgresDriftTransaction implements DriftTransaction {

    /** First key of the drift advisory lock: a key space of its own. */
    public static final int DRIFT_LOCK_CLASS = 38752;

    /** Second key of the drift advisory lock. */
    public static final int DRIFT_LOCK_ID = 1;

    /** The {@code application_name} a drift transaction shows in {@code pg_stat_activity}. */
    public static final String APPLICATION_NAME = "dotcms-index-drift";

    static final String READ_ONLY_SQL = "SET TRANSACTION READ ONLY";
    static final String TRY_LOCK_SQL = "SELECT pg_try_advisory_xact_lock(?, ?) AS locked";
    static final String SESSION_SQL = "SELECT set_config('statement_timeout', ?, true),"
            + " set_config('application_name', ?, true)";
    static final String IDLE_TIMEOUT_SQL = "SELECT (EXTRACT(EPOCH FROM"
            + " current_setting('idle_in_transaction_session_timeout')::interval) * 1000)::bigint AS millis";

    @Override
    public <T> T run(final DriftLimits limits, final Function<DriftLimits, T> walk) {
        try {
            return LocalTransaction.wrapReturn(() -> {
                new DotConnect().executeStatement(READ_ONLY_SQL);
                if (!tryLock()) {
                    throw DriftCallGuard.busy();
                }
                // Shorten the limits first, so PostgreSQL enforces the same statement limit the walk
                // was given.
                final DriftLimits effective = limits.withinIdleTimeout(idleInTransactionTimeout());
                new DotConnect().setSQL(SESSION_SQL)
                        .addParam(effective.statementTimeout().toMillis() + "ms")
                        .addParam(APPLICATION_NAME)
                        .loadObjectResults();
                return walk.apply(effective);
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            Logger.warn(PostgresDriftTransaction.class,
                    "The drift transaction failed: " + e.getMessage(), e);
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "The database could not run the drift report; try again later.", e);
        }
    }

    /** Takes the cluster-wide drift lock for this transaction, without waiting. */
    private static boolean tryLock() throws Exception {
        final List<Map<String, Object>> rows = new DotConnect().setSQL(TRY_LOCK_SQL)
                .addParam(DRIFT_LOCK_CLASS)
                .addParam(DRIFT_LOCK_ID)
                .loadObjectResults();
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0).get("locked"));
    }

    /** The session's idle-in-transaction timeout; zero when it is disabled. */
    private static Duration idleInTransactionTimeout() throws Exception {
        final List<Map<String, Object>> rows = new DotConnect().setSQL(IDLE_TIMEOUT_SQL).loadObjectResults();
        final Object millis = rows.isEmpty() ? null : rows.get(0).get("millis");
        return millis instanceof Number n ? Duration.ofMillis(n.longValue()) : Duration.ZERO;
    }
}
