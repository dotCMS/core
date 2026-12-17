package com.dotcms.observability.health;

import java.time.Instant;

/**
 * One health check as the Observability portlet shows it: its status, its last result and its settings. Values the
 * check does not have yet are null, never 0 or an empty string.
 *
 * @param name                       the technical name
 * @param status                     the status
 * @param hasRun                     true when a result is shown
 * @param message                    the last result's message, or null
 * @param error                      the last result's error, or null
 * @param lastChecked                when the check last ran, or null
 * @param durationMs                 how long the last run took, or null
 * @param liveness                   true when the liveness probe counts the check
 * @param readiness                  true when the readiness probe counts the check
 * @param failuresReportedAsDegraded true when the check runs in monitor mode
 * @param toleranceEnabled           true when failure tolerance applies
 * @param toleranceSeconds           seconds of failures tolerated before Down
 * @param maxConsecutiveFailures     failed runs in a row tolerated before Down
 */
public record CheckHealth(String name, CheckStatus status, boolean hasRun, String message, String error,
                          Instant lastChecked, Long durationMs, boolean liveness, boolean readiness,
                          boolean failuresReportedAsDegraded, boolean toleranceEnabled, int toleranceSeconds,
                          int maxConsecutiveFailures) {
}
