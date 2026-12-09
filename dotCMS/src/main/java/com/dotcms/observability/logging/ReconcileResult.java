package com.dotcms.observability.logging;

import java.util.List;
import java.util.Map;
import org.immutables.value.Value;

/** What one reconcile of the level engine did. */
@Value.Immutable
public interface ReconcileResult {

    /** Why a change in the set was not applied. */
    enum SkipReason {
        /** Its end time has passed. */
        EXPIRED,
        /** It lasts until restart and was made before this node started. */
        PREDATES_NODE_START,
        /** It names a protected logger. */
        PROTECTED
    }

    /** The logging configuration was replaced since the previous reconcile. */
    boolean reloaded();

    /** Whether loggers were updated; false when the applied state did not change. */
    boolean loggersUpdated();

    /** The ids of the changes applied. */
    List<String> applied();

    /** The ids of the changes skipped, with the reason. */
    Map<String, SkipReason> skipped();
}
