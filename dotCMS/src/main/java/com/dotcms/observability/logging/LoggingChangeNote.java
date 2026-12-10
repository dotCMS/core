package com.dotcms.observability.logging;

/** Notes a write returns with the change, each with its Language.properties key. */
public enum LoggingChangeNote {
    /** A parent or root change left the protected loggers at their own level. */
    PROTECTED_LEFT_UNCHANGED("observability.logging.note.protected-left-unchanged"),
    /** A profile also holds the name; the newer change wins and the profile will not change it back. */
    HELD_BY_PROFILE("observability.logging.note.held-by-profile"),
    /** The change is untimed. */
    UNTIL_RESTART("observability.logging.note.until-restart");

    private final String messageKey;

    LoggingChangeNote(final String messageKey) {
        this.messageKey = messageKey;
    }

    /**
     * Returns the Language.properties key of the note's text.
     *
     * @return the message key
     */
    public String messageKey() {
        return messageKey;
    }
}
