package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.LoggingChangeRecord;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * One entry of the record of changes. {@code by} is {@code null} when the change ended by time.
 *
 * @param id             the entry id
 * @param changeId       the change it is about
 * @param action         TURNED_ON, EXTENDED, TURNED_OFF, ENDED_BY_TIME, LEVEL_SET or LEVEL_REVERTED
 * @param type           PROFILE or LEVEL
 * @param profileId      the profile id, for a profile
 * @param names          the names the change held at the time
 * @param level          the level
 * @param origin         PORTLET, API or SYSTEM
 * @param by             who acted, or {@code null}
 * @param at             when, ISO-8601
 * @param endsAt         the end time in effect after the action, or {@code null} for until restart
 * @param previousEndsAt the end time before an extension, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ChangeRecordEntryView(long id, String changeId, String action, String type, String profileId,
        List<String> names, String level, String origin, UserRefView by, String at, String endsAt,
        String previousEndsAt) {

    /**
     * Maps a record entry.
     *
     * @param entry the entry
     * @return the view
     */
    public static ChangeRecordEntryView from(final LoggingChangeRecord entry) {
        return new ChangeRecordEntryView(entry.id(), entry.changeId(), entry.action().name(), entry.kind().name(),
                entry.profileId().orElse(null), entry.names(), entry.level().orElse(null), entry.origin().name(),
                UserRefView.of(entry.actorId().orElse(null), entry.actorName().orElse(null)),
                entry.occurredAt().toString(), entry.endsAt().map(Instant::toString).orElse(null),
                entry.oldEndsAt().map(Instant::toString).orElse(null));
    }
}
