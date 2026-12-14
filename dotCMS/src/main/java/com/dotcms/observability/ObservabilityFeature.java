package com.dotcms.observability;

import com.dotcms.featureflag.FeatureFlagName;
import com.dotmarketing.util.Config;
import com.google.common.annotations.VisibleForTesting;

/**
 * Whether the Observability (Beta) portlet's backend is on. It is off by default. An operator turns it on by setting
 * the {@code DOT_FEATURE_FLAG_OBSERVABILITY_PORTLET} environment variable, or
 * {@link FeatureFlagName#FEATURE_FLAG_OBSERVABILITY_PORTLET}, to {@code true} in
 * {@code dotmarketing-config.properties}.
 *
 * <p>The system table is not consulted, so a value kept there has no effect. It does not exist yet during the early
 * part of start-up, and reading it would let callers that ask at different moments get different answers.
 *
 * <p>The value is read once, the first time anything asks, and the answer is fixed until the node restarts, so every
 * check (an endpoint answering 404, a background task deciding whether to start) agrees for the life of the JVM.
 * Everything in the feature that needs to know whether it is on must ask here rather than read the property itself.
 */
public final class ObservabilityFeature {

    /** The answer once known; {@code null} until the first call. */
    private static volatile Boolean enabled;

    private ObservabilityFeature() {
    }

    /**
     * Tells whether the Observability backend is on for this node. Reads the environment variable and the
     * properties file, never the system table, on the first call and returns that answer from then on.
     *
     * @return {@code true} only when the flag was {@code true} in the environment or properties file when first
     * read; {@code false} when it is unset
     */
    public static boolean isEnabled() {
        Boolean value = enabled;
        if (value == null) {
            // Racing first calls may each read the property, but they read the same value and store the same answer.
            value = Config.getBooleanPropertyIgnoringSystemTable(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false);
            enabled = value;
        }
        return value;
    }

    /**
     * Reads the property without keeping the answer, for the one caller that runs before {@code Config} is fully
     * set up: the web application's start-up listener. At that point the properties file and {@code DOT_}
     * environment variables can be read but the system configuration table cannot, so keeping this answer would let
     * a flag set only in that table be decided as off for the life of the JVM. {@link #isEnabled()} is unaffected
     * and remains the answer every other check uses.
     *
     * @return {@code true} only when the property is {@code true} where it can be read this early
     */
    public static boolean isEnabledAtStartup() {
        return Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false);
    }

    /**
     * Sets the answer {@link #isEnabled()} gives, for tests only. Production code cannot change the answer after
     * the first read, because it is meant to change only with a restart.
     *
     * @param value the answer to give, or {@code null} to forget the answer so the property is read again
     */
    @VisibleForTesting
    public static void setEnabledForTesting(final Boolean value) {
        enabled = value;
    }
}
