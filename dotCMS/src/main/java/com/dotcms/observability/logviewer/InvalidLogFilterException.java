package com.dotcms.observability.logviewer;

/**
 * Raised when a Log viewer parameter is not valid. It carries the error code and the parameter at fault, which the
 * REST resource answers as a 400 ({@code contracts/log-viewer-api.md}).
 */
public class InvalidLogFilterException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final String errorCode;
    private final String fieldName;

    /**
     * Makes the refusal.
     *
     * @param errorCode the error code, such as {@code INVALID_LOG_LEVEL}
     * @param fieldName the parameter at fault, such as {@code level}
     */
    public InvalidLogFilterException(final String errorCode, final String fieldName) {
        super(errorCode + " (" + fieldName + ")");
        this.errorCode = errorCode;
        this.fieldName = fieldName;
    }

    /**
     * Returns the error code.
     *
     * @return the error code
     */
    public String errorCode() {
        return errorCode;
    }

    /**
     * Returns the parameter at fault.
     *
     * @return the parameter name
     */
    public String fieldName() {
        return fieldName;
    }
}
