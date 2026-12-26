package com.dotcms.rest.api.v1.page;

import com.dotcms.rest.ResponseEntityView;

/**
 * Entity View that wraps a {@link LayoutImpactView}.
 */
public class ResponseEntityLayoutImpactView extends ResponseEntityView<LayoutImpactView> {
    public ResponseEntityLayoutImpactView(final LayoutImpactView entity) {
        super(entity);
    }
}
