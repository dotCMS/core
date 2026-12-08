package com.dotcms.content.index.migration.drift;

/**
 * A drift call that cannot answer. The {@link Kind} decides the HTTP status; the message is written
 * for the caller and never carries a stack trace, a SQL statement or a cluster address.
 */
public class DriftException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the call failed, one per HTTP status the endpoint can answer with. */
    public enum Kind {
        /** A request parameter or the cursor is invalid (400). */
        BAD_REQUEST(400),
        /** The slot's index changed, is missing, or the phase has no OpenSearch target (409). */
        CONFLICT(409),
        /** Another drift call is running (429). */
        BUSY(429),
        /** A time limit was hit or OpenSearch could not give a complete answer (503). */
        UNAVAILABLE(503);

        private final int httpStatus;

        Kind(final int httpStatus) {
            this.httpStatus = httpStatus;
        }

        /**
         * The HTTP status the endpoint answers with for this kind of failure.
         *
         * @return the status code
         */
        public int httpStatus() {
            return httpStatus;
        }
    }

    private final Kind kind;

    /**
     * Creates a failure of the given kind.
     *
     * @param kind    why the call failed
     * @param message the text returned to the caller
     */
    public DriftException(final Kind kind, final String message) {
        super(message);
        this.kind = kind;
    }

    /**
     * Creates a failure of the given kind that keeps its cause for the server log.
     *
     * @param kind    why the call failed
     * @param message the text returned to the caller
     * @param cause   the underlying error, logged but never returned
     */
    public DriftException(final Kind kind, final String message, final Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    /**
     * Why the call failed.
     *
     * @return the failure kind
     */
    public Kind kind() {
        return kind;
    }
}
