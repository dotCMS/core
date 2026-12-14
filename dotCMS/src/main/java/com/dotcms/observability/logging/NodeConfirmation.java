package com.dotcms.observability.logging;

import java.time.Instant;
import java.util.Optional;
import org.immutables.value.Value;

/** Whether one node applied a logging change. */
@Value.Immutable
public interface NodeConfirmation {

    /** A node's confirmation state. */
    enum State {
        CONFIRMED,
        /** No confirmation within the wait. */
        NOT_CONFIRMED,
        /** The node reported an error applying the change. */
        FAILED,
        /** Alive but its heartbeat is stale: not expected to confirm and not counted. */
        HEARTBEAT_STALE,
        /**
         * The change lasts until restart and the node started after it was made, so the node skipped it by design:
         * the change had already ended there. Not expected to confirm and not counted.
         */
        RESTARTED
    }

    String serverId();

    String name();

    /** The node that handled the request. */
    boolean self();

    State state();

    Optional<Instant> confirmedAt();

    Optional<String> message();
}
