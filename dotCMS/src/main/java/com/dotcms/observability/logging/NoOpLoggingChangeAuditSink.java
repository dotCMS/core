package com.dotcms.observability.logging;

import javax.enterprise.context.ApplicationScoped;

/**
 * The default {@link LoggingChangeAuditSink}, used until the audit events stream supplies its own: it does nothing.
 */
@ApplicationScoped
public class NoOpLoggingChangeAuditSink implements LoggingChangeAuditSink {

    /**
     * Does nothing.
     *
     * @param entry the entry, ignored
     */
    @Override
    public void recorded(final LoggingChangeRecord entry) {
        // no audit stream in this release
    }
}
