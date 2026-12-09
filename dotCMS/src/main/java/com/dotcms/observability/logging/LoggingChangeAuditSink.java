package com.dotcms.observability.logging;

/**
 * Receives every record entry of the logging changes once its transaction has committed, for the audit events stream.
 * Called from an asynchronous commit listener; a failure is caught and logged and never affects the change.
 */
public interface LoggingChangeAuditSink {

    /**
     * Receives one committed record entry.
     *
     * @param entry the entry
     */
    void recorded(LoggingChangeRecord entry);
}
