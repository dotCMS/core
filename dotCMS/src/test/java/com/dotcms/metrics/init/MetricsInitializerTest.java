package com.dotcms.metrics.init;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.metrics.MetricsService;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.metrics.MetricsSampler;
import com.dotmarketing.util.Config;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** Verifies that optional metrics startup resolves CDI only when enabled and cannot break boot. */
class MetricsInitializerTest {

    private final MetricsInitializer initializer = new MetricsInitializer();
    private final MetricsService service = mock(MetricsService.class);
    private MockedStatic<Config> config;
    private final MetricsSampler sampler = mock(MetricsSampler.class);
    private MockedStatic<CDIUtils> cdi;

    /** Uses default-enabled metrics and an initialized mocked service. */
    @BeforeEach
    void setUp() {
        config = mockStatic(Config.class);
        config.when(() -> Config.getBooleanProperty(anyString(), anyBoolean()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        cdi = mockStatic(CDIUtils.class);
        cdi.when(() -> CDIUtils.getBean(MetricsService.class)).thenReturn(Optional.of(service));
        cdi.when(() -> CDIUtils.getBean(MetricsSampler.class)).thenReturn(Optional.of(sampler));
        when(service.isEnabled()).thenReturn(true);
    }

    /** Releases static mocks to leave other startup/configuration tests unchanged. */
    @AfterEach
    void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
        cdi.close();
        config.close();
    }

    /** An enabled startup invokes the service to trigger the existing CDI lifecycle. */
    @Test
    void enabledMetrics_resolveAndInitializeService() {
        initializer.init();

        cdi.verify(() -> CDIUtils.getBean(MetricsService.class));
        verify(service).isEnabled();
    }

    /** Disabled instrumentation must not resolve or instantiate the metrics service. */
    @Test
    void disabledMetrics_doNotResolveService() {
        config.when(() -> Config.getBooleanProperty("metrics.enabled", true)).thenReturn(false);

        initializer.init();

        cdi.verifyNoInteractions();
    }

    /** Missing CDI is an instrumentation failure, not an application startup failure. */
    @Test
    void missingService_doesNotPreventStartup() {
        cdi.when(() -> CDIUtils.getBean(MetricsService.class)).thenReturn(Optional.empty());

        assertDoesNotThrow(initializer::init);
    }

    /** Failures creating an optional metrics bean cannot abort the other initializers. */
    @Test
    void initializationException_doesNotPreventStartup() {
        cdi.when(() -> CDIUtils.getBean(MetricsService.class))
                .thenThrow(new IllegalStateException("metrics initialization unavailable"));

        assertDoesNotThrow(initializer::init);
    }

    /**
     * With the Observability feature off, which is the default, start-up is what it is without the
     * feature: the metrics service is resolved and initialized, and nothing else is started.
     */
    @Test
    void featureOff_startsMetricsServiceAndNoSampler() {
        ObservabilityFeature.setEnabledForTesting(false);

        initializer.init();

        cdi.verify(() -> CDIUtils.getBean(MetricsService.class));
        verify(service).isEnabled();
        cdi.verify(() -> CDIUtils.getBean(MetricsSampler.class), never());
        verify(sampler, never()).start();
    }

    /** With the feature on and metrics collection on, start-up also starts the sampler. */
    @Test
    void featureOn_startsSampler() {
        ObservabilityFeature.setEnabledForTesting(true);

        initializer.init();

        verify(sampler).start();
    }

    /** With the feature on but collection switched off, neither the service nor the sampler starts. */
    @Test
    void featureOn_collectionOff_startsNothing() {
        ObservabilityFeature.setEnabledForTesting(true);
        config.when(() -> Config.getBooleanProperty("metrics.enabled", true)).thenReturn(false);

        initializer.init();

        cdi.verifyNoInteractions();
        verify(sampler, never()).start();
    }

    /** With the feature on but the service not enabled, the sampler is not started. */
    @Test
    void featureOn_serviceNotEnabled_noSampler() {
        ObservabilityFeature.setEnabledForTesting(true);
        when(service.isEnabled()).thenReturn(false);

        initializer.init();

        verify(sampler, never()).start();
    }

    /** A sampler that cannot start never prevents application start-up. */
    @Test
    void featureOn_samplerFailure_doesNotPreventStartup() {
        ObservabilityFeature.setEnabledForTesting(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("no scheduler")).when(sampler).start();

        assertDoesNotThrow(initializer::init);
    }
}
