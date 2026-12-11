package com.dotcms.content.index.migration.vtl;

import java.util.EnumSet;
import java.util.Set;

/**
 * Filters for one VTL audit.
 *
 * @param stores               the stores to read; every store when empty
 * @param lockedOnly           report only objects that are locked (FR-004a)
 * @param includeInformational include informational findings, such as calls inside comments
 */
public record AuditRequest(Set<Store> stores, boolean lockedOnly, boolean includeInformational) {

    /**
     * An audit of every store, without the informational findings.
     *
     * @return the request
     */
    public static AuditRequest all() {
        return new AuditRequest(EnumSet.allOf(Store.class), false, false);
    }
}
