package com.dotcms.rest.exception.mapper;

import javax.ws.rs.core.Response;
import javax.ws.rs.ext.ExceptionMapper;
import javax.ws.rs.ext.Provider;
import com.dotcms.rest.exception.HttpStatusCodeException;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotmarketing.util.Logger;

/**
 * Handles a HttpStatusCodeException using the status on the
 * @author jsanca
 */
@Provider
public class HttpStatusCodeExceptionMapper implements ExceptionMapper<HttpStatusCodeException> {

    /**
     * Returns the response the exception carries. A client error is logged by
     * {@link ResponseUtil#logClientError}: DEBUG for a status such as 403 or 404, one WARN line for
     * a bad request. A server error keeps its WARN line with the stack trace.
     *
     * @param exception the exception a resource threw
     * @return the response the exception carries
     */
    @Override
    public Response toResponse(final HttpStatusCodeException exception) {
        final Response response = exception.getResponse();
        if (!ResponseUtil.logClientError(this.getClass(), exception.getMessage(), exception,
                response)) {
            Logger.warn(this.getClass(), exception.getMessage(), exception);
        }

        return response;

    }
}
