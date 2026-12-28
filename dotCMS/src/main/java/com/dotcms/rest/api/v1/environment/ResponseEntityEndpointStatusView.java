package com.dotcms.rest.api.v1.environment;

import com.dotcms.rest.ResponseEntityView;

import java.util.List;

/**
 * Response of {@code GET /api/v1/environments/{environmentId}/endpoints/_status}.
 *
 * @since Dec 2026
 */
public class ResponseEntityEndpointStatusView extends ResponseEntityView<List<EndpointStatusView>> {

    /**
     * Creates the response.
     *
     * @param entity the status of each endpoint
     */
    public ResponseEntityEndpointStatusView(final List<EndpointStatusView> entity) {
        super(entity);
    }
}
