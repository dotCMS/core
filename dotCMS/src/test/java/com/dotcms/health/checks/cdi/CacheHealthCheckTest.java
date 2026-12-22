package com.dotcms.health.checks.cdi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotmarketing.business.DotCacheAdministrator;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.Test;

/**
 * Unit tests for the cache round trip behind {@link CacheHealthCheck}.
 */
public class CacheHealthCheckTest {

    /**
     * Two round trips that overlap, each waiting for the other's write before it reads, must both
     * succeed and leave no entry behind.
     */
    @Test
    public void overlappingRoundTripsDoNotInterfere() throws Exception {
        final Map<String, Object> store = new ConcurrentHashMap<>();
        final CyclicBarrier bothWritten = new CyclicBarrier(2);
        final DotCacheAdministrator cache = mock(DotCacheAdministrator.class);

        doAnswer(inv -> {
            store.put(inv.getArgument(0) + "|" + inv.getArgument(2), inv.getArgument(1));
            bothWritten.await(5, TimeUnit.SECONDS);
            return null;
        }).when(cache).put(anyString(), any(), anyString());
        when(cache.get(anyString(), anyString())).thenAnswer(
                inv -> store.get(inv.getArgument(0) + "|" + inv.getArgument(1)));
        doAnswer(inv -> store.remove(inv.getArgument(0) + "|" + inv.getArgument(1)))
                .when(cache).remove(anyString(), anyString());

        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Callable<String> run =
                    () -> CacheHealthCheck.roundTrip(cache, "health-check-cache-test", "health.check");
            final Future<String> first = pool.submit(run);
            Thread.sleep(5); // the second run must stamp a different millisecond into its value
            final Future<String> second = pool.submit(run);

            assertEquals("Cache write/read/delete successful", first.get(10, TimeUnit.SECONDS));
            assertEquals("Cache write/read/delete successful", second.get(10, TimeUnit.SECONDS));
            assertTrue("no test entry is left behind", store.isEmpty());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * A failed read still removes the run's own entry.
     */
    @Test
    public void failedReadStillRemovesTheEntry() throws Exception {
        final Map<String, Object> store = new ConcurrentHashMap<>();
        final DotCacheAdministrator cache = mock(DotCacheAdministrator.class);
        doAnswer(inv -> store.put(inv.getArgument(0), inv.getArgument(1)))
                .when(cache).put(anyString(), any(), anyString());
        when(cache.get(anyString(), anyString())).thenThrow(new RuntimeException("read failed"));
        doAnswer(inv -> store.remove(inv.getArgument(0))).when(cache).remove(anyString(), anyString());

        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> CacheHealthCheck.roundTrip(cache, "health-check-cache-test", "health.check"));
        assertEquals("read failed", thrown.getMessage());
        assertTrue("no test entry is left behind", store.isEmpty());
    }
}
