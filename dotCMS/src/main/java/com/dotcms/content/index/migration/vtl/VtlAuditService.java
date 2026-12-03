package com.dotcms.content.index.migration.vtl;

import com.liferay.portal.model.User;

/**
 * Runs the read-only VTL audit (issue #37520): reads Velocity from every store, finds the deprecated
 * {@code $estool.esSearch}/{@code $estool.esRaw} calls and what is read from their results, and
 * reports each occurrence with enough information to find it in the admin UI. It writes nothing,
 * creates no version and records no run (FR-005).
 */
public class VtlAuditService {

    /**
     * Runs the audit.
     *
     * @param request the stores to read and the filters to apply
     * @param user    the {@link User} requesting it, recorded in the security log
     * @return the report
     */
    public AuditReport audit(final AuditRequest request, final User user) {
        throw new UnsupportedOperationException("Not implemented yet (#37520 T023)");
    }
}
