package com.dotcms.observability.logging;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.immutables.value.Value;

/**
 * A logging change as stored in {@code logging_change}: a profile turned on, or a level set on one or more names,
 * shared by every node. The engine uses {@code id}, {@code sequence}, {@code names}, {@code level},
 * {@code createdAt} and {@code endsAt}; the other fields are for the views and the record of changes.
 */
@Value.Immutable
public interface LoggingChange {

    /** The longest a timed change may last, counted from its first turn-on. */
    Duration MAXIMUM_DURATION = Duration.ofMinutes(240);

    String id();

    /** Precedence among changes holding the same name: fixed at creation, the highest wins. */
    long sequence();

    /** Raised on every write to the change. */
    long version();

    ChangeKind kind();

    Optional<String> profileId();

    /** Logger, package or class names; the empty string is the root logger. */
    List<String> names();

    String level();

    ChangeOrigin origin();

    String createdBy();

    Optional<String> createdByName();

    Instant createdAt();

    /** When the change ends by itself; empty means it lasts until it is changed back or the node restarts. */
    Optional<Instant> endsAt();

    Optional<Instant> endedAt();

    Optional<String> endedBy();

    Optional<String> endedByName();

    ChangeStatus status();

    /**
     * Returns the latest end time an extension may set: the first turn-on plus {@link #MAXIMUM_DURATION}.
     *
     * @return the latest allowed end time
     */
    @Value.Derived
    default Instant latestAllowedEndsAt() {
        return createdAt().plus(MAXIMUM_DURATION);
    }
}
