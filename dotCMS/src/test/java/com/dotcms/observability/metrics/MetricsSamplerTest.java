package com.dotcms.observability.metrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Before;
import org.junit.Test;

/**
 * Unit tests for {@link MetricsSampler}, which keeps the readings behind every "last minute"
 * figure of the observability portlet (FR-012). A fake clock drives it, so the arithmetic is
 * proven here; the live 600-request load of SC-005 is a manual QA step.
 */
public class MetricsSamplerTest {

    /** The meter the sampler reads for "requests started". */
    private static final String REQUESTS_STARTED = "dotcms.http.requests.total_tracked";

    private final AtomicLong nanos = new AtomicLong(TimeUnit.HOURS.toNanos(1));
    private final AtomicLong requests = new AtomicLong();
    private SimpleMeterRegistry registry;
    private MetricsSampler sampler;

    @Before
    public void setUp() {
        registry = new SimpleMeterRegistry();
        Gauge.builder(REQUESTS_STARTED, requests, AtomicLong::get).register(registry);
        sampler = new MetricsSampler(new MeterReader(registry), nanos::get);
    }

    /** The sampler keeps 13 samples, one every 5 seconds: just over one minute of history. */
    @Test
    public void testKeepsThirteenSamples() {
        for (int i = 0; i < 20; i++) {
            sampler.sample();
            advanceSeconds(5);
        }

        assertEquals(13, sampler.sampleCount());
    }

    /**
     * The tick due at 5 seconds runs 4 seconds late and the next one catches up, as a fixed-rate
     * schedule does after a pause, so the 13 newest samples span less than a minute. The sampler
     * still keeps a sample at least 60 seconds old, and the window read a second after the last
     * sample covers at least 60 seconds.
     */
    @Test
    public void testLateTickStillLeavesASampleSixtySecondsOld() {
        sampler.sample();
        advanceSeconds(9);
        sampler.sample();
        advanceSeconds(1);
        sampler.sample();
        for (int i = 0; i < 11; i++) {
            advanceSeconds(5);
            sampler.sample();
        }
        advanceSeconds(1);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.OK, delta.state());
        assertTrue("interval " + delta.intervalSeconds(), delta.intervalSeconds() >= 60);
    }

    /**
     * SC-005: 600 requests arrive over one minute and the figure is read two seconds later. The
     * requests per minute are between 540 and 660, and the interval reported is the real one,
     * between 60 and 65 seconds.
     */
    @Test
    public void testSixHundredRequestsInOneMinute() {
        for (int second = 0; second <= 60; second += 5) {
            requests.set(second * 10L);
            sampler.sample();
            if (second < 60) {
                advanceSeconds(5);
            }
        }
        advanceSeconds(2);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.OK, delta.state());
        assertTrue("interval " + delta.intervalSeconds(),
                delta.intervalSeconds() >= 60 && delta.intervalSeconds() <= 65);
        assertTrue("requests per minute " + delta.perMinute(),
                delta.perMinute() >= 540 && delta.perMinute() <= 660);
    }

    /**
     * With more than a minute of history, the baseline is the newest sample that is at least 60
     * seconds old, so a steady 10 requests a second reads as 600 a minute over 60 to 65 seconds.
     */
    @Test
    public void testUsesNewestSampleAtLeastSixtySecondsOld() {
        for (int i = 0; i < 20; i++) {
            sampler.sample();
            advanceSeconds(5);
            requests.addAndGet(50);
        }
        advanceSeconds(3);
        requests.addAndGet(30);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.OK, delta.state());
        assertEquals(63, delta.intervalSeconds());
        assertEquals(600.0, delta.perMinute(), 0.5);
    }

    /**
     * A node up for less than a minute uses its oldest sample, as long as that sample is at least
     * 5 seconds old, and states the shorter interval.
     */
    @Test
    public void testShortUptimeUsesOldestSampleAndStatesInterval() {
        for (int second = 0; second <= 30; second += 5) {
            requests.set(second * 2L);
            sampler.sample();
            if (second < 30) {
                advanceSeconds(5);
            }
        }
        advanceSeconds(2);
        requests.set(64);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.OK, delta.state());
        assertEquals(32, delta.intervalSeconds());
        assertEquals(64.0, delta.change(), 0);
        assertEquals(120.0, delta.perMinute(), 0.5);
    }

    /** Before the first sample there is nothing to compare with. */
    @Test
    public void testNoSampleIsNotEnoughData() {
        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.NOT_ENOUGH_DATA, delta.state());
    }

    /** A sample younger than 5 seconds is not usable, so the figure is "not enough data yet". */
    @Test
    public void testOnlyRecentSampleIsNotEnoughData() {
        sampler.sample();
        advanceSeconds(3);
        requests.set(10);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.NOT_ENOUGH_DATA, delta.state());
    }

    /**
     * A counter that went down between the baseline and now (for example after a reset) cannot
     * give a rate for that interval, so it is not reported rather than negative or 0.
     */
    @Test
    public void testCounterThatWentDownIsNotReported() {
        requests.set(500);
        sampler.sample();
        advanceSeconds(10);
        requests.set(20);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.REQUESTS_STARTED);

        assertEquals(MetricState.NOT_REPORTED, delta.state());
    }

    /** A counter that cannot be read now or at the baseline is not reported for that interval. */
    @Test
    public void testUnreadableCounterIsNotReported() {
        sampler.sample();
        advanceSeconds(10);

        final MetricsSampler.Delta delta = sampler.window().delta(SampledCounter.CACHE_MISSES);

        assertEquals(MetricState.NOT_REPORTED, delta.state());
    }

    private void advanceSeconds(final long seconds) {
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }
}
