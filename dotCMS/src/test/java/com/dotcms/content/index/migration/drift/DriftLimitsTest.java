package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dotmarketing.util.Config;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A drift call must end within its deadline plus at most one statement limit or one OpenSearch cancel
 * interval. These tests pin the defaults of the three limits and every bound that keeps that promise:
 * the deadline ceiling, the statement limit never above the deadline, the cancel interval under the
 * client's socket timeout and under the time left, and the deadline under PostgreSQL's idle
 * transaction timeout.
 */
class DriftLimitsTest {

    private static final Duration SOCKET = Duration.ofMillis(30_000);
    private static final String SOCKET_KEY = "OS_SOCKET_TIMEOUT";
    private static final String[] KEYS = {DriftLimits.DEADLINE_KEY, DriftLimits.STATEMENT_TIMEOUT_KEY,
            DriftLimits.OS_CANCEL_KEY, SOCKET_KEY};

    private final Map<String, String> previous = new HashMap<>();

    @BeforeEach
    void saveConfig() {
        for (final String key : KEYS) {
            previous.put(key, Config.getStringProperty(key, null));
        }
    }

    @AfterEach
    void restoreConfig() {
        previous.forEach(Config::setProperty);
    }

    private static DriftLimits limits(final long deadline, final long statement, final long cancel) {
        return new DriftLimits(Duration.ofMillis(deadline), Duration.ofMillis(statement),
                Duration.ofMillis(cancel));
    }

    /** The documented defaults: 10 s, 5 s, 5 s. */
    @Test
    void resolve_defaults() {
        assertEquals(limits(10_000, 5_000, 5_000), DriftLimits.resolve(DriftLimits.DEFAULT_DEADLINE_MILLIS,
                DriftLimits.DEFAULT_STATEMENT_TIMEOUT_MILLIS, DriftLimits.DEFAULT_OS_CANCEL_MILLIS, SOCKET));
    }

    /** A deadline above 30 s is cut to 30 s, whatever the configuration says. */
    @Test
    void resolve_deadlineClampedTo30s() {
        assertEquals(Duration.ofMillis(30_000),
                DriftLimits.resolve(120_000, 5_000, 5_000, SOCKET).deadline());
    }

    /** Zero or negative values are not limits: each falls back to its default. */
    @Test
    void resolve_nonPositive_fallsBackToDefaults() {
        assertEquals(limits(10_000, 5_000, 5_000), DriftLimits.resolve(0, -1, 0, SOCKET));
    }

    /** One statement may never run longer than the whole call. */
    @Test
    void resolve_statementNeverAboveDeadline() {
        assertEquals(Duration.ofMillis(2_000),
                DriftLimits.resolve(2_000, 5_000, 1_000, SOCKET).statementTimeout());
    }

    /** OpenSearch cancels a search one second before the client would give up on the socket. */
    @Test
    void resolve_osCancelUnderSocketTimeout() {
        assertEquals(Duration.ofMillis(29_000),
                DriftLimits.resolve(10_000, 5_000, 40_000, SOCKET).osCancel());
        assertEquals(Duration.ofMillis(2_000),
                DriftLimits.resolve(10_000, 5_000, 5_000, Duration.ofMillis(3_000)).osCancel());
    }

    /** {@code idle_in_transaction_session_timeout} of 0 means disabled: nothing changes. */
    @Test
    void idleTimeoutDisabled_unchanged() {
        final DriftLimits limits = limits(10_000, 5_000, 5_000);
        assertEquals(limits, limits.withinIdleTimeout(Duration.ZERO));
    }

    /** An idle timeout below the deadline pulls the deadline one second under it. */
    @Test
    void idleTimeout_shortensDeadline() {
        assertEquals(Duration.ofMillis(7_000),
                limits(10_000, 5_000, 5_000).withinIdleTimeout(Duration.ofMillis(8_000)).deadline());
    }

    /** When the deadline drops under the statement limit, the statement limit follows it. */
    @Test
    void idleTimeout_statementFollowsDeadline() {
        final DriftLimits shortened =
                limits(10_000, 5_000, 5_000).withinIdleTimeout(Duration.ofMillis(3_000));
        assertEquals(Duration.ofMillis(2_000), shortened.deadline());
        assertEquals(Duration.ofMillis(2_000), shortened.statementTimeout());
    }

    /** An idle timeout well above the deadline changes nothing. */
    @Test
    void idleTimeout_aboveDeadline_unchanged() {
        final DriftLimits limits = limits(10_000, 5_000, 5_000);
        assertEquals(limits, limits.withinIdleTimeout(Duration.ofMinutes(5)));
    }

    /**
     * A search is never allowed to outlive the call: the cancel interval shrinks with the time left
     * and stays strictly shorter than it, so the server-side cancel fires first.
     */
    @Test
    void osCancelWithin_remainingTime() {
        final DriftLimits limits = limits(10_000, 5_000, 5_000);
        assertEquals(Duration.ofMillis(5_000), limits.osCancelWithin(Duration.ofMillis(9_000)));
        assertEquals(Duration.ofMillis(2_000).minus(DriftLimits.OS_CANCEL_MARGIN),
                limits.osCancelWithin(Duration.ofMillis(2_000)));
        assertEquals(Duration.ofMillis(1), limits.osCancelWithin(Duration.ZERO));
        assertEquals(Duration.ofMillis(1), limits.osCancelWithin(Duration.ofMillis(-50)));
    }

    /** Nothing configured: the defaults. */
    @Test
    void fromConfig_defaults() {
        for (final String key : KEYS) {
            Config.setProperty(key, null);
        }
        assertEquals(limits(10_000, 5_000, 5_000), DriftLimits.fromConfig());
    }

    /** Configured values are read from the three keys and bounded by the socket timeout. */
    @Test
    void fromConfig_readsKeys() {
        Config.setProperty(DriftLimits.DEADLINE_KEY, "20000");
        Config.setProperty(DriftLimits.STATEMENT_TIMEOUT_KEY, "3000");
        Config.setProperty(DriftLimits.OS_CANCEL_KEY, "8000");
        Config.setProperty(SOCKET_KEY, "6000");
        assertEquals(limits(20_000, 3_000, 5_000), DriftLimits.fromConfig());
    }
}
