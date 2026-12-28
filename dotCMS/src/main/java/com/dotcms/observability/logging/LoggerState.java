package com.dotcms.observability.logging;

import java.util.List;
import java.util.Optional;
import org.immutables.value.Value;

/** The level of one logger, package or class name now, and where it comes from. Reading it creates no logger. */
@Value.Immutable
public interface LoggerState {

    /** The name; the empty string is the root logger. */
    String name();

    String effectiveLevel();

    /** The explicit level of a configuration of exactly this name, if there is one. */
    Optional<String> ownLevel();

    LevelSource source();

    /** The nearest configured ancestor, when the level is inherited. */
    Optional<String> inheritedFrom();

    /** The active changes holding this name, highest sequence first. */
    List<String> holdingChangeIds();

    /** Whether the name writes the security, admin, activity or audit lines. */
    boolean isProtected();
}
