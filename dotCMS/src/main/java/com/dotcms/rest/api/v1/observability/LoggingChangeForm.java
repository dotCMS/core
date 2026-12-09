package com.dotcms.rest.api.v1.observability;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The body of {@code POST /api/v1/observability/logging/changes}: a profile to turn on, or a level to set on a name.
 *
 * @param type            PROFILE or LEVEL
 * @param profileId       the profile id, for PROFILE
 * @param name            the logger, package or class name, for LEVEL; {@code ROOT} is the root logger
 * @param level           the level, for LEVEL
 * @param durationMinutes 1 to 240, or {@code null} for the default
 */
public record LoggingChangeForm(String type, String profileId, String name, String level, Integer durationMinutes) {

    /**
     * @param type            PROFILE or LEVEL
     * @param profileId       the profile id, for PROFILE
     * @param name            the name, for LEVEL
     * @param level           the level, for LEVEL
     * @param durationMinutes 1 to 240, or {@code null}
     */
    @JsonCreator
    public LoggingChangeForm(@JsonProperty("type") final String type,
            @JsonProperty("profileId") final String profileId, @JsonProperty("name") final String name,
            @JsonProperty("level") final String level, @JsonProperty("durationMinutes") final Integer durationMinutes) {
        this.type = type;
        this.profileId = profileId;
        this.name = name;
        this.level = level;
        this.durationMinutes = durationMinutes;
    }
}
