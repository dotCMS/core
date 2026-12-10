package com.dotmarketing.business.cache.provider.caffine;

import static org.junit.Assert.assertEquals;

import com.dotmarketing.business.cache.provider.CacheLookupTotals;
import java.util.UUID;
import org.junit.Test;

/**
 * {@link CaffineCache#getLookupTotals()} gives the hits and misses its regions have counted in
 * memory, so a hit rate over an interval can be read without computing any region's size.
 */
public class CaffineCacheLookupTotalsTest {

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
}
