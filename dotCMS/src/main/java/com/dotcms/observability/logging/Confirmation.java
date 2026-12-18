package com.dotcms.observability.logging;

import java.util.List;
import org.immutables.value.Value;

/** Which running nodes applied a logging change, collected after a write. */
@Value.Immutable
public interface Confirmation {

    String changeId();

    /** The version written; a node confirms by applying this version or a later one. */
    long version();

    /** The running nodes expected to confirm: not those with a stale heartbeat, nor those restarted since the change. */
    int requested();

    int confirmed();

    /** Every requested node confirmed. */
    boolean complete();

    long waitedMillis();

    List<NodeConfirmation> nodes();
}
