package com.dotcms.health.model;

import org.immutables.value.Value;

/**
 * The read-only settings of one registered health check, as an administrator needs them to read its result:
 * whether it is switched off, which probes count it, whether its failures are reported as Degraded, and the
 * tolerance that decides when a failure shows as Down.
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
public interface AbstractHealthCheckSettings {

    /** The check's technical name. */
    String name();

    /** True when the check's mode is DISABLED. */
    boolean switchedOff();

    /** True when the liveness probe counts this check. */
    boolean liveness();

    /** True when the readiness probe counts this check. */
    boolean readiness();

    /** True when the check runs in monitor mode, so a failure is reported as Degraded rather than Down. */
    boolean failuresReportedAsDegraded();

    /** True when failure tolerance applies to the check. */
    boolean toleranceEnabled();

    /**
     * Seconds of failures tolerated before the check shows as Down: the liveness tolerance for a liveness check when
     * separate liveness tolerance is on, otherwise the readiness tolerance.
     */
    int toleranceSeconds();

    /** Failed runs in a row tolerated before the check shows as Down. */
    int maxConsecutiveFailures();
}
