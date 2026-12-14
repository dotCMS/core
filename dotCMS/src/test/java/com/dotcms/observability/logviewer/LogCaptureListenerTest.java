package com.dotcms.observability.logviewer;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * {@link LogCaptureListener} is registered for every install, so while the Observability feature is off it must
 * attach nothing and not even create the capture and its buffer, on start and on stop.
 */
public class LogCaptureListenerTest {

    private MockedStatic<Config> config;
    private MockedStatic<LogCapture> capture;
    private final LogCapture logCapture = mock(LogCapture.class);
    private final LogCaptureListener listener = new LogCaptureListener();

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(null);
        config = mockStatic(Config.class);
        capture = mockStatic(LogCapture.class);
        capture.when(LogCapture::get).thenReturn(logCapture);
    }

    @After
    public void tearDown() {
        capture.close();
        config.close();
        ObservabilityFeature.setEnabledForTesting(null);
    }

    private void flagIs(final boolean on) {
        config.when(() -> Config.getBooleanProperty(FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET, false))
                .thenReturn(on);
    }

    /**
     * Given Scenario: the feature flag is off, as on a default install.
     * Expected Result: starting the web application does not touch the capture, so nothing is attached or allocated.
     */
    @Test
    public void testContextInitialized_WhenFeatureIsOff_ShouldNotCreateOrAttachTheCapture() {
        flagIs(false);

        listener.contextInitialized(null);

        capture.verifyNoInteractions();
    }

    /**
     * Given Scenario: the feature flag is off.
     * Expected Result: stopping the web application does not touch the capture either.
     */
    @Test
    public void testContextDestroyed_WhenFeatureIsOff_ShouldNotCreateTheCapture() {
        flagIs(false);

        listener.contextDestroyed(null);

        capture.verifyNoInteractions();
    }

    /**
     * Given Scenario: the feature flag is on.
     * Expected Result: starting attaches the capture, and stopping detaches it.
     */
    @Test
    public void testLifecycle_WhenFeatureIsOn_ShouldAttachAndDetachTheCapture() {
        flagIs(true);

        listener.contextInitialized(null);
        verify(logCapture).attach();

        listener.contextDestroyed(null);
        verify(logCapture).detach();
    }

    /**
     * Given Scenario: the feature flag is on and attaching fails.
     * Expected Result: the failure is logged and does not stop the web application from starting.
     */
    @Test
    public void testContextInitialized_WhenAttachFails_ShouldNotThrow() {
        flagIs(true);
        doThrow(new IllegalStateException("boom")).when(logCapture).attach();

        listener.contextInitialized(null);
    }
}
