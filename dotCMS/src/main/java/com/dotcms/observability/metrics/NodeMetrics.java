package com.dotcms.observability.metrics;

import java.util.List;

/**
 * The node's figures for the Metrics section.
 *
 * @param collection whether metrics collection is switched on
 * @param configurationManaged whether the installation's configuration is managed for the
 *        customer, so the portlet says to contact support instead of how to switch collection on
 * @param metrics the figures, in display order
 */
public record NodeMetrics(MetricsCollection collection, boolean configurationManaged, List<Metric> metrics) {
}
