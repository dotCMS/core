package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Wraps a {@link LogEntriesView} for the OpenAPI description.
 */
public class ResponseEntityLogEntriesView extends ResponseEntityView<LogEntriesView> {

    /**
     * Wraps the page.
     *
     * @param entity the page
     */
    public ResponseEntityLogEntriesView(final LogEntriesView entity) {
        super(entity);
    }
}
