package com.dotcms.health.model;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.immutables.value.Value;

/**
 * What the node holds about its health checks at one moment, read without side effects: the stored result of each
 * check that has run, the names of those that have not run yet, and every check's settings. Taking it never starts
 * a check and never re-evaluates tolerance.
 */
@Value.Style(typeImmutable = "*", typeAbstract = "Abstract*")
@Value.Immutable
public interface AbstractHealthSnapshot {

    /** When the snapshot was taken. */
    Instant takenAt();

    /** The stored result of each check that has run, by check name. */
    Map<String, HealthCheckResult> results();

    /** The names of registered checks that have no result yet. */
    Set<String> notRun();

    /** The settings of every registered check, by check name. */
    Map<String, HealthCheckSettings> settings();
}
