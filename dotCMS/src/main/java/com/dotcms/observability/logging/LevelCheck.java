package com.dotcms.observability.logging;

import java.util.Optional;
import java.util.Set;
import org.immutables.value.Value;

/** The outcome of checking a name and a level before a change, with no side effects. */
@Value.Immutable
public interface LevelCheck {

    /** Why a change cannot be made. */
    enum Refusal {
        PROTECTED,
        INVALID_LEVEL,
        INVALID_NAME
    }

    /** What the person should be asked to confirm; the server does not require it. */
    enum Warning {
        ROOT_LOGGER,
        VERY_DETAILED_LEVEL
    }

    Optional<Refusal> refusal();

    Set<Warning> warnings();

    /** The level is more detailed than INFO, so the change must be timed. */
    boolean requiresDuration();

    /** The level is INFO or less detailed, so the change lasts until it is changed back or the node restarts. */
    boolean untilRestart();
}
