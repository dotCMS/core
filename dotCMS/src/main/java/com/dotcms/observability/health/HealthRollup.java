package com.dotcms.observability.health;

import java.util.Collection;

/**
 * Rolls the statuses of a node's checks up into its overall health (FR-005): the most serious status among
 * switched-on checks in the order DOWN, DEGRADED, UNKNOWN, UP. Switched-off checks never count, and with no
 * switched-on check the node is UNKNOWN.
 */
public final class HealthRollup {

    private HealthRollup() {
    }

    /**
     * Rolls up the given check statuses. A switched-on check that has not run is passed as UNKNOWN.
     *
     * @param statuses one status per check
     * @return the overall status and the counts
     */
    public static OverallHealth overall(final Collection<CheckStatus> statuses) {
        CheckStatus worst = null;
        int switchedOn = 0;
        int attention = 0;
        int switchedOff = 0;
        for (final CheckStatus status : statuses) {
            if (status == CheckStatus.SWITCHED_OFF) {
                switchedOff++;
                continue;
            }
            switchedOn++;
            if (status != CheckStatus.UP) {
                attention++;
            }
            if (worst == null || status.compareTo(worst) < 0) {
                worst = status;
            }
        }
        return new OverallHealth(worst == null ? CheckStatus.UNKNOWN : worst, switchedOn, attention, switchedOff);
    }
}
