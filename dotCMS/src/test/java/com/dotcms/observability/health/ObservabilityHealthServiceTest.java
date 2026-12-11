package com.dotcms.observability.health;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.model.HealthCheckSettings;
import com.dotcms.health.model.HealthSnapshot;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.service.HealthStateManager;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.Before;
import org.junit.Test;

/**
 * Builds the portlet's per-check health from the side-effect-free snapshot: a disabled check is
 * SWITCHED_OFF, a check that has not run is UNKNOWN, checks are sorted by seriousness then name
 * (FR-007, FR-008), and the check's free-form data is never passed on.
 */
public class ObservabilityHealthServiceTest {

    private static final Instant LAST_CHECKED = Instant.parse("2026-12-09T13:59:41Z");

    private HealthStateManager manager;
    private ObservabilityHealthService service;

    @Before
    public void setUp() {
        manager = mock(HealthStateManager.class);
        service = new ObservabilityHealthService(manager);
    }

    /**
     * Given Scenario: a check whose mode is DISABLED; its stored result says UP, as a disabled
     * check's result does today.
     * Expected Result: it is reported as SWITCHED_OFF, not UP.
     */
    @Test
    public void testHealth_WhenCheckDisabled_ShouldBeSwitchedOff() {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("threads", result("threads", HealthStatus.UP))
                .putSettings("threads", settings("threads", true)));

        assertEquals(CheckStatus.SWITCHED_OFF, check("threads").status());
    }

    /**
     * Given Scenario: a switched-on check with no result yet.
     * Expected Result: it is UNKNOWN, has not run, and its message, error, last run and duration
     * are null rather than invented values.
     */
    @Test
    public void testHealth_WhenCheckHasNotRun_ShouldBeUnknownWithNulls() {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .addNotRun("database")
                .putSettings("database", settings("database", false)));

        final CheckHealth database = check("database");
        assertEquals(CheckStatus.UNKNOWN, database.status());
        assertFalse(database.hasRun());
        assertNull(database.message());
        assertNull(database.error());
        assertNull(database.lastChecked());
        assertNull(database.durationMs());
    }

    /**
     * Given Scenario: a check that has run and failed, with tolerance settings.
     * Expected Result: its result and settings are carried over field by field.
     */
    @Test
    public void testHealth_WhenCheckHasRun_ShouldCarryResultAndSettings() {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("elasticsearch", HealthCheckResult.builder()
                        .name("elasticsearch")
                        .status(HealthStatus.DEGRADED)
                        .message("Search cluster did not answer within 750 ms")
                        .error("connect timed out")
                        .lastChecked(LAST_CHECKED)
                        .durationMs(752L)
                        .build())
                .putSettings("elasticsearch", HealthCheckSettings.builder()
                        .name("elasticsearch")
                        .switchedOff(false)
                        .liveness(false)
                        .readiness(true)
                        .failuresReportedAsDegraded(true)
                        .toleranceEnabled(true)
                        .toleranceSeconds(30)
                        .maxConsecutiveFailures(3)
                        .build()));

        final CheckHealth search = check("elasticsearch");
        assertEquals(CheckStatus.DEGRADED, search.status());
        assertTrue(search.hasRun());
        assertEquals("Search cluster did not answer within 750 ms", search.message());
        assertEquals("connect timed out", search.error());
        assertEquals(LAST_CHECKED, search.lastChecked());
        assertEquals(Long.valueOf(752L), search.durationMs());
        assertFalse(search.liveness());
        assertTrue(search.readiness());
        assertTrue(search.failuresReportedAsDegraded());
        assertTrue(search.toleranceEnabled());
        assertEquals(30, search.toleranceSeconds());
        assertEquals(3, search.maxConsecutiveFailures());
    }

    /**
     * Given Scenario: checks in every status, two of them DOWN and two UP, given in no order.
     * Expected Result: DOWN, DEGRADED, UNKNOWN, UP, SWITCHED_OFF, then by name within a status.
     */
    @Test
    public void testHealth_ShouldSortBySeriousnessThenName() {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("velocity", result("velocity", HealthStatus.UP))
                .putResults("cache", result("cache", HealthStatus.UP))
                .putResults("system", result("system", HealthStatus.DOWN))
                .putResults("elasticsearch", result("elasticsearch", HealthStatus.DEGRADED))
                .putResults("database", result("database", HealthStatus.DOWN))
                .putResults("threads", result("threads", HealthStatus.UP))
                .addNotRun("gc")
                .putSettings("velocity", settings("velocity", false))
                .putSettings("cache", settings("cache", false))
                .putSettings("system", settings("system", false))
                .putSettings("elasticsearch", settings("elasticsearch", false))
                .putSettings("database", settings("database", false))
                .putSettings("threads", settings("threads", true))
                .putSettings("gc", settings("gc", false)));

        final List<String> names = service.health().checks().stream()
                .map(CheckHealth::name)
                .collect(Collectors.toList());

        assertEquals(List.of("database", "system", "elasticsearch", "gc", "cache", "velocity", "threads"),
                names);
    }

    /**
     * Given Scenario: one degraded check, one up and one switched off.
     * Expected Result: the overall status and counts follow the roll-up.
     */
    @Test
    public void testHealth_ShouldRollUpOverallStatus() {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("elasticsearch", result("elasticsearch", HealthStatus.DEGRADED))
                .putResults("database", result("database", HealthStatus.UP))
                .putResults("threads", result("threads", HealthStatus.UP))
                .putSettings("elasticsearch", settings("elasticsearch", false))
                .putSettings("database", settings("database", false))
                .putSettings("threads", settings("threads", true)));

        final OverallHealth overall = service.health().overall();

        assertEquals(CheckStatus.DEGRADED, overall.status());
        assertEquals(2, overall.switchedOnCount());
        assertEquals(1, overall.attentionCount());
        assertEquals(1, overall.switchedOffCount());
    }

    /**
     * Given Scenario: a result whose free-form data holds a value.
     * Expected Result: neither the data map nor its value appears in what the portlet is sent.
     */
    @Test
    public void testHealth_ShouldNotPassTheDataMapThrough() throws Exception {
        snapshot(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("database", HealthCheckResult.builder()
                        .from(result("database", HealthStatus.UP))
                        .data(Map.of("connectionUrl", "jdbc:postgresql://db-host/dotcms"))
                        .build())
                .putSettings("database", settings("database", false)));

        final String json = DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                .writeValueAsString(service.health());

        assertFalse(json.contains("\"data\""));
        assertFalse(json.contains("db-host"));
    }

    /**
     * Given Scenario: the health is read.
     * Expected Result: only the snapshot is used; nothing re-runs a check or re-evaluates tolerance.
     */
    @Test
    public void testHealth_ShouldReadOnlyTheSnapshot() {
        snapshot(HealthSnapshot.builder().takenAt(Instant.now()));

        service.health();

        verify(manager).snapshot();
        verify(manager, never()).getCurrentHealth();
        verify(manager, never()).getReadinessHealth();
        verify(manager, never()).getLivenessHealth();
        verify(manager, never()).forceRefresh();
        verify(manager, never()).forceRefresh(anyBoolean());
        verify(manager, never()).rerunAll();
    }

    private void snapshot(final HealthSnapshot.Builder builder) {
        when(manager.snapshot()).thenReturn(builder.build());
    }

    private CheckHealth check(final String name) {
        return service.health().checks().stream()
                .filter(check -> check.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no check " + name));
    }

    private static HealthCheckResult result(final String name, final HealthStatus status) {
        return HealthCheckResult.builder()
                .name(name)
                .status(status)
                .message(name + " " + status)
                .lastChecked(LAST_CHECKED)
                .durationMs(10L)
                .build();
    }

    private static HealthCheckSettings settings(final String name, final boolean switchedOff) {
        return HealthCheckSettings.builder()
                .name(name)
                .switchedOff(switchedOff)
                .liveness(false)
                .readiness(true)
                .failuresReportedAsDegraded(false)
                .toleranceEnabled(true)
                .toleranceSeconds(30)
                .maxConsecutiveFailures(3)
                .build();
    }
}
