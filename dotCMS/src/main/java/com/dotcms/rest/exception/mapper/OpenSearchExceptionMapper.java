package com.dotcms.rest.exception.mapper;

import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotmarketing.util.Logger;
import java.util.Optional;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import javax.ws.rs.ext.ExceptionMapper;
import javax.ws.rs.ext.Provider;
import org.opensearch.client.opensearch._types.ErrorCause;
import org.opensearch.client.opensearch._types.OpenSearchException;

@Provider
public class OpenSearchExceptionMapper implements ExceptionMapper<OpenSearchException> {

    /**
     * Answers with the status OpenSearch reported, or 500 when it reported none that HTTP knows. A
     * client error, usually a query the search backend refused, is logged as one WARN line with the
     * stack trace at DEBUG (see {@link ResponseUtil#logClientError}). A server error keeps its WARN
     * line with the stack trace.
     *
     * @param exception the error OpenSearch returned
     * @return the error response for the caller
     */
    @Override
    public Response toResponse(final OpenSearchException exception) {

        final String message = Optional.ofNullable(exception.error())
                .map(ErrorCause::reason)
                .orElse(exception.getMessage());
        final String entity = ExceptionMapperUtil.getJsonErrorAsString(message);

        final Status status = Status.fromStatusCode(exception.status());
        final Response response = ExceptionMapperUtil.createResponse(entity, message,
                status != null ? status : Status.INTERNAL_SERVER_ERROR);
        if (!ResponseUtil.logClientError(this.getClass(), exception.getMessage(), exception,
                response)) {
            Logger.warn(this.getClass(), exception.getMessage(), exception);
        }
        return response;
    }
}
