package com.dotcms.rest.api.v1.environment;

import com.dotcms.rest.ResponseEntityView;

/**
 * Response of {@code GET /api/v1/environments/{environmentId}/endpoints/{endpointId}/_status}.
 *
 * @since Dec 2026
 */
public class ResponseEntityOneEndpointStatusView extends ResponseEntityView<EndpointStatusView> {

    /**
     * Creates the response.
     *
     * @param entity the status of the endpoint
     */
    public ResponseEntityOneEndpointStatusView(final EndpointStatusView entity) {
        super(entity);
    }
}
