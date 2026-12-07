package com.dotcms.rest.exception.mapper;

import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotmarketing.util.Logger;
import javax.ws.rs.core.Response;
import javax.ws.rs.ext.Provider;

/**
 * Generic runtime exception handler to avoid cyclical issues with the stack trace mapping
 * @author jsanca
 */
@Provider
public class RuntimeExceptionMapper implements javax.ws.rs.ext.ExceptionMapper<RuntimeException> {

    /**
     * Maps the exception to an error response and logs it according to what the response means. A
     * client error is logged by {@link ResponseUtil#logClientError}: DEBUG for an expected outcome
     * (not authenticated, no permission, duplicate, not found, content that does not validate, or a
     * JAX-RS exception that carries its own 4xx status), one WARN line with the stack trace at DEBUG
     * for any other bad request. A server error, or a 400 whose cause is an unexpected state, keeps
     * its WARN line with the stack trace.
     *
     * @param exception the exception a resource threw
     * @return the error response for the caller
     */
    @Override
    public Response toResponse(final RuntimeException exception) {
        final Response response = ResponseUtil.mapExceptionResponse(exception);
        if (ResponseUtil.logClientError(this.getClass(),
                "Answered " + response.getStatus() + ": " + exception.getMessage(), exception,
                response)) {
            return response;
        }
        if (ExceptionUtil.causedBy(exception, ExceptionUtil.LOUD_MOUTH_EXCEPTIONS)) {
            Logger.warn(this.getClass(), exception.getMessage());
        } else {
            Logger.warn(this.getClass(), exception.getMessage(), exception);
        }
        return response;
    }
}
