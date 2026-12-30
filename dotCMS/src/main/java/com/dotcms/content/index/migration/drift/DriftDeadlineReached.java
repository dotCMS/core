package com.dotcms.content.index.migration.drift;

/**
 * Thrown before a statement or an OpenSearch request when the call's deadline has passed and the call
 * has already made progress. The walk catches it, keeps what the finished steps found and returns them
 * with a cursor; nothing about it is an error for the caller.
 */
public class DriftDeadlineReached extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Creates the signal; it carries no stack trace, since it is control flow. */
    public DriftDeadlineReached() {
        super("The drift call reached its deadline", null, false, false);
    }
}
