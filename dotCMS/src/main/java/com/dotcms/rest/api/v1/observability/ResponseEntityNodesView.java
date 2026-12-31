package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Wraps a {@link NodesView} for the OpenAPI description.
 */
public class ResponseEntityNodesView extends ResponseEntityView<NodesView> {

    /**
     * Wraps the node list.
     *
     * @param entity the node list
     */
    public ResponseEntityNodesView(final NodesView entity) {
        super(entity);
    }
}
