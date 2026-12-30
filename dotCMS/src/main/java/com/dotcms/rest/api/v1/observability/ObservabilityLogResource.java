package com.dotcms.rest.api.v1.observability;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.cluster.NodeAnswer;
import com.dotcms.observability.cluster.NodeQueryClient;
import com.dotcms.observability.cluster.NodeReply;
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
import java.io.Closeable;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.glassfish.jersey.server.CloseableService;

/**
 * The Log viewer: reads and downloads the log entries this node holds in memory (FR-046 to FR-052,
 * {@code contracts/log-viewer-api.md}). Nothing is read from log files and nothing is stored. Every method requires
 * the CMS Administrator role.
 */
@Path("/v1/observability/logs")
@Tag(name = "Observability")
public class ObservabilityLogResource {

    static final int DEFAULT_LIMIT = 2_000;
    private static final String LOGS_QUERY = "logs";
    private static final String TEXT_PLAIN_UTF8 = "text/plain; charset=utf-8";
    /**
     * Held from the start of an all-nodes download until it is written: it holds every node's entries in memory, so
     * this node builds one at a time.
     */
    private static final Semaphore ALL_NODES_DOWNLOAD = new Semaphore(1);
    /** How long an all-nodes download waits for the one before it before it is refused. */
    private static final Duration DOWNLOAD_TURN_WAIT = Duration.ofSeconds(10);

    private final WebResource webResource;
    private final Supplier<LogCapture> capture = Suppliers.memoize(LogCapture::get);
    private final Supplier<NodeIdentity> nodeIdentity;
    private final Supplier<NodeQueryClient> nodeQueryClient;
    private final Duration downloadTurnWait;

    /** Closes what it is given when the request ends; set by the server, {@code null} when constructed directly. */
    @Context
    CloseableService closeables;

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
        this.nodeIdentity = Suppliers.memoize(NodeIdentity::getInstance);
        this.nodeQueryClient = NodeQueryClient::getInstance;
        this.downloadTurnWait = DOWNLOAD_TURN_WAIT;
    }

    /**
     * Creates the resource with the given collaborators, so tests can answer for the caller and the other nodes.
     *
     * @param webResource checks the caller
     * @param nodeQueryClient asks the other nodes
     * @param nodeIdentity this node's identity
     */
    ObservabilityLogResource(final WebResource webResource, final NodeQueryClient nodeQueryClient,
            final NodeIdentity nodeIdentity) {
        this(webResource, nodeQueryClient, nodeIdentity, DOWNLOAD_TURN_WAIT);
    }

    /**
     * As above, with a chosen wait for an all-nodes download's turn.
     *
     * @param webResource checks the caller
     * @param nodeQueryClient asks the other nodes
     * @param nodeIdentity this node's identity
     * @param downloadTurnWait how long an all-nodes download waits for the one before it
     */
    ObservabilityLogResource(final WebResource webResource, final NodeQueryClient nodeQueryClient,
            final NodeIdentity nodeIdentity, final Duration downloadTurnWait) {
        this.webResource = webResource;
        this.nodeIdentity = () -> nodeIdentity;
        this.nodeQueryClient = () -> nodeQueryClient;
        this.downloadTurnWait = downloadTurnWait;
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
            if ("all".equals(limit)) {
                // Every held entry is for downloads and other nodes, not for a page of this endpoint.
                throw new InvalidLogFilterException("INVALID_LOG_PAGING", "limit");
            }
            return Response.ok(new ResponseEntityLogEntriesView(page(filter, afterSeq, beforeSeq, limit))).build();
        } catch (final InvalidLogFilterException e) {
            throw ObservabilityErrors.badRequest(user, e.errorCode(), e.fieldName());
        }
    }

    /**
     * Returns the newest matching entries of every running node, each asked from its own cursor for at most 2,000
     * entries, merged in time order and labelled with their node. A node that does not answer within 5 seconds is
     * listed as not answering and the others' entries are still returned; the nodes are asked together, so those 5
     * seconds bound the wait (FR-053).
     *
     * @param request the current request
     * @param response the current response
     * @param level minimum level
     * @param logger comma-separated parts of names
     * @param names comma-separated scoped names
     * @param text literal text in the message or stack trace
     * @param from inclusive start, ISO-8601
     * @param to inclusive end, ISO-8601
     * @param after each node's cursor as {@code serverId:seq} pairs separated by commas; none for the newest page
     * @return the merged page
     */
    @Operation(operationId = "getObservabilityClusterLogs", summary = "Read every node's held log entries",
            description = "Asks every running node for its newest held log entries that match the filters, newer"
                    + " than that node's cursor in after, at most 2,000 per node, and returns them in one list"
                    + " ordered by time, each labelled with its node, with how each node answered. A node that"
                    + " does not answer within 5 seconds is listed as NOT_ANSWERING. Requires the CMS"
                    + " Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Entries read", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityClusterLogEntriesView.class))),
            @ApiResponse(responseCode = "400", description = "INVALID_LOG_LEVEL, INVALID_LOGGER_FILTER,"
                    + " INVALID_NAMES_FILTER, INVALID_TEXT_FILTER, INVALID_RANGE or INVALID_LOG_PAGING",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/cluster")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getClusterLogs(@Context final HttpServletRequest request,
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
            @Parameter(description = "Each node's cursor as serverId:seq pairs separated by commas; none for the"
                    + " newest page") @QueryParam("after") final String after) {
        final User user = init(request, response);
        try {
            final LogFilter filter = LogFilter.parse(level, logger, names, text, from, to);
            final Map<String, Long> cursors = ClusterLogMerger.parseCursors(after);
            final Map<String, String> filterParams = filterParams(level, logger, names, text, from, to);
            final List<NodeReply> replies = nodeQueryClient.get().askAll(LOGS_QUERY, serverId -> {
                final Map<String, String> params = new LinkedHashMap<>(filterParams);
                params.put("after", String.valueOf(cursors.getOrDefault(serverId, -1L)));
                params.put("limit", String.valueOf(DEFAULT_LIMIT));
                return params;
            }, user.getUserId(), () -> page(filter, cursors.getOrDefault(nodeIdentity.get().serverId(), -1L), null,
                    String.valueOf(DEFAULT_LIMIT)), LogEntriesView.class);
            return Response.ok(new ResponseEntityClusterLogEntriesView(ClusterLogMerger.merge(
                    NodeView.of(nodeIdentity.get()), Instant.now().toString(), replies))).build();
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
     * @param nodes {@code this} (the default) or {@code all} for every running node
     * @param tz IANA zone id for the times; UTC by default
     * @return the file
     */
    @Operation(operationId = "downloadObservabilityLogs", summary = "Download this node's held log entries",
            description = "Streams every log entry this node holds that matches the filters, not only those loaded"
                    + " in the browser, as a text file. Each entry starts with its time and offset from UTC in the"
                    + " zone tz, then the level, thread, node and logger. With nodes=all, every running node is"
                    + " asked, the entries are merged by time, and the file ends with a line for each node that"
                    + " did not answer within 5 seconds. A node builds one such download at a time and refuses another"
                    + " with 429. Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The file", content = @Content(
                    mediaType = TEXT_PLAIN_UTF8, schema = @Schema(type = "string"))),
            @ApiResponse(responseCode = "400", description = "INVALID_LOG_LEVEL, INVALID_LOGGER_FILTER,"
                    + " INVALID_NAMES_FILTER, INVALID_TEXT_FILTER, INVALID_RANGE, INVALID_TIME_ZONE or INVALID_NODES",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "429", description = "LOG_DOWNLOAD_BUSY: another all-nodes download is"
                    + " running", content = @Content(mediaType = "application/json")),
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
            @Parameter(description = "Which nodes: this (the default) or all") @QueryParam("nodes")
            final String nodes,
            @Parameter(description = "IANA time zone id for the times; UTC by default") @QueryParam("tz")
            final String tz) {
        final User user = init(request, response);
        try {
            final LogFilter filter = LogFilter.parse(level, logger, names, text, from, to);
            final boolean allNodes = "all".equals(nodes);
            if (nodes != null && !nodes.isBlank() && !"this".equals(nodes) && !allNodes) {
                throw new InvalidLogFilterException("INVALID_NODES", "nodes");
            }
            final ZoneId zone = LogDownloadWriter.parseZone(tz);
            if (allNodes) {
                return downloadAllNodes(user, filter, filterParams(level, logger, names, text, from, to), zone);
            }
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
     * Answers the {@code logs} node query for another node: this node's page for the filter parameters,
     * {@code after} (default -1) and {@code limit} (default 2,000; {@code all} for every held entry).
     *
     * @param params the query parameters
     * @param user the requesting user, for an error message
     * @return this node's page
     */
    LogEntriesView nodeLogs(final Map<String, String> params, final User user) {
        try {
            final LogFilter filter = LogFilter.parse(params.get("level"), params.get("logger"), params.get("names"),
                    params.get("text"), params.get("from"), params.get("to"));
            return page(filter, parseLong(params.get("after"), -1L, -1L, "after"), null, params.get("limit"));
        } catch (final InvalidLogFilterException e) {
            throw ObservabilityErrors.badRequest(user, e.errorCode(), e.fieldName());
        }
    }

    /**
     * Reads one page of this node's buffer.
     *
     * @param filter the filter
     * @param after only entries with a larger sequence number
     * @param before only entries with a smaller sequence number, or {@code null}
     * @param limit the most entries, 2,000 when not set, every held entry when {@code all}
     * @return the page
     * @throws InvalidLogFilterException when the limit is not a number from 1 to the buffer size
     */
    private LogEntriesView page(final LogFilter filter, final long after, final Long before, final String limit) {
        final int maxEntries = capture.get().buffer().maxEntries();
        final long pageSize = "all".equals(limit) ? maxEntries : parseLong(limit, DEFAULT_LIMIT, 1L, "limit");
        if (pageSize > maxEntries) {
            throw new InvalidLogFilterException("INVALID_LOG_PAGING", "limit");
        }
        final LogQueryResult result = service().query(filter, after, before, (int) pageSize);
        return LogEntriesView.of(NodeView.of(nodeIdentity.get()), Instant.now().toString(), result,
                capture.get().capturingSince());
    }

    /**
     * Asks every running node for every held entry that matches and streams them merged by time, each with its
     * node, then a line for each node that did not answer. The nodes are asked once the response is being written.
     * While another all-nodes download is being built, this one waits a short while and is then refused with 429
     * {@code LOG_DOWNLOAD_BUSY}, before anything is sent.
     */
    private Response downloadAllNodes(final User user, final LogFilter filter, final Map<String, String> filterParams,
            final ZoneId zone) {
        if (!takeDownloadTurn()) {
            return ObservabilityErrors.error(user, 429, "LOG_DOWNLOAD_BUSY", null, null);
        }
        final AtomicBoolean held = new AtomicBoolean(true);
        final Closeable giveUpTurn = () -> {
            if (held.getAndSet(false)) {
                ALL_NODES_DOWNLOAD.release();
            }
        };
        // Gives the turn up when the request ends, in case the file below is never written.
        if (closeables != null) {
            closeables.add(giveUpTurn);
        }
        final NodeView self = NodeView.of(nodeIdentity.get());
        final LogDownloadWriter writer = new LogDownloadWriter(zone, "all-nodes");
        final StreamingOutput stream = out -> {
            try (giveUpTurn) {
                final List<NodeReply> replies = nodeQueryClient.get().askAll(LOGS_QUERY, serverId -> {
                    final Map<String, String> params = new LinkedHashMap<>(filterParams);
                    params.put("limit", "all");
                    return params;
                }, user.getUserId(), () -> page(filter, -1L, null, "all"), LogEntriesView.class);
                final ClusterLogEntriesView merged = ClusterLogMerger.merge(self, Instant.now().toString(), replies);
                final Writer file = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
                for (final ClusterLogEntryView entry : merged.entries()) {
                    file.write(writer.format(new LogEntry(entry.seq(), entry.timestamp(), entry.level(),
                            entry.logger(), entry.thread(), entry.message(), entry.thrown(), entry.messageTruncated(),
                            entry.thrownTruncated(), 0), entry.nodeName()));
                }
                for (final ClusterLogEntriesView.NodeLogsView node : merged.nodes()) {
                    if (node.answer() != NodeAnswer.ANSWERED) {
                        file.write(writer.unansweredLine(node.name(), node.serverId(), node.answer().name()));
                    }
                }
                file.flush();
            }
        };
        return Response.ok(stream, TEXT_PLAIN_UTF8)
                .header("Content-Disposition", "attachment; filename=\"" + writer.fileName(Instant.now()) + "\"")
                .build();
    }

    private boolean takeDownloadTurn() {
        try {
            return ALL_NODES_DOWNLOAD.tryAcquire(downloadTurnWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The filter parameters that are set, to pass on to other nodes.
     */
    private static Map<String, String> filterParams(final String level, final String logger, final String names,
            final String text, final String from, final String to) {
        final Map<String, String> params = new LinkedHashMap<>();
        final String[][] pairs = {{"level", level}, {"logger", logger}, {"names", names}, {"text", text},
                {"from", from}, {"to", to}};
        for (final String[] pair : pairs) {
            if (pair[1] != null && !pair[1].isBlank()) {
                params.put(pair[0], pair[1]);
            }
        }
        return params;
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
