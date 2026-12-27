package com.dotcms.rest.api.v1.page;

import com.dotcms.rest.ResponseEntityView;

/**
 * Entity View that wraps a {@link LayoutReferenceView}.
 */
public class ResponseEntityLayoutReferenceView extends ResponseEntityView<LayoutReferenceView> {
    public ResponseEntityLayoutReferenceView(final LayoutReferenceView entity) {
        super(entity);
    }
}
