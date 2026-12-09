package com.dotcms.rest.api.v1.observability;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The body of {@code PATCH /api/v1/observability/logging/changes/{changeId}}.
 *
 * @param extendByMinutes 1 to 240 minutes added to the current end time
 */
public record ExtendChangeForm(Integer extendByMinutes) {

    /**
     * @param extendByMinutes 1 to 240 minutes added to the current end time
     */
    @JsonCreator
    public ExtendChangeForm(@JsonProperty("extendByMinutes") final Integer extendByMinutes) {
        this.extendByMinutes = extendByMinutes;
    }
}
