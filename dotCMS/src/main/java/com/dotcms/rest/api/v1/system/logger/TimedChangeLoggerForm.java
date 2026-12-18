package com.dotcms.rest.api.v1.system.logger;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * {@link ChangeLoggerForm} plus an optional duration, read only while the Observability feature is on. While it is
 * off, {@code PUT /v1/logger} reads {@link ChangeLoggerForm} so that {@code durationMinutes} is rejected as an
 * unrecognized field, as on main.
 */
public class TimedChangeLoggerForm extends ChangeLoggerForm {

    /**
     * How long the change lasts, 1 to 240 minutes; {@code null} means until it is changed back or the node restarts
     */
    private final Integer durationMinutes;

    /**
     * @param name            one or more comma-separated logger, package or class names; {@code ROOT} is the root
     *                        logger
     * @param level           the level
     * @param durationMinutes 1 to 240 minutes, or {@code null} for until restart
     */
    @JsonCreator
    public TimedChangeLoggerForm(@JsonProperty("name")  final String name,
                                 @JsonProperty("level") final String level,
                                 @JsonProperty("durationMinutes") final Integer durationMinutes) {
        super(name, level);
        this.durationMinutes = durationMinutes;
    }

    /**
     * Returns how long the change lasts.
     *
     * @return 1 to 240 minutes, or {@code null} for until restart
     */
    public Integer getDurationMinutes() {
        return durationMinutes;
    }
}
