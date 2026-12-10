package com.dotmarketing.business.cache.provider;

/**
 * Cache lookups counted since start: those that found a value and those that did not. Read from
 * in-memory counters only, so it is cheap enough to read every few seconds.
 *
 * @param hits lookups that found a value
 * @param misses lookups that found nothing
 */
public record CacheLookupTotals(long hits, long misses) {

    /**
     * Adds another set of totals to these.
     *
     * @param other the totals to add
     * @return the sum
     */
    public CacheLookupTotals plus(final CacheLookupTotals other) {
        return new CacheLookupTotals(hits + other.hits, misses + other.misses);
    }
}
