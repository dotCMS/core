package com.dotcms.observability.metrics;

/**
 * The cumulative meters {@link MetricsSampler} keeps readings of, so a change over the last
 * minute can be computed for each.
 */
public enum SampledCounter {
    /** Requests started, from the request tracker. */
    REQUESTS_STARTED("dotcms.http.requests.total_tracked"),
    /** Completed responses with a 2xx status. */
    RESPONSES_2XX("dotcms.http.responses.2xx"),
    /** Completed responses with a 3xx status. */
    RESPONSES_3XX("dotcms.http.responses.3xx"),
    /** Completed responses with a 4xx status. */
    RESPONSES_4XX("dotcms.http.responses.4xx"),
    /** Completed responses with a 5xx status. */
    RESPONSES_5XX("dotcms.http.responses.5xx"),
    /** Completed responses with any other status. */
    RESPONSES_OTHER("dotcms.http.responses.other"),
    /** Total duration of tracked requests, in milliseconds. */
    REQUEST_DURATION_MS("dotcms.http.requests.duration.total_ms_tracked"),
    /** Total garbage collection pause, in milliseconds. */
    GC_PAUSE_MS("jvm.gc.pause"),
    /** Cache lookups that found a value, from in-memory counters (never region statistics). */
    CACHE_HITS("dotcms.cache.lookups.hits"),
    /** Cache lookups that found nothing, from in-memory counters (never region statistics). */
    CACHE_MISSES("dotcms.cache.lookups.misses");

    private final String meterName;

    SampledCounter(final String meterName) {
        this.meterName = meterName;
    }

    /**
     * Returns the name of the Micrometer meter this counter is read from.
     *
     * @return the meter name
     */
    public String meterName() {
        return meterName;
    }
}
