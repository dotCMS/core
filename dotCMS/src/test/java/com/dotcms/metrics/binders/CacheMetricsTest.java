package com.dotcms.metrics.binders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.business.cache.provider.CacheProviderStats;
import com.dotmarketing.business.cache.provider.CacheStats;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.Test;
import org.mockito.MockedStatic;

public class CacheMetricsTest {

    /** Ordinary memory statistics retain their existing units and values. */
    @Test
    public void testMemoryStatisticsRemainAvailable() throws Exception {
        final CacheStats stats = new CacheStats()
                .addStat(CacheStats.REGION_MEM_TOTAL, 2048)
                .addStat(CacheStats.REGION_MEM_PER_OBJECT, "1 KB");

        assertEquals(2048, memoryMetric("getMemoryBytesValue", stats), 0);
        assertEquals(1024, memoryMetric("getMemoryPerObjectBytesValue", stats), 0);
    }

    /**
     * Legacy H22 aliases must not turn serialized write statistics into memory gauges. The
     * region's memory is then unknown, so the gauges report NaN (not reported) rather than a
     * 0 that would read as "uses no memory".
     */
    @Test
    public void testSerializedWriteAliasesAreNotReportedAsMemory() throws Exception {
        final CacheStats stats = new CacheStats()
                .addStat(CacheStats.REGION_BYTES_WRITTEN, "16 KB")
                .addStat(CacheStats.REGION_AVG_SERIALIZED_SIZE, "4 KB")
                .addStat(CacheStats.REGION_MEM_TOTAL_PRETTY, "16 KB")
                .addStat(CacheStats.REGION_MEM_PER_OBJECT, "4 KB");

        assertNaN(memoryMetric("getMemoryBytesValue", stats));
        assertNaN(memoryMetric("getMemoryPerObjectBytesValue", stats));
    }

    /**
     * Method to test: the numeric statistic reader behind every region gauge.
     * Given Scenario: the statistic is missing, unparseable, or a NaN/infinite text.
     * Expected Result: NaN, so the gauge reads as not reported instead of 0.
     */
    @Test
    public void testUnreadableStatisticIsNaN() throws Exception {
        final CacheStats stats = new CacheStats()
                .addStat(CacheStats.REGION_HIT_RATE, "NaN%")
                .addStat(CacheStats.REGION_AVG_LOAD_TIME, "NaN ms")
                .addStat(CacheStats.REGION_EVICTIONS, "not-a-number")
                .addStat(CacheStats.REGION_SIZE, "∞");

        assertNaN(statMetric(stats, CacheStats.REGION_HITS));
        assertNaN(statMetric(stats, CacheStats.REGION_HIT_RATE));
        assertNaN(statMetric(stats, CacheStats.REGION_AVG_LOAD_TIME));
        assertNaN(statMetric(stats, CacheStats.REGION_EVICTIONS));
        assertNaN(statMetric(stats, CacheStats.REGION_SIZE));
    }

    /**
     * Method to test: the numeric statistic reader behind every region gauge.
     * Given Scenario: the provider reports a real zero and an ordinary formatted number.
     * Expected Result: the values are unchanged; a genuine 0 stays 0.
     */
    @Test
    public void testGenuineZeroIsUnchanged() throws Exception {
        final CacheStats stats = new CacheStats()
                .addStat(CacheStats.REGION_HITS, "0")
                .addStat(CacheStats.REGION_SIZE, "10,000")
                .addStat(CacheStats.REGION_HIT_RATE, "0%");

        assertEquals(0.0, statMetric(stats, CacheStats.REGION_HITS), 0);
        assertEquals(10_000.0, statMetric(stats, CacheStats.REGION_SIZE), 0);
        assertEquals(0.0, statMetric(stats, CacheStats.REGION_HIT_RATE), 0);
    }

    /**
     * Method to test: the configured size reader.
     * Given Scenario: the provider does not report a configured size.
     * Expected Result: NaN rather than a maximum size of 0.
     */
    @Test
    public void testMissingConfiguredSizeIsNaN() throws Exception {
        final Method method = CacheMetrics.class.getDeclaredMethod("getConfiguredSizeValue", CacheStats.class);
        method.setAccessible(true);
        assertNaN((double) method.invoke(new CacheMetrics(), new CacheStats()));
    }

    /**
     * Method to test: the {@code dotcms.cache.hit_rate.overall} gauge.
     * Given Scenario: no region has had a single lookup (no hits and no loads).
     * Expected Result: NaN, because a hit rate with no lookups is undefined, not 0%.
     */
    @Test
    public void testHitRateWithNoRequestsIsNaN() {
        try (MockedStatic<CacheLocator> locator = withRegions(region("contentlet", 0, 0))) {
            final SimpleMeterRegistry registry = bind();
            assertNaN(gauge(registry, "dotcms.cache.hit_rate.overall"));
        }
    }

    /**
     * Method to test: the {@code dotcms.cache.hit_rate.overall} gauge.
     * Given Scenario: 3 hits and 1 load across two regions.
     * Expected Result: 75, unchanged by the NaN rules.
     */
    @Test
    public void testHitRateWithRequestsIsComputed() {
        try (MockedStatic<CacheLocator> locator = withRegions(region("a", 2, 1), region("b", 1, 0))) {
            final SimpleMeterRegistry registry = bind();
            assertEquals(75.0, gauge(registry, "dotcms.cache.hit_rate.overall"), 0.0001);
        }
    }

    /**
     * Method to test: the new {@code dotcms.cache.loads.total} gauge, which the portlet's cache
     * hit rate over the last minute needs alongside {@code dotcms.cache.hits.total}.
     * Given Scenario: two regions with 4 and 6 loads.
     * Expected Result: the gauge exists and reads 10.
     */
    @Test
    public void testLoadsTotalGaugeExists() {
        try (MockedStatic<CacheLocator> locator = withRegions(region("a", 5, 4), region("b", 0, 6))) {
            final SimpleMeterRegistry registry = bind();
            assertEquals(10.0, gauge(registry, "dotcms.cache.loads.total"), 0);
        }
    }

    /**
     * Method to test: the provider-level totals.
     * Given Scenario: the cache administrator fails when its statistics are read.
     * Expected Result: the totals read NaN, not 0.
     */
    @Test
    public void testTotalsAreNaNWhenStatisticsCannotBeRead() {
        try (MockedStatic<CacheLocator> locator = mockStatic(CacheLocator.class)) {
            final DotCacheAdministrator admin = mock(DotCacheAdministrator.class);
            locator.when(CacheLocator::getCacheAdministrator).thenReturn(admin);
            when(admin.getCacheStatsList()).thenReturn(List.of());
            final SimpleMeterRegistry registry = bind();

            when(admin.getCacheStatsList()).thenThrow(new IllegalStateException("cache provider gone"));

            assertNaN(gauge(registry, "dotcms.cache.hits.total"));
            assertNaN(gauge(registry, "dotcms.cache.loads.total"));
            assertNaN(gauge(registry, "dotcms.cache.size.total"));
            assertNaN(gauge(registry, "dotcms.cache.hit_rate.overall"));
        }
    }

    /** Exercises existing private readers without widening production visibility. */
    private double memoryMetric(final String name, final CacheStats stats) throws Exception {
        final Method method = CacheMetrics.class.getDeclaredMethod(name, CacheStats.class);
        method.setAccessible(true);
        return (double) method.invoke(new CacheMetrics(), stats);
    }

    /** Reads one statistic through the private reader every region gauge uses. */
    private double statMetric(final CacheStats stats, final String key) throws Exception {
        final Method method = CacheMetrics.class.getDeclaredMethod("getStatDoubleValue", CacheStats.class, String.class);
        method.setAccessible(true);
        return (double) method.invoke(new CacheMetrics(), stats, key);
    }

    /** Builds one region's statistics with the given hit and load counts. */
    private static CacheStats region(final String name, final long hits, final long loads) {
        return new CacheStats()
                .addStat(CacheStats.REGION, name)
                .addStat(CacheStats.REGION_HITS, hits)
                .addStat(CacheStats.REGION_LOAD, loads)
                .addStat(CacheStats.REGION_SIZE, 1);
    }

    /** Points {@link CacheLocator} at an administrator holding one provider with the given regions. */
    private static MockedStatic<CacheLocator> withRegions(final CacheStats... regions) {
        final CacheProviderStats provider = new CacheProviderStats(new CacheStats(), "test-provider");
        for (final CacheStats region : regions) {
            provider.addStatRecord(region);
        }
        final DotCacheAdministrator admin = mock(DotCacheAdministrator.class);
        when(admin.getCacheStatsList()).thenReturn(List.of(provider));
        final MockedStatic<CacheLocator> locator = mockStatic(CacheLocator.class);
        locator.when(CacheLocator::getCacheAdministrator).thenReturn(admin);
        return locator;
    }

    /** Binds a fresh {@link CacheMetrics} to a new in-memory registry. */
    private static SimpleMeterRegistry bind() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new CacheMetrics().bindTo(registry);
        return registry;
    }

    /** Reads the untagged gauge with the given name, failing if it is not registered. */
    private static double gauge(final SimpleMeterRegistry registry, final String name) {
        final Gauge gauge = registry.find(name).gauge();
        assertNotNull("gauge " + name + " should be registered", gauge);
        return gauge.value();
    }

    private static void assertNaN(final double value) {
        assertTrue("expected NaN but was " + value, Double.isNaN(value));
    }
}
