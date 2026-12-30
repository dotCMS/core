package com.dotcms.content.index.migration.drift;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.dotcms.IntegrationTestBase;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * The cluster half of the drift guard lives in PostgreSQL: a transaction-scoped advisory lock taken
 * inside one read-only transaction. These tests prove against a real database that the lock is
 * accepted in a read-only transaction and held for the whole call, that a call finding it held runs
 * nothing, that the session is tagged and time-limited, that the transaction cannot write, and that
 * the lock disappears with the transaction whether it commits or rolls back.
 *
 * <p>A second node is played by a second connection taken straight from the pool.</p>
 */
public class DriftDatabaseGuardIntegrationTest extends IntegrationTestBase {

    private static final DriftLimits LIMITS =
            new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    private static Connection otherNode() throws Exception {
        return DbConnectionFactory.getDataSource().getConnection();
    }

    /** Whether another connection could take the drift lock right now (and gives it back at once). */
    private static boolean lockFreeFromOtherNode() throws Exception {
        try (Connection other = otherNode();
                PreparedStatement ps = other.prepareStatement("SELECT pg_try_advisory_lock(?, ?)")) {
            ps.setInt(1, PostgresDriftTransaction.DRIFT_LOCK_CLASS);
            ps.setInt(2, PostgresDriftTransaction.DRIFT_LOCK_ID);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                final boolean got = rs.getBoolean(1);
                if (got) {
                    try (PreparedStatement unlock = other.prepareStatement(
                            "SELECT pg_advisory_unlock(?, ?)")) {
                        unlock.setInt(1, PostgresDriftTransaction.DRIFT_LOCK_CLASS);
                        unlock.setInt(2, PostgresDriftTransaction.DRIFT_LOCK_ID);
                        unlock.executeQuery().close();
                    }
                }
                return got;
            }
        }
    }

    /** The messages of every cause, so a test can look for PostgreSQL's own wording. */
    private static String causes(final Throwable e) {
        final StringBuilder all = new StringBuilder();
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
            all.append(' ').append(t.getMessage());
        }
        return all.toString();
    }

    /**
     * The single value of a one-column query. Read by its alias, because DotConnect adds its own keys
     * ({@code rownumber}, {@code oddoreven}) to every row.
     */
    private static String scalar(final String sql) throws DotDataException {
        return String.valueOf(new DotConnect().setSQL("SELECT (" + sql + ") AS v")
                .loadObjectResults().get(0).get("v"));
    }

    /**
     * The lock is accepted inside a read-only transaction and still held after several statements
     * (research R3; if PostgreSQL ever rejected it, this test is where it shows).
     */
    @Test
    public void lockInReadOnlyTransaction_heldAcrossStatements() {
        final Boolean held = new PostgresDriftTransaction().run(LIMITS, limits -> {
            try {
                assertEquals("on", scalar("SELECT current_setting('transaction_read_only')"));
                scalar("SELECT count(*) FROM language");
                scalar("SELECT 1");
                return !lockFreeFromOtherNode();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertTrue("another connection must not get the lock while the call runs", held);
    }

    /** Another node holds the lock: 429 and the walk never runs. */
    @Test
    public void lockHeldElsewhere_busy_walkNotRun() throws Exception {
        try (Connection other = otherNode()) {
            other.setAutoCommit(false);
            try (PreparedStatement ps = other.prepareStatement("SELECT pg_advisory_xact_lock(?, ?)")) {
                ps.setInt(1, PostgresDriftTransaction.DRIFT_LOCK_CLASS);
                ps.setInt(2, PostgresDriftTransaction.DRIFT_LOCK_ID);
                ps.executeQuery().close();
            }
            final AtomicBoolean walked = new AtomicBoolean();
            final DriftException e = assertThrows(DriftException.class,
                    () -> new PostgresDriftTransaction().run(LIMITS, limits -> {
                        walked.set(true);
                        return null;
                    }));
            assertEquals(DriftException.Kind.BUSY, e.kind());
            assertFalse(walked.get());
            other.rollback();
        }
    }

    /** The call is visible in pg_stat_activity under its own name, once. */
    @Test
    public void applicationName_visible() {
        final String count = new PostgresDriftTransaction().run(LIMITS, limits -> {
            try {
                return scalar("SELECT count(*) FROM pg_stat_activity WHERE application_name = '"
                        + PostgresDriftTransaction.APPLICATION_NAME + "'");
            } catch (DotDataException e) {
                throw new IllegalStateException(e);
            }
        });
        assertEquals("1", count);
    }

    /** The statement limit is set for the transaction and a slower statement is cancelled. */
    @Test
    public void statementTimeout_applied() {
        final DriftLimits tight =
                new DriftLimits(Duration.ofSeconds(10), Duration.ofMillis(300), Duration.ofSeconds(5));
        final String[] outcome = new String[2];
        new PostgresDriftTransaction().run(tight, limits -> {
            try {
                outcome[0] = scalar("SELECT current_setting('statement_timeout')");
                scalar("SELECT pg_sleep(2)");
                outcome[1] = "the slow statement completed";
            } catch (DotDataException e) {
                outcome[1] = String.valueOf(e.getMessage()) + " " + causes(e);
            }
            return null;
        });
        assertEquals("300ms", outcome[0]);
        assertTrue(outcome[1], outcome[1].contains("statement timeout"));
    }

    /**
     * With {@code idle_in_transaction_session_timeout} below the deadline the call shortens its deadline
     * and statement limit to fit; PostgreSQL must enforce that shorter limit, not the configured one.
     * The session setting is 3 s, so the limits shrink to 2 s (one second of margin).
     */
    @Test
    public void statementTimeout_followsIdleTimeoutClamp() throws Exception {
        new DotConnect().executeStatement("SET idle_in_transaction_session_timeout = '3s'");
        try {
            final String[] applied = new String[1];
            final Duration[] walkLimit = new Duration[1];
            new PostgresDriftTransaction().run(LIMITS, limits -> {
                try {
                    applied[0] = scalar("SELECT current_setting('statement_timeout')");
                    walkLimit[0] = limits.statementTimeout();
                } catch (DotDataException e) {
                    throw new IllegalStateException(e);
                }
                return null;
            });
            assertEquals(Duration.ofSeconds(2), walkLimit[0]);
            assertEquals("2s", applied[0]);
        } finally {
            new DotConnect().executeStatement("RESET idle_in_transaction_session_timeout");
        }
    }

    /** Nothing can be written through the drift transaction: PostgreSQL refuses it as read-only. */
    @Test
    public void transaction_isReadOnly() {
        final String refusal = new PostgresDriftTransaction().run(LIMITS, limits -> {
            try {
                new DotConnect().setSQL("UPDATE contentlet_version_info SET version_ts = version_ts"
                        + " WHERE identifier = 'no-such-identifier'").loadResult();
                return "the update was accepted";
            } catch (DotDataException e) {
                return String.valueOf(e.getMessage()) + " " + causes(e);
            }
        });
        assertTrue(refusal, refusal.contains("read-only transaction"));
    }

    /** The lock is gone after a call that commits. */
    @Test
    public void lockReleased_afterCommit() throws Exception {
        new PostgresDriftTransaction().run(LIMITS, limits -> "done");
        assertTrue(lockFreeFromOtherNode());
    }

    /** The lock is gone after a call that fails and rolls back. */
    @Test
    public void lockReleased_afterRollback() throws Exception {
        assertThrows(IllegalStateException.class,
                () -> new PostgresDriftTransaction().run(LIMITS, limits -> {
                    throw new IllegalStateException("boom");
                }));
        assertTrue(lockFreeFromOtherNode());
    }
}
