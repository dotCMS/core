package com.dotcms.observability.metrics;

/** The unit a metric's value is expressed in. */
public enum MetricUnit {
    /** A plain number of things. */
    COUNT,
    /** Events per minute. */
    PER_MINUTE,
    /** A percentage from 0 to 100. */
    PERCENT,
    /** A duration in milliseconds. */
    MILLISECONDS,
    /** A size in bytes. */
    BYTES,
    /** A named state carried in the metric's text, for example {@code GREEN}. */
    STATE
}
