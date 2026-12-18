package com.dotcms.observability.logging;

import java.util.Optional;

/** A logging change was refused. Unchecked, so callers in lambdas and REST mappers handle it where they choose. */
public class LoggingChangeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final LoggingChangeError error;
    private final transient LoggingChange currentChange;
    private final String argument;

    /**
     * @param error   why the change was refused
     * @param message an English explanation for the log and for API clients
     */
    public LoggingChangeException(final LoggingChangeError error, final String message) {
        this(error, message, null);
    }

    /**
     * @param error         why the change was refused
     * @param message       an English explanation
     * @param currentChange the change the conflict is about, for 409 answers
     */
    public LoggingChangeException(final LoggingChangeError error, final String message,
            final LoggingChange currentChange) {
        this(error, message, currentChange, null);
    }

    /**
     * @param error         why the change was refused
     * @param message       an English explanation
     * @param currentChange the change the conflict is about, for 409 answers, or {@code null}
     * @param argument      the value the translated message names, such as the refused logger name, or {@code null}
     */
    public LoggingChangeException(final LoggingChangeError error, final String message,
            final LoggingChange currentChange, final String argument) {
        super(message);
        this.error = error;
        this.currentChange = currentChange;
        this.argument = argument;
    }

    /**
     * Returns why the change was refused.
     *
     * @return the error
     */
    public LoggingChangeError error() {
        return error;
    }

    /**
     * Returns the change a conflict is about.
     *
     * @return the change, or empty
     */
    public Optional<LoggingChange> currentChange() {
        return Optional.ofNullable(currentChange);
    }

    /**
     * Returns the value the translated message names, such as the refused logger name.
     *
     * @return the value, or empty
     */
    public Optional<String> argument() {
        return Optional.ofNullable(argument);
    }
}
