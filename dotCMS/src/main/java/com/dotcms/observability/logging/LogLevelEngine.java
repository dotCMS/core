package com.dotcms.observability.logging;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Makes this node's loggers match the active logging changes, and reads logger state without side effects.
 */
public interface LogLevelEngine {

    /** The name used in requests for the root logger, which is stored as the empty string. */
    String ROOT = "ROOT";

    /** The levels a change may set. */
    Set<String> LEVELS = Set.of("OFF", "FATAL", "ERROR", "WARN", "INFO", "DEBUG", "TRACE", "ALL");

    /**
     * Tells whether a text is one of the eight levels a change may set, in capitals.
     *
     * @param level the text
     * @return {@code true} for OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE or ALL
     */
    static boolean isValidLevel(final String level) {
        return level != null && LEVELS.contains(level);
    }

    /**
     * Makes the loggers match exactly the given set of active changes. Changes whose end time has passed, untimed
     * changes created before this node started, and changes naming a protected logger are skipped. Calling it again
     * with the same set changes nothing.
     *
     * @param active the active changes, in any order
     * @return what was applied and skipped
     */
    ReconcileResult reconcile(Collection<LoggingChange> active);

    /**
     * Holds the names at the level as an in-memory layer until this node restarts, ranking above every change
     * reconciled so far and below any created later. Used only for the deprecated cluster event of older nodes.
     *
     * @param names the names, already split and trimmed
     * @param level the level
     */
    void applyTransient(Collection<String> names, String level);

    /**
     * Returns the state of one name without creating a logger for it.
     *
     * @param name a logger, package or class name; {@code ""} or {@code ROOT} is the root logger
     * @return its state
     */
    LoggerState currentState(String name);

    /**
     * Searches the registered loggers, the configured logger configurations and the names held by a change for names
     * containing the filter, without creating a logger.
     *
     * @param filter part of a name, case ignored; empty matches every name. The root logger, whose name is empty, is
     *               found by part of {@code ROOT} or "Root logger"
     * @return the matching states, sorted by name
     */
    List<LoggerState> find(String filter);

    /**
     * Checks a name and level for a change, with no side effects.
     *
     * @param name  a logger, package or class name; {@code ""} or {@code ROOT} is the root logger
     * @param level the level
     * @return the refusal, warnings and duration rule that apply
     */
    LevelCheck check(String name, String level);
}
