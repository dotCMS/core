package com.dotmarketing.init;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.logging.LoggingStateReconciler;
import com.dotcms.observability.logviewer.LogCapture;
import org.junit.After;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The logging reconcile loop of the Observability feature starts only when the feature is on, so a default install
 * has no 30-second database poll, no daily purge and no Log4j reconfiguration from it.
 */
public class DotInitSchedulerLoggingTest {

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given Scenario: the feature flag is off, as on a default install.
     * Expected Result: the reconciler is not even looked up, so nothing of it starts.
     */
    @Test
    public void testStartLoggingStateReconciler_WhenFeatureIsOff_ShouldNotLookUpOrStartTheReconciler() {
        ObservabilityFeature.setEnabledForTesting(false);
        try (MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class);
             MockedStatic<LogCapture> capture = mockStatic(LogCapture.class)) {
            DotInitScheduler.startLoggingStateReconciler();

            cdi.verifyNoInteractions();
            capture.verifyNoInteractions();
        }
    }

    /**
     * Given Scenario: the feature flag is on.
     * Expected Result: the Log viewer's capture is attached, which covers a flag that could not be read when the web
     * application started, and the reconciler of the node is started.
     */
    @Test
    public void testStartLoggingStateReconciler_WhenFeatureIsOn_ShouldStartTheReconciler() {
        ObservabilityFeature.setEnabledForTesting(true);
        final LoggingStateReconciler reconciler = mock(LoggingStateReconciler.class);
        final LogCapture logCapture = mock(LogCapture.class);
        try (MockedStatic<CDIUtils> cdi = mockStatic(CDIUtils.class);
             MockedStatic<LogCapture> capture = mockStatic(LogCapture.class)) {
            cdi.when(() -> CDIUtils.getBeanThrows(LoggingStateReconciler.class)).thenReturn(reconciler);
            capture.when(LogCapture::get).thenReturn(logCapture);

            DotInitScheduler.startLoggingStateReconciler();

            verify(logCapture).attach();
            verify(reconciler).start();
        }
    }
}
