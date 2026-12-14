package com.dotcms.rest.api.v1.observability;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.ChangeOrigin;
import com.dotcms.observability.logging.LogLevelEngine;
import com.dotcms.observability.logging.LogProfile;
import com.dotcms.observability.logging.LogProfileCatalog;
import com.dotcms.observability.logging.LoggingChange;
import com.dotcms.observability.logging.LoggingChangeError;
import com.dotcms.observability.logging.LoggingChangeException;
import com.dotcms.observability.logging.LoggingChangeNote;
import com.dotcms.observability.logging.LoggingChangeRecord;
import com.dotcms.observability.logging.LoggingChangeResult;
import com.dotcms.observability.logging.LoggingChangeService;
import com.dotcms.observability.logging.LoggingStateReconciler;
import com.dotcms.rest.MessageEntity;
import com.dotcms.rest.Pagination;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.business.Role;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.control.Try;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.PATCH;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

/**
 * Log profiles, logger levels, logging changes and the record of changes of the observability portlet. Every method
 * requires the CMS Administrator role. Writes go through {@link LoggingChangeService}, which applies the change on
 * every running node and reports which confirmed; reads are served from this node's memory.
 */
@Path("/v1/observability/logging")
@Tag(name = "Observability")
public class ObservabilityLoggingResource {

    private static final int MAX_PER_PAGE = 100;
    private static final int MAX_FILTER_LENGTH = 300;
    private static final Duration DEFAULT_HISTORY = Duration.ofDays(30);

    private final WebResource webResource;

    /** Creates the resource with a new {@link WebResource}. */
    public ObservabilityLoggingResource() {
        this(new WebResource());
    }

    /**
     * Creates the resource with the given {@link WebResource}, so tests can answer for the caller.
     *
     * @param webResource checks the caller
     */
    ObservabilityLoggingResource(final WebResource webResource) {
        this.webResource = webResource;
    }

    /**
     * Lists the shipped log profiles, each with the id of its active change.
     *
     * @param request  the current request
     * @param response the current response
     * @return the profiles
     */
    @Operation(operationId = "getObservabilityLogProfiles", summary = "List the log profiles",
            description = "Lists the shipped log profiles with their translated name and description, volume, the"
                    + " packages and classes each sets to DEBUG, and the id of the profile's active change, if any."
                    + " Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Profiles listed", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLogProfilesView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/profiles")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getProfiles(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        final User user = init(request, response);
        final Map<String, String> activeByProfile = reconciler().activeChanges().stream()
                .filter(c -> c.profileId().isPresent())
                .collect(Collectors.toMap(c -> c.profileId().get(), LoggingChange::id, (a, b) -> a));
        final List<LogProfileView> profiles = CDIUtils.getBeanThrows(LogProfileCatalog.class).profiles().stream()
                .map(p -> LogProfileView.from(p, text(user, p.nameKey()), text(user, p.descriptionKey()),
                        activeByProfile.get(p.id())))
                .collect(Collectors.toList());
        return Response.ok(new ResponseEntityLogProfilesView(profiles, List.of(), null)).build();
    }

    /**
     * Searches the loggers by part of their name, without creating a logger.
     *
     * @param request  the current request
     * @param response the current response
     * @param filter   part of a name, at most 300 characters
     * @param page     the page, from 1
     * @param perPage  entries per page, 1 to 100
     * @return the loggers with their levels and where the levels come from
     */
    @Operation(operationId = "getObservabilityLoggers", summary = "Search the loggers and their levels",
            description = "Searches registered loggers, configured logger configurations and the names held by a"
                    + " logging change for a part of a name, and returns each with its effective level, its own"
                    + " level and where the level comes from. The search never creates a logger. Requires the CMS"
                    + " Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Loggers listed", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggerStatesView.class))),
            @ApiResponse(responseCode = "400", description = "INVALID_PAGING, or a filter over 300 characters",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/loggers")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getLoggers(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Part of a logger, package or class name") @QueryParam("filter")
            final String filter,
            @Parameter(description = "Page, from 1") @QueryParam("page") @DefaultValue("1") final int page,
            @Parameter(description = "Entries per page, 1 to 100") @QueryParam("per_page") @DefaultValue("50")
            final int perPage) {
        final User user = init(request, response);
        if (filter != null && filter.length() > MAX_FILTER_LENGTH) {
            return refusal(new LoggingChangeException(LoggingChangeError.INVALID_LOGGER_NAME, "Filter too long",
                    null, filter.substring(0, 20) + "..."), user);
        }
        final Optional<Response> badPaging = checkPaging(page, perPage, user);
        if (badPaging.isPresent()) {
            return badPaging.get();
        }
        final Map<String, LoggingChange> active = activeById();
        final List<LoggerStateView> loggers = CDIUtils.getBeanThrows(LogLevelEngine.class)
                .find(filter == null ? "" : filter).stream().map(s -> LoggerStateView.from(s, active))
                .collect(Collectors.toList());
        return Response.ok(new ResponseEntityLoggerStatesView(page(loggers, page, perPage), List.of(),
                pagination(loggers, page, perPage))).build();
    }

    /**
     * Turns a profile on or sets a level.
     *
     * @param request  the current request
     * @param response the current response
     * @param form     the change
     * @return 201 with the change, its confirmation and notes
     */
    @Operation(operationId = "createObservabilityLoggingChange", summary = "Turn a log profile on or set a level",
            description = "Turns a log profile on at DEBUG, or sets a level on a logger, package or class (ROOT is the"
                    + " root logger), on every running node. A profile, and a level more detailed than INFO, lasts"
                    + " durationMinutes (1 to 240, default 30); INFO or a less detailed level lasts until it is"
                    + " changed back or the node restarts and takes no duration. The security, admin and activity"
                    + " loggers cannot be changed. Waits up to OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS for the"
                    + " running nodes to confirm. Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "Change made", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggingChangeView.class))),
            @ApiResponse(responseCode = "400", description = "DURATION_OUT_OF_RANGE, DURATION_NOT_ALLOWED,"
                    + " INVALID_LEVEL, INVALID_LOGGER_NAME, PROTECTED_LOGGER or INVALID_CHANGE_TYPE",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404", description = "UNKNOWN_PROFILE",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409", description = "PROFILE_ALREADY_ACTIVE, with the active change",
                    content = @Content(mediaType = "application/json"))})
    @POST
    @Path("/changes")
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response createChange(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @RequestBody(description = "The profile to turn on or the level to set", required = true,
                    content = @Content(schema = @Schema(implementation = LoggingChangeForm.class)))
            final LoggingChangeForm form) {
        final User user = init(request, response);
        return run(user, () -> {
            final String type = form == null ? null : form.type();
            final Optional<Integer> duration = Optional.ofNullable(form == null ? null : form.durationMinutes());
            final LoggingChangeResult result;
            if ("PROFILE".equals(type)) {
                result = service().turnOnProfile(form.profileId(), duration, user);
            } else if ("LEVEL".equals(type)) {
                result = service().setLevel(form.name() == null ? List.of() : List.of(form.name()), form.level(),
                        duration, ChangeOrigin.PORTLET, user);
            } else {
                throw new LoggingChangeException(LoggingChangeError.INVALID_CHANGE_TYPE, "Unknown type " + type);
            }
            return Response.status(Response.Status.CREATED).entity(new ResponseEntityLoggingChangeView(
                    view(result), notes(result.notes(), user), null)).build();
        });
    }

    /**
     * Lists the active changes, from the portlet and from the logger API.
     *
     * @param request  the current request
     * @param response the current response
     * @return the active changes, without confirmations, with the server time the answer was built
     */
    @Operation(operationId = "getObservabilityActiveLoggingChanges", summary = "List the active logging changes",
            description = "Lists every active logging change, made in the portlet or through PUT /api/v1/logger"
                    + " (origin API), from this node's memory without a database read."
                    + " generatedAt, beside the list, is the server time the answer was built. Requires the CMS"
                    + " Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Active changes listed", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggingChangesView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/changes/active")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getActiveChanges(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response) {
        init(request, response);
        final List<LoggingChangeView> active = reconciler().activeChanges().stream()
                .map(c -> LoggingChangeView.from(c, null)).collect(Collectors.toList());
        return Response.ok(new ResponseEntityLoggingChangesView(active, Instant.now())).build();
    }

    /**
     * Reads a change in any state, with its confirmations as they stand now.
     *
     * @param request  the current request
     * @param response the current response
     * @param changeId the change id
     * @return the change
     */
    @Operation(operationId = "getObservabilityLoggingChange", summary = "Read a logging change",
            description = "Reads a logging change in any state, with the confirmations of its last write recomputed"
                    + " from the node states, so confirmations that arrived after the write answered can be seen."
                    + " Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The change", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggingChangeView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404", description = "CHANGE_NOT_FOUND",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/changes/{changeId}")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getChange(@Context final HttpServletRequest request, @Context final HttpServletResponse response,
            @Parameter(description = "The change id", required = true) @PathParam("changeId") final String changeId) {
        final User user = init(request, response);
        return run(user, () -> {
            final LoggingChange change = service().find(changeId).orElseThrow(() -> new LoggingChangeException(
                    LoggingChangeError.CHANGE_NOT_FOUND, "No logging change " + changeId, null, changeId));
            return Response.ok(new ResponseEntityLoggingChangeView(LoggingChangeView.from(change,
                    ConfirmationView.from(service().confirmation(change))), List.of(), null)).build();
        });
    }

    /**
     * Moves the end of a timed change later.
     *
     * @param request  the current request
     * @param response the current response
     * @param changeId the change id
     * @param form     the minutes to add
     * @return the change with its new end time and a fresh confirmation
     */
    @Operation(operationId = "extendObservabilityLoggingChange", summary = "Extend a logging change",
            description = "Adds extendByMinutes (1 to 240) to the end time of an active timed change. The new end"
                    + " may not be later than latestAllowedEndsAt, four hours after the change was first turned on."
                    + " Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Change extended", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggingChangeView.class))),
            @ApiResponse(responseCode = "400", description = "DURATION_OUT_OF_RANGE, END_TIME_BEYOND_MAXIMUM or"
                    + " NOT_EXTENDABLE", content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404", description = "CHANGE_NOT_FOUND",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409", description = "CHANGE_NOT_ACTIVE, with the change",
                    content = @Content(mediaType = "application/json"))})
    @PATCH
    @Path("/changes/{changeId}")
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response extendChange(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "The change id", required = true) @PathParam("changeId") final String changeId,
            @RequestBody(description = "The minutes to add", required = true,
                    content = @Content(schema = @Schema(implementation = ExtendChangeForm.class)))
            final ExtendChangeForm form) {
        final User user = init(request, response);
        return run(user, () -> {
            final int minutes = form == null || form.extendByMinutes() == null ? 0 : form.extendByMinutes();
            return Response.ok(new ResponseEntityLoggingChangeView(view(service().extend(changeId, minutes, user)),
                    List.of(), null)).build();
        });
    }

    /**
     * Turns a change off; for a level change this is the Undo.
     *
     * @param request  the current request
     * @param response the current response
     * @param changeId the change id
     * @return the turned-off change and a fresh confirmation
     */
    @Operation(operationId = "turnOffObservabilityLoggingChange", summary = "Turn a logging change off",
            description = "Turns an active logging change off on every running node and puts each logger it held"
                    + " back to its previous level. Any administrator may turn off any change. Requires the CMS"
                    + " Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Change turned off", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggingChangeView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404", description = "CHANGE_NOT_FOUND",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409", description = "CHANGE_NOT_ACTIVE, with the change",
                    content = @Content(mediaType = "application/json"))})
    @DELETE
    @Path("/changes/{changeId}")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response turnOffChange(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "The change id", required = true) @PathParam("changeId") final String changeId) {
        final User user = init(request, response);
        return run(user, () -> Response.ok(new ResponseEntityLoggingChangeView(
                view(service().turnOff(changeId, user)), List.of(), null)).build());
    }

    /**
     * Reads the record of changes, newest first.
     *
     * @param request  the current request
     * @param response the current response
     * @param from     the earliest time, ISO-8601; 30 days ago when absent
     * @param to       the latest time, ISO-8601; now when absent
     * @param page     the page, from 1
     * @param perPage  entries per page, 1 to 100
     * @return the entries
     */
    @Operation(operationId = "getObservabilityLoggingHistory", summary = "Read the record of logging changes",
            description = "Lists the record of changes, newest first: every profile turned on, extended, turned off"
                    + " or ended by time, and every level set or reverted, with who and when. Served from this"
                    + " node's memory. Requires the CMS Administrator role.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Entries listed", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityChangeRecordEntriesView.class))),
            @ApiResponse(responseCode = "400", description = "INVALID_PAGING or INVALID_RANGE",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in as a CMS Administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @Path("/history")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response getHistory(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Earliest time, ISO-8601") @QueryParam("from") final String from,
            @Parameter(description = "Latest time, ISO-8601") @QueryParam("to") final String to,
            @Parameter(description = "Page, from 1") @QueryParam("page") @DefaultValue("1") final int page,
            @Parameter(description = "Entries per page, 1 to 100") @QueryParam("per_page") @DefaultValue("50")
            final int perPage) {
        final User user = init(request, response);
        final Optional<Response> badPaging = checkPaging(page, perPage, user);
        if (badPaging.isPresent()) {
            return badPaging.get();
        }
        final Instant end;
        final Instant start;
        try {
            end = to == null ? Instant.now() : Instant.parse(to);
            start = from == null ? end.minus(DEFAULT_HISTORY) : Instant.parse(from);
        } catch (final DateTimeParseException e) {
            return refusal(new LoggingChangeException(LoggingChangeError.INVALID_RANGE, e.getMessage()), user);
        }
        if (start.isAfter(end)) {
            return refusal(new LoggingChangeException(LoggingChangeError.INVALID_RANGE, "from is after to"), user);
        }
        final List<ChangeRecordEntryView> entries = reconciler().records().stream()
                .filter(r -> !r.occurredAt().isBefore(start) && !r.occurredAt().isAfter(end))
                .map(ChangeRecordEntryView::from).collect(Collectors.toList());
        return Response.ok(new ResponseEntityChangeRecordEntriesView(page(entries, page, perPage), List.of(),
                pagination(entries, page, perPage))).build();
    }

    /**
     * Checks the caller is a CMS Administrator. Every endpoint of this resource starts here, so while the feature is
     * off they all answer 404, before the caller is looked at, as if the endpoint did not exist.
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

    /** A call that may refuse with a {@link LoggingChangeException}. */
    @FunctionalInterface
    private interface Call {
        Response run();
    }

    private Response run(final User user, final Call call) {
        try {
            return call.run();
        } catch (final LoggingChangeException e) {
            return refusal(e, user);
        }
    }

    /**
     * Builds the answer to a refusal: its status, one error with the code, the translated message and the field, and
     * for a conflict the current change as the entity.
     *
     * @param refusal the refusal
     * @param user    the user, for the language of the message
     * @return the response
     */
    public static Response refusal(final LoggingChangeException refusal, final User user) {
        final LoggingChangeError error = refusal.error();
        final LoggingChangeView current = refusal.currentChange().map(c -> LoggingChangeView.from(c, null))
                .orElse(null);
        return ObservabilityErrors.error(user, error.status(), error.name(), error.fieldName(), current,
                refusal.argument().map(argument -> new Object[]{argument}).orElse(new Object[0]));
    }

    private Optional<Response> checkPaging(final int page, final int perPage, final User user) {
        if (page < 1 || perPage < 1 || perPage > MAX_PER_PAGE) {
            return Optional.of(refusal(new LoggingChangeException(LoggingChangeError.INVALID_PAGING,
                    "page must be 1 or more and per_page 1 to " + MAX_PER_PAGE), user));
        }
        return Optional.empty();
    }

    private static <T> List<T> page(final List<T> all, final int page, final int perPage) {
        final int from = (int) Math.min((long) (page - 1) * perPage, all.size());
        return all.subList(from, Math.min(from + perPage, all.size()));
    }

    private static Pagination pagination(final List<?> all, final int page, final int perPage) {
        return new Pagination.Builder().currentPage(page).perPage(perPage).totalEntries(all.size()).build();
    }

    private static LoggingChangeView view(final LoggingChangeResult result) {
        return LoggingChangeView.from(result.change(),
                result.confirmation().map(ConfirmationView::from).orElse(null));
    }

    private static List<MessageEntity> notes(final List<LoggingChangeNote> notes, final User user) {
        return notes.stream().map(n -> new MessageEntity(text(user, n.messageKey()))).collect(Collectors.toList());
    }

    private static String text(final User user, final String key) {
        return Try.of(() -> LanguageUtil.get(user, key)).getOrElse(key);
    }

    private static Map<String, LoggingChange> activeById() {
        return reconciler().activeChanges().stream()
                .collect(Collectors.toMap(LoggingChange::id, Function.identity()));
    }

    private static LoggingChangeService service() {
        return CDIUtils.getBeanThrows(LoggingChangeService.class);
    }

    private static LoggingStateReconciler reconciler() {
        return CDIUtils.getBeanThrows(LoggingStateReconciler.class);
    }
}
