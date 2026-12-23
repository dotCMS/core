package com.dotcms.observability.metrics;

import static org.junit.Assert.assertNotEquals;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.health.service.HealthStateManager;
import com.dotcms.metrics.binders.CacheMetrics;
import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.business.cache.provider.CacheLookupTotals;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The sampler runs every 5 seconds on every node, so what it reads must cost nothing beyond
 * in-memory counters (FR-014). Reading the cache's region statistics is not free: it counts the
 * rows of each disk cache group and scans the keys of each Redis group. These tests bind the real
 * {@link CacheMetrics} and prove that neither the sampler nor the metrics read asks for them.
 */
public class MetricsCacheCostTest {

    private final AtomicLong nanos = new AtomicLong(TimeUnit.HOURS.toNanos(1));

    /** The lookup gauges the sampler reads exist only while the Observability feature is on. */
    @Before
    public void featureOn() {
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void resetFeature() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Method to test: {@link MetricsSampler#sample()}, {@link MetricsSampler#window()} and
     * {@link ObservabilityMetricsService#read()} over the real cache binder.
     * Given scenario: the cache administrator would answer region statistics if asked.
     * Expected result: it is never asked, and the cache hit rate is still read.
     */
    @Test
    public void testSamplerAndReadNeverReadRegionStatistics() {
        try (MockedStatic<CacheLocator> locator = mockStatic(CacheLocator.class)) {
            final DotCacheAdministrator admin = mock(DotCacheAdministrator.class);
            locator.when(CacheLocator::getCacheAdministrator).thenReturn(admin);
            when(admin.getCacheStatsList()).thenReturn(List.of());
            when(admin.getLookupTotals()).thenReturn(Optional.of(new CacheLookupTotals(30, 10)));

            final SimpleMeterRegistry registry = new SimpleMeterRegistry();
            new CacheMetrics().bindTo(registry);
            // binding lists the regions once to register their gauges; only what follows counts
            clearInvocations(admin);

            final MetricsSampler sampler = new MetricsSampler(new MeterReader(registry), nanos::get);
            sampler.sample();
            nanos.addAndGet(TimeUnit.SECONDS.toNanos(10));
            sampler.sample();
            final NodeMetrics metrics = new ObservabilityMetricsService(new MeterReader(registry), sampler,
                    mock(HealthStateManager.class), true, () -> -1L, null).read();

            verify(admin, never()).getCacheStatsList();
            final Metric hitRate = metrics.metrics().stream()
                    .filter(metric -> "cache.hitRatePercent".equals(metric.key())).findFirst().orElseThrow();
            assertNotEquals(MetricState.NOT_REPORTED, hitRate.state());
        }
    }
}
