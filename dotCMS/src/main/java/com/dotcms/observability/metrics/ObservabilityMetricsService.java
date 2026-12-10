package com.dotcms.observability.metrics;

import static com.dotcms.observability.metrics.MetricPeriod.AS_OF_CHECK;
import static com.dotcms.observability.metrics.MetricPeriod.CURRENT;
import static com.dotcms.observability.metrics.MetricPeriod.LAST_INTERVAL;
import static com.dotcms.observability.metrics.MetricPeriod.SINCE_START;
import static com.dotcms.observability.metrics.MetricUnit.BYTES;
import static com.dotcms.observability.metrics.MetricUnit.COUNT;
import static com.dotcms.observability.metrics.MetricUnit.MILLISECONDS;
import static com.dotcms.observability.metrics.MetricUnit.PERCENT;
import static com.dotcms.observability.metrics.MetricUnit.PER_MINUTE;
import static com.dotcms.observability.metrics.MetricUnit.STATE;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.service.HealthStateManager;
import com.dotcms.metrics.MetricsConfig;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.google.common.annotations.VisibleForTesting;
import com.zaxxer.hikari.HikariDataSource;
import io.vavr.Lazy;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Tags;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.enterprise.inject.Instance;
import javax.enterprise.inject.spi.CDI;

/**
 * Builds the Metrics section's figures for this node (FR-011 to FR-014).
 *
 * <p>Current values come from the Micrometer registry; figures over the last minute come from
 * {@link MetricsSampler}; search and cache invalidation figures come from the stored results of
 * their health checks, so they stay available when metrics collection is off and never ask the
 * search cluster again. A value that cannot be read is reported as not reported, never 0. The
 * since-start averages and rates of the binders are never read, and neither is the database
 * availability gauge, which runs a live check on every read.</p>
 */
public class ObservabilityMetricsService {

    /** When true, the portlet says to contact dotCMS support instead of how to switch collection on. */
    static final String CONFIGURATION_MANAGED = "OBSERVABILITY_CONFIGURATION_MANAGED";

    private static final String SEARCH_CHECK = "elasticsearch";
    private static final String TRANSPORT_CHECK = "cache-transport";
    private static final Tags HEAP = Tags.of("area", "heap");

    /** Answers when the sampler bean cannot be found: never started, so its figures are not ready. */
    private static final MetricsSampler UNSTARTED_SAMPLER = new MetricsSampler();

    private final MeterReader reader;
    private final LongSupplier heapMax;
    private final Supplier<Optional<String>> mainPool;
    private final Supplier<MetricsSampler> sampler;
    private final HealthStateManager health;
    private final boolean collectionEnabled;

    /** Creates the service over the node's registry, sampler, health state and configuration. */
    public ObservabilityMetricsService() {
        this(new MeterReader(Metrics.globalRegistry), HealthStateManager.getInstance(), MetricsConfig.ENABLED);
    }

    /**
     * Creates the service with the sampler looked up from CDI on first use, not here, so a failed
     * lookup cannot stop the resource that holds this service from being created. Without the
     * bean the service uses a sampler that never started, so only the last-minute figures suffer.
     *
     * @param reader reads the registry
     * @param health holds the stored health check results
     * @param collectionEnabled whether metrics collection is switched on
     */
    public ObservabilityMetricsService(final MeterReader reader, final HealthStateManager health,
            final boolean collectionEnabled) {
        this(reader, Lazy.of(ObservabilityMetricsService::samplerBean), health, collectionEnabled,
                ObservabilityMetricsService::jvmHeapMax, ObservabilityMetricsService::mainPoolName);
    }

    /**
     * Creates the service with the given collaborators.
     *
     * @param reader reads the registry
     * @param sampler holds the readings behind the last-minute figures
     * @param health holds the stored health check results
     * @param collectionEnabled whether metrics collection is switched on
     */
    public ObservabilityMetricsService(final MeterReader reader, final MetricsSampler sampler,
            final HealthStateManager health, final boolean collectionEnabled) {
        this(reader, () -> sampler, health, collectionEnabled, ObservabilityMetricsService::jvmHeapMax,
                ObservabilityMetricsService::mainPoolName);
    }

    /**
     * Creates the service with the given collaborators, heap maximum and main pool; used by tests,
     * which cannot set the JVM's heap maximum or the application's data source.
     *
     * @param reader reads the registry
     * @param sampler holds the readings behind the last-minute figures
     * @param health holds the stored health check results
     * @param collectionEnabled whether metrics collection is switched on
     * @param heapMax gives the heap maximum in bytes, negative when it is not defined
     * @param mainPool the name of the application's main connection pool, or null when unknown
     */
    @VisibleForTesting
    ObservabilityMetricsService(final MeterReader reader, final MetricsSampler sampler,
            final HealthStateManager health, final boolean collectionEnabled, final LongSupplier heapMax,
            final String mainPool) {
        this(reader, () -> sampler, health, collectionEnabled, heapMax, () -> Optional.ofNullable(mainPool));
    }

    /**
     * Creates the service; every other constructor ends here.
     *
     * @param reader reads the registry
     * @param sampler gives the sampler when a figure first needs it
     * @param health holds the stored health check results
     * @param collectionEnabled whether metrics collection is switched on
     * @param heapMax gives the heap maximum in bytes, negative when it is not defined
     * @param mainPool gives the name of the application's main connection pool, empty when unknown
     */
    private ObservabilityMetricsService(final MeterReader reader, final Supplier<MetricsSampler> sampler,
            final HealthStateManager health, final boolean collectionEnabled, final LongSupplier heapMax,
            final Supplier<Optional<String>> mainPool) {
        this.reader = reader;
        this.heapMax = heapMax;
        this.mainPool = mainPool;
        this.sampler = sampler;
        this.health = health;
        this.collectionEnabled = collectionEnabled;
    }

    /**
     * Returns the node's figures. With collection off, only the figures that come from health
     * checks are listed.
     *
     * @return the node's metrics
     */
    public NodeMetrics read() {
        final List<Metric> metrics = new ArrayList<>();
        final Optional<HealthCheckResult> search = health.getHealthCheckResult(SEARCH_CHECK);
        final Optional<HealthCheckResult> transport = health.getHealthCheckResult(TRANSPORT_CHECK);
        // one window for every interval figure, so they all cover the same interval
        final MetricsSampler.Window window = collectionEnabled ? sampler.get().window() : null;
        if (collectionEnabled) {
            // only the main pool: other pools, such as a disk cache's, have their own limits
            final Optional<Tags> pool = mainPool.get().map(name -> Tags.of("pool", name));
            metrics.add(current("db.connections.active", true, COUNT,
                    readPool("dotcms.database.hikari.connections.active", pool)));
            metrics.add(current("db.connections.max", false, COUNT,
                    readPool("dotcms.database.hikari.config.max_pool_size", pool)));
            metrics.add(current("db.connections.waiting", false, COUNT,
                    readPool("dotcms.database.hikari.threads.awaiting", pool)));
            metrics.add(requestsPerMinute(window.delta(SampledCounter.REQUESTS_STARTED)));
            metrics.add(errorShare("http.errors.serverShare", true, window, SampledCounter.RESPONSES_5XX));
            metrics.add(errorShare("http.errors.clientShare", false, window, SampledCounter.RESPONSES_4XX));
            metrics.add(current("http.requests.inProgress", false, COUNT, reader.read("dotcms.http.requests.active")));
            metrics.add(averageResponseTime(window));
            metrics.add(current("sessions.active", false, COUNT, reader.read("dotcms.tomcat.sessions.active")));
            final OptionalDouble heapUsed = reader.read("jvm.memory.used", HEAP);
            metrics.add(current("memory.heap.usedBytes", true, BYTES, heapUsed));
            metrics.add(current("memory.heap.availableBytes", false, BYTES,
                    available(heapMax.getAsLong(), heapUsed)));
            metrics.add(gcTime(window.delta(SampledCounter.GC_PAUSE_MS)));
        }
        metrics.add(searchReachable(search));
        metrics.add(searchClusterState(search));
        if (collectionEnabled) {
            metrics.add(cacheHitRate(window));
        }
        metrics.add(invalidations("cache.invalidations.dropped", "droppedInvalidations", transport));
        metrics.add(invalidations("cache.invalidations.failed", "failedInvalidations", transport));
        return new NodeMetrics(collectionEnabled ? MetricsCollection.ENABLED : MetricsCollection.SWITCHED_OFF,
                Config.getBooleanProperty(CONFIGURATION_MANAGED, false), List.copyOf(metrics));
    }

    /** Reads a pool gauge for the main pool; empty when the main pool is not known. */
    private OptionalDouble readPool(final String name, final Optional<Tags> pool) {
        return pool.map(tags -> reader.read(name, tags)).orElse(OptionalDouble.empty());
    }

    /**
     * The name of the application's main connection pool, the tag its pool gauges carry; empty
     * when the data source is not a Hikari pool or cannot be had. Read on each call because the
     * data source is created once and then only returned.
     */
    private static Optional<String> mainPoolName() {
        try {
            return DbConnectionFactory.getDataSource() instanceof HikariDataSource hikari
                    ? Optional.ofNullable(hikari.getPoolName())
                    : Optional.empty();
        } catch (RuntimeException e) {
            Logger.debug(ObservabilityMetricsService.class, () -> "No data source for the database figures: "
                    + e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The application's sampler, or one that never started when the bean cannot be resolved. Asks
     * CDI directly rather than through {@link CDIUtils}, whose failed lookup logs an ERROR, because
     * this runs on every request: a missing bean logs only the throttled warning below.
     */
    private static MetricsSampler samplerBean() {
        try {
            final Instance<MetricsSampler> bean = CDI.current().select(MetricsSampler.class);
            if (bean.isResolvable()) {
                return bean.get();
            }
        } catch (RuntimeException e) {
            Logger.debug(ObservabilityMetricsService.class, () -> "No CDI container for the metrics sampler: "
                    + e.getMessage());
        }
        // at most once every five minutes: the resource, and so this lookup, is created per request
        Logger.warnEvery(ObservabilityMetricsService.class, "observability-metrics-sampler-missing",
                "Metrics sampler bean not found; the last-minute figures will show not enough data", 300_000);
        return UNSTARTED_SAMPLER;
    }

    /** A current value read from the registry. */
    private static Metric current(final String key, final boolean headline, final MetricUnit unit,
            final OptionalDouble reading) {
        return reading.isPresent()
                ? new Metric(key, headline, MetricState.OK, reading.getAsDouble(), null, unit, CURRENT, null, null)
                : Metric.without(key, headline, MetricState.NOT_REPORTED, unit, CURRENT);
    }

    /**
     * Heap still available: the JVM-wide heap maximum minus what is used. The pools' own maximums
     * are not summed, because how they add up depends on the collector: under G1 only the old
     * generation has one, and under generational ZGC each generation reports the whole heap.
     *
     * @param max the heap maximum in bytes, negative when it is not defined
     * @param used the heap used, summed over the heap pools
     * @return the bytes available, or empty when either reading is missing
     */
    private static OptionalDouble available(final long max, final OptionalDouble used) {
        return max >= 0 && used.isPresent()
                ? OptionalDouble.of(Math.max(0, max - used.getAsDouble()))
                : OptionalDouble.empty();
    }

    /**
     * Returns the JVM's heap maximum.
     *
     * @return the maximum in bytes, or -1 when the JVM defines none
     */
    private static long jvmHeapMax() {
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getMax();
    }

    /** Requests started over the last interval, scaled to one minute. */
    private static Metric requestsPerMinute(final MetricsSampler.Delta started) {
        return started.state() == MetricState.OK
                ? interval("http.requests.perMinute", true, PER_MINUTE, started.perMinute(), started)
                : Metric.without("http.requests.perMinute", true, started.state(), PER_MINUTE, LAST_INTERVAL);
    }

    /** The share of completed responses in one status range over the last interval. */
    private static Metric errorShare(final String key, final boolean headline, final MetricsSampler.Window window,
            final SampledCounter range) {
        final MetricsSampler.Delta errors = window.delta(range);
        final Completed completed = completed(window);
        final MetricState problem = firstProblem(completed.state(), errors.state());
        if (problem != null) {
            return Metric.without(key, headline, problem, PERCENT, LAST_INTERVAL);
        }
        if (completed.count() == 0) {
            return noTraffic(key, headline, PERCENT, errors);
        }
        return interval(key, headline, PERCENT, errors.change() / completed.count() * 100, errors);
    }

    /** The average duration of the requests completed in the last interval. */
    private static Metric averageResponseTime(final MetricsSampler.Window window) {
        final String key = "http.responseTime.averageMs";
        final MetricsSampler.Delta duration = window.delta(SampledCounter.REQUEST_DURATION_MS);
        final Completed completed = completed(window);
        final MetricState problem = firstProblem(completed.state(), duration.state());
        if (problem != null) {
            return Metric.without(key, true, problem, MILLISECONDS, LAST_INTERVAL);
        }
        if (completed.count() == 0) {
            return noTraffic(key, true, MILLISECONDS, duration);
        }
        return interval(key, true, MILLISECONDS, duration.change() / completed.count(), duration);
    }

    /** The share of the last interval spent in garbage collection pauses. */
    private static Metric gcTime(final MetricsSampler.Delta pause) {
        return pause.state() == MetricState.OK
                ? interval("gc.timePercent", false, PERCENT, pause.change() / pause.intervalMillis() * 100, pause)
                : Metric.without("gc.timePercent", false, pause.state(), PERCENT, LAST_INTERVAL);
    }

    /** The share of cache lookups in the last interval that were hits. */
    private static Metric cacheHitRate(final MetricsSampler.Window window) {
        final String key = "cache.hitRatePercent";
        final MetricsSampler.Delta hits = window.delta(SampledCounter.CACHE_HITS);
        final MetricsSampler.Delta misses = window.delta(SampledCounter.CACHE_MISSES);
        final MetricState problem = firstProblem(hits.state(), misses.state());
        if (problem != null) {
            return Metric.without(key, false, problem, PERCENT, LAST_INTERVAL);
        }
        final double lookups = hits.change() + misses.change();
        if (lookups == 0) {
            return noTraffic(key, false, PERCENT, hits);
        }
        return interval(key, false, PERCENT, hits.change() / lookups * 100, hits);
    }

    /** Whether the search cluster answered the last search check. */
    private static Metric searchReachable(final Optional<HealthCheckResult> check) {
        final String key = "search.reachable";
        final Object available = data(check).get("apiAvailable");
        if (!(available instanceof Boolean)) {
            return asOf(Metric.without(key, false, MetricState.NOT_REPORTED, STATE, AS_OF_CHECK), check);
        }
        return asOf(new Metric(key, false, MetricState.OK, null,
                (Boolean) available ? "REACHABLE" : "UNREACHABLE", STATE, AS_OF_CHECK, null, null), check);
    }

    /** The search cluster's state at the last search check, for example GREEN. */
    private static Metric searchClusterState(final Optional<HealthCheckResult> check) {
        final String key = "search.clusterState";
        final Object status = data(check).get("clusterStatus");
        if (!(status instanceof String)) {
            return asOf(Metric.without(key, true, MetricState.NOT_REPORTED, STATE, AS_OF_CHECK), check);
        }
        return asOf(new Metric(key, true, MetricState.OK, null, (String) status, STATE, AS_OF_CHECK, null, null),
                check);
    }

    /**
     * A cache invalidation count since start, from the cache transport check. The dropped count
     * leaves out invalidations dropped before the transport first came up: every clustered node
     * drops some while it boots, before there is a cluster to notify, and the transport keeps
     * those apart as {@code startupDroppedInvalidations} so that a non-zero dropped count means
     * invalidations were lost while the node was expected to deliver them.
     *
     * @param key the figure's key
     * @param dataKey the entry of the check's data that holds the count
     * @param check the cache transport check's stored result, if it has run
     * @return the figure; not applicable when the node has no transport, not reported when the
     *         check has not run or its count cannot be read
     */
    private static Metric invalidations(final String key, final String dataKey,
            final Optional<HealthCheckResult> check) {
        final Map<String, Object> data = data(check);
        if (data.isEmpty()) {
            return Metric.without(key, false, MetricState.NOT_REPORTED, COUNT, SINCE_START);
        }
        final Object count = data.get(dataKey);
        if (count == null) {
            // the check ran and reports no transport, so there is nothing to drop or fail
            return Metric.without(key, false, MetricState.NOT_APPLICABLE, COUNT, SINCE_START);
        }
        if (!(count instanceof Number) || !Double.isFinite(((Number) count).doubleValue())) {
            return Metric.without(key, false, MetricState.NOT_REPORTED, COUNT, SINCE_START);
        }
        return new Metric(key, false, MetricState.OK, ((Number) count).doubleValue(), null, COUNT, SINCE_START,
                null, null);
    }

    /** Completed responses over the window, across every status range. */
    private static Completed completed(final MetricsSampler.Window window) {
        double count = 0;
        for (final SampledCounter range : new SampledCounter[] {SampledCounter.RESPONSES_2XX,
                SampledCounter.RESPONSES_3XX, SampledCounter.RESPONSES_4XX, SampledCounter.RESPONSES_5XX,
                SampledCounter.RESPONSES_OTHER}) {
            final MetricsSampler.Delta delta = window.delta(range);
            if (delta.state() != MetricState.OK) {
                return new Completed(delta.state(), 0);
            }
            count += delta.change();
        }
        return new Completed(MetricState.OK, count);
    }

    /** The first state that is not OK, or null when all are OK. */
    private static MetricState firstProblem(final MetricState... states) {
        for (final MetricState state : states) {
            if (state != MetricState.OK) {
                return state;
            }
        }
        return null;
    }

    /** A figure over the window's interval. */
    private static Metric interval(final String key, final boolean headline, final MetricUnit unit,
            final double value, final MetricsSampler.Delta delta) {
        return Double.isFinite(value)
                ? new Metric(key, headline, MetricState.OK, value, null, unit, LAST_INTERVAL,
                        delta.intervalSeconds(), null)
                : Metric.without(key, headline, MetricState.NOT_REPORTED, unit, LAST_INTERVAL);
    }

    /** A share or average with nothing completed in the window's interval. */
    private static Metric noTraffic(final String key, final boolean headline, final MetricUnit unit,
            final MetricsSampler.Delta delta) {
        return Metric.without(key, headline, MetricState.NO_TRAFFIC, unit, LAST_INTERVAL)
                .withInterval(delta.intervalSeconds());
    }

    /** Stamps a figure with when its check last ran, when it has run. */
    private static Metric asOf(final Metric metric, final Optional<HealthCheckResult> check) {
        return check.map(result -> metric.withAsOf(result.lastChecked())).orElse(metric);
    }

    /** The check's structured data, empty when it has not run or recorded none. */
    private static Map<String, Object> data(final Optional<HealthCheckResult> check) {
        return check.flatMap(HealthCheckResult::data).orElse(Map.of());
    }

    /** Completed responses over a window, or the reason they cannot be counted. */
    private record Completed(MetricState state, double count) {
    }
}
