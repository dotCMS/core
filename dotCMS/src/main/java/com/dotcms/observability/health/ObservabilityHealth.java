package com.dotcms.observability.health;

import java.util.List;

/**
 * The node's health as the Observability portlet shows it.
 *
 * @param overall the overall status and counts
 * @param checks  every check, most serious first, then by name
 */
public record ObservabilityHealth(OverallHealth overall, List<CheckHealth> checks) {
}
