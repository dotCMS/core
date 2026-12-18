package com.dotcms.observability.metrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.service.HealthStateManager;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.util.Config;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import javax.enterprise.inject.Instance;
import javax.enterprise.inject.spi.CDI;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for {@link ObservabilityMetricsService}, which builds the Metrics section's figures
 * (FR-011 to FR-014) from the Micrometer registry, the sampler and the stored health results.
 *
 * Expected values come from {@code data-model.md} section 2.6 and from worked arithmetic over a
 * fixed load, never from the implementation.
 */
public class ObservabilityMetricsServiceTest {

    private static final String CONFIGURATION_MANAGED = "OBSERVABILITY_CONFIGURATION_MANAGED";
    /** The JVM-wide heap maximum the tests give the service, in bytes. */
    private static final long HEAP_MAX = 1000L;
    private static final String MAIN_POOL = "jdbc/dotCMSPool";
    private static final Instant SEARCH_CHECKED = Instant.parse("2026-12-09T13:59:41Z");

    /** Unit, period and headline flag of every key, from data-model.md section 2.6. */
    private static final Map<String, Object[]> EXPECTED = Map.ofEntries(
            Map.entry("db.connections.active", new Object[] {MetricUnit.COUNT, MetricPeriod.CURRENT, true}),
            Map.entry("db.connections.max", new Object[] {MetricUnit.COUNT, MetricPeriod.CURRENT, false}),
            Map.entry("db.connections.waiting", new Object[] {MetricUnit.COUNT, MetricPeriod.CURRENT, false}),
            Map.entry("http.requests.perMinute",
                    new Object[] {MetricUnit.PER_MINUTE, MetricPeriod.LAST_INTERVAL, true}),
            Map.entry("http.errors.serverShare",
                    new Object[] {MetricUnit.PERCENT, MetricPeriod.LAST_INTERVAL, true}),
            Map.entry("http.errors.clientShare",
                    new Object[] {MetricUnit.PERCENT, MetricPeriod.LAST_INTERVAL, false}),
            Map.entry("http.requests.inProgress", new Object[] {MetricUnit.COUNT, MetricPeriod.CURRENT, false}),
            Map.entry("http.responseTime.averageMs",
                    new Object[] {MetricUnit.MILLISECONDS, MetricPeriod.LAST_INTERVAL, true}),
            Map.entry("sessions.active", new Object[] {MetricUnit.COUNT, MetricPeriod.CURRENT, false}),
            Map.entry("memory.heap.usedBytes", new Object[] {MetricUnit.BYTES, MetricPeriod.CURRENT, true}),
            Map.entry("memory.heap.availableBytes", new Object[] {MetricUnit.BYTES, MetricPeriod.CURRENT, false}),
            Map.entry("gc.timePercent", new Object[] {MetricUnit.PERCENT, MetricPeriod.LAST_INTERVAL, false}),
            Map.entry("search.reachable", new Object[] {MetricUnit.STATE, MetricPeriod.AS_OF_CHECK, false}),
            Map.entry("search.clusterState", new Object[] {MetricUnit.STATE, MetricPeriod.AS_OF_CHECK, true}),
            Map.entry("cache.hitRatePercent",
                    new Object[] {MetricUnit.PERCENT, MetricPeriod.LAST_INTERVAL, false}),
            Map.entry("cache.invalidations.dropped",
                    new Object[] {MetricUnit.COUNT, MetricPeriod.SINCE_START, false}),
            Map.entry("cache.invalidations.failed",
                    new Object[] {MetricUnit.COUNT, MetricPeriod.SINCE_START, false}));

    /** The figures that come from health checks and stay available when collection is off. */
    private static final Set<String> HEALTH_CHECK_KEYS = Set.of("search.reachable", "search.clusterState",
            "cache.invalidations.dropped", "cache.invalidations.failed");

    /**
     * Gauges that accumulate since the node started. The service must never present them as a
     * current value, so it must never read them.
     */
    private static final List<String> SINCE_START_GAUGES = List.of(
            "dotcms.http.requests.duration.avg_ms_tracked",
            "dotcms.http.requests.error_rate_tracked",
            "dotcms.http.requests.duration.avg_ms",
            "dotcms.http.requests.rate.rps",
            "dotcms.http.performance.throughput_rpm",
            "dotcms.http.performance.error_rate_tomcat",
            "dotcms.cache.hit_rate.overall");

    private final AtomicLong nanos = new AtomicLong(TimeUnit.HOURS.toNanos(1));
    private final Map<String, AtomicLong> counters = Map.ofEntries(
            Map.entry("dotcms.http.requests.total_tracked", new AtomicLong()),
            Map.entry("dotcms.http.responses.2xx", new AtomicLong()),
            Map.entry("dotcms.http.responses.3xx", new AtomicLong()),
            Map.entry("dotcms.http.responses.4xx", new AtomicLong()),
            Map.entry("dotcms.http.responses.5xx", new AtomicLong()),
            Map.entry("dotcms.http.responses.other", new AtomicLong()),
            Map.entry("dotcms.http.requests.duration.total_ms_tracked", new AtomicLong()),
            Map.entry("dotcms.cache.lookups.hits", new AtomicLong()),
            Map.entry("dotcms.cache.lookups.misses", new AtomicLong()));

    private SimpleMeterRegistry registry;
    private Timer gcPause;
    private HealthStateManager health;
    private MetricsSampler sampler;

    @Before
    public void setUp() {
        registry = new SimpleMeterRegistry();
        health = mock(HealthStateManager.class);
        when(health.getHealthCheckResult(anyString())).thenReturn(Optional.empty());
        sampler = new MetricsSampler(new MeterReader(registry), nanos::get);
    }

    @After
    public void tearDown() {
        // Restored to the production default rather than cleared: Config has no clear-for-tests
        // hook, and a value left set would follow the JVM fork into other test classes.
        Config.setProperty(CONFIGURATION_MANAGED, "false");
    }

    /**
     * Method to test: {@link ObservabilityMetricsService#read()} with the sampler looked up from CDI.
     * Given scenario: the sampler bean cannot be resolved.
     * Expected result: the service answers, with the last-minute figures not ready yet, and never
     * goes through {@link CDIUtils}, whose failed lookup logs an ERROR on every request.
     */
    @Test
    public void testUnresolvableSamplerBeanOnlyCostsTheLastMinuteFigures() {
        registerAllMeters();
        final CDI<Object> container = mock(CDI.class);
        final Instance<MetricsSampler> none = mock(Instance.class);
        when(none.isResolvable()).thenReturn(false);
        when(container.select(MetricsSampler.class)).thenReturn(none);
        try (MockedStatic<CDI> current = mockStatic(CDI.class);
                MockedStatic<CDIUtils> cdiUtils = mockStatic(CDIUtils.class);
                MockedStatic<DbConnectionFactory> db = mainPoolDataSource()) {
            current.when(CDI::current).thenReturn(container);

            assertLastMinuteFiguresNotReady(new ObservabilityMetricsService(new MeterReader(registry), health, true));
            cdiUtils.verifyNoInteractions();
        }
    }

    /**
     * Method to test: {@link ObservabilityMetricsService#read()} with the sampler looked up from CDI.
     * Given scenario: there is no CDI container at all.
     * Expected result: the service still answers, without going through {@link CDIUtils}.
     */
    @Test
    public void testMissingCdiContainerOnlyCostsTheLastMinuteFigures() {
        registerAllMeters();
        try (MockedStatic<CDI> current = mockStatic(CDI.class);
                MockedStatic<CDIUtils> cdiUtils = mockStatic(CDIUtils.class);
                MockedStatic<DbConnectionFactory> db = mainPoolDataSource()) {
            current.when(CDI::current).thenThrow(new IllegalStateException("no CDI container"));

            assertLastMinuteFiguresNotReady(new ObservabilityMetricsService(new MeterReader(registry), health, true));
            cdiUtils.verifyNoInteractions();
        }
    }

    /** Makes the application's data source a Hikari pool named {@link #MAIN_POOL}. */
    private static MockedStatic<DbConnectionFactory> mainPoolDataSource() {
        final HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getPoolName()).thenReturn(MAIN_POOL);
        final MockedStatic<DbConnectionFactory> db = mockStatic(DbConnectionFactory.class);
        db.when(DbConnectionFactory::getDataSource).thenReturn(dataSource);
        return db;
    }

    private static void assertLastMinuteFiguresNotReady(final ObservabilityMetricsService service) {
        final Map<String, Metric> metrics = byKey(service.read());
        assertEquals(MetricState.NOT_ENOUGH_DATA, metrics.get("http.requests.perMinute").state());
        assertEquals(MetricState.OK, metrics.get("db.connections.active").state());
    }

    /** Every key of data-model.md 2.6 is listed once, with its unit, period and headline flag. */
    @Test
    public void testEveryKeyWithUnitPeriodAndHeadline() {
        registerAllMeters();

        final Map<String, Metric> metrics = byKey(service(true).read());

        assertEquals(EXPECTED.keySet(), metrics.keySet());
        EXPECTED.forEach((key, expected) -> {
            final Metric metric = metrics.get(key);
            assertEquals(key + " unit", expected[0], metric.unit());
            assertEquals(key + " period", expected[1], metric.period());
            assertEquals(key + " headline", expected[2], metric.headline());
        });
    }

    /**
     * One minute of steady load: per 5 seconds, 50 requests started, 40 answered 2xx, 5 answered
     * 4xx and 5 answered 5xx, each taking 20 ms; 50 ms of GC pause; 30 cache hits and 10 loads.
     * The figures are the worked values of that load over the 60-second interval.
     */
    @Test
    public void testFiguresUnderSteadyLoad() {
        registerAllMeters();
        oneMinuteOfLoad();

        final Map<String, Metric> metrics = byKey(service(true).read());

        assertOk(metrics, "http.requests.perMinute", 600.0);
        assertOk(metrics, "http.errors.serverShare", 10.0);
        assertOk(metrics, "http.errors.clientShare", 10.0);
        assertOk(metrics, "http.responseTime.averageMs", 20.0);
        assertOk(metrics, "gc.timePercent", 1.0);
        assertOk(metrics, "cache.hitRatePercent", 75.0);
        for (final String key : List.of("http.requests.perMinute", "http.errors.serverShare",
                "http.errors.clientShare", "http.responseTime.averageMs", "gc.timePercent",
                "cache.hitRatePercent")) {
            assertEquals(key + " interval", Integer.valueOf(60), metrics.get(key).intervalSeconds());
        }

        assertOk(metrics, "db.connections.active", 3.0);
        assertOk(metrics, "db.connections.max", 10.0);
        assertOk(metrics, "db.connections.waiting", 0.0);
        assertOk(metrics, "http.requests.inProgress", 2.0);
        assertOk(metrics, "sessions.active", 5.0);
        assertOk(metrics, "memory.heap.usedBytes", 400.0);
        assertOk(metrics, "memory.heap.availableBytes", 600.0);
        assertNull(metrics.get("db.connections.active").intervalSeconds());
    }

    /**
     * Requests started but none completed in the interval: shares and the average have nothing
     * to divide by, so they are NO_TRAFFIC with no value, never 0.
     */
    @Test
    public void testNoCompletedResponsesIsNoTraffic() {
        registerAllMeters();
        sampler.sample();
        for (int i = 0; i < 12; i++) {
            advanceSeconds(5);
            counters.get("dotcms.http.requests.total_tracked").addAndGet(50);
            sampler.sample();
        }

        final Map<String, Metric> metrics = byKey(service(true).read());

        for (final String key : List.of("http.errors.serverShare", "http.errors.clientShare",
                "http.responseTime.averageMs", "cache.hitRatePercent")) {
            assertEquals(key, MetricState.NO_TRAFFIC, metrics.get(key).state());
            assertNull(key, metrics.get(key).value());
        }
        assertOk(metrics, "http.requests.perMinute", 600.0);
    }

    /** Whenever a figure's state is not OK, its value and text are null, never 0 (FR-013). */
    @Test
    public void testValueAndTextAreNullWheneverStateIsNotOk() {
        registerAllMeters();
        Gauge.builder("dotcms.database.hikari.connections.active", () -> Double.NaN)
                .tags(Tags.of("pool", "unreadable")).register(registry);

        final List<Metric> metrics = service(true, () -> HEAP_MAX, "unreadable").read().metrics();

        final Map<String, Metric> byKey = byKey(metrics);
        assertEquals(MetricState.NOT_REPORTED, byKey.get("db.connections.active").state());
        assertEquals(MetricState.NOT_ENOUGH_DATA, byKey.get("http.requests.perMinute").state());
        assertEquals(MetricState.NOT_REPORTED, byKey.get("search.clusterState").state());
        for (final Metric metric : metrics) {
            if (metric.state() != MetricState.OK) {
                assertNull(metric.key() + " value", metric.value());
                assertNull(metric.key() + " text", metric.text());
            }
        }
    }

    /**
     * Method to test: {@link ObservabilityMetricsService#read()}.
     * Given scenario: the main pool's name cannot be found, while other pools report.
     * Expected result: the three database figures are not reported, rather than other pools'
     * connections and limits shown in their place.
     */
    @Test
    public void testDatabaseFiguresAreNotReportedWithoutTheMainPool() {
        registerAllMeters();

        final Map<String, Metric> metrics = byKey(service(true, () -> HEAP_MAX, null).read());

        for (final String key : List.of("db.connections.active", "db.connections.max", "db.connections.waiting")) {
            assertEquals(key, MetricState.NOT_REPORTED, metrics.get(key).state());
        }
    }

    /** With nothing registered at all, every registry figure is NOT_REPORTED, not 0. */
    @Test
    public void testAbsentMetersAreNotReported() {
        final Map<String, Metric> metrics = byKey(service(true).read());

        for (final String key : List.of("db.connections.active", "db.connections.max", "db.connections.waiting",
                "http.requests.inProgress", "sessions.active", "memory.heap.usedBytes",
                "memory.heap.availableBytes")) {
            assertEquals(key, MetricState.NOT_REPORTED, metrics.get(key).state());
            assertNull(key, metrics.get(key).value());
        }
    }

    /**
     * With collection switched off, the answer says so and lists only the four figures that come
     * from health checks.
     */
    @Test
    public void testCollectionSwitchedOff() {
        final NodeMetrics result = service(false).read();

        assertEquals(MetricsCollection.SWITCHED_OFF, result.collection());
        assertEquals(HEALTH_CHECK_KEYS, byKey(result.metrics()).keySet());
    }

    /** With collection on, the answer says ENABLED. */
    @Test
    public void testCollectionEnabled() {
        assertEquals(MetricsCollection.ENABLED, service(true).read().collection());
    }

    /**
     * Available heap is the JVM-wide heap maximum minus the heap used. The pools' own maximums are
     * not summed: under generational ZGC both generations report the whole heap as their maximum,
     * so their sum would be twice the real one.
     */
    @Test
    public void testAvailableHeapUsesTheJvmWideMaximum() {
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "young"), 100.0);
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "old"), 300.0);
        gauge("jvm.memory.max", Tags.of("area", "heap", "id", "young"), 1000.0);
        gauge("jvm.memory.max", Tags.of("area", "heap", "id", "old"), 1000.0);

        final Map<String, Metric> metrics = byKey(service(true, () -> 1000L).read());

        assertOk(metrics, "memory.heap.usedBytes", 400.0);
        assertOk(metrics, "memory.heap.availableBytes", 600.0);
    }

    /** With no heap maximum defined (the JVM reports -1), available heap is not reported, not 0. */
    @Test
    public void testAvailableHeapIsNotReportedWithoutAMaximum() {
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "old"), 300.0);

        final Map<String, Metric> metrics = byKey(service(true, () -> -1L).read());

        assertOk(metrics, "memory.heap.usedBytes", 300.0);
        assertEquals(MetricState.NOT_REPORTED, metrics.get("memory.heap.availableBytes").state());
        assertNull(metrics.get("memory.heap.availableBytes").value());
    }

    /** {@code configurationManaged} follows OBSERVABILITY_CONFIGURATION_MANAGED, default false. */
    @Test
    public void testConfigurationManagedFollowsProperty() {
        assertFalse(service(false).read().configurationManaged());

        Config.setProperty(CONFIGURATION_MANAGED, "true");

        assertTrue(service(false).read().configurationManaged());
    }

    /**
     * The since-start averages and rates are never read, so they can never appear as current
     * figures (FR-012), and the database availability gauge, which runs a live check on every
     * read, is never read either (FR-014).
     */
    @Test
    public void testSinceStartAndDatabaseAvailabilityGaugesAreNeverRead() {
        registerAllMeters();
        final AtomicInteger reads = new AtomicInteger();
        final double sentinel = 987_654.0;
        for (final String name : SINCE_START_GAUGES) {
            Gauge.builder(name, () -> {
                reads.incrementAndGet();
                return sentinel;
            }).register(registry);
        }
        final AtomicInteger databaseChecks = new AtomicInteger();
        Gauge.builder("dotcms.database.health.available", () -> {
            databaseChecks.incrementAndGet();
            return 1.0;
        }).register(registry);
        oneMinuteOfLoad();

        final List<Metric> metrics = service(true).read().metrics();

        assertEquals("since-start gauges read", 0, reads.get());
        assertEquals("database availability gauge read", 0, databaseChecks.get());
        for (final Metric metric : metrics) {
            assertNotEquals(metric.key(), sentinel, metric.value() == null ? 0.0 : metric.value(), 0.0);
        }
    }

    /** Search figures come from the search check's last result and state when it ran. */
    @Test
    public void testSearchFiguresComeFromTheLastCheck() {
        searchCheck(Map.of("apiAvailable", true, "clusterStatus", "GREEN", "engine", "OPENSEARCH",
                "timedOut", false));

        final Map<String, Metric> metrics = byKey(service(true).read());

        final Metric reachable = metrics.get("search.reachable");
        assertEquals(MetricState.OK, reachable.state());
        assertEquals("REACHABLE", reachable.text());
        assertEquals(SEARCH_CHECKED, reachable.asOf());
        final Metric state = metrics.get("search.clusterState");
        assertEquals(MetricState.OK, state.state());
        assertEquals("GREEN", state.text());
        assertNull(state.value());
        assertEquals(SEARCH_CHECKED, state.asOf());
    }

    /** An unreachable cluster is reported as unreachable, and its state as not reported. */
    @Test
    public void testUnreachableSearch() {
        searchCheck(Map.of("apiAvailable", false));

        final Map<String, Metric> metrics = byKey(service(true).read());

        assertEquals("UNREACHABLE", metrics.get("search.reachable").text());
        assertEquals(MetricState.NOT_REPORTED, metrics.get("search.clusterState").state());
    }

    /** Search figures are available even with metrics collection switched off. */
    @Test
    public void testSearchFiguresWithCollectionOff() {
        searchCheck(Map.of("apiAvailable", true, "clusterStatus", "YELLOW", "engine", "ELASTICSEARCH",
                "timedOut", false));

        final Map<String, Metric> metrics = byKey(service(false).read());

        assertEquals("YELLOW", metrics.get("search.clusterState").text());
    }

    /** Dropped and failed invalidations come from the cache transport check, since start. */
    @Test
    public void testInvalidationCountsFromTransportCheck() {
        transportCheck(Map.of("transport", "JGroupsCacheTransport", "rewireFailures", 0L,
                "droppedInvalidations", 2L, "failedInvalidations", 0L));

        final Map<String, Metric> metrics = byKey(service(true).read());

        assertOk(metrics, "cache.invalidations.dropped", 2.0);
        assertOk(metrics, "cache.invalidations.failed", 0.0);
    }

    /** A node with no cache transport reports the invalidation counts as not applicable. */
    @Test
    public void testNoTransportIsNotApplicable() {
        transportCheck(Map.of("transport", "NullTransport", "rewireFailures", 0L));

        final Map<String, Metric> metrics = byKey(service(true).read());

        assertEquals(MetricState.NOT_APPLICABLE, metrics.get("cache.invalidations.dropped").state());
        assertEquals(MetricState.NOT_APPLICABLE, metrics.get("cache.invalidations.failed").state());
        assertNull(metrics.get("cache.invalidations.dropped").value());
    }

    /** A health check that has not run yet gives not reported, not 0 and not "unreachable". */
    @Test
    public void testChecksNotRunYetAreNotReported() {
        final Map<String, Metric> metrics = byKey(service(true).read());

        for (final String key : HEALTH_CHECK_KEYS) {
            assertEquals(key, MetricState.NOT_REPORTED, metrics.get(key).state());
        }
    }

    // ------------------------------------------------------------------------------------------

    private ObservabilityMetricsService service(final boolean collectionEnabled) {
        return service(collectionEnabled, () -> HEAP_MAX);
    }

    private ObservabilityMetricsService service(final boolean collectionEnabled, final LongSupplier heapMax) {
        return service(collectionEnabled, heapMax, MAIN_POOL);
    }

    private ObservabilityMetricsService service(final boolean collectionEnabled, final LongSupplier heapMax,
            final String mainPool) {
        return new ObservabilityMetricsService(new MeterReader(registry), sampler, health, collectionEnabled,
                heapMax, mainPool);
    }

    /** Registers every meter the service reads, at the start values of the steady-load test. */
    private void registerAllMeters() {
        counters.forEach((name, value) -> Gauge.builder(name, value, AtomicLong::get).register(registry));
        gcPause = Timer.builder("jvm.gc.pause").tag("gc", "test").register(registry);
        // the main pool, and another pool such as a disk cache's, which the figures leave out
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", MAIN_POOL), 3.0);
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", "disk-cache"), 4.0);
        gauge("dotcms.database.hikari.config.max_pool_size", Tags.of("pool", MAIN_POOL), 10.0);
        gauge("dotcms.database.hikari.config.max_pool_size", Tags.of("pool", "disk-cache"), 10.0);
        gauge("dotcms.database.hikari.threads.awaiting", Tags.of("pool", MAIN_POOL), 0.0);
        gauge("dotcms.database.hikari.threads.awaiting", Tags.of("pool", "disk-cache"), 1.0);
        gauge("dotcms.http.requests.active", Tags.empty(), 2.0);
        gauge("dotcms.tomcat.sessions.active", Tags.of("host", "localhost", "context", "/"), 5.0);
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "eden"), 100.0);
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "old"), 300.0);
        gauge("jvm.memory.used", Tags.of("area", "nonheap", "id", "metaspace"), 50.0);
    }

    /** Samples at 0 seconds, then every 5 seconds for one minute under the steady load. */
    private void oneMinuteOfLoad() {
        sampler.sample();
        for (int i = 0; i < 12; i++) {
            advanceSeconds(5);
            counters.get("dotcms.http.requests.total_tracked").addAndGet(50);
            counters.get("dotcms.http.responses.2xx").addAndGet(40);
            counters.get("dotcms.http.responses.4xx").addAndGet(5);
            counters.get("dotcms.http.responses.5xx").addAndGet(5);
            counters.get("dotcms.http.requests.duration.total_ms_tracked").addAndGet(50 * 20);
            counters.get("dotcms.cache.lookups.hits").addAndGet(30);
            counters.get("dotcms.cache.lookups.misses").addAndGet(10);
            gcPause.record(Duration.ofMillis(50));
            sampler.sample();
        }
    }

    private void gauge(final String name, final Tags tags, final double value) {
        Gauge.builder(name, () -> value).tags(tags).register(registry);
    }

    private void searchCheck(final Map<String, Object> data) {
        when(health.getHealthCheckResult("elasticsearch")).thenReturn(Optional.of(HealthCheckResult.builder()
                .name("elasticsearch").status(HealthStatus.UP).lastChecked(SEARCH_CHECKED).data(data).build()));
    }

    private void transportCheck(final Map<String, Object> data) {
        when(health.getHealthCheckResult("cache-transport")).thenReturn(Optional.of(HealthCheckResult.builder()
                .name("cache-transport").status(HealthStatus.UP).lastChecked(SEARCH_CHECKED).data(data).build()));
    }

    private void advanceSeconds(final long seconds) {
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }

    private static Map<String, Metric> byKey(final NodeMetrics result) {
        return byKey(result.metrics());
    }

    private static Map<String, Metric> byKey(final List<Metric> metrics) {
        return metrics.stream().collect(Collectors.toMap(Metric::key, Function.identity()));
    }

    private static void assertOk(final Map<String, Metric> metrics, final String key, final double expected) {
        final Metric metric = metrics.get(key);
        assertNotNull(key + " should be listed", metric);
        assertEquals(key + " state", MetricState.OK, metric.state());
        assertNotNull(key + " value", metric.value());
        assertEquals(key, expected, metric.value(), 0.01);
    }
}
