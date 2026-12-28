package com.dotcms.observability.logging;

import java.time.Instant;
import java.util.Optional;
import org.immutables.value.Value;

/** A node's row in {@code logging_node_state}: the highest version it applied, and the error of its last apply. */
@Value.Immutable
public interface NodeState {

    String serverId();

    long appliedVersion();

    Instant appliedAt();

    /** Exception class and message from the engine; never log output. */
    Optional<String> lastError();
}
