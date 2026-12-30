package com.dotcms.metrics.binders;

import com.dotcms.observability.ObservabilityFeature;

/**
 * The value a metrics binder reports for a reading it cannot take. While the Observability feature is on that is
 * {@code NaN}, so a monitor can tell a missing figure from a real zero. While it is off, which is the default, it is
 * {@code 0}, as these binders have always reported, so existing scrapes of {@code /dotmgt/metrics} see no change.
 */
final class Unreadable {

    private Unreadable() {
    }

    /**
     * Returns what to report for a reading that cannot be taken.
     *
     * @return {@code NaN} when the Observability feature is on, {@code 0} when it is off
     */
    static double value() {
        return ObservabilityFeature.isEnabled() ? Double.NaN : 0.0;
    }
}
