package com.dotcms.rest.api.v1.observability;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.LogLevelEngine;
import com.dotcms.observability.logviewer.InvalidLogFilterException;
import com.dotcms.observability.logviewer.LogCapture;
import com.dotcms.observability.logviewer.LogDownloadWriter;
import com.dotcms.observability.logviewer.LogEntry;
import com.dotcms.observability.logviewer.LogFilter;
import com.dotcms.observability.logviewer.LogQueryResult;
import com.dotcms.observability.logviewer.LogQueryService;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.business.Role;
import com.liferay.portal.model.User;
import com.google.common.base.Suppliers;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.control.Try;
import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.GET;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;

/**
 * The Log viewer: reads and downloads the log entries this node holds in memory (FR-046 to FR-052,
 * {@code contracts/log-viewer-api.md}). Nothing is read from log files and nothing is stored. Every method requires
 * the CMS Administrator role.
 */
@Path("/v1/observability/logs")
@Tag(name = "Observability")
public class ObservabilityLogResource {

    static final int DEFAULT_LIMIT = 2_000;
    private static final String TEXT_PLAIN_UTF8 = "text/plain; charset=utf-8";

    private final WebResource webResource;
    private final Supplier<LogCapture> capture = Suppliers.memoize(LogCapture::get);
    private final Supplier<NodeIdentity> nodeIdentity = Suppliers.memoize(NodeIdentity::getInstance);

    /** Creates the resource over this node's capture, which is looked up on first use so a 404 does no work. */
    public ObservabilityLogResource() {
        this(new WebResource());
    }

    /**
     * Creates the resource with the given {@link WebResource}, so tests can answer for the caller.
     *
     * @param webResource checks the caller
     */
    ObservabilityLogResource(final WebResource webResource) {
        this.webResource = webResource;
    }

    /**
     * Returns the newest matching entries this node holds, newer than {@code after} and older than {@code before}.
     *
     * @param request the current request
     * @param response the current response
     * @param level minimum level
     * @param logger comma-separated parts of names
     * @param names comma-separated scoped names
     * @param text literal text in the message or stack trace
     * @param from inclusive start, ISO-8601
     * @param to inclusive end, ISO-8601
     * @param after only entries with a larger sequence number; -1 by default
     * @param before only entries with a smaller sequence number
     * @param limit the most entries to return; 2,000 by default, at most the buffer size
     * @return the page and the state of the buffer
     */
    @Operation(operationId = "getObservabilityLogs", summary = "Read this node's held log entries",
            description = "Returns the newest log entries this node holds in memory that match the filters, newer"
                    + " than after and older than before, at most limit of them, oldest first, with how many match,"
                    + " how many were left out or dropped, the cursor for the next poll, the state of the buffer and"
                    + " the names asked for that write less detail than the level asked for. Text is returned"
                    + " exactly as captured. Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Entries read", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLogEntriesView.class))),
            @ApiResponse(responseCode = "400", description = "INVALID_LOG_LEVEL, INVALID_LOGGER_FILTER,"
                    + " INVALID_NAMES_FILTER, INVALID_TEXT_FILTER, INVALID_RANGE or INVALID_LOG_PAGING",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getLogs(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Minimum level: TRACE, DEBUG, INFO, WARN, ERROR or FATAL, in any letter case")
            @QueryParam("level") final String level,
            @Parameter(description = "Comma-separated parts of logger names, matched without regard to case")
            @QueryParam("logger") final String logger,
            @Parameter(description = "Comma-separated package or class names; names below them match too")
            @QueryParam("names") final String names,
            @Parameter(description = "Literal text in the message or stack trace, without regard to case")
            @QueryParam("text") final String text,
            @Parameter(description = "Inclusive start of the time range, ISO-8601") @QueryParam("from")
            final String from,
            @Parameter(description = "Inclusive end of the time range, ISO-8601") @QueryParam("to") final String to,
            @Parameter(description = "Only entries with a larger sequence number; -1 for all") @QueryParam("after")
            final String after,
            @Parameter(description = "Only entries with a smaller sequence number") @QueryParam("before")
            final String before,
            @Parameter(description = "Most entries to return, 1 to the buffer size; 2,000 by default")
            @QueryParam("limit") final String limit) {
        final User user = init(request, response);
        try {
            final LogFilter filter = LogFilter.parse(level, logger, names, text, from, to);
            final long afterSeq = parseLong(after, -1L, -1L, "after");
            final Long beforeSeq = before == null || before.isBlank() ? null : parseLong(before, 0L, 1L, "before");
            final int maxEntries = capture.get().buffer().maxEntries();
            final long pageSize = parseLong(limit, DEFAULT_LIMIT, 1L, "limit");
            if (pageSize > maxEntries) {
                throw new InvalidLogFilterException("INVALID_LOG_PAGING", "limit");
            }
            final LogQueryResult result = service().query(filter, afterSeq, beforeSeq, (int) pageSize);
            return Response.ok(new ResponseEntityLogEntriesView(LogEntriesView.of(NodeView.of(nodeIdentity.get()),
                    Instant.now().toString(), result, capture.get().capturingSince()))).build();
        } catch (final InvalidLogFilterException e) {
            throw ObservabilityErrors.badRequest(user, e.errorCode(), e.fieldName());
        }
    }

    /**
     * Streams every held entry that matches the filters as a text file, with times in the given zone.
     *
     * @param request the current request
     * @param response the current response
     * @param level minimum level
     * @param logger comma-separated parts of names
     * @param names comma-separated scoped names
     * @param text literal text in the message or stack trace
     * @param from inclusive start, ISO-8601
     * @param to inclusive end, ISO-8601
     * @param nodes {@code this}; {@code all} is not offered yet
     * @param tz IANA zone id for the times; UTC by default
     * @return the file
     */
    @Operation(operationId = "downloadObservabilityLogs", summary = "Download this node's held log entries",
            description = "Streams every log entry this node holds that matches the filters, not only those loaded"
                    + " in the browser, as a text file. Each entry starts with its time and offset from UTC in the"
                    + " zone tz, then the level, thread, node and logger. Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The file", content = @Content(
                    mediaType = TEXT_PLAIN_UTF8, schema = @Schema(type = "string"))),
            @ApiResponse(responseCode = "400", description = "INVALID_LOG_LEVEL, INVALID_LOGGER_FILTER,"
                    + " INVALID_NAMES_FILTER, INVALID_TEXT_FILTER, INVALID_RANGE, INVALID_TIME_ZONE or INVALID_NODES",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/download")
    @NoCache
    @Produces({TEXT_PLAIN_UTF8, MediaType.APPLICATION_JSON})
    public Response downloadLogs(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Minimum level: TRACE, DEBUG, INFO, WARN, ERROR or FATAL, in any letter case")
            @QueryParam("level") final String level,
            @Parameter(description = "Comma-separated parts of logger names, matched without regard to case")
            @QueryParam("logger") final String logger,
            @Parameter(description = "Comma-separated package or class names; names below them match too")
            @QueryParam("names") final String names,
            @Parameter(description = "Literal text in the message or stack trace, without regard to case")
            @QueryParam("text") final String text,
            @Parameter(description = "Inclusive start of the time range, ISO-8601") @QueryParam("from")
            final String from,
            @Parameter(description = "Inclusive end of the time range, ISO-8601") @QueryParam("to") final String to,
            @Parameter(description = "Which nodes: this") @QueryParam("nodes") final String nodes,
            @Parameter(description = "IANA time zone id for the times; UTC by default") @QueryParam("tz")
            final String tz) {
        final User user = init(request, response);
        try {
            final LogFilter filter = LogFilter.parse(level, logger, names, text, from, to);
            if (nodes != null && !nodes.isBlank() && !"this".equals(nodes)) {
                throw new InvalidLogFilterException("INVALID_NODES", "nodes");
            }
            final ZoneId zone = LogDownloadWriter.parseZone(tz);
            final LogDownloadWriter writer = new LogDownloadWriter(zone, nodeIdentity.get().name());
            final List<LogEntry> entries = service().matching(filter);
            final StreamingOutput stream = out -> writer.write(entries,
                    new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8)));
            return Response.ok(stream, TEXT_PLAIN_UTF8)
                    .header("Content-Disposition", "attachment; filename=\"" + writer.fileName(Instant.now()) + "\"")
                    .build();
        } catch (final InvalidLogFilterException e) {
            throw ObservabilityErrors.badRequest(user, e.errorCode(), e.fieldName());
        }
    }

    /**
     * Makes a query service over this node's buffer, reading effective levels from the level engine.
     *
     * @return the service
     */
    private LogQueryService service() {
        final LogLevelEngine engine = CDIUtils.getBeanThrows(LogLevelEngine.class);
        return new LogQueryService(capture.get().buffer(),
                name -> Try.of(() -> engine.currentState(name).effectiveLevel()).getOrNull());
    }

    /**
     * Parses a whole-number paging parameter.
     *
     * @param value the parameter
     * @param defaultValue the value when it is not set
     * @param min the smallest value accepted
     * @param field the parameter name, for the refusal
     * @return the value
     */
    private static long parseLong(final String value, final long defaultValue, final long min, final String field) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        final Long parsed = Try.of(() -> Long.parseLong(value.trim())).getOrNull();
        if (parsed == null || parsed < min) {
            throw new InvalidLogFilterException("INVALID_LOG_PAGING", field);
        }
        return parsed;
    }

    /**
     * Answers 404 while the Observability feature is off, before the caller is looked at; otherwise requires a
     * back-end user with the CMS Administrator role.
     *
     * @param request the current request
     * @param response the current response
     * @return the user
     */
    private User init(final HttpServletRequest request, final HttpServletResponse response) {
        if (!ObservabilityFeature.isEnabled()) {
            throw new NotFoundException();
        }
        return new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .init().getUser();
    }
}
