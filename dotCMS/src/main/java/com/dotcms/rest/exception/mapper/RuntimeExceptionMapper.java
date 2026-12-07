package com.dotcms.rest.exception.mapper;

import static com.dotcms.exception.ExceptionUtil.DUPLICATE_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.NOT_FOUND_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.SECURITY_EXCEPTIONS;
import static com.dotcms.exception.ExceptionUtil.causedBy;
import static com.dotcms.exception.ExceptionUtil.getRootCause;

import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotcms.rest.exception.SecurityException;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.portlets.contentlet.business.DotContentletStateException;
import com.dotmarketing.portlets.contentlet.business.DotContentletValidationException;
import com.dotmarketing.util.Logger;

import java.util.Set;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;
import javax.ws.rs.ext.Provider;

/**
 * Generic runtime exception handler to avoid cyclical issues with the stack trace mapping
 * @author jsanca
 */
@Provider
public class RuntimeExceptionMapper implements javax.ws.rs.ext.ExceptionMapper<RuntimeException> {

    /**
     * Exceptions that {@link ResponseUtil#mapExceptionResponse(Throwable)} answers with 400 but that
     * usually mean a bug or an unexpected state rather than bad input, so they keep their stack trace.
     */
    private static final Set<Class<? extends Throwable>> UNEXPECTED_STATE_EXCEPTIONS = Set.of(
            IllegalStateException.class,
            DotStateException.class,
            DotContentletStateException.class);

    /**
     * Maps the exception to an error response and logs it according to what the response means:
     * <ul>
     *     <li>An expected client error (not authenticated, no permission, duplicate, not found,
     *     content that does not validate, or a JAX-RS exception that carries its own 4xx status) is
     *     logged at DEBUG only: the caller is told, and nothing failed.</li>
     *     <li>Any other client error (the bad-request types) is logged at WARN through
     *     {@link Logger#warnAndDebug(Class, String, Throwable)}: the status, the exception's message and
     *     the top stack frame, with the full stack trace at DEBUG. When the cause is an unexpected state
     *     ({@link #UNEXPECTED_STATE_EXCEPTIONS}) one WARN line keeps the stack trace instead.</li>
     *     <li>A server error keeps its WARN line with the stack trace.</li>
     * </ul>
     * If building the response fails (for instance for an exception without a message outside dev
     * mode), the original exception is logged as a server error would be and the failure propagates.
     *
     * @param exception the exception a resource threw
     * @return the error response for the caller
     */
    @Override
    public Response toResponse(final RuntimeException exception) {
        final Response response;
        try {
            response = ResponseUtil.mapExceptionResponse(exception);
        } catch (final RuntimeException mappingFailure) {
            warn(exception);
            throw mappingFailure;
        }
        final boolean clientError =
                response.getStatusInfo().getFamily() == Response.Status.Family.CLIENT_ERROR;
        if (clientError && isExpected(exception)) {
            Logger.debug(this, exception,
                    () -> "Answered " + response.getStatus() + ": " + exception.getMessage());
        } else if (clientError && !causedBy(exception, UNEXPECTED_STATE_EXCEPTIONS)) {
            // warnAndDebug writes the exception's message on its own WARN line
            Logger.warnAndDebug(this.getClass(), "Answered " + response.getStatus(), exception);
        } else {
            warn(exception);
        }
        return response;
    }

    /**
     * Logs the exception at WARN, with the stack trace unless it is one of
     * {@link ExceptionUtil#LOUD_MOUTH_EXCEPTIONS}.
     *
     * @param exception the exception a resource threw
     */
    private void warn(final RuntimeException exception) {
        if (ExceptionUtil.causedBy(exception, ExceptionUtil.LOUD_MOUTH_EXCEPTIONS)) {
            Logger.warn(this.getClass(), exception.getMessage());
        } else {
            Logger.warn(this.getClass(), exception.getMessage(), exception);
        }
    }

    /**
     * Tells whether the exception is one of the expected outcomes of a request. It checks the same
     * exception sets as {@link ResponseUtil#mapExceptionResponse(Throwable)}, in the same order, so the
     * answer agrees with the status the caller gets. The bad-request and malformed-multipart sets are
     * not expected outcomes here: they also catch exceptions that mean a bug.
     *
     * @param exception the exception a resource threw
     * @return {@code true} when the exception is an expected outcome
     */
    private static boolean isExpected(final RuntimeException exception) {
        if (causedBy(exception, SecurityException.class) || causedBy(exception, DUPLICATE_EXCEPTIONS)
                || causedBy(exception, SECURITY_EXCEPTIONS)) {
            return true;
        }
        if (causedBy(exception, ExceptionUtil.MALFORMED_MULTIPART_EXCEPTIONS)
                || causedBy(exception, ExceptionUtil.BAD_REQUEST_EXCEPTIONS)) {
            return false;
        }
        if (causedBy(exception, NOT_FOUND_EXCEPTIONS)
                || exception instanceof DotContentletValidationException
                || getRootCause(exception) instanceof DotContentletValidationException) {
            return true;
        }
        return exception instanceof WebApplicationException;
    }
}
