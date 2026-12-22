package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.model.HealthCheckSettings;
import com.dotcms.health.model.HealthSnapshot;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.service.HealthStateManager;
import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.audit.ObservabilityAuditService;
import com.dotcms.observability.health.ObservabilityHealthService;
import com.dotcms.observability.metrics.ObservabilityMetricsService;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.liferay.portal.model.User;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.ws.rs.NotFoundException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The health endpoints of {@link ObservabilityResource}: every answer names the node and when it was built, missing
 * values are sent as null rather than 0, and the re-run waits for at most the longest check timeout plus 5 seconds
 * (FR-004, FR-009).
 */
public class ObservabilityResourceTest {

    private static final ObjectMapper MAPPER = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();

    private HealthStateManager manager;
    private ObservabilityHealthService healthService;
    private ObservabilityResource resource;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private WebResource webResource;

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(true);
        webResource = mock(WebResource.class);
        final InitDataObject initDataObject = mock(InitDataObject.class);
        final User admin = mock(User.class);
        when(admin.getUserId()).thenReturn("dotcms.org.1");
        when(initDataObject.getUser()).thenReturn(admin);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initDataObject);

        final NodeIdentity nodeIdentity = mock(NodeIdentity.class);
        when(nodeIdentity.serverId()).thenReturn("a1b2c3d4");
        when(nodeIdentity.name()).thenReturn("dotcms-node-1");

        manager = mock(HealthStateManager.class);
        when(manager.snapshot()).thenReturn(HealthSnapshot.builder()
                .takenAt(Instant.now())
                .putResults("elasticsearch", HealthCheckResult.builder()
                        .name("elasticsearch")
                        .status(HealthStatus.DEGRADED)
                        .message("Search cluster did not answer within 750 ms")
                        .lastChecked(Instant.parse("2026-12-09T13:59:41Z"))
                        .durationMs(752L)
                        .build())
                .addNotRun("database")
                .putSettings("elasticsearch", settings("elasticsearch"))
                .putSettings("database", settings("database"))
                .build());
        healthService = spy(new ObservabilityHealthService(manager));

        resource = new ObservabilityResource(webResource, healthService, mock(ObservabilityMetricsService.class),
                new ObservabilityAuditService(Optional::empty), nodeIdentity);
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
    }

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the feature flag is off, as on a default install.
     * Expected Result: reading the health answers 404 before the caller is even looked at, and no health state is
     * touched.
     */
    @Test
    public void testGetHealth_WhenFeatureIsOff_ShouldAnswerNotFoundBeforeAnyWork() {
        ObservabilityFeature.setEnabledForTesting(false);

        assertThrows(NotFoundException.class, () -> resource.getHealth(request, response));

        verifyNoInteractions(webResource, manager);
    }

    /**
     * Given Scenario: the resource is built the way the server builds it, with no collaborators passed in, and the
     * feature flag is off.
     * Expected Result: the request answers 404; the health service and node identity are not looked up for it.
     */
    @Test
    public void testGetHealth_WhenBuiltByTheServerAndFeatureIsOff_ShouldAnswerNotFound() {
        ObservabilityFeature.setEnabledForTesting(false);

        assertThrows(NotFoundException.class,
                () -> new ObservabilityResource().getHealth(request, response));
    }

    /**
     * Given Scenario: the feature flag is off.
     * Expected Result: a re-run answers 404 and no check is run.
     */
    @Test
    public void testRerunHealth_WhenFeatureIsOff_ShouldAnswerNotFoundAndRunNothing() {
        ObservabilityFeature.setEnabledForTesting(false);

        assertThrows(NotFoundException.class, () -> resource.rerunHealth(request, response));

        verifyNoInteractions(webResource, manager);
    }

    /**
     * Given Scenario: the feature flag is off, and the resource is built the way the server builds it.
     * Expected Result: reading the audit stream counts answers 404 before the caller is looked at, and the counts
     * source is never looked up.
     */
    @Test
    public void testGetAudit_WhenFeatureIsOff_ShouldAnswerNotFoundBeforeAnyWork() {
        ObservabilityFeature.setEnabledForTesting(false);
        final AtomicBoolean sourceLookedUp = new AtomicBoolean(false);
        final ObservabilityResource offResource = new ObservabilityResource(webResource, healthService,
                mock(ObservabilityMetricsService.class), new ObservabilityAuditService(() -> {
                    sourceLookedUp.set(true);
                    return Optional.empty();
                }), mock(NodeIdentity.class));

        assertThrows(NotFoundException.class, () -> offResource.getAudit(request, response));
        assertThrows(NotFoundException.class, () -> new ObservabilityResource().getAudit(request, response));

        assertFalse(sourceLookedUp.get());
        verifyNoInteractions(webResource);
    }

    /**
     * Given Scenario: an administrator reads the health.
     * Expected Result: the answer names the node that built it and carries a build time taken during the call.
     */
    @Test
    public void testGetHealth_ShouldNameTheNodeAndWhenItWasBuilt() {
        final Instant before = Instant.now();

        final ObservabilityHealthView view = resource.getHealth(request, response).getEntity();

        final Instant after = Instant.now();
        assertEquals("a1b2c3d4", view.node().serverId());
        assertEquals("dotcms-node-1", view.node().name());
        assertNotNull(view.generatedAt());
        assertFalse(view.generatedAt().isBefore(before));
        assertFalse(view.generatedAt().isAfter(after));
        assertNull("a plain read carries no re-run block", view.rerun());
    }

    /**
     * Given Scenario: a check that has not run yet.
     * Expected Result: its message, error, last run and duration are JSON null, never 0 or an empty string.
     */
    @Test
    public void testGetHealth_WhenCheckHasNotRun_ShouldSendNullsNotZero() throws Exception {
        final JsonNode json = MAPPER.valueToTree(resource.getHealth(request, response).getEntity());

        JsonNode database = null;
        for (final JsonNode check : json.get("checks")) {
            if ("database".equals(check.get("name").asText())) {
                database = check;
            }
        }
        assertNotNull(database);
        assertEquals("UNKNOWN", database.get("status").asText());
        assertTrue(database.get("durationMs").isNull());
        assertTrue(database.get("lastChecked").isNull());
        assertTrue(database.get("message").isNull());
        assertTrue(database.get("error").isNull());
    }

    /**
     * Given Scenario: the longest check timeout is 30 seconds.
     * Expected Result: the re-run waits at most 35 seconds.
     */
    @Test
    public void testRerunWait_ShouldBeLongestCheckTimeoutPlusFiveSeconds() {
        assertEquals(Duration.ofSeconds(35), ObservabilityResource.rerunWait(30_000L));
    }

    /**
     * Given Scenario: a re-run that completes at once.
     * Expected Result: the answer is the health view plus a re-run block saying it completed.
     */
    @Test
    public void testRerunHealth_WhenRunCompletes_ShouldSayCompleted() {
        when(manager.rerunAll()).thenReturn(CompletableFuture.completedFuture(null));
        final Instant before = Instant.now();

        final ObservabilityHealthView view = resource.rerunHealth(request, response).getEntity();

        assertNotNull(view.rerun());
        assertTrue(view.rerun().completed());
        assertFalse(view.rerun().requestedAt().isBefore(before.minusSeconds(1)));
        assertEquals("a1b2c3d4", view.node().serverId());
        assertFalse(view.checks().isEmpty());
    }

    /**
     * Given Scenario: a re-run that fails, for example because the node is shutting down.
     * Expected Result: the answer says the re-run did not complete and still lists the checks.
     */
    @Test
    public void testRerunHealth_WhenRunFails_ShouldAnswerNotCompleted() {
        when(manager.rerunAll()).thenReturn(
                CompletableFuture.failedFuture(new RejectedExecutionException("shut down")));

        final ObservabilityHealthView view = resource.rerunHealth(request, response).getEntity();

        assertFalse(view.rerun().completed());
        assertEquals(2, view.checks().size());
    }

    /**
     * Given Scenario: a re-run that never finishes, with a longest check timeout of 100 ms.
     * Expected Result: the call returns after about 5.1 seconds, not later, with {@code completed=false} and the
     * checks listed with the results they have.
     */
    @Test
    public void testRerunHealth_WhenWaitRunsOut_ShouldAnswerNotCompleted() {
        when(manager.rerunAll()).thenReturn(new CompletableFuture<>());
        doReturn(100L).when(healthService).longestCheckTimeoutMs();
        final long start = System.nanoTime();

        final ObservabilityHealthView view = resource.rerunHealth(request, response).getEntity();

        final Duration took = Duration.ofNanos(System.nanoTime() - start);
        assertFalse(view.rerun().completed());
        assertEquals(2, view.checks().size());
        assertTrue("returned too early: " + took, took.compareTo(Duration.ofMillis(5_000)) >= 0);
        assertTrue("waited too long: " + took, took.compareTo(Duration.ofMillis(7_000)) < 0);
    }

    private static HealthCheckSettings settings(final String name) {
        return HealthCheckSettings.builder()
                .name(name)
                .switchedOff(false)
                .liveness(false)
                .readiness(true)
                .failuresReportedAsDegraded(false)
                .toleranceEnabled(true)
                .toleranceSeconds(30)
                .maxConsecutiveFailures(3)
                .build();
    }
}
