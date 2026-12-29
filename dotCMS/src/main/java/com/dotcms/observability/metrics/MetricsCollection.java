package com.dotcms.observability.metrics;

/** Whether metrics collection is switched on for the node. */
public enum MetricsCollection {
    /** Metrics are collected. */
    ENABLED,
    /** Metrics collection is switched off in the node's configuration. */
    SWITCHED_OFF
}
