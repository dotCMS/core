package com.dotmarketing.business.cache.provider.caffine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.business.cache.provider.CacheLookupTotals;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * {@link CaffineCache#getLookupTotals()} gives the hits and misses its regions have counted in
 * memory, so a hit rate over an interval can be read without computing any region's size.
 */
public class CaffineCacheLookupTotalsTest {

    /** Lookups are only counted while the Observability feature is on. */
    @Before
    public void featureOn() {
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void resetFeature() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Method to test: {@link CaffineCache#get(String, String)} and {@link CaffineCache#getLookupTotals()}.
     * Given scenario: the Observability feature is off, which is the default, and a value is read
     * and a missing key is read.
     * Expected result: the reads answer as ever, nothing is counted, and the provider reports no
     * totals rather than zeros.
     */
    @Test
    public void testFeatureOffCountsNothing() {
        final CaffineCache cache = new CaffineCache();
        final String group = "observability-off-" + UUID.randomUUID();
        final CacheLookupTotals before = cache.getLookupTotals().orElseThrow();
        ObservabilityFeature.setEnabledForTesting(false);

        cache.put(group, "present", "value");
        assertEquals("value", cache.get(group, "present"));
        assertEquals(null, cache.get(group, "absent"));

        assertTrue(cache.getLookupTotals().isEmpty());
        ObservabilityFeature.setEnabledForTesting(true);
        assertEquals(before, cache.getLookupTotals().orElseThrow());
    }

    /**
     * Method to test: {@link CaffineCache#getLookupTotals()}.
     * Given scenario: in a new region, one value is read twice and a missing key once.
     * Expected result: the totals grow by two hits and one miss.
     */
    @Test
    public void testCountsHitsAndMissesAcrossRegions() {
        final CaffineCache cache = new CaffineCache();
        final String group = "observability-lookups-" + UUID.randomUUID();
        final CacheLookupTotals before = cache.getLookupTotals().orElse(new CacheLookupTotals(0, 0));

        cache.put(group, "present", "value");
        cache.get(group, "present");
        cache.get(group, "present");
        cache.get(group, "absent");

        final CacheLookupTotals after = cache.getLookupTotals().orElseThrow();
        assertEquals(2, after.hits() - before.hits());
        assertEquals(1, after.misses() - before.misses());
    }

    /**
     * Method to test: {@link CaffineCache#getLookupTotals()} across a flush of a region.
     * Given scenario: a region counts 3 hits and 1 miss, is flushed, and then counts 2 hits and 1
     * miss again.
     * Expected result: the totals never go down, and they grow by exactly 5 hits and 2 misses, so a
     * hit rate over an interval that spans the flush is neither lost nor skewed.
     */
    @Test
    public void testFlushedRegionKeepsItsCounts() {
        final CaffineCache cache = new CaffineCache();
        final String group = "observability-flush-" + UUID.randomUUID();
        final CacheLookupTotals before = cache.getLookupTotals().orElse(new CacheLookupTotals(0, 0));

        cache.put(group, "present", "value");
        for (int i = 0; i < 3; i++) {
            cache.get(group, "present");
        }
        cache.get(group, "absent");
        final CacheLookupTotals beforeFlush = cache.getLookupTotals().orElseThrow();

        cache.remove(group);
        final CacheLookupTotals afterFlush = cache.getLookupTotals().orElseThrow();
        assertEquals(beforeFlush, afterFlush);

        cache.put(group, "present", "value");
        cache.get(group, "present");
        cache.get(group, "present");
        cache.get(group, "absent");

        final CacheLookupTotals after = cache.getLookupTotals().orElseThrow();
        assertEquals(5, after.hits() - before.hits());
        assertEquals(2, after.misses() - before.misses());
    }

    /**
     * Method to test: {@link CaffineCache#getLookupTotals()} after a flush, on one thread.
     * Given scenario: a value is put in a new region and read once, and the region is then flushed.
     * Expected result: the hit total is still exactly one greater than before, because the flush
     * removes the region but not the lookups it counted.
     */
    @Test
    public void testHitIsKeptAfterItsRegionIsFlushed() {
        final CaffineCache cache = new CaffineCache();
        final String group = "observability-flush-once-" + UUID.randomUUID();
        final CacheLookupTotals before = cache.getLookupTotals().orElseThrow();

        cache.put(group, "present", "value");
        cache.get(group, "present");
        cache.remove(group);

        assertEquals(1, cache.getLookupTotals().orElseThrow().hits() - before.hits());
    }

    /**
     * Method to test: {@link CaffineCache#getLookupTotals()} while regions are being flushed.
     * Given scenario: one thread keeps filling, reading and flushing a region while this thread
     * reads the totals for two seconds.
     * Expected result: the hit total never goes down from one reading to the next, so a flush that
     * happens during a reading cannot leave that region's hits out of it.
     */
    @Test
    public void testTotalsNeverGoDownWhileRegionsAreFlushed() throws InterruptedException {
        final CaffineCache cache = new CaffineCache();
        final String group = "observability-concurrent-" + UUID.randomUUID();
        final AtomicBoolean stop = new AtomicBoolean();
        final Thread flusher = new Thread(() -> {
            while (!stop.get()) {
                cache.put(group, "present", "value");
                for (int i = 0; i < 50; i++) {
                    cache.get(group, "present");
                }
                cache.remove(group);
            }
        }, "lookup-totals-flusher");
        flusher.start();
        try {
            long previous = cache.getLookupTotals().orElseThrow().hits();
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (System.nanoTime() < deadline) {
                final long hits = cache.getLookupTotals().orElseThrow().hits();
                assertTrue("hits went down from " + previous + " to " + hits, hits >= previous);
                previous = hits;
            }
        } finally {
            stop.set(true);
            flusher.join(TimeUnit.SECONDS.toMillis(5));
        }
    }
}
