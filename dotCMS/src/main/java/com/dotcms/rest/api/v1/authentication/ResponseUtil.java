package com.dotcms.rest.api.v1.authentication;

import static com.dotcms.exception.ExceptionUtil.BAD_REQUEST_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.DUPLICATE_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.MALFORMED_MULTIPART_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.NOT_FOUND_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.SECURITY_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.causedBy;
import static com.dotcms.exception.ExceptionUtil.getRootCause;

import com.dotcms.browser.ESQueryTooComplexException;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotSubmitter;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.ErrorResponseHelper;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.exception.InternalServerException;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.rest.exception.ServiceUnavailableException;
import com.dotcms.rest.exception.mapper.ExceptionMapperUtil;
import com.dotcms.contenttype.exception.OverFieldLimitException;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.RoleNameException;
import com.dotmarketing.exception.StalePageSaveException;
import com.dotmarketing.exception.UserFirstNameException;
import com.dotmarketing.exception.UserLastNameException;
import com.dotmarketing.portlets.contentlet.business.DotContentletStateException;
import com.dotmarketing.portlets.contentlet.business.DotContentletValidationException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.vavr.control.Try;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.container.AsyncResponse;
import javax.ws.rs.core.Response;

/**
 * Just a helper to encapsulate AuthenticationResource functionality.
 * @author jsanca
 */
public class ResponseUtil implements Serializable {

    /**
     * Exceptions that {@link #mapExceptionResponse(Throwable)} answers with 400 but that usually mean
     * a bug or an unexpected state rather than bad input, so they keep their stack trace.
     */
    private static final Set<Class<? extends Throwable>> UNEXPECTED_STATE_EXCEPTIONS = Set.of(
            IllegalStateException.class,
            DotStateException.class,
            DotContentletStateException.class);

    /**
     * Exceptions that mean a server failure but answer 400 (see their constructors), so they keep
     * their stack trace like a server error.
     */
    private static final Set<Class<? extends Throwable>> SERVER_FAILURE_EXCEPTIONS = Set.of(
            InternalServerException.class,
            ServiceUnavailableException.class);

    /**
     * Subclasses of {@link DotDataException} that describe rejected input or a conflict the caller
     * caused, not a failure of the data layer. {@link ESQueryTooComplexException} is one: the search
     * input produced a query the index cannot build, and the search layer has already logged one WARN
     * line for it. Every other {@link DotDataException}, its subclasses
     * included, counts as a real failure in {@link #logClientError}, so a new subclass keeps its stack
     * trace until it is listed here. Exceptions beneath one of these in the cause chain are its
     * detail and are not counted.
     */
    private static final Set<Class<? extends DotDataException>> DATA_INPUT_EXCEPTIONS = Set.of(
            com.dotmarketing.exception.DotDataValidationException.class,
            com.dotcms.contenttype.exception.DotDataValidationException.class,
            OverFieldLimitException.class,
            RoleNameException.class,
            UserFirstNameException.class,
            UserLastNameException.class,
            StalePageSaveException.class,
            ESQueryTooComplexException.class);

    public static ResponseUtil INSTANCE =
            new ResponseUtil();


    private ResponseUtil() {

    }

    private final static byte [] BEGIN_RESPONSE_ENTITY_VIEW = ("{\"entity\":").getBytes(StandardCharsets.UTF_8);
    private final static byte [] START_OBJECT    = StringPool.OPEN_CURLY_BRACE.getBytes(StandardCharsets.UTF_8);
    private final static String  BEGIN_PROPERTY  = "\"{0}\":";
    private final static byte [] END_PROPERTY    = StringPool.CLOSE_CURLY_BRACE.getBytes(StandardCharsets.UTF_8);
    private final static byte [] EMPTY_END_RESPONSE_ENTITY_VIEW    =
            ("\"errors\": [],\n" +
            "    \"i18nMessagesMap\": {},\n" +
            "    \"messages\": [],\n" +
            "    \"permissions\": []").getBytes(StandardCharsets.UTF_8);


    public static void beginWrapResponseEntityView(final OutputStream outputStream, final boolean startObject) throws IOException {

        outputStream.write(BEGIN_RESPONSE_ENTITY_VIEW);
        if (startObject) {
            outputStream.write(START_OBJECT);
        }
    }

    public static void beginWrapProperty(final OutputStream outputStream, final String propertyName, final boolean startObject) throws IOException {

        outputStream.write(MessageFormat.format(BEGIN_PROPERTY, propertyName).getBytes(StandardCharsets.UTF_8));
        if (startObject) {
            outputStream.write(START_OBJECT);
        }
    }

    public static void endWrapProperty(final OutputStream outputStream) throws IOException {

        outputStream.write(END_PROPERTY);
    }

    public static void wrapProperty(final OutputStream outputStream, final String propertyName,
                                    final String valueOnJson) throws IOException {

        outputStream.write(MessageFormat.format("\"{0}\":", propertyName).getBytes(StandardCharsets.UTF_8));
        outputStream.write(valueOnJson.getBytes(StandardCharsets.UTF_8));
        outputStream.write(END_PROPERTY);
    }

    public static void endWrapResponseEntityView(final OutputStream outputStream, final boolean endObject) throws IOException {

        outputStream.write(EMPTY_END_RESPONSE_ENTITY_VIEW);
        if (endObject) {
            outputStream.write(END_PROPERTY);
        }
    }

    /**
     * Get Error response based on a status and message key
     * This support is a single message
     *
     * @param request
     * @param status
     * @param userId
     * @param messageKey
     * @return Response
     */
    public Response getErrorResponse(final HttpServletRequest request,
                                     final Response.Status status,
                                     final Locale locale,
                                     final String userId,
                                     final String messageKey,
                                     final Object... arguments) {

        return ErrorResponseHelper.INSTANCE.getErrorResponse(status, locale, messageKey, arguments);
    }

    /**
     * Get the translation of the message key in the specified locale, if the locale is null
     * then the message is translated into the default user language
     *
     * @param locale           Current user language
     * @param messageKey       Message key to be translated
     * @param messageArguments (Optional) if the message require some argument
     * @return
     */
    public static String getFormattedMessage(Locale locale, String messageKey, Object... messageArguments) {
        String message;
        try {
            message = (UtilMethods.isSet(locale)) ?
                    LanguageUtil.get(locale, messageKey) :
                    LanguageUtil.get((User) null, messageKey);

            return MessageFormat.format(message, messageArguments);
        } catch (LanguageException e) {
            Logger.error(ResponseUtil.class, e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }

    /**
     * In case of an invalid access attempt this will fulfill the response so it can be interpreted by a front-end consumer
     * Takes an exception and tries to find the most appropriate match code to send an error response.
     * @param e Exception
     * @return Response
     */
    public static Response mapExceptionResponse(final Throwable e){
        // case for non-authenticated users (bad credentials)
        if(causedBy(e, SecurityException.class)){
            return createNonAuthenticatedResponse(e);
        }

        if(causedBy(e, DUPLICATE_EXCEPTIONS)){
            return createDuplicateResponse(e);
        }

        if(causedBy(e, SECURITY_EXCEPTIONS)){
            return createUnAuthorizedResponse(e);
        }

        if(causedBy(e, MALFORMED_MULTIPART_EXCEPTIONS)){
            return createMalformedMultipartResponse(e);
        }

        if(causedBy(e, BAD_REQUEST_EXCEPTIONS)){
            final Throwable causedByException = ExceptionUtil.getCauseBy(e, BAD_REQUEST_EXCEPTIONS);
            return ExceptionMapperUtil.createResponse(null != causedByException? causedByException:e,
                    null != causedByException?causedByException.getMessage():e.getMessage(), Response.Status.BAD_REQUEST);
        }

        if(causedBy(e, NOT_FOUND_EXCEPTIONS)){
            final Throwable causedByException = ExceptionUtil.getCauseBy(e, NOT_FOUND_EXCEPTIONS);
            return ExceptionMapperUtil.createResponse(null != causedByException? causedByException:e,
                    null != causedByException?causedByException.getMessage():e.getMessage(), Response.Status.NOT_FOUND);
        }

        if(e instanceof DotContentletValidationException){
            final DotContentletValidationException ve = DotContentletValidationException.class.cast(e);
            return ExceptionMapperUtil.createResponse(Response.Status.BAD_REQUEST, ve);
        }

        final Throwable rootCause = getRootCause(e);
        if( rootCause instanceof DotContentletValidationException){
            final DotContentletValidationException ve = DotContentletValidationException.class.cast(rootCause);
            return ExceptionMapperUtil.createResponse(Response.Status.BAD_REQUEST, ve);
        }

        return ExceptionMapperUtil.createResponse(rootCause, Response.Status.INTERNAL_SERVER_ERROR);
    }

    /**
     * Maps the exception to an error response, as {@link #mapExceptionResponse(Throwable)} does, and
     * logs it by what the response means. Use it in a resource's catch block in place of logging the
     * exception at ERROR and then calling {@link #mapExceptionResponse(Throwable)}:
     * <ul>
     *     <li>an expected client error (see {@link #logClientError}) is logged at DEBUG with the
     *     exception, because the caller is told and nothing failed;</li>
     *     <li>any other client error is logged as one WARN line, with the stack trace at DEBUG;</li>
     *     <li>an unexpected state or a server error is logged at ERROR with the stack trace, as
     *     before.</li>
     * </ul>
     *
     * If building the response fails, the exception is logged at ERROR with its stack trace, as
     * before, and the failure is rethrown.
     *
     * @param logClass the class the line is logged under, usually the resource
     * @param message  what the resource was doing, the same text it logged before
     * @param e        the exception the resource caught
     * @return the same response {@link #mapExceptionResponse(Throwable)} returns
     */
    public static Response mapExceptionResponse(final Class<?> logClass, final String message,
            final Throwable e) {
        final Response response;
        try {
            response = mapExceptionResponse(e);
        } catch (final RuntimeException mappingFailure) {
            Logger.error(logClass, message, e);
            throw mappingFailure;
        }
        if (!logClientError(logClass, message, e, response)) {
            Logger.error(logClass, message, e);
        }
        return response;
    }

    /**
     * Logs an exception that was answered with a client error (4xx), and tells the caller whether it
     * did. A server error, a 400 whose cause is an unexpected state
     * ({@link #UNEXPECTED_STATE_EXCEPTIONS}), a 400 whose cause is a database failure (a
     * {@link DotDataException} that is not one of {@link #DATA_INPUT_EXCEPTIONS} and not beneath one,
     * such as a resource that throws {@code new BadRequestException(e, e.getMessage())} for a failed
     * save), and a server
     * failure that answers 400 ({@link #SERVER_FAILURE_EXCEPTIONS}) are not logged here: they are
     * real failures and the caller logs them with their stack trace at the level it always used. An
     * expected outcome is checked first, so a database exception caused by a permission denial or a
     * duplicate is still logged at DEBUG.
     * <ul>
     *     <li>An expected client error (not authenticated, no permission, duplicate, not found,
     *     content that does not validate, or a JAX-RS exception that carries its own 4xx status) is
     *     logged at DEBUG with the exception.</li>
     *     <li>Any other client error (the bad-request types) is logged with
     *     {@link Logger#warnAndDebug(Class, String, Throwable)}: the message at WARN, the stack trace
     *     at DEBUG.</li>
     * </ul>
     *
     * @param logClass the class the line is logged under
     * @param message  the message to log
     * @param e        the exception that was mapped
     * @param response the response {@link #mapExceptionResponse(Throwable)} built for it
     * @return {@code true} when the exception was logged here, {@code false} when the caller must
     * log it as a failure
     */
    public static boolean logClientError(final Class<?> logClass, final String message,
            final Throwable e, final Response response) {
        if (!answeredAsClientError(e, response)) {
            return false;
        }
        if (isExpectedOutcome(e)) {
            Logger.debug(logClass, message, e);
            return true;
        }
        if (causedBy(e, UNEXPECTED_STATE_EXCEPTIONS) || causedByDataFailure(e)) {
            return false;
        }
        // warnAndDebug cannot take a null message; Logger.error printed it as "null"
        Logger.warnAndDebug(logClass, String.valueOf(message), e);
        return true;
    }

    /**
     * Tells whether the response is a client error for an expected outcome, which
     * {@link #logClientError} logs at DEBUG only. A caller that writes its own DEBUG line for this case
     * uses it before calling {@link #logClientError} for the others.
     *
     * @param e        the exception that was mapped
     * @param response the response {@link #mapExceptionResponse(Throwable)} built for it
     * @return {@code true} when the exception is an expected client error
     */
    public static boolean isExpectedClientError(final Throwable e, final Response response) {
        return answeredAsClientError(e, response) && isExpectedOutcome(e);
    }

    /**
     * Tells whether the response is a client error that {@link #logClientError} logs. A server error
     * is not, and neither is a server failure that answers 400 ({@link #SERVER_FAILURE_EXCEPTIONS}).
     *
     * @param e        the exception that was mapped
     * @param response the response built for it
     * @return {@code true} when the exception is logged as a client error
     */
    private static boolean answeredAsClientError(final Throwable e, final Response response) {
        return response.getStatusInfo().getFamily() == Response.Status.Family.CLIENT_ERROR
                && !causedBy(e, SERVER_FAILURE_EXCEPTIONS);
    }

    /**
     * Tells whether the cause chain holds a database failure: a {@link DotDataException}, or a
     * subclass of it, that is not one of {@link #DATA_INPUT_EXCEPTIONS}. Unlike
     * {@link ExceptionUtil#causedBy(Throwable, Set)} it matches subclasses, so a new kind of data
     * failure keeps its stack trace. The walk stops at the first input exception: it says what the
     * failure was, so the exceptions beneath it are its own detail (the search API, for example,
     * wraps the index error under an {@link ESQueryTooComplexException} in a plain
     * {@link DotDataException}). A database failure above an input exception still counts.
     *
     * @param e the exception that was mapped
     * @return {@code true} when a database failure is in the cause chain above any input exception
     */
    private static boolean causedByDataFailure(final Throwable e) {
        Throwable t = e;
        while (t != null) {
            final Throwable current = t;
            if (DATA_INPUT_EXCEPTIONS.stream().anyMatch(inputType -> inputType.isInstance(current))) {
                return false;
            }
            if (current instanceof DotDataException) {
                return true;
            }
            t = current.getCause();
        }
        return false;
    }

    /**
     * Tells whether the exception is one of the expected outcomes of a request. It checks the same
     * exception sets as {@link #mapExceptionResponse(Throwable)}, in the same order, so the answer
     * agrees with the status the caller gets. The bad-request and malformed-multipart sets are not
     * expected outcomes here: they also catch exceptions that mean a bug. A server failure
     * ({@link #SERVER_FAILURE_EXCEPTIONS} anywhere in the cause chain) is never an expected outcome,
     * and a {@link WebApplicationException} that matches no set counts only when its own response is
     * a 4xx. A resource that builds its own error response uses it to choose between DEBUG and a WARN
     * line with the stack trace.
     *
     * @param e the exception that was caught
     * @return {@code true} when the exception is an expected outcome
     */
    public static boolean isExpectedOutcome(final Throwable e) {
        if (causedBy(e, SERVER_FAILURE_EXCEPTIONS)) {
            return false;
        }
        if (causedBy(e, SecurityException.class) || causedBy(e, DUPLICATE_EXCEPTIONS)
                || causedBy(e, SECURITY_EXCEPTIONS)) {
            return true;
        }
        if (causedBy(e, MALFORMED_MULTIPART_EXCEPTIONS) || causedBy(e, BAD_REQUEST_EXCEPTIONS)) {
            return false;
        }
        if (causedBy(e, NOT_FOUND_EXCEPTIONS) || e instanceof DotContentletValidationException
                || getRootCause(e) instanceof DotContentletValidationException) {
            return true;
        }
        return e instanceof WebApplicationException
                && ((WebApplicationException) e).getResponse().getStatusInfo().getFamily()
                        == Response.Status.Family.CLIENT_ERROR;
    }

    /**
     * In case of an duplicate record attempt this will fulfill the response so it can be interpreted by a front-end consumer
     * @param e Exception
     * @return Response
     */
    private static Response createDuplicateResponse(final Throwable e) {
        SecurityLogger.logInfo(ResponseUtil.class, e.getMessage());
        return ExceptionMapperUtil.createResponse(e, Response.Status.PRECONDITION_FAILED);
    }

    /**
     * In case of an invalid access attempt this will fulfill the response so it can be interpreted by a front-end consumer
     * @param e Exception
     * @return Response
     */
    private static Response createUnAuthorizedResponse (final Throwable e) {

        SecurityLogger.logInfo(ResponseUtil.class, e.getMessage());
        return ExceptionMapperUtil.createResponse(e, Response.Status.FORBIDDEN);
    }

    /**
     * Creates a response for a malformed multipart request. This method attempts to process the
     * provided exception, identifying if it matches certain known exception types indicating an
     * issue with the multipart data. If so, it returns a specific error response; otherwise, it
     * defaults to a more general error response.
     *
     * @param e The exception representing the error encountered during the handling of the
     *          multipart request.
     * @return A {@code Response} instance with the appropriate HTTP status and error message based
     * on the exception details.
     */
    private static Response createMalformedMultipartResponse(final Throwable e) {

        Throwable causedByException = ExceptionUtil.getCauseBy(e, MALFORMED_MULTIPART_EXCEPTIONS);
        if (null != causedByException
                && !(causedByException instanceof javax.ws.rs.BadRequestException)) {

            final var message = String.format(
                    "The multipart data is missing or improperly formatted. "
                            + "Please check your request and try again. [%s]",
                    causedByException.getMessage());

            return ExceptionMapperUtil.createResponse(message, Response.Status.BAD_REQUEST);
        }

        return ExceptionMapperUtil.createResponse(e, Response.Status.BAD_REQUEST);
    }

    /**
     * In case of an invalid access attempt this will fulfill the response so it can be interpreted by a front-end consumer
     * @param e Exception
     * @return Response
     */
    private static Response createNonAuthenticatedResponse (final Throwable e) {

        SecurityLogger.logInfo(ResponseUtil.class, e.getMessage());
        return ExceptionMapperUtil.createResponse(e, Response.Status.UNAUTHORIZED);
    }

    /**
     * Handles the async response for a future
     * @param future {@link Future}
     * @param asyncResponse {@link AsyncResponse}
     * @param <T>
     */
    public static <T> void  handleAsyncResponse (final Future<T> future, final AsyncResponse asyncResponse) {

        handleAsyncResponse(() -> Response.ok(new ResponseEntityView<>(DotConcurrentFactory.get(future))).build(), asyncResponse);
    } // handleAsyncResponse

    /**
     * Handles the async response for a supplier
     * @param supplier {@link Supplier}
     * @param asyncResponse {@link AsyncResponse}
     * @param <T>
     */
    public static <T> void  handleAsyncResponse (final Supplier<T> supplier, final AsyncResponse asyncResponse) {

        handleAsyncResponse(supplier, ResponseUtil::mapExceptionResponse, asyncResponse);
    } // handleAsyncResponse

    /**
     * Handles the async response for a supplier
     * @param supplier {@link Supplier}
     * @param asyncResponse {@link AsyncResponse}
     * @param <T>
     */
    public static <T> void  handleAsyncResponse (final Supplier<T> supplier, final Function<Throwable, Response> errorHandler, final AsyncResponse asyncResponse) {

        final DotSubmitter dotSubmitter = DotConcurrentFactory.getInstance()
                .getSubmitter(DotConcurrentFactory.DOT_SYSTEM_THREAD_POOL);
        final CompletableFuture<T> completableFuture =
                CompletableFuture.supplyAsync(supplier, dotSubmitter);

        completableFuture.thenApply(asyncResponse::resume)
                .exceptionally(e -> asyncResponse.resume(errorHandler.apply(e)));

        Try.run(()->completableFuture.get()).onFailure(e -> Logger.error(ResponseUtil.class, e.getMessage(), e));
    } // handleAsyncResponse


} // E:O:F:ResponseUtil.
