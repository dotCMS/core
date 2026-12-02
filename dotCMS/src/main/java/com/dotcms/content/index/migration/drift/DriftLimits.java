package com.dotcms.content.index.migration.drift;

import java.time.Duration;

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
}
