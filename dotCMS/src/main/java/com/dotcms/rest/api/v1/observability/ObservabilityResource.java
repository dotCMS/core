package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.audit.AuditStreamStatus;
import com.dotcms.observability.audit.ObservabilityAuditService;
import com.dotcms.observability.health.ObservabilityHealth;
import com.dotcms.observability.health.ObservabilityHealthService;
import com.dotcms.observability.metrics.NodeMetrics;
import com.dotcms.observability.metrics.ObservabilityMetricsService;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.business.Role;
import com.dotmarketing.util.Logger;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.GET;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;

/**
 * Node health, metrics and audit stream counts for the Observability portlet. Every endpoint requires the CMS
 * Administrator role; an anonymous caller and any other user, including one whose layout holds the portlet, get 401
 * and no node data (FR-001). Every answer names the node that built it and when (FR-004). Reads use only what the
 * node already holds and never run a check (FR-014). While {@link ObservabilityFeature} is off, which is the
 * default, every endpoint answers 404.
 */
@Path("/v1/observability")
@Tag(name = "Observability")
public class ObservabilityResource {

    /** How much longer than the longest check timeout a re-run is waited for. */
    private static final Duration RERUN_GRACE = Duration.ofSeconds(5);

    private final WebResource webResource;
    private final Supplier<ObservabilityHealthService> healthService;
    private final Supplier<ObservabilityMetricsService> metricsService;
    private final Supplier<ObservabilityAuditService> auditService;
    private final Supplier<NodeIdentity> nodeIdentity;

    /**
     * Creates the resource over the node's shared health state, metrics, audit stream counts and identity, which are
     * looked up on first use so that a request answered 404 while the feature is off does none of that work.
     */
    public ObservabilityResource() {
        this(new WebResource(), Suppliers.memoize(ObservabilityHealthService::new),
                Suppliers.memoize(ObservabilityMetricsService::new),
                Suppliers.memoize(ObservabilityAuditService::new), Suppliers.memoize(NodeIdentity::getInstance));
    }

    /**
     * Creates the resource with the given collaborators.
     *
     * @param webResource    the request initialiser
     * @param healthService  the health service
     * @param metricsService the metrics service
     * @param auditService   the audit stream counts service
     * @param nodeIdentity   the node identity
     */
    @VisibleForTesting
    public ObservabilityResource(final WebResource webResource, final ObservabilityHealthService healthService,
            final ObservabilityMetricsService metricsService, final ObservabilityAuditService auditService,
            final NodeIdentity nodeIdentity) {
        this(webResource, () -> healthService, () -> metricsService, () -> auditService, () -> nodeIdentity);
    }

    private ObservabilityResource(final WebResource webResource,
            final Supplier<ObservabilityHealthService> healthService,
            final Supplier<ObservabilityMetricsService> metricsService,
            final Supplier<ObservabilityAuditService> auditService, final Supplier<NodeIdentity> nodeIdentity) {
        this.webResource = webResource;
        this.healthService = healthService;
        this.metricsService = metricsService;
        this.auditService = auditService;
        this.nodeIdentity = nodeIdentity;
    }

    /**
     * Returns the node's health: every check with its status, last result and settings, and the overall status.
     * Runs no check.
     *
     * @param request  HTTP request
     * @param response HTTP response
     * @return the node's health
     */
    @Operation(
            operationId = "getObservabilityHealth",
            summary = "Get this node's health",
            description = "Returns every health check of the node that answers, with its status, last result and "
                    + "settings, sorted most serious first, and the node's overall status. Runs no check. Requires "
                    + "the CMS Administrator role.",
            tags = {"Observability"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "The node's health",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityObservabilityHealthView.class))),
                    @ApiResponse(responseCode = "401", description = "Not signed in, or not a CMS Administrator"),
                    @ApiResponse(responseCode = "404", description = "The Observability feature is turned off "
                            + "(FEATURE_FLAG_OBSERVABILITY_PORTLET, off by default)")
            }
    )
    @GET
    @Path("/health")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityObservabilityHealthView getHealth(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        final User user = administrator(request, response);
        Logger.debug(this, () -> "Node health read by user " + user.getUserId());
        return new ResponseEntityObservabilityHealthView(view(healthService.get().health(), null));
    }

    /**
     * Runs every health check once and answers with the new results. A run already in flight on the node is joined
     * rather than repeated. The call waits up to the longest check timeout plus 5 seconds; when the wait runs out, the
     * run cannot start or a check's result cannot be recorded, it answers with {@code rerun.completed=false} and the
     * results the checks have. A check that reports from its own events and already has a recorded result keeps
     * that result, with its own lastChecked, instead of running. Which checks do this depends on configuration; on
     * a default install every check runs. The scheduled checks are not affected (FR-009).
     *
     * @param request  HTTP request
     * @param response HTTP response
     * @return the node's health with the re-run outcome
     */
    @Operation(
            operationId = "rerunObservabilityHealth",
            summary = "Run every health check of this node once",
            description = "Runs every health check of the node that answers once, joining a run already in flight, "
                    + "and answers with the new results. Waits up to the longest check timeout plus 5 seconds; "
                    + "rerun.completed is false when the wait ran out, the run could not start or a result could "
                    + "not be recorded. A check that reports from its own events and already has a recorded "
                    + "result keeps that result, with its own lastChecked, instead of running. Which checks do "
                    + "this depends on configuration; on a default install every check runs. "
                    + "Requires the CMS Administrator role.",
            tags = {"Observability"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "The node's health after the re-run",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityObservabilityHealthView.class))),
                    @ApiResponse(responseCode = "401", description = "Not signed in, or not a CMS Administrator"),
                    @ApiResponse(responseCode = "404", description = "The Observability feature is turned off "
                            + "(FEATURE_FLAG_OBSERVABILITY_PORTLET, off by default)")
            }
    )
    @POST
    @Path("/health/rerun")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityObservabilityHealthView rerunHealth(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        final User user = administrator(request, response);
        final Instant requestedAt = Instant.now();
        Logger.info(this, "Health checks re-run requested by user " + user.getUserId());
        boolean completed = false;
        try {
            healthService.get().rerun()
                    .get(rerunWait(healthService.get().longestCheckTimeoutMs()).toMillis(), TimeUnit.MILLISECONDS);
            completed = true;
        } catch (final TimeoutException e) {
            Logger.debug(this, () -> "Health checks re-run still running when the wait ran out");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (final ExecutionException e) {
            Logger.warn(this, "Health checks re-run failed: " + e.getMessage());
        }
        return new ResponseEntityObservabilityHealthView(
                view(healthService.get().health(), new RerunView(requestedAt, completed)));
    }

    /**
     * Returns the node's key figures: database connections, requests, errors, response time, sessions, memory,
     * garbage collection, search and cache. Each states its unit and the period it covers, and a figure the node
     * cannot read is marked as not reported rather than sent as 0. Runs no health check.
     *
     * @param request  HTTP request
     * @param response HTTP response
     * @return the node's figures
     */
    @Operation(
            operationId = "getObservabilityMetrics",
            summary = "Get this node's key metrics",
            description = "Returns the key figures of the node that answers, each with its unit, the period it "
                    + "covers and a state. Figures over the last minute state their real interval; a figure that "
                    + "cannot be read has a state other than OK and a null value, never 0. When metrics "
                    + "collection is switched off, only the figures from health checks are listed. Runs no "
                    + "health check. Requires the CMS Administrator role.",
            tags = {"Observability"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "The node's figures",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityMetricsView.class))),
                    @ApiResponse(responseCode = "401", description = "Not signed in, or not a CMS Administrator"),
                    @ApiResponse(responseCode = "404", description = "The Observability feature is turned off "
                            + "(FEATURE_FLAG_OBSERVABILITY_PORTLET, off by default)")
            }
    )
    @GET
    @Path("/metrics")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityMetricsView getMetrics(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        final User user = administrator(request, response);
        Logger.debug(this, () -> "Node metrics read by user " + user.getUserId());
        final NodeMetrics metrics = metricsService.get().read();
        return new ResponseEntityMetricsView(new MetricsView(NodeView.of(nodeIdentity.get()), Instant.now(),
                metrics.collection(), metrics.configurationManaged(),
                metrics.metrics().stream().map(MetricView::of).collect(Collectors.toList())));
    }

    /**
     * Returns the audit stream's written, dropped and failed counts since the node started, or why there are none:
     * the stream is switched off, it is not part of this release, or its counts could not be read (FR-037). The
     * counts come from the audit stream itself, so they do not depend on metrics collection being on.
     *
     * @param request  HTTP request
     * @param response HTTP response
     * @return the audit stream's status
     */
    @Operation(
            operationId = "getObservabilityAudit",
            summary = "Get this node's audit stream counts",
            description = "Returns how many audit events the node that answers has written, dropped and failed to "
                    + "write since it started. availability is AVAILABLE when the stream is on, SWITCHED_OFF when it "
                    + "is off, NOT_IN_THIS_VERSION when the audit stream is not part of this release and NOT_REPORTED "
                    + "when the counts could not be read; the counts are null for the last two. Requires the CMS "
                    + "Administrator role.",
            tags = {"Observability"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "The audit stream's status",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityAuditStreamView.class))),
                    @ApiResponse(responseCode = "401", description = "Not signed in, or not a CMS Administrator"),
                    @ApiResponse(responseCode = "404", description = "The Observability feature is turned off "
                            + "(FEATURE_FLAG_OBSERVABILITY_PORTLET, off by default)")
            }
    )
    @GET
    @Path("/audit")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityAuditStreamView getAudit(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        final User user = administrator(request, response);
        Logger.debug(this, () -> "Audit stream counts read by user " + user.getUserId());
        final AuditStreamStatus status = auditService.get().status();
        return new ResponseEntityAuditStreamView(new AuditStreamView(NodeView.of(nodeIdentity.get()), Instant.now(),
                status.availability(), status.written(), status.dropped(), status.failed(), status.since()));
    }

    /**
     * How long a re-run is waited for: the longest check timeout plus 5 seconds.
     *
     * @param longestCheckTimeoutMs the longest check timeout in milliseconds
     * @return the wait
     */
    static Duration rerunWait(final long longestCheckTimeoutMs) {
        return Duration.ofMillis(longestCheckTimeoutMs).plus(RERUN_GRACE);
    }

    /**
     * Checks the caller is a CMS Administrator. Every endpoint of this resource starts here, so while the feature is
     * off they all answer 404, before the caller is looked at, as if the endpoint did not exist.
     */
    private User administrator(final HttpServletRequest request, final HttpServletResponse response) {
        if (!ObservabilityFeature.isEnabled()) {
            throw new NotFoundException();
        }
        return new WebResource.InitBuilder(webResource)
                .requestAndResponse(request, response)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .rejectWhenNoUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .init()
                .getUser();
    }

    private ObservabilityHealthView view(final ObservabilityHealth health, final RerunView rerun) {
        return new ObservabilityHealthView(NodeView.of(nodeIdentity.get()), Instant.now(),
                OverallHealthView.of(health.overall()),
                health.checks().stream().map(HealthCheckView::of).collect(Collectors.toList()),
                rerun);
    }
}
