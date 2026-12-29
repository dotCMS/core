package com.dotcms.ai.ratelimit;

import com.dotcms.inference.model.InferenceLimits;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link AiRateLimits}: defaults, and what happens to a setting that holds a value
 * the limits cannot use.
 *
 * <p>Requirement ids refer to {@code specs/37155-ai-rate-limiting/spec.md}.</p>
 *
 * @author hassandotcms
 */
public class AiRateLimitsTest {

    private static final List<String> KEYS = List.of(
            AiRateLimits.REQUESTS_PER_MINUTE_KEY,
            AiRateLimits.MAX_RUNNING_KEY,
            AiRateLimits.ENABLED_KEY,
            InferenceLimits.MAX_CONCURRENT_STREAMS_KEY);

    @After
    public void after() {
        KEYS.forEach(key -> Config.setProperty(key, null));
    }

    /**
     * Given no settings
     * When the limits are read
     * Then they are 60 a minute, 5 running, on, and a ceiling of 50 streams (FR-007)
     */
    @Test
    public void testCurrent_WhenUnset_ShouldUseDefaults() {
        final AiRateLimits limits = AiRateLimits.current();

        assertEquals(60, limits.requestsPerMinute());
        assertEquals(5, limits.maxRunning());
        assertTrue(limits.enabled());
        assertEquals(50, limits.maxConcurrentStreams());
    }

    /**
     * Given valid settings
     * When the limits are read
     * Then they are used, and a change applies to the next read (US5-1)
     */
    @Test
    public void testCurrent_WhenSet_ShouldUseSettings() {
        Config.setProperty(AiRateLimits.REQUESTS_PER_MINUTE_KEY, "30");
        Config.setProperty(AiRateLimits.MAX_RUNNING_KEY, "2");
        Config.setProperty(AiRateLimits.ENABLED_KEY, "false");
        Config.setProperty(InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, "7");

        final AiRateLimits limits = AiRateLimits.current();
        assertEquals(30, limits.requestsPerMinute());
        assertEquals(2, limits.maxRunning());
        assertFalse(limits.enabled());
        assertEquals(7, limits.maxConcurrentStreams());

        Config.setProperty(AiRateLimits.REQUESTS_PER_MINUTE_KEY, "90");
        assertEquals(90, AiRateLimits.current().requestsPerMinute());
    }

    /**
     * Given a per-user setting that is not a positive whole number
     * When the limits are read
     * Then that setting falls back to its default (US5-5, FR-007)
     */
    @Test
    public void testCurrent_WhenPerUserSettingInvalid_ShouldFallBackToDefault() {
        for (final String bad : List.of("abc", "0", "-3", "2.5", "")) {
            Config.setProperty(AiRateLimits.REQUESTS_PER_MINUTE_KEY, bad);
            Config.setProperty(AiRateLimits.MAX_RUNNING_KEY, bad);

            final AiRateLimits limits = AiRateLimits.current();
            assertEquals("'" + bad + "'", 60, limits.requestsPerMinute());
            assertEquals("'" + bad + "'", 5, limits.maxRunning());
        }
    }

    /**
     * Given a typo in an unrelated inference setting and a stream ceiling of 0
     * When the limits are read
     * Then they are read without error and the ceiling stays 0: one bad setting elsewhere must not
     * make the limiter fail open on every dotAI endpoint (FR-007, FR-020)
     */
    @Test
    public void testCurrent_WhenUnrelatedInferenceSettingInvalid_ShouldStillReadStreamCeiling() {
        Config.setProperty(InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, "0");
        Config.setProperty(InferenceLimits.COMPLETION_TIMEOUT_SECONDS_KEY, "5m");
        try {
            assertEquals(0, AiRateLimits.current().maxConcurrentStreams());
        } finally {
            Config.setProperty(InferenceLimits.COMPLETION_TIMEOUT_SECONDS_KEY, null);
        }
    }

    /**
     * Given a stream ceiling that is not a whole number, or is negative
     * When the limits are read
     * Then it falls back to 50; 0 stays 0, which has always meant "no streams" (FR-007, FR-010)
     */
    @Test
    public void testCurrent_WhenStreamCeilingInvalid_ShouldFallBackButKeepZero() {
        for (final String bad : List.of("abc", "-1", "1.5")) {
            Config.setProperty(InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, bad);
            assertEquals("'" + bad + "'", 50, AiRateLimits.current().maxConcurrentStreams());
            assertEquals("'" + bad + "'", 50, InferenceLimits.current().maxConcurrentStreams());
        }

        Config.setProperty(InferenceLimits.MAX_CONCURRENT_STREAMS_KEY, "0");
        assertEquals(0, AiRateLimits.current().maxConcurrentStreams());
        assertEquals(0, InferenceLimits.current().maxConcurrentStreams());
    }
}
