package com.dotcms.observability.metrics;

/**
 * Whether a metric has a value, and if not, why. Anything other than {@link #OK} carries no
 * value, so a figure that is missing is never shown as 0.
 */
public enum MetricState {
    /** The figure has a value. */
    OK,
    /** The source is absent, could not be read, or gave NaN or an infinite value. */
    NOT_REPORTED,
    /** Fewer than two readings exist yet for a figure computed over an interval. */
    NOT_ENOUGH_DATA,
    /** A share or average with nothing to divide by: nothing completed in the interval. */
    NO_TRAFFIC,
    /** The figure does not apply to this node, for example with no cache transport. */
    NOT_APPLICABLE
}
