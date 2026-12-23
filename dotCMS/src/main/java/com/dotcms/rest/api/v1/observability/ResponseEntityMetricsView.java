package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Response envelope for {@code GET /api/v1/observability/metrics}.
 */
public class ResponseEntityMetricsView extends ResponseEntityView<MetricsView> {

    /**
     * Wraps the node's figures.
     *
     * @param entity the node's figures
     */
    public ResponseEntityMetricsView(final MetricsView entity) {
        super(entity);
    }
}
