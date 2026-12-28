package com.dotcms.ai.ratelimit;

import com.dotcms.inference.model.InferenceLimits;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;

/**
 * The limits applied to the dotAI REST endpoints, as configured on this node right now.
 *
 * <p>Read through {@link #current()} on every check rather than cached, so an operator changing a
 * setting sees it apply to the next request without a restart. The two per-user numbers and the
 * on/off switch are new; the stream ceiling is the existing inference setting, which now covers
 * streamed completions from both endpoint families.</p>
 *
 * @param requestsPerMinute    how many requests one user may make per minute (burst size too)
 * @param maxRunning           how many requests one user may have running at once
 * @param enabled              whether the two per-user limits apply; the stream ceiling always does
 * @param maxConcurrentStreams streamed answers allowed at once on this node, all users together
 * @author hassandotcms
 */
public record AiRateLimits(int requestsPerMinute,
                           int maxRunning,
                           boolean enabled,
                           int maxConcurrentStreams) {

    /** Requests one user may make per minute. */
    public static final String REQUESTS_PER_MINUTE_KEY = "DOT_AI_RATE_LIMIT_REQUESTS_PER_MINUTE";
    /** Requests one user may have running at once. */
    public static final String MAX_RUNNING_KEY = "DOT_AI_RATE_LIMIT_MAX_RUNNING";
    /** Turns the two per-user limits on or off. */
    public static final String ENABLED_KEY = "DOT_AI_RATE_LIMIT_ENABLED";

    /** One request a second on average, with room for a burst of a minute's worth. */
    public static final int DEFAULT_REQUESTS_PER_MINUTE = 60;
    /** Enough for a person working in several editor tabs; far below a node's thread pool. */
    public static final int DEFAULT_MAX_RUNNING = 5;
    /** On by default: the limits exist to stop a runaway client before the bill arrives. */
    public static final boolean DEFAULT_ENABLED = true;

    /** How often an unusable setting is reported, at most. */
    private static final int WARN_EVERY_MILLIS = 60_000;

    /**
     * Reads the limits as currently configured on this node.
     *
     * @return the current limits
     */
    public static AiRateLimits current() {
        return new AiRateLimits(
                wholeNumber(REQUESTS_PER_MINUTE_KEY, DEFAULT_REQUESTS_PER_MINUTE, 1),
                wholeNumber(MAX_RUNNING_KEY, DEFAULT_MAX_RUNNING, 1),
                Config.getBooleanProperty(ENABLED_KEY, DEFAULT_ENABLED),
                // Read on its own, not through InferenceLimits.current(), which also parses three
                // unrelated settings: a typo in one of those must not make the limiter fail open.
                wholeNumber(InferenceLimits.MAX_CONCURRENT_STREAMS_KEY,
                        InferenceLimits.DEFAULT_MAX_CONCURRENT_STREAMS, 0));
    }

    /**
     * Reads a whole-number setting without ever failing.
     *
     * <p>Read as text and parsed here, because {@link Config#getIntProperty(String, int)} throws on
     * a non-numeric value stored in the system table, which would turn an operator's typo into a
     * failure of every AI request. A value that is unset, not a whole number, or below
     * {@code minimum} gives the default, with a warning at most once a minute per setting.</p>
     *
     * @param key          the setting name
     * @param defaultValue the value to use instead of an unusable one
     * @param minimum      the smallest value that is accepted
     * @return the configured value, or the default
     */
    public static int wholeNumber(final String key, final int defaultValue, final int minimum) {
        final String raw = Config.getStringProperty(key, null);
        if (raw == null) {
            return defaultValue;
        }
        try {
            final int value = Integer.parseInt(raw.trim());
            if (value >= minimum) {
                return value;
            }
        } catch (final NumberFormatException e) {
            // reported below, with the other unusable values
        }
        Logger.warnEvery(AiRateLimits.class, "ai-rate-limit-setting-" + key,
                "Ignoring " + key + "='" + raw + "': it must be a whole number of at least "
                        + minimum + "; using the default " + defaultValue, WARN_EVERY_MILLIS);
        return defaultValue;
    }
}
