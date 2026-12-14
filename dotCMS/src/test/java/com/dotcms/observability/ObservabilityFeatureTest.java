package com.dotcms.observability;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import com.dotcms.featureflag.FeatureFlagName;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * {@link ObservabilityFeature} answers from {@code FEATURE_FLAG_OBSERVABILITY_PORTLET}, which is off unless an
 * operator turns it on, and answers the same for the life of the JVM so every check in the portlet agrees.
 */
public class ObservabilityFeatureTest {

    private MockedStatic<Config> config;

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(null);
        config = mockStatic(Config.class);
    }

    @After
    public void tearDown() {
        config.close();
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the property is not set, so {@code Config} hands back the default it is given.
     * Expected Result: the feature is off, and the default the helper asks for is {@code false}.
     */
    @Test
    public void testIsEnabled_WhenPropertyIsNotSet_ShouldBeOff() {
        config.when(() -> Config.getBooleanProperty(anyString(), anyBoolean()))
                .thenAnswer(invocation -> invocation.getArgument(1));

        assertFalse(ObservabilityFeature.isEnabled());

        config.verify(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false));
    }

    /**
     * Given Scenario: an operator set the property to true before the node started.
     * Expected Result: the feature is on.
     */
    @Test
    public void testIsEnabled_WhenPropertyIsTrue_ShouldBeOn() {
        config.when(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false))
                .thenReturn(true);

        assertTrue(ObservabilityFeature.isEnabled());
    }

    /**
     * Given Scenario: the property is changed after the first answer.
     * Expected Result: the first answer stays, and the property is read once; a change needs a restart.
     */
    @Test
    public void testIsEnabled_WhenPropertyChangesLater_ShouldKeepTheFirstAnswer() {
        config.when(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false))
                .thenReturn(false, true);

        assertFalse(ObservabilityFeature.isEnabled());
        assertFalse(ObservabilityFeature.isEnabled());

        config.verify(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false),
                times(1));
    }

    /**
     * Given Scenario: a test forces the feature on, then clears the override.
     * Expected Result: while forced the property is not read; once cleared it is read again.
     */
    @Test
    public void testSetEnabledForTesting_ShouldOverrideUntilCleared() {
        config.when(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false))
                .thenReturn(false);

        ObservabilityFeature.setEnabledForTesting(true);
        assertTrue(ObservabilityFeature.isEnabled());
        config.verifyNoInteractions();

        ObservabilityFeature.setEnabledForTesting(null);
        assertFalse(ObservabilityFeature.isEnabled());
        config.verify(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false),
                Mockito.times(1));
    }
}
