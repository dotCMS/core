package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.health.ObservabilityHealth;
import com.dotcms.observability.health.ObservabilityHealthService;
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
 * Node health for the Observability portlet. Every endpoint requires the CMS Administrator role; an anonymous caller
 * and any other user, including one whose layout holds the portlet, get 401 and no node data (FR-001). Every answer
 * names the node that built it and when (FR-004). Reads use only what the node already holds and never run a check
 * (FR-014). While {@link ObservabilityFeature} is off, which is the default, every endpoint answers 404.
 */
@Path("/v1/observability")
@Tag(name = "Observability")
public class ObservabilityResource {

    /** How much longer than the longest check timeout a re-run is waited for. */
    private static final Duration RERUN_GRACE = Duration.ofSeconds(5);

    private final WebResource webResource;
    private final Supplier<ObservabilityHealthService> healthService;
    private final Supplier<NodeIdentity> nodeIdentity;

    /**
     * Creates the resource over the node's shared health state and identity, which are looked up on first use so
     * that a request answered 404 while the feature is off does none of that work.
     */
    public ObservabilityResource() {
        this(new WebResource(), Suppliers.memoize(ObservabilityHealthService::new),
                Suppliers.memoize(NodeIdentity::getInstance));
    }

    /**
     * Creates the resource with the given collaborators.
     *
     * @param webResource   the request initialiser
     * @param healthService the health service
     * @param nodeIdentity  the node identity
     */
    @VisibleForTesting
    public ObservabilityResource(final WebResource webResource, final ObservabilityHealthService healthService,
            final NodeIdentity nodeIdentity) {
        this(webResource, () -> healthService, () -> nodeIdentity);
    }

    private ObservabilityResource(final WebResource webResource,
            final Supplier<ObservabilityHealthService> healthService, final Supplier<NodeIdentity> nodeIdentity) {
        this.webResource = webResource;
        this.healthService = healthService;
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
     * results the checks have. A check that reports from its own events keeps its latest event result, with that
     * result's own time, instead of running. By default that is the database check, which holds an event result
     * from startup ("Initial health check") until its status changes. The scheduled checks are not affected
     * (FR-009).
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
                    + "not be recorded. A check that reports from its own events keeps its latest event result, "
                    + "with that result's own lastChecked, instead of running. By default that is the database "
                    + "check, which holds an event result from startup (\"Initial health check\") until its "
                    + "status changes. "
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
