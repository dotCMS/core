package com.dotcms.rest.api.v1.index;

import com.dotcms.content.index.migration.drift.DriftException;
import com.dotcms.content.index.migration.drift.DriftFilters;
import com.dotcms.content.index.migration.drift.DriftSlot;
import com.dotcms.content.index.migration.drift.IndexDriftPage;
import com.dotcms.content.index.migration.drift.IndexDriftService;
import com.dotcms.content.index.migration.drift.IndexDriftServiceFactory;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.google.common.annotations.VisibleForTesting;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import javax.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletResponse;
import javax.enterprise.context.ApplicationScoped;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

/**
 * Internal, read-only report of the documents on which the database and a content slot's OpenSearch
 * index disagree (issue #38752): missing from the index, present in the index with no database row,
 * or indexed at another version. Each row says what the reindex queue knows about it.
 *
 * <p><strong>Not public.</strong> Hidden from the OpenAPI document and restricted, like the readiness
 * report, to CMS administrators who also hold the migration support role. Everyone else gets a 403
 * that does not mention the migration. One call runs at a time across the cluster, and every call is
 * bounded in time and in the rows it reads.</p>
 */
@Path("/v1/index/migration/drift")
@ApplicationScoped
@Hidden
public class IndexDriftResource {

    /** The text of every 403: it does not say what the endpoint is for. */
    public static final String ACCESS_DENIED = "Access denied";

    /** Longest {@code contentType} accepted. */
    public static final int MAX_CONTENT_TYPE_LENGTH = 255;

    /** The access gate shared with the readiness report, so both always admit the same users. */
    static final Predicate<User> DEFAULT_ACCESS_GATE = MigrationReadinessResource::isMigrationSupportUser;

    /**
     * The body of an error response: a message for the caller, never a stack trace, a statement or a
     * cluster address.
     *
     * @param message what went wrong
     */
    public record DriftError(String message) {}

    private final WebResource webResource;
    private final Supplier<IndexDriftService> service;
    private final Predicate<User> accessGate;

    /** The default and largest {@code limit}. */
    public static final int MAX_LIMIT = 1000;

    /** Creates the resource wired to the live service and the readiness access gate. */
    public IndexDriftResource() {
        this(new WebResource(), IndexDriftServiceFactory::create, DEFAULT_ACCESS_GATE);
    }

    /**
     * Creates the resource with its collaborators, for tests.
     *
     * @param webResource authenticates the caller
     * @param service     builds the service for a call; only invoked once the request is valid
     * @param accessGate  decides who may read the report
     */
    @VisibleForTesting
    IndexDriftResource(final WebResource webResource, final Supplier<IndexDriftService> service,
            final Predicate<User> accessGate) {
        this.webResource = webResource;
        this.service = service;
        this.accessGate = accessGate;
    }

    /**
     * Returns one page of the drift report for a slot.
     *
     * @param request     the HTTP request
     * @param response    the HTTP response
     * @param index       {@code working} or {@code live}
     * @param limit       the most rows to return, 1 to 1000 (default 1000)
     * @param cursor      the cursor of the previous page, absent to start a walk
     * @param contentType optional content type variable to keep
     * @param since       optional ISO-8601 instant; only rows changed at or after it are kept
     * @return the page, or an error status
     */
    @GET
    @NoCache
    @Hidden
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        operationId = "getIndexDrift",
        summary = "ES→OS migration: documents drifting between the database and OpenSearch (internal, role-gated)",
        description =
            "Read-only. Restricted to CMS admins holding the migration support role (403 otherwise). "
            + "Walks the slot's database rows and its OpenSearch index in windows of at most 1000 keys "
            + "and returns each document that is MISSING (database row, no document), EXTRA (document, "
            + "no database row or, on the live slot, no live version) or STALE (another inode indexed), "
            + "with what the reindex queue knows about it (queued, retrying, parked, none). Pass the "
            + "returned cursor to continue; no cursor means the walk is complete. 409 when the slot's "
            + "index changed or the phase has no OpenSearch target; 429 while another call runs; 503 "
            + "when a time limit was hit or OpenSearch answered partially.",
        tags = {"Internal APIs"},
        responses = {
            @ApiResponse(responseCode = "200", description = "One page of the report",
                content = @Content(schema = @Schema(implementation = IndexDriftPage.class))),
            @ApiResponse(responseCode = "400", description = "Invalid parameter or cursor",
                content = @Content(schema = @Schema(implementation = DriftError.class))),
            @ApiResponse(responseCode = "401", description = "No authenticated backend user"),
            @ApiResponse(responseCode = "403", description = "Access denied"),
            @ApiResponse(responseCode = "409", description = "Slot index changed, missing, or no OpenSearch target",
                content = @Content(schema = @Schema(implementation = DriftError.class))),
            @ApiResponse(responseCode = "429", description = "Another drift call is running",
                content = @Content(schema = @Schema(implementation = DriftError.class))),
            @ApiResponse(responseCode = "503", description = "Time limit hit or partial OpenSearch answer",
                content = @Content(schema = @Schema(implementation = DriftError.class)))
        })
    public Response drift(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Slot to compare: working or live", required = true)
            @QueryParam("index") final String index,
            @Parameter(description = "Most rows to return, 1 to 1000 (default 1000)")
            @QueryParam("limit") final String limit,
            @Parameter(description = "Cursor returned by the previous call")
            @QueryParam("cursor") final String cursor,
            @Parameter(description = "Content type variable to keep")
            @QueryParam("contentType") final String contentType,
            @Parameter(description = "ISO-8601 instant; keep rows changed at or after it")
            @QueryParam("since") final String since) {

        final User user = new WebResource.InitBuilder(webResource)
                .requestAndResponse(request, response)
                .requiredBackendUser(true)
                .rejectWhenNoUser(true)
                .init()
                .getUser();
        if (!accessGate.test(user)) {
            Logger.debug(IndexDriftResource.class, () -> "Drift report refused to a user without access");
            throw new ForbiddenException(ACCESS_DENIED);
        }

        final IndexDriftService.Request driftRequest;
        try {
            driftRequest = new IndexDriftService.Request(parseSlot(index), parseLimit(limit),
                    UtilMethods.isSet(cursor) ? cursor : null,
                    new DriftFilters(parseContentType(contentType), parseSince(since)));
        } catch (DriftException e) {
            return error(e);
        }

        try {
            final IndexDriftPage page = service.get().run(driftRequest);
            SecurityLogger.logInfo(IndexDriftResource.class, "Drift report read by user "
                    + user.getUserId() + ": slot " + page.slot() + ", " + page.rows().size()
                    + " rows, stoppedOnDeadline " + page.stoppedOnDeadline());
            // Returned as it is, without the ResponseEntityView envelope, like the readiness report.
            return Response.ok(page).build();
        } catch (DriftException e) {
            return error(e);
        }
    }

    private static DriftSlot parseSlot(final String index) {
        return Optional.ofNullable(index)
                .flatMap(value -> DriftSlot.parse(value.toLowerCase(Locale.ROOT)))
                .orElseThrow(() -> badRequest("Parameter 'index' must be 'working' or 'live'."));
    }

    private static int parseLimit(final String limit) {
        if (!UtilMethods.isSet(limit)) {
            return MAX_LIMIT;
        }
        final int value;
        try {
            value = Integer.parseInt(limit.trim());
        } catch (NumberFormatException e) {
            throw badRequest("Parameter 'limit' must be a whole number from 1 to " + MAX_LIMIT + ".");
        }
        if (value < 1 || value > MAX_LIMIT) {
            throw badRequest("Parameter 'limit' must be a whole number from 1 to " + MAX_LIMIT + ".");
        }
        return value;
    }

    private static String parseContentType(final String contentType) {
        if (!UtilMethods.isSet(contentType)) {
            return null;
        }
        if (contentType.length() > MAX_CONTENT_TYPE_LENGTH) {
            throw badRequest("Parameter 'contentType' must be at most " + MAX_CONTENT_TYPE_LENGTH
                    + " characters.");
        }
        return contentType;
    }

    private static Instant parseSince(final String since) {
        if (!UtilMethods.isSet(since)) {
            return null;
        }
        try {
            return Instant.parse(since.trim());
        } catch (DateTimeParseException e) {
            throw badRequest("Parameter 'since' must be an ISO-8601 instant, e.g. 2026-11-01T00:00:00Z.");
        }
    }

    private static DriftException badRequest(final String message) {
        return new DriftException(DriftException.Kind.BAD_REQUEST, message);
    }

    /**
     * Maps a refusal to its status. Only the message written for the caller goes in the body; the
     * cause stays in the server log. Rejections are logged at debug so that a caller looping on them
     * cannot flood the log; a failure to answer is logged once at warn where it happened.
     */
    private static Response error(final DriftException e) {
        if (e.kind() != DriftException.Kind.UNAVAILABLE) {
            Logger.debug(IndexDriftResource.class, () -> "Drift report refused (" + e.kind() + "): "
                    + e.getMessage());
        } else if (e.getCause() == null) {
            // Failures with a cause were already logged where they happened.
            Logger.warn(IndexDriftResource.class, "Drift report could not answer: " + e.getMessage());
        }
        return Response.status(e.kind().httpStatus()).entity(new DriftError(e.getMessage())).build();
    }
}
