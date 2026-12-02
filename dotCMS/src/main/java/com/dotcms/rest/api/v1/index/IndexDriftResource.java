package com.dotcms.rest.api.v1.index;

import com.dotcms.content.index.migration.drift.IndexDriftPage;
import com.dotcms.rest.annotation.NoCache;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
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
@Hidden
public class IndexDriftResource {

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
            @ApiResponse(responseCode = "400", description = "Invalid parameter or cursor"),
            @ApiResponse(responseCode = "401", description = "No authenticated backend user"),
            @ApiResponse(responseCode = "403", description = "Access denied"),
            @ApiResponse(responseCode = "409", description = "Slot index changed, missing, or no OpenSearch target"),
            @ApiResponse(responseCode = "429", description = "Another drift call is running"),
            @ApiResponse(responseCode = "503", description = "Time limit hit or partial OpenSearch answer")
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
        throw new UnsupportedOperationException("not implemented yet");
    }
}
