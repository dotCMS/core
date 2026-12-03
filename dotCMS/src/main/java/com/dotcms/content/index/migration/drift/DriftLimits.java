package com.dotcms.content.index.migration.drift;

import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The time limits of one drift call.
 *
 * <p>Read from configuration once per call:</p>
 * <ul>
 *     <li>{@value #DEADLINE_KEY}: the call's budget, default {@value #DEFAULT_DEADLINE_MILLIS} ms,
 *     never above {@value #MAX_DEADLINE_MILLIS} ms, and kept below PostgreSQL's
 *     {@code idle_in_transaction_session_timeout} when that is set.</li>
 *     <li>{@value #STATEMENT_TIMEOUT_KEY}: the most one SQL statement may run, default
 *     {@value #DEFAULT_STATEMENT_TIMEOUT_MILLIS} ms, never above the deadline.</li>
 *     <li>{@value #OS_CANCEL_KEY}: after how long OpenSearch cancels a drift search on its side,
 *     default {@value #DEFAULT_OS_CANCEL_MILLIS} ms, kept one second under the client's socket
 *     timeout.</li>
 * </ul>
 *
 * @param deadline         the call's time budget
 * @param statementTimeout the per-statement limit
 * @param osCancel         the OpenSearch cancel interval
 */
public record DriftLimits(Duration deadline, Duration statementTimeout, Duration osCancel) {

    /** Config key of the call's time budget. */
    public static final String DEADLINE_KEY = "INDEX_DRIFT_DEADLINE_MILLIS";
    /** Config key of the per-statement limit. */
    public static final String STATEMENT_TIMEOUT_KEY = "INDEX_DRIFT_STATEMENT_TIMEOUT_MILLIS";
    /** Config key of the OpenSearch cancel interval. */
    public static final String OS_CANCEL_KEY = "INDEX_DRIFT_OS_CANCEL_MILLIS";

    /** Default time budget of a call. */
    public static final long DEFAULT_DEADLINE_MILLIS = 10_000L;
    /** Ceiling of the time budget, whatever the configuration says. */
    public static final long MAX_DEADLINE_MILLIS = 30_000L;
    /** Default per-statement limit. */
    public static final long DEFAULT_STATEMENT_TIMEOUT_MILLIS = 5_000L;
    /** Default OpenSearch cancel interval. */
    public static final long DEFAULT_OS_CANCEL_MILLIS = 5_000L;

    /** The OpenSearch client's socket timeout key, read the way the client provider reads it. */
    static final String SOCKET_TIMEOUT_KEY = "OS_SOCKET_TIMEOUT";

    /** The client provider's default socket timeout. */
    static final int DEFAULT_SOCKET_TIMEOUT_MILLIS = 30_000;

    private static final AtomicBoolean CEILING_LOGGED = new AtomicBoolean();

    /** Margin kept between the deadline and PostgreSQL's idle-in-transaction timeout. */
    public static final Duration IDLE_MARGIN = Duration.ofSeconds(1);

    /** Margin kept between the OpenSearch cancel interval and the time the call has left. */
    public static final Duration OS_CANCEL_MARGIN = Duration.ofMillis(100);

    /**
     * The shortest cancel interval worth sending once the call has made progress: a search over a large
     * index cannot finish in less, so a shorter one only turns the call into an error.
     */
    public static final Duration MIN_USEFUL_OS_CANCEL = Duration.ofSeconds(1);

    /** Margin kept between the OpenSearch cancel interval and the client's socket timeout. */
    public static final Duration SOCKET_MARGIN = Duration.ofSeconds(1);

    /**
     * Applies the bounds to configured values. A value below 1 ms falls back to its default.
     *
     * @param deadlineMillis         the configured deadline
     * @param statementTimeoutMillis the configured statement limit
     * @param osCancelMillis         the configured OpenSearch cancel interval
     * @param socketTimeout          the OpenSearch client's socket timeout
     * @return the bounded limits
     */
    public static DriftLimits resolve(final long deadlineMillis, final long statementTimeoutMillis,
            final long osCancelMillis, final Duration socketTimeout) {
        long deadline = orDefault(deadlineMillis, DEFAULT_DEADLINE_MILLIS);
        if (deadline > MAX_DEADLINE_MILLIS) {
            if (CEILING_LOGGED.compareAndSet(false, true)) {
                Logger.warn(DriftLimits.class, DEADLINE_KEY + " is " + deadline
                        + " ms; drift calls use the ceiling of " + MAX_DEADLINE_MILLIS + " ms.");
            }
            deadline = MAX_DEADLINE_MILLIS;
        }
        final long statement = Math.min(orDefault(statementTimeoutMillis,
                DEFAULT_STATEMENT_TIMEOUT_MILLIS), deadline);
        final long socketBound = Math.max(1L, socketTimeout.minus(SOCKET_MARGIN).toMillis());
        final long cancel = Math.min(orDefault(osCancelMillis, DEFAULT_OS_CANCEL_MILLIS), socketBound);
        return new DriftLimits(Duration.ofMillis(deadline), Duration.ofMillis(statement),
                Duration.ofMillis(cancel));
    }

    private static long orDefault(final long value, final long defaultValue) {
        return value < 1 ? defaultValue : value;
    }

    /**
     * Reads the three keys and the OpenSearch socket timeout from configuration. Called once per call.
     *
     * @return the bounded limits
     */
    public static DriftLimits fromConfig() {
        return resolve(
                Config.getLongProperty(DEADLINE_KEY, DEFAULT_DEADLINE_MILLIS),
                Config.getLongProperty(STATEMENT_TIMEOUT_KEY, DEFAULT_STATEMENT_TIMEOUT_MILLIS),
                Config.getLongProperty(OS_CANCEL_KEY, DEFAULT_OS_CANCEL_MILLIS),
                Duration.ofMillis(Config.getIntProperty(SOCKET_TIMEOUT_KEY, DEFAULT_SOCKET_TIMEOUT_MILLIS)));
    }

    /**
     * Shortens the deadline so the call ends before PostgreSQL closes an idle transaction.
     *
     * @param idleInTransaction the session's {@code idle_in_transaction_session_timeout}; zero when
     *                          disabled
     * @return these limits, with the deadline and the statement limit kept below it
     */
    public DriftLimits withinIdleTimeout(final Duration idleInTransaction) {
        if (idleInTransaction == null || idleInTransaction.isZero() || idleInTransaction.isNegative()) {
            return this;
        }
        final Duration bound = max(idleInTransaction.minus(IDLE_MARGIN), Duration.ofMillis(1));
        if (deadline.compareTo(bound) <= 0) {
            return this;
        }
        return new DriftLimits(bound, min(statementTimeout, bound), osCancel);
    }

    /**
     * The cancel interval for the next OpenSearch request: strictly less than the time the call has
     * left (by {@link #OS_CANCEL_MARGIN}), so OpenSearch gives up before the call does.
     *
     * @param remaining the time left before the deadline
     * @return the interval, at least one millisecond
     */
    public Duration osCancelWithin(final Duration remaining) {
        return max(min(osCancel, remaining.minus(OS_CANCEL_MARGIN)), Duration.ofMillis(1));
    }

    /**
     * The shortest cancel interval worth sending: {@link #MIN_USEFUL_OS_CANCEL}, or the configured
     * interval when that is shorter.
     *
     * @return the interval
     */
    public Duration minUsefulOsCancel() {
        return min(osCancel, MIN_USEFUL_OS_CANCEL);
    }

    private static Duration min(final Duration a, final Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static Duration max(final Duration a, final Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
