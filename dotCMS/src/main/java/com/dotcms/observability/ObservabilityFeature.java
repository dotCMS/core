package com.dotcms.observability;

import com.dotcms.featureflag.FeatureFlagName;
import com.dotmarketing.util.Config;
import com.google.common.annotations.VisibleForTesting;

/**
 * Whether the Observability (Beta) portlet's backend is on. It is off by default and turned on by setting
 * {@link FeatureFlagName#FEATURE_FLAG_OBSERVABILITY_PORTLET} to {@code true}.
 *
 * <p>The property is read once, the first time anything asks, and the answer is kept until the node restarts, so
 * every check (an endpoint answering 404, a background task deciding whether to start) agrees for the life of the
 * JVM. Changing the property therefore takes effect at the next restart. Everything in the feature that needs to
 * know whether it is on must ask here rather than read the property itself.
 */
public final class ObservabilityFeature {

    /** The answer once known; {@code null} until the first call. */
    private static volatile Boolean enabled;

    private ObservabilityFeature() {
    }

    /**
     * Tells whether the Observability backend is on for this node. Reads the property on the first call and returns
     * that answer from then on.
     *
     * @return {@code true} only when {@code FEATURE_FLAG_OBSERVABILITY_PORTLET} was {@code true} when first read;
     * {@code false} when it is unset
     */
    public static boolean isEnabled() {
        Boolean value = enabled;
        if (value == null) {
            // Racing first calls may each read the property, but they read the same value and store the same answer.
            value = Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false);
            enabled = value;
        }
        return value;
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
