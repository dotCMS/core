package com.dotcms.rest.api.v1.page;

import com.dotcms.rest.ResponseEntityView;

/**
 * Entity View that wraps a {@link LayoutScopeView}.
 */
public class ResponseEntityLayoutScopeView extends ResponseEntityView<LayoutScopeView> {
    public ResponseEntityLayoutScopeView(final LayoutScopeView entity) {
        super(entity);
    }
}
