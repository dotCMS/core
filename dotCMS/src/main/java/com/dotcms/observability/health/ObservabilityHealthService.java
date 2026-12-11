package com.dotcms.observability.health;

import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.model.HealthCheckSettings;
import com.dotcms.health.model.HealthSnapshot;
import com.dotcms.health.service.HealthStateManager;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Builds the Observability portlet's view of the node's health from the side-effect-free health snapshot, and
 * starts the single-flight re-run. Reading the health never runs a check and never re-evaluates tolerance (FR-014).
 */
public class ObservabilityHealthService {

    private static final Comparator<CheckHealth> ORDER =
            Comparator.comparing(CheckHealth::status).thenComparing(CheckHealth::name);

    private final HealthStateManager healthStateManager;

    /** Creates the service over the node's shared health state. */
    public ObservabilityHealthService() {
        this(HealthStateManager.getInstance());
    }

    /**
     * Creates the service over the given health state.
     *
     * @param healthStateManager the health state to read
     */
    public ObservabilityHealthService(final HealthStateManager healthStateManager) {
        this.healthStateManager = healthStateManager;
    }

    /**
     * Returns the node's health: every check with its status, last result and settings, sorted DOWN, DEGRADED,
     * UNKNOWN, UP, SWITCHED_OFF and then by name (FR-008), and the overall status rolled up from them (FR-005). A
     * disabled check is SWITCHED_OFF and a check that has not run is UNKNOWN. The check's free-form data is left out.
     *
     * @return the node's health
     */
    public ObservabilityHealth health() {
        final HealthSnapshot snapshot = healthStateManager.snapshot();
        final List<CheckHealth> checks = snapshot.settings().values().stream()
                .map(settings -> toCheck(settings, snapshot.results().get(settings.name())))
                .sorted(ORDER)
                .collect(Collectors.toList());
        return new ObservabilityHealth(
                HealthRollup.overall(checks.stream().map(CheckHealth::status).collect(Collectors.toList())), checks);
    }

    /**
     * Runs every check once, joining a run already in flight.
     *
     * @return a future that completes when every check's result or timeout is recorded
     */
    public CompletableFuture<Void> rerun() {
        return healthStateManager.rerunAll();
    }

    /**
     * Returns the longest framework timeout among the checks, which bounds how long a re-run can take.
     *
     * @return the longest timeout in milliseconds
     */
    public long longestCheckTimeoutMs() {
        return healthStateManager.longestCheckTimeoutMs();
    }

    private static CheckHealth toCheck(final HealthCheckSettings settings, final HealthCheckResult result) {
        final boolean shown = !settings.switchedOff() && result != null;
        final CheckStatus status = settings.switchedOff() ? CheckStatus.SWITCHED_OFF
                : result == null ? CheckStatus.UNKNOWN
                : CheckStatus.valueOf(result.status().name());
        return new CheckHealth(settings.name(), status, shown,
                shown ? result.message().orElse(null) : null,
                shown ? result.error().orElse(null) : null,
                shown ? result.lastChecked() : null,
                shown ? result.durationMs() : null,
                settings.liveness(), settings.readiness(), settings.failuresReportedAsDegraded(),
                settings.toleranceEnabled(), settings.toleranceSeconds(), settings.maxConsecutiveFailures());
    }
}
