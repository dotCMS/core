package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.LoggingChange;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * A logging change: a profile turned on or a level set, with who made it, when, and when it ends. Times are ISO-8601;
 * {@code endsAt} is {@code null} for a change that lasts until restart.
 *
 * @param changeId            the change id
 * @param type                PROFILE or LEVEL
 * @param profileId           the profile id, for a profile
 * @param names               the names it changes; the empty string is the root logger
 * @param level               the level
 * @param state               ACTIVE, ENDED_BY_TIME, TURNED_OFF or ENDED_BY_RESTART
 * @param origin              PORTLET or API
 * @param createdBy           who made it
 * @param createdAt           when it was first turned on
 * @param endsAt              when it ends, or {@code null}
 * @param latestAllowedEndsAt the latest end an extension may set: first turn-on plus four hours
 * @param endedBy             who turned it off, or {@code null}
 * @param endedAt             when it ended, or {@code null}
 * @param confirmation        which nodes applied the last write, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LoggingChangeView(String changeId, String type, String profileId, List<String> names, String level,
        String state, String origin, UserRefView createdBy, String createdAt, String endsAt,
        String latestAllowedEndsAt, UserRefView endedBy, String endedAt, ConfirmationView confirmation) {

    /**
     * Maps a change.
     *
     * @param change       the change
     * @param confirmation its confirmation, or {@code null}
     * @return the view
     */
    public static LoggingChangeView from(final LoggingChange change, final ConfirmationView confirmation) {
        return new LoggingChangeView(change.id(), change.kind().name(), change.profileId().orElse(null),
                change.names(), change.level(), change.status().name(), change.origin().name(),
                UserRefView.of(change.createdBy(), change.createdByName().orElse(null)),
                change.createdAt().toString(), change.endsAt().map(Instant::toString).orElse(null),
                change.latestAllowedEndsAt().toString(),
                UserRefView.of(change.endedBy().orElse(null), change.endedByName().orElse(null)),
                change.endedAt().map(Instant::toString).orElse(null), confirmation);
    }
}
