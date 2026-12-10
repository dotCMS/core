package com.dotcms.metrics.binders;

import com.dotcms.enterprise.cluster.ClusterFactory;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.business.cache.provider.CacheLookupTotals;
import com.dotmarketing.business.cache.provider.CacheProviderStats;
import com.dotmarketing.business.cache.provider.CacheStats;
import com.dotmarketing.business.cache.transport.CacheTransport;
import com.dotmarketing.business.cache.transport.NullTransport;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.ToLongFunction;

/**
 * Comprehensive metric binder for dotCMS cache-related metrics.
 * 
 * This binder provides detailed metrics for each cache region including:
 * - Cache hit rates and hit counts
 * - Cache sizes (current, configured, memory usage)
 * - Cache performance (load times, evictions)
 * - Provider-level aggregates
 * 
 * Metrics are tagged with cache provider name and region name for easy filtering.
 */
public class CacheMetrics implements MeterBinder {
    
    private static final String METRIC_PREFIX = "dotcms.cache";
    
    @Override
    public void bindTo(MeterRegistry registry) {
        try {
            DotCacheAdministrator cacheAdmin = CacheLocator.getCacheAdministrator();
            
            // Cache administrator availability
            Gauge.builder(METRIC_PREFIX + ".administrator.available", this, cache -> cacheAdmin != null ? 1.0 : 0.0)
                .description("Whether the cache administrator is available")
                .register(registry);
            
            if (cacheAdmin != null) {
                registerProviderLevelMetrics(registry, cacheAdmin);
                registerRegionLevelMetrics(registry, cacheAdmin);
                registerTransportMetrics(registry);
            }
            
            Logger.info(this, "Comprehensive cache metrics registered successfully");
            
        } catch (Exception e) {
            Logger.error(this, "Failed to register cache metrics: " + e.getMessage(), e);
        }
    }
    
    /**
     * Register cluster cache-transport metrics (issue #36803): silent invalidation drops
     * and persistent rewire failures were previously invisible to monitoring.
     */
    private void registerTransportMetrics(MeterRegistry registry) {

        Gauge.builder(METRIC_PREFIX + ".transport.invalidations.dropped", this,
                        m -> activeTransport().map(t -> (double) t.getDroppedMessages()).orElse(0.0))
                .description("Cluster cache invalidations dropped, after the transport first came up,"
                        + " because it was not initialized")
                .register(registry);

        Gauge.builder(METRIC_PREFIX + ".transport.invalidations.dropped.startup", this,
                        m -> activeTransport().map(t -> (double) t.getStartupDroppedMessages()).orElse(0.0))
                .description("Cluster cache invalidations dropped before the transport was first"
                        + " initialized (expected during startup, not an alerting signal)")
                .register(registry);

        Gauge.builder(METRIC_PREFIX + ".transport.invalidations.failed", this,
                        m -> activeTransport().map(t -> (double) t.getFailedMessages()).orElse(0.0))
                .description("Cluster cache invalidations the transport attempted but failed to publish")
                .register(registry);

        // Reported raw, with no startup grace period: a gauge's job is to state the current
        // fact, and every node reads 0 here for the first seconds of its life. Alert on it with
        // a duration clause (Prometheus "for: 2m") rather than on the instantaneous value, or
        // alert on the cache-transport health check, which applies the grace period itself.
        Gauge.builder(METRIC_PREFIX + ".transport.initialized", this,
                        m -> activeTransport().map(t -> t.isInitialized() ? 1.0 : 0.0).orElse(1.0))
                .description("Whether the cluster cache transport is initialized (1) or dropping invalidations (0)")
                .register(registry);

        Gauge.builder(METRIC_PREFIX + ".transport.rewire.failures", this,
                        m -> (double) ClusterFactory.getRewireFailures())
                .description("Consecutive cluster cache-transport rewire failures (reset on success)")
                .register(registry);
    }

    /**
     * The cache transport, but only when it is one that actually carries cluster invalidations.
     *
     * Returns empty for {@link NullTransport} as well as for an unresolvable transport, so the
     * gauges above fall back to their "nothing to report" defaults. This matters for
     * {@code transport.initialized}: {@code NullTransport.isInitialized()} is false whenever it
     * has been shut down, so without this guard every node configured with no real transport
     * would publish {@code transport.initialized=0} and alert as if it were dropping
     * invalidations -- while {@code CacheTransportHealthCheck} reported the same node healthy.
     *
     * Uses the {@code DotCacheAdministrator.getTransport()} interface method rather than
     * casting {@code getImplementationObject()} to {@code ChainableCacheAdministratorImpl},
     * which throws {@code ClassCastException} for any other administrator implementation.
     */
    private Optional<CacheTransport> activeTransport() {
        try {
            final CacheTransport transport = CacheLocator.getCacheAdministrator().getTransport();
            return transport == null || transport instanceof NullTransport
                    ? Optional.empty()
                    : Optional.of(transport);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Register provider-level aggregate metrics.
     */
    private void registerProviderLevelMetrics(MeterRegistry registry, DotCacheAdministrator cacheAdmin) {
        // Total cache regions across all providers
        Gauge.builder(METRIC_PREFIX + ".regions.total", this, metrics -> getTotalCacheRegions())
            .description("Total number of cache regions across all providers")
            .register(registry);
        
        // Total cache providers
        Gauge.builder(METRIC_PREFIX + ".providers.total", this, metrics -> getTotalCacheProviders())
            .description("Total number of cache providers")
            .register(registry);
        
        // Total cache hits across all providers
        Gauge.builder(METRIC_PREFIX + ".hits.total", this, metrics -> getTotalCacheHits())
            .description("Total cache hits across all providers and regions")
            .register(registry);

        // Lookups counted in memory, so a hit rate can be computed over an interval. Unlike the
        // totals above, these never read region sizes, so they are cheap to read every few seconds.
        Gauge.builder(METRIC_PREFIX + ".lookups.hits", this, metrics -> lookupTotal(CacheLookupTotals::hits))
            .description("Cache lookups that found a value since start, from in-memory counters")
            .register(registry);
        Gauge.builder(METRIC_PREFIX + ".lookups.misses", this, metrics -> lookupTotal(CacheLookupTotals::misses))
            .description("Cache lookups that found nothing since start, from in-memory counters")
            .register(registry);
        
        // Total cache size across all providers
        Gauge.builder(METRIC_PREFIX + ".size.total", this, metrics -> getTotalCacheSize())
            .description("Total cache size across all providers and regions")
            .register(registry);
        
        // Overall cache hit rate
        Gauge.builder(METRIC_PREFIX + ".hit_rate.overall", this, metrics -> getOverallHitRate())
            .description("Overall cache hit rate across all providers and regions")
            .register(registry);
    }
    
    /**
     * Register detailed metrics for each cache region.
     */
    private void registerRegionLevelMetrics(MeterRegistry registry, DotCacheAdministrator cacheAdmin) {
        try {
            List<CacheProviderStats> statsList = cacheAdmin.getCacheStatsList();
            
            for (CacheProviderStats providerStats : statsList) {
                String providerName = sanitizeMetricName(providerStats.getProviderName());
                
                for (CacheStats regionStats : providerStats.getStats()) {
                    String regionName = sanitizeMetricName(getStatValue(regionStats, CacheStats.REGION, "unknown"));
                    
                    registerRegionMetrics(registry, providerName, regionName, regionStats);
                }
            }
            
        } catch (Exception e) {
            Logger.warn(this, "Failed to register region-level metrics: " + e.getMessage());
        }
    }
    
    /**
     * Register metrics for a specific cache region.
     */
    private void registerRegionMetrics(MeterRegistry registry, String providerName, String regionName, CacheStats regionStats) {
        // Cache region size (current number of objects)
        Gauge.builder(METRIC_PREFIX + ".region.size", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_SIZE))
            .description("Current number of objects in cache region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region hits
        Gauge.builder(METRIC_PREFIX + ".region.hits", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_HITS))
            .description("Number of cache hits for this region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region hit rate (as percentage 0-100)
        Gauge.builder(METRIC_PREFIX + ".region.hit_rate", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_HIT_RATE))
            .description("Cache hit rate percentage for this region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region configured size
        Gauge.builder(METRIC_PREFIX + ".region.configured_size", regionStats, stats -> 
                getConfiguredSizeValue(stats))
            .description("Maximum configured size for this cache region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region load count
        Gauge.builder(METRIC_PREFIX + ".region.loads", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_LOAD))
            .description("Number of cache loads for this region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region average load time
        Gauge.builder(METRIC_PREFIX + ".region.avg_load_time_ms", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_AVG_LOAD_TIME))
            .description("Average load time in milliseconds for this region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region evictions
        Gauge.builder(METRIC_PREFIX + ".region.evictions", regionStats, stats -> 
                getStatDoubleValue(stats, CacheStats.REGION_EVICTIONS))
            .description("Number of evictions for this cache region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region memory usage
        Gauge.builder(METRIC_PREFIX + ".region.memory_bytes", regionStats, stats -> 
                getMemoryBytesValue(stats))
            .description("Total memory usage in bytes for this cache region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
        
        // Cache region memory per object
        Gauge.builder(METRIC_PREFIX + ".region.memory_per_object_bytes", regionStats, stats -> 
                getMemoryPerObjectBytesValue(stats))
            .description("Average memory per object in bytes for this cache region")
            .tag("provider", providerName)
            .tag("region", regionName)
            .register(registry);
    }
    
    // ====================================================================
    // HELPER METHODS FOR ACCESSING CACHE STATISTICS
    //
    // A value that cannot be read is reported as NaN, never 0, so a monitor can tell a real
    // zero from a missing figure.
    // ====================================================================

    /**
     * Reads the statistics of every cache provider, or returns empty when the cache administrator
     * is missing or fails.
     */
    private Optional<List<CacheProviderStats>> statsList() {
        try {
            final DotCacheAdministrator cacheAdmin = CacheLocator.getCacheAdministrator();
            return cacheAdmin == null ? Optional.empty() : Optional.ofNullable(cacheAdmin.getCacheStatsList());
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to read cache statistics: " + e.getMessage());
            return Optional.empty();
        }
    }

    /** Returns the number of cache regions across all providers, or NaN when it cannot be read. */
    private double getTotalCacheRegions() {
        return statsList().map(list -> (double) list.stream().mapToInt(stats -> stats.getStats().size()).sum())
                .orElse(Double.NaN);
    }

    /** Returns the number of cache providers, or NaN when it cannot be read. */
    private double getTotalCacheProviders() {
        return statsList().map(list -> (double) list.size()).orElse(Double.NaN);
    }

    /** Returns the cache hits across all regions, or NaN when no region reports them. */
    private double getTotalCacheHits() {
        return sumOverRegions(CacheStats.REGION_HITS);
    }

    /**
     * Reads one lookup total from the providers' in-memory counters, never their region
     * statistics. NaN when no provider counts lookups or the totals cannot be read.
     */
    private double lookupTotal(final ToLongFunction<CacheLookupTotals> part) {
        try {
            final DotCacheAdministrator cacheAdmin = CacheLocator.getCacheAdministrator();
            return cacheAdmin == null ? Double.NaN
                    : cacheAdmin.getLookupTotals().map(totals -> (double) part.applyAsLong(totals)).orElse(Double.NaN);
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to read cache lookup totals: " + e.getMessage());
            return Double.NaN;
        }
    }

    /** Returns the number of cached objects across all regions, or NaN when no region reports it. */
    private double getTotalCacheSize() {
        return sumOverRegions(CacheStats.REGION_SIZE);
    }

    /**
     * Sums one statistic over the regions that report it. Regions that do not report it are
     * skipped; the sum is NaN when no region reports it or the statistics cannot be read.
     */
    private double sumOverRegions(final String key) {
        return statsList().map(list -> {
            final double[] values = list.stream()
                    .flatMap(providerStats -> providerStats.getStats().stream())
                    .mapToDouble(regionStats -> getStatDoubleValue(regionStats, key))
                    .filter(Double::isFinite)
                    .toArray();
            return values.length == 0 ? Double.NaN : Arrays.stream(values).sum();
        }).orElse(Double.NaN);
    }

    /**
     * Returns the hit rate since start as a percentage, over the regions that report both hits and
     * loads. NaN when there has been no lookup at all, because a rate of nothing is undefined.
     */
    private double getOverallHitRate() {
        return statsList().map(list -> {
            double totalHits = 0;
            double totalRequests = 0;
            for (final CacheProviderStats providerStats : list) {
                for (final CacheStats regionStats : providerStats.getStats()) {
                    final double hits = getStatDoubleValue(regionStats, CacheStats.REGION_HITS);
                    final double loads = getStatDoubleValue(regionStats, CacheStats.REGION_LOAD);
                    if (Double.isFinite(hits) && Double.isFinite(loads)) {
                        totalHits += hits;
                        totalRequests += hits + loads; // requests = hits + misses (loads)
                    }
                }
            }
            return totalRequests > 0 ? (totalHits / totalRequests) * 100 : Double.NaN;
        }).orElse(Double.NaN);
    }
    
    /**
     * Get a string value from cache stats with fallback.
     */
    private String getStatValue(CacheStats stats, String key, String defaultValue) {
        try {
            String value = stats.getStatValue(key);
            return UtilMethods.isSet(value) ? value : defaultValue;
        } catch (Exception e) {
            return defaultValue;
        }
    }
    
    /**
     * Get configured size from cache stats, or NaN when the provider does not report one,
     * handling different provider formats:
     * - CaffineCache: "size:1,000 | ttl:300s" (complex format with TTL)
     * - GuavaCache: "1,000" (simple NumberFormat output)
     */
    private double getConfiguredSizeValue(CacheStats stats) {
        try {
            String value = stats.getStatValue(CacheStats.REGION_CONFIGURED_SIZE);
            if (!UtilMethods.isSet(value)) {
                return Double.NaN;
            }
            
            value = value.trim();
            
            // Handle CaffineCache format: "size:1,000 | ttl:300s"
            if (value.startsWith("size:")) {
                String sizeStr = value.substring(5); // Remove "size:" prefix
                if (sizeStr.contains(" |")) {
                    sizeStr = sizeStr.substring(0, sizeStr.indexOf(" |")); // Remove TTL part
                }
                // Remove commas and parse
                sizeStr = sizeStr.replace(",", "").trim();
                if (!sizeStr.isEmpty() && !"NaN".equalsIgnoreCase(sizeStr)) {
                    double result = Double.parseDouble(sizeStr);
                    return Double.isFinite(result) ? result : Double.NaN;
                }
            } else {
                // Handle GuavaCache format: direct NumberFormat output like "1,000"
                return getStatDoubleValue(stats, CacheStats.REGION_CONFIGURED_SIZE);
            }
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to parse configured size from value '" + stats.getStatValue(CacheStats.REGION_CONFIGURED_SIZE) + "': " + e.getMessage());
        }
        return Double.NaN;
    }
    
    /**
     * Returns memory bytes, excluding legacy aliases of cumulative serialized write volume.
     * NaN when the region's memory use is not known.
     */
    private double getMemoryBytesValue(CacheStats stats) {
        try {
            if (stats.getStatValue(CacheStats.REGION_BYTES_WRITTEN) != null) {
                return Double.NaN;
            }
            // Try REGION_MEM_TOTAL first, then fall back to REGION_MEM_TOTAL_PRETTY
            String value = stats.getStatValue(CacheStats.REGION_MEM_TOTAL);
            if (!UtilMethods.isSet(value)) {
                value = stats.getStatValue(CacheStats.REGION_MEM_TOTAL_PRETTY);
            }
            
            if (!UtilMethods.isSet(value)) {
                return Double.NaN;
            }
            
            return parsePrettyByteValue(value);
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to parse memory bytes value: " + e.getMessage());
            return Double.NaN;
        }
    }
    
    /**
     * Returns memory per object, excluding legacy aliases of serialized write averages.
     * NaN when the region's memory use is not known.
     */
    private double getMemoryPerObjectBytesValue(CacheStats stats) {
        try {
            if (stats.getStatValue(CacheStats.REGION_AVG_SERIALIZED_SIZE) != null) {
                return Double.NaN;
            }
            String value = stats.getStatValue(CacheStats.REGION_MEM_PER_OBJECT);
            if (!UtilMethods.isSet(value)) {
                value = stats.getStatValue(CacheStats.REGION_MEM_PER_OBJECT_PRETTY);
            }
            
            if (!UtilMethods.isSet(value)) {
                return Double.NaN;
            }
            
            return parsePrettyByteValue(value);
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to parse memory per object bytes value: " + e.getMessage());
            return Double.NaN;
        }
    }
    
    /**
     * Parse pretty-formatted byte values like "1.2 MB", "512 KB", "1024 bytes"; NaN when the value
     * cannot be parsed.
     */
    private double parsePrettyByteValue(String value) {
        if (!UtilMethods.isSet(value)) {
            return Double.NaN;
        }
        
        value = value.trim().toLowerCase();
        
        // Handle different units
        double multiplier = 1.0;
        String numericPart = value;
        
        if (value.endsWith(" gb") || value.endsWith("gb")) {
            multiplier = 1024.0 * 1024.0 * 1024.0;
            numericPart = value.replaceAll("\\s*gb$", "");
        } else if (value.endsWith(" mb") || value.endsWith("mb")) {
            multiplier = 1024.0 * 1024.0;
            numericPart = value.replaceAll("\\s*mb$", "");
        } else if (value.endsWith(" kb") || value.endsWith("kb")) {
            multiplier = 1024.0;
            numericPart = value.replaceAll("\\s*kb$", "");
        } else if (value.endsWith(" bytes") || value.endsWith("bytes")) {
            multiplier = 1.0;
            numericPart = value.replaceAll("\\s*bytes$", "");
        } else if (value.endsWith(" b") || value.endsWith("b")) {
            multiplier = 1.0;
            numericPart = value.replaceAll("\\s*b$", "");
        }
        
        try {
            numericPart = numericPart.replace(",", "").trim();
            if (numericPart.isEmpty()) {
                return Double.NaN;
            }
            
            double result = Double.parseDouble(numericPart) * multiplier;
            return Double.isFinite(result) ? result : Double.NaN;
        } catch (NumberFormatException e) {
            Logger.debug(this, "Failed to parse numeric part '" + numericPart + "' from value '" + value + "'");
            return Double.NaN;
        }
    }

    /**
     * Get a numeric value from cache stats as double with fallback to NaN when it is missing or cannot be parsed.
     * 
     * Handles various formats from cache providers:
     * - Caffeine/Guava: "1,234" (with commas), "45.67%" (percentages), "12.3 ms" (with units)  
     * - DecimalFormat can produce "NaN", "∞", "-∞" for invalid floating point values
     * - H22Cache: Uses UtilMethods.prettyByteify() for memory values
     */
    private double getStatDoubleValue(CacheStats stats, String key) {
        try {
            String value = stats.getStatValue(key);
            
            if (!UtilMethods.isSet(value)) {
                return Double.NaN;
            }
            
            value = value.trim();
            
            // Handle DecimalFormat outputs for invalid floating point numbers
            if ("NaN".equalsIgnoreCase(value) || 
                "∞".equals(value) || "-∞".equals(value) ||
                "Infinity".equalsIgnoreCase(value) || "-Infinity".equalsIgnoreCase(value)) {
                return Double.NaN;
            }
            
            // Handle percentage values (e.g., "99.73%", "NaN%")
            if (value.endsWith("%")) {
                String numPart = value.substring(0, value.length() - 1).trim();
                if ("NaN".equalsIgnoreCase(numPart) || numPart.isEmpty()) {
                    return Double.NaN;
                }
                value = numPart;
            }
            
            // Handle time values (e.g., "15.5 ms", "NaN ms")
            if (value.endsWith(" ms")) {
                String numPart = value.substring(0, value.length() - 3).trim();
                if ("NaN".equalsIgnoreCase(numPart) || numPart.isEmpty()) {
                    return Double.NaN;
                }
                value = numPart;
            }
            
            // Handle size values with commas from NumberFormat (e.g., "10,000")
            value = value.replace(",", "");
            
            // Handle empty values after processing
            if (value.isEmpty()) {
                return Double.NaN;
            }
            
            // Final safety check before parsing
            if ("NaN".equalsIgnoreCase(value) || 
                "∞".equals(value) || "-∞".equals(value) ||
                "Infinity".equalsIgnoreCase(value) || "-Infinity".equalsIgnoreCase(value)) {
                return Double.NaN;
            }
            
            double result = Double.parseDouble(value);
            // NaN or infinite values are reported as NaN, never 0
            return Double.isFinite(result) ? result : Double.NaN;
            
        } catch (NumberFormatException e) {
            Logger.debug(this, () -> "Failed to parse numeric value '" + stats.getStatValue(key) + "' for key '" + key + "': " + e.getMessage());
            return Double.NaN;
        } catch (Exception e) {
            Logger.debug(this, () -> "Failed to get stat value for key '" + key + "': " + e.getMessage());
            return Double.NaN;
        }
    }
    
    /**
     * Sanitize metric names for Prometheus compatibility.
     */
    private String sanitizeMetricName(String name) {
        if (!UtilMethods.isSet(name)) {
            return "unknown";
        }
        // Replace invalid characters with underscores for Prometheus compatibility
        return name.toLowerCase()
                  .replaceAll("[^a-z0-9_]", "_")
                  .replaceAll("_+", "_")
                  .replaceAll("^_|_$", "");
    }
}