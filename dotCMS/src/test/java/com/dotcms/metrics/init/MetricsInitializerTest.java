package com.dotcms.metrics.init;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.metrics.MetricsService;
import com.dotcms.observability.metrics.MetricsSampler;
import java.util.Optional;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for the observability sampler wiring in {@link MetricsInitializer}: the 5-second
 * metrics sampler starts at boot when metrics collection is on, and never when it is off.
 */
public class MetricsInitializerTest {

    private MockedStatic<CDIUtils> cdi;
    private MetricsSampler sampler;

    @Before
    public void setUp() {
        sampler = mock(MetricsSampler.class);
        final MetricsService metricsService = mock(MetricsService.class);
        when(metricsService.isEnabled()).thenReturn(true);
        cdi = mockStatic(CDIUtils.class);
        cdi.when(() -> CDIUtils.getBean(MetricsService.class)).thenReturn(Optional.of(metricsService));
        cdi.when(() -> CDIUtils.getBean(MetricsSampler.class)).thenReturn(Optional.of(sampler));
    }

    @After
    public void tearDown() {
        cdi.close();
    }

    /** With collection on, initialization starts the sampler. */
    @Test
    public void testStartsSamplerWhenCollectionIsOn() {
        new MetricsInitializer(true).init();

        verify(sampler).start();
    }

    /** With collection off, the sampler is never started. */
    @Test
    public void testDoesNotStartSamplerWhenCollectionIsOff() {
        new MetricsInitializer(false).init();

        verify(sampler, never()).start();
    }
}
