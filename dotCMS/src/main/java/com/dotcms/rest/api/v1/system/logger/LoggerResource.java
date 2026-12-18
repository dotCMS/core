package com.dotcms.rest.api.v1.system.logger;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.ChangeOrigin;
import com.dotcms.observability.logging.LogLevelEngine;
import com.dotcms.observability.logging.LoggerState;
import com.dotcms.observability.logging.LoggingChangeException;
import com.dotcms.observability.logging.LoggingChangeResult;
import com.dotcms.observability.logging.LoggingChangeService;
import com.dotcms.rest.MessageEntity;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.api.v1.observability.ConfirmationView;
import com.dotcms.rest.api.v1.observability.ObservabilityLoggingResource;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.control.Try;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.GET;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Endpoint to interact with the Loggers, can see the level and set it too.
 * While the Observability feature is on, levels are read through the level engine, which never creates a logger for
 * the name asked about, and set through the logging change service, which applies the change on every running node
 * and records it. While it is off, every method behaves as it did before the feature existed: loggers are found or
 * created by {@link Logger}, a level is set on each logger instance, and the old cluster event tells the other
 * nodes.
 * @author jsanca
 */
@Path("/v1/logger")
@Tag(name = "System Logging", description = "System logging configuration and management")
public class LoggerResource {

    private final WebResource webResource;

    /** Creates the resource with a new {@link WebResource}. */
    public LoggerResource() {
        this(new WebResource());
    }

    /**
     * Creates the resource with the given {@link WebResource}, so tests can answer for the caller.
     *
     * @param webResource checks the caller
     */
    LoggerResource(final WebResource webResource) {
        this.webResource = webResource;
    }

    /**
     * Get the logger for a specific class: its effective level, without creating the logger.
     * User must be Admin
     * @param request     {@link HttpServletRequest}
     * @param response    {@link HttpServletResponse}
     * @param loggerName  {@link String}
     * @return Response
     * @throws DotSecurityException when the user is not an administrator
     */
    @Operation(operationId = "getLogger", summary = "Read the level of a logger",
            description = "Returns the effective level of a logger, package or class name (ROOT is the root"
                    + " logger) without creating a logger for it. Requires an administrator. This describes the behaviour"
                    + " while FEATURE_FLAG_OBSERVABILITY_PORTLET is on. While it is off, which is the default, the"
                    + " logger is found or created by name and its level is read from that logger instance.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The logger and its level", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggerView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403", description = "Not an administrator",
                    content = @Content(mediaType = "application/json"))})
    @Path("/{loggerName}")
    @GET
    @JSONP
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response getLogger(@Context final HttpServletRequest request,
                              @Context final HttpServletResponse response,
                              @Parameter(description = "Logger, package or class name", required = true)
                              @PathParam("loggerName") final String loggerName) throws DotSecurityException {

        initAdmin(request, response);
        if (!ObservabilityFeature.isEnabled()) {
            return legacyGetLogger(loggerName);
        }
        final LoggerState state = engine().currentState(loggerName);
        return Response.ok(new ResponseEntityView<>(new LoggerView(loggerName, state.effectiveLevel()))).build();
    }

    /**
     * Get the loggers: the registered loggers, the configured ones and those held by a logging change.
     * User must be Admin
     * @param request     {@link HttpServletRequest}
     * @param response    {@link HttpServletResponse}
     * @return Response
     * @throws DotSecurityException when the user is not an administrator
     */
    @Operation(operationId = "getLoggers", summary = "List the loggers and their levels",
            description = "Lists the registered loggers, the configured logger configurations and the names held"
                    + " by a logging change, each with its effective level. Requires an administrator. This describes the behaviour while"
                    + " FEATURE_FLAG_OBSERVABILITY_PORTLET is on. While it is off, which is the default, the answer"
                    + " lists only the loggers that have been created so far, each with its level.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The loggers", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggerListView.class))),
            @ApiResponse(responseCode = "401", description = "Not signed in",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403", description = "Not an administrator",
                    content = @Content(mediaType = "application/json"))})
    @GET
    @JSONP
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response getLoggers(@Context final HttpServletRequest request,
                              @Context final HttpServletResponse response) throws DotSecurityException {

        initAdmin(request, response);
        if (!ObservabilityFeature.isEnabled()) {
            return legacyGetLoggers();
        }
        return Response.ok(new ResponseEntityView<>(engine().find("").stream()
                .map(state -> new LoggerView(state.name(), state.effectiveLevel()))
                .collect(Collectors.toList()))).build();
    }

    /**
     * Change the log level on every running node, 404 if no name is given, 400 if the level or a name is not valid,
     * or a name is protected. The change is recorded with origin API.
     * User must be Admin
     * @param request           {@link HttpServletRequest}
     * @param response          {@link HttpServletResponse}
     * @param changeLoggerForm  {@link ChangeLoggerForm}
     * @return                  Response
     * @throws DotSecurityException when the user is not an administrator
     */
    @Operation(operationId = "changeLoggerLevel", summary = "Set the level of one or more loggers",
            description = "Sets a level on one or more comma-separated logger, package or class names on every"
                    + " running node; a package reaches every class below it and ROOT is the root logger. Names are"
                    + " trimmed and empty parts dropped. A malformed name answers 400 INVALID_LOGGER_NAME; a name of"
                    + " the security, admin or activity loggers, or below one, refuses the whole request with 400"
                    + " PROTECTED_LOGGER. durationMinutes (1 to 240) is optional; without it the change lasts until"
                    + " it is changed back or the node restarts. The change is recorded, and the answer adds which"
                    + " running nodes confirmed it, after waiting up to OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS."
                    + " Requires an administrator. This describes the behaviour while"
                    + " FEATURE_FLAG_OBSERVABILITY_PORTLET is on. While it is off, which is the default, the level is"
                    + " set on each named logger instance and sent to the other nodes with the older cluster event;"
                    + " a durationMinutes field is rejected as unrecognized (400), no name is refused, nothing is"
                    + " recorded, and the answer holds only"
                    + " the list of loggers.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Level set", content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ResponseEntityLoggerChangeView.class))),
            @ApiResponse(responseCode = "400", description = "Invalid level; INVALID_LOGGER_NAME, PROTECTED_LOGGER"
                    + " or DURATION_OUT_OF_RANGE, only while the Observability feature is on",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401", description = "Not signed in",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403", description = "Not an administrator",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404", description = "No logger name given",
                    content = @Content(mediaType = "application/json"))})
    @PUT
    @JSONP
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response changeLoggerLevel(@Context final HttpServletRequest request,
                                @Context final HttpServletResponse response,
                                @RequestBody(description = "The names, the level and an optional duration",
                                        required = true,
                                        content = @Content(schema = @Schema(implementation = TimedChangeLoggerForm.class)))
                                final ChangeLoggerRequest body) throws DotSecurityException {

        // An empty or JSON null body never reaches the deserializer, so body is null; pass a null form on, as main
        // received one, so the admin check still runs first.
        return changeLoggerLevel(request, response, null == body ? null : body.getForm());
    }

    /**
     * Applies an already read form: through the level engine while the Observability feature is on, as main does
     * while it is off.
     *
     * @param request          {@link HttpServletRequest}
     * @param response         {@link HttpServletResponse}
     * @param changeLoggerForm the form, a {@link TimedChangeLoggerForm} while the feature is on
     * @return the answer
     * @throws DotSecurityException when the user is not an administrator
     */
    public Response changeLoggerLevel(final HttpServletRequest request, final HttpServletResponse response,
                                      final ChangeLoggerForm changeLoggerForm) throws DotSecurityException {

        final User user = initAdmin(request, response);
        if (!ObservabilityFeature.isEnabled()) {
            return legacyChangeLoggerLevel(changeLoggerForm);
        }
        final String level = changeLoggerForm.getLevel();

        if (!Logger.isValidLevel(level)) {

            throw new IllegalArgumentException("Level: " + level + " is not valid");
        }

        final List<String> loggerNames = null != changeLoggerForm.getName()
                ? Arrays.stream(changeLoggerForm.getName().split(StringPool.COMMA)).map(String::trim)
                        .filter(name -> !name.isEmpty()).collect(Collectors.toList())
                : List.of();
        if (loggerNames.isEmpty()) {

            throw new DoesNotExistException("Loggers: " + changeLoggerForm.getName() + " do not exist");
        }

        try {
            final LoggingChangeResult result = CDIUtils.getBeanThrows(LoggingChangeService.class).setLevel(
                    loggerNames, level, Optional.ofNullable(changeLoggerForm instanceof TimedChangeLoggerForm
                            ? ((TimedChangeLoggerForm) changeLoggerForm).getDurationMinutes() : null), ChangeOrigin.API,
                    user);
            final List<LoggerView> views = loggerNames.stream()
                    .map(name -> new LoggerView(name, result.change().level())).collect(Collectors.toList());
            final List<MessageEntity> messages = result.notes().stream()
                    .map(note -> new MessageEntity(Try.of(() -> LanguageUtil.get(user, note.messageKey()))
                            .getOrElse(note.messageKey())))
                    .collect(Collectors.toList());
            return Response.ok(new ResponseEntityLoggerChangeView(views, messages,
                    result.confirmation().map(ConfirmationView::from).orElse(null))).build();
        } catch (final LoggingChangeException refusal) {
            return ObservabilityLoggingResource.refusal(refusal, user);
        }
    }

    /**
     * Main's {@code GET /v1/logger/{loggerName}}, used while the Observability feature is off: the logger is found or
     * created by {@link Logger#getLogger(String)}.
     */
    private Response legacyGetLogger(final String loggerName) {

        final Object loggerClass = Logger.getLogger(loggerName);
        if (null != loggerClass) {

            return Response.ok(new ResponseEntityView<>(toView(loggerClass))).build();
        }

        throw new DoesNotExistException("Logger: " + loggerName + " does not exists");
    }

    /** Main's {@code GET /v1/logger}, used while the Observability feature is off. */
    private Response legacyGetLoggers() {

        return Response.ok(new ResponseEntityView<>(Logger.getCurrentLoggers()
                .stream().map(this::toView).collect(Collectors.toList()))).build();
    }

    /**
     * Main's {@code PUT /v1/logger}, used while the Observability feature is off: each logger instance is set
     * directly and the old cluster event is published for the other nodes. Nothing is stored, no protected name is
     * refused, and a {@code durationMinutes} field sent over HTTP never gets here: {@link ChangeLoggerRequest} rejects it
     * as unrecognized while the feature is off. A caller of the typed overload that passes a
     * {@link TimedChangeLoggerForm} has its duration ignored.
     */
    private Response legacyChangeLoggerLevel(final ChangeLoggerForm changeLoggerForm) {

        final String [] loggerNames = null != changeLoggerForm.getName()?
                changeLoggerForm.getName().split(StringPool.COMMA):new String[]{};
        final String level          = changeLoggerForm.getLevel();

        if (!Logger.isValidLevel(level)) {

            throw new IllegalArgumentException("Level: " + level + " is not valid");
        }

        if (UtilMethods.isSet(loggerNames)) {

            final List<LoggerView> loggerViewList = new ArrayList<>();
            for (final String loggerName : loggerNames) {
                final Object logger = Logger.setLevel(loggerName, level);

                if (null != logger) {

                    loggerViewList.add(this.toView(logger));
                } else {
                    Logger.warn(this, "Logger: " + loggerName + " does not exists");
                }
            }

            Try.run(()->APILocator.getSystemEventsAPI().
                    pushAsync(SystemEventType.CLUSTER_WIDE_EVENT,
                            new Payload(
                                    new ChangeLoggerLevelEvent(
                                            changeLoggerForm.getName(), changeLoggerForm.getLevel()
                                    )))).onFailure(e -> Logger.error(LoggerResource.this, e.getMessage()));
            return Response.ok(new ResponseEntityView<>(loggerViewList)).build();
        }

        throw new DoesNotExistException("Loggers: " + Arrays.toString(loggerNames) + " do not exists");
    }

    private LoggerView toView(final Object loggerObject) {

        if (loggerObject instanceof org.apache.logging.log4j.core.Logger) {

            final org.apache.logging.log4j.core.Logger log4jLogger =
                    (org.apache.logging.log4j.core.Logger) loggerObject;

            return new LoggerView(log4jLogger.getName(), log4jLogger.getLevel().name());
        }

        return new LoggerView("unknown", "unknown");
    }

    private User initAdmin(final HttpServletRequest request, final HttpServletResponse response)
            throws DotSecurityException {
        final User user = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true).init().getUser();
        if (!user.isAdmin()) {

            throw new DotSecurityException("User is not admin");
        }
        return user;
    }

    private static LogLevelEngine engine() {
        return CDIUtils.getBeanThrows(LogLevelEngine.class);
    }
}
