package com.dotcms.rest.api.v1.environment;

import com.dotcms.rest.ResponseEntityView;

/**
 * Response of {@code GET /api/v1/environments}.
 *
 * @since Dec 2026
 */
public class ResponseEntityEnvironmentsListingView extends ResponseEntityView<EnvironmentsListingView> {

    /**
     * Creates the response.
     *
     * @param entity the listing
     */
    public ResponseEntityEnvironmentsListingView(final EnvironmentsListingView entity) {
        super(entity);
    }
}
