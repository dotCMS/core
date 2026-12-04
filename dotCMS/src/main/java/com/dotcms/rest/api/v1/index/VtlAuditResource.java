package com.dotcms.rest.api.v1.index;

import com.dotcms.content.index.migration.vtl.VtlAuditService;
import com.google.common.annotations.VisibleForTesting;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;

/**
 * {@code GET /api/v1/index/migration/vtl-audit}: the read-only VTL audit (issue #37520).
 * Not implemented yet: this skeleton exists so the tests compile and fail (#37520 T029).
 */
public class VtlAuditResource {

    private final VtlAuditService auditService;

    /** A resource backed by the standard audit service. */
    public VtlAuditResource() {
        this(new VtlAuditService());
    }

    /**
     * @param auditService the service that runs the audit
     */
    @VisibleForTesting
    VtlAuditResource(final VtlAuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Runs the audit for a CMS administrator who also holds the migration support role.
     *
     * @param request              the HTTP request
     * @param response             the HTTP response
     * @param stores               the stores to read; every store when empty
     * @param lockedOnly           report only locked objects
     * @param includeInformational include informational findings
     * @return the audit report
     */
    public Response audit(final HttpServletRequest request, final HttpServletResponse response,
            final List<String> stores, final boolean lockedOnly, final boolean includeInformational) {
        throw new UnsupportedOperationException("Not implemented yet (#37520 T030)");
    }
}
