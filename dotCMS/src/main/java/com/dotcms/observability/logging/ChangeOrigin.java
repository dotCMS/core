package com.dotcms.observability.logging;

/**
 * Where a logging change or a record entry came from: the observability portlet, the legacy
 * {@code PUT /api/v1/logger}, or the system itself (a change that ended by time).
 */
public enum ChangeOrigin {
    PORTLET,
    API,
    SYSTEM
}
