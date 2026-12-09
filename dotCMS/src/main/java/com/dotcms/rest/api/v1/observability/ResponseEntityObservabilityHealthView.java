package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Response envelope for {@code GET /api/v1/observability/health} and {@code POST .../health/rerun}.
 */
public class ResponseEntityObservabilityHealthView extends ResponseEntityView<ObservabilityHealthView> {

    /**
     * Wraps the node's health.
     *
     * @param entity the node's health
     */
    public ResponseEntityObservabilityHealthView(final ObservabilityHealthView entity) {
        super(entity);
    }
}
