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
     * 400 means the search backend refused the query, so it is logged as one WARN line with the
     * stack trace at DEBUG (see {@link ResponseUtil#logClientError}). Every other status keeps its
     * WARN line with the stack trace: other 4xx statuses from OpenSearch, such as 404 for a missing
     * index, 409 for a version conflict or 429 for an overloaded cluster, describe the state of the
     * backend rather than bad input.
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
        if (status != Status.BAD_REQUEST
                || !ResponseUtil.logClientError(this.getClass(), exception.getMessage(), exception,
                        response)) {
            Logger.warn(this.getClass(), exception.getMessage(), exception);
        }
        return response;
    }
}
