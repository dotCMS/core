package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Wraps a {@link ClusterLogEntriesView} for the OpenAPI description.
 */
public class ResponseEntityClusterLogEntriesView extends ResponseEntityView<ClusterLogEntriesView> {

    /**
     * Wraps the merged page.
     *
     * @param entity the merged page
     */
    public ResponseEntityClusterLogEntriesView(final ClusterLogEntriesView entity) {
        super(entity);
    }
}
