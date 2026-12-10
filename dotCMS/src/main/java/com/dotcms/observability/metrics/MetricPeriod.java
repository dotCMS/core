package com.dotcms.observability.metrics;

/** The period a metric's value covers. */
public enum MetricPeriod {
    /** The value right now. */
    CURRENT,
    /** The change over a recent interval, stated in seconds next to the value. */
    LAST_INTERVAL,
    /** Accumulated since the node started. */
    SINCE_START,
    /** As of the last run of the health check it comes from. */
    AS_OF_CHECK
}
