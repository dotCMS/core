package com.dotcms.observability.logging;

/** Why a logging change was refused, with the HTTP status the REST layer answers. */
public enum LoggingChangeError {
    DURATION_OUT_OF_RANGE(400, "durationMinutes"),
    DURATION_NOT_ALLOWED(400, "durationMinutes"),
    INVALID_LEVEL(400, "level"),
    INVALID_LOGGER_NAME(400, "name"),
    PROTECTED_LOGGER(400, "name"),
    INVALID_CHANGE_TYPE(400, "type"),
    END_TIME_BEYOND_MAXIMUM(400, "extendByMinutes"),
    NOT_EXTENDABLE(400, null),
    INVALID_PAGING(400, null),
    INVALID_RANGE(400, null),
    UNKNOWN_PROFILE(404, "profileId"),
    CHANGE_NOT_FOUND(404, null),
    PROFILE_ALREADY_ACTIVE(409, null),
    CHANGE_NOT_ACTIVE(409, null);

    private final int status;
    private final String fieldName;

    LoggingChangeError(final int status, final String fieldName) {
        this.status = status;
        this.fieldName = fieldName;
    }

    /**
     * Returns the HTTP status for this refusal.
     *
     * @return 400, 404 or 409
     */
    public int status() {
        return status;
    }

    /**
     * Returns the request field the refusal concerns, if any.
     *
     * @return the field name, or {@code null}
     */
    public String fieldName() {
        return fieldName;
    }

    /**
     * Returns the Language.properties key of the refusal's text.
     *
     * @return {@code observability.error.<CODE>}
     */
    public String messageKey() {
        return "observability.error." + name();
    }
}
