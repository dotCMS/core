package com.dotcms.observability.logging;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.immutables.value.Value;

/** One entry of the record of changes ({@code logging_change_record}). Never carries an email address. */
@Value.Immutable
public interface LoggingChangeRecord {

    long id();

    String changeId();

    RecordAction action();

    ChangeKind kind();

    Optional<String> profileId();

    /** The names as they were on the change at the time of the action. */
    List<String> names();

    Optional<String> level();

    /** The user who acted; empty for ENDED_BY_TIME. */
    Optional<String> actorId();

    Optional<String> actorName();

    ChangeOrigin origin();

    Instant occurredAt();

    /** The end time in effect after the action; empty means until restart. */
    Optional<Instant> endsAt();

    /** The end time before an extension; set for EXTENDED only. */
    Optional<Instant> oldEndsAt();

    /** The node that handled the action. */
    Optional<String> serverId();
}
