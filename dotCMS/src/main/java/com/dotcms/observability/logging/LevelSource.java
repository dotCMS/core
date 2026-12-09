package com.dotcms.observability.logging;

/** Where a logger's current level comes from. */
public enum LevelSource {
    /** The logging configuration file. */
    CONFIGURATION,
    /** A log profile that is turned on. */
    PROFILE,
    /** A level a person set. */
    PERSON,
    /** The nearest configured ancestor. */
    INHERITED
}
