package com.dotcms.rest.api.v1.observability;

import com.dotcms.rest.ResponseEntityView;

/**
 * Response envelope for {@code GET /api/v1/observability/audit}.
 */
public class ResponseEntityAuditStreamView extends ResponseEntityView<AuditStreamView> {

    /**
     * Wraps the audit stream's status.
     *
     * @param entity the audit stream's status
     */
    public ResponseEntityAuditStreamView(final AuditStreamView entity) {
        super(entity);
    }
}
