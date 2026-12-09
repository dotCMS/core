package com.dotcms.rest.api.v1.system.logger;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Form to change logger level
 * @author jsanca
 */
public class ChangeLoggerForm {

    /**
     * Name of the logger
     */
    private final String name;

    /**
     * New level for the logger
     */
    private final String level;

    /**
     * How long the change lasts, 1 to 240 minutes; {@code null} means until it is changed back or the node restarts
     */
    private final Integer durationMinutes;

    /**
     * A change with no duration, which lasts until it is changed back or the node restarts.
     *
     * @param name  one or more comma-separated logger, package or class names
     * @param level the level
     */
    public ChangeLoggerForm(final String name, final String level) {
        this(name, level, null);
    }

    /**
     * @param name            one or more comma-separated logger, package or class names; {@code ROOT} is the root
     *                        logger
     * @param level           the level
     * @param durationMinutes 1 to 240 minutes, or {@code null} for until restart
     */
    @JsonCreator
    public ChangeLoggerForm(@JsonProperty("name")  final String name,
                            @JsonProperty("level") final String level,
                            @JsonProperty("durationMinutes") final Integer durationMinutes) {
        this.name = name;
        this.level = level;
        this.durationMinutes = durationMinutes;
    }

    /**
     * Returns the comma-separated names.
     *
     * @return the names
     */
    public String getName() {
        return name;
    }

    /**
     * Returns the level.
     *
     * @return the level
     */
    public String getLevel() {
        return level;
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
