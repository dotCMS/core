package com.dotcms.observability.health;

/**
 * The status of one health check as the Observability portlet shows it, declared from the most to the least
 * serious, which is also the order checks are listed in.
 */
public enum CheckStatus {
    /** The check failed beyond its tolerance. */
    DOWN,
    /** The check failed within its tolerance, or runs in monitor mode. */
    DEGRADED,
    /** The check is switched on but has not run yet. */
    UNKNOWN,
    /** The check passed. */
    UP,
    /** The check's mode is DISABLED; it never counts toward the node's status. */
    SWITCHED_OFF
}
