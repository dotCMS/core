package com.dotcms.observability.logging;

import java.util.List;

/**
 * The loggers that write the security, admin and activity lines, and the audit stream's own lines. Their level cannot
 * be changed through the logging changes, and a change to a parent package or to the root logger leaves them at the
 * level the configuration gives them (see {@link Log4jLogLevelEngine}).
 */
public final class ProtectedLoggers {

    private static final List<String> NAMES = List.of(
            "com.dotmarketing.util.SecurityLogger",
            "com.dotmarketing.util.AdminLogger",
            "com.dotmarketing.util.ActivityLogger",
            "com.dotcms.audit");

    private ProtectedLoggers() {
    }

    /**
     * Returns the protected names. A name below one of them, after {@code .} or {@code $}, is protected too.
     *
     * @return the protected names
     */
    public static List<String> names() {
        return NAMES;
    }

    /**
     * Tells whether a name is protected: it is one of {@link #names()} or lies below one after {@code .} or {@code $}.
     *
     * @param name a logger, package or class name
     * @return {@code true} when a change to the name must be refused
     */
    public static boolean isProtected(final String name) {
        return NAMES.stream().anyMatch(p -> name.equals(p) || name.startsWith(p + ".") || name.startsWith(p + "$"));
    }
}
