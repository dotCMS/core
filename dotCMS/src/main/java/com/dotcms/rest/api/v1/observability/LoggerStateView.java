package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.LoggerState;
import com.dotcms.observability.logging.LoggingChange;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import java.util.Optional;

/**
 * A logger, package or class name and the level it logs at now.
 *
 * @param name          the name; the empty string is the root logger
 * @param level         the effective level
 * @param ownLevel      the level of a configuration of exactly this name, or {@code null}
 * @param source        CONFIGURATION, PROFILE, PERSON or INHERITED
 * @param profileId     the profile of the change that holds the name, or {@code null}
 * @param changeId      the change that holds the name (the highest-ranked one), or {@code null}
 * @param inheritedFrom the nearest configured ancestor when inherited, or {@code null}
 * @param isProtected   whether the name writes the security, admin or activity lines
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LoggerStateView(String name, String level, String ownLevel, String source, String profileId,
        String changeId, String inheritedFrom, @JsonProperty("protected") boolean isProtected) {

    /**
     * Maps a logger state.
     *
     * @param state  the state
     * @param active the active changes by id, to find the profile of the holding change
     * @return the view
     */
    public static LoggerStateView from(final LoggerState state, final Map<String, LoggingChange> active) {
        final Optional<String> changeId = state.holdingChangeIds().stream().findFirst();
        final String profileId = changeId.map(active::get).flatMap(LoggingChange::profileId).orElse(null);
        return new LoggerStateView(state.name(), state.effectiveLevel(), state.ownLevel().orElse(null),
                state.source().name(), profileId, changeId.orElse(null), state.inheritedFrom().orElse(null),
                state.isProtected());
    }
}
