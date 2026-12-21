package com.dotcms.observability.metrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.OptionalDouble;
import org.junit.Before;
import org.junit.Test;

/**
 * Unit tests for {@link MeterReader}, the one place the observability portlet turns Micrometer
 * meters into numbers. Anything that is not a finite reading becomes empty, so it can be shown as
 * not reported and never as 0.
 */
public class MeterReaderTest {

    private SimpleMeterRegistry registry;
    private MeterReader reader;

    @Before
    public void setUp() {
        registry = new SimpleMeterRegistry();
        reader = new MeterReader(registry);
    }

    /** A meter that is not registered at all is empty. */
    @Test
    public void testAbsentMeterIsEmpty() {
        assertFalse(reader.read("dotcms.not.registered").isPresent());
    }

    /** A gauge reading NaN, the binders' "cannot read" value, is empty. */
    @Test
    public void testNaNReadingIsEmpty() {
        gauge("dotcms.test.value", Tags.empty(), Double.NaN);

        assertFalse(reader.read("dotcms.test.value").isPresent());
    }

    /** Positive and negative infinity are empty. */
    @Test
    public void testInfiniteReadingIsEmpty() {
        gauge("dotcms.test.positive", Tags.empty(), Double.POSITIVE_INFINITY);
        gauge("dotcms.test.negative", Tags.empty(), Double.NEGATIVE_INFINITY);

        assertFalse(reader.read("dotcms.test.positive").isPresent());
        assertFalse(reader.read("dotcms.test.negative").isPresent());
    }

    /** A genuine 0 is a reading of 0, not empty. */
    @Test
    public void testZeroIsAReading() {
        gauge("dotcms.test.zero", Tags.empty(), 0.0);

        assertEquals(OptionalDouble.of(0.0), reader.read("dotcms.test.zero"));
    }

    /** Several meters with one name, such as one per connection pool, are summed. */
    @Test
    public void testSumsOverPools() {
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", "one"), 3.0);
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", "two"), 4.0);

        assertEquals(OptionalDouble.of(7.0), reader.read("dotcms.database.hikari.connections.active"));
    }

    /**
     * When one pool cannot be read, the sum is empty: a partial sum would understate the figure
     * without saying so.
     */
    @Test
    public void testSumWithOneUnreadablePoolIsEmpty() {
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", "one"), 3.0);
        gauge("dotcms.database.hikari.connections.active", Tags.of("pool", "two"), Double.NaN);

        assertFalse(reader.read("dotcms.database.hikari.connections.active").isPresent());
    }

    /** Reading with tags sums only the meters carrying those tags, such as the heap areas. */
    @Test
    public void testReadWithTagsSumsOnlyMatchingMeters() {
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "eden"), 100.0);
        gauge("jvm.memory.used", Tags.of("area", "heap", "id", "old"), 300.0);
        gauge("jvm.memory.used", Tags.of("area", "nonheap", "id", "metaspace"), 50.0);

        assertEquals(OptionalDouble.of(400.0), reader.read("jvm.memory.used", Tags.of("area", "heap")));
    }

    /** A counter reads as its count. */
    @Test
    public void testCounterReadsItsCount() {
        Counter.builder("dotcms.test.counter").register(registry).increment(5);

        assertEquals(OptionalDouble.of(5.0), reader.read("dotcms.test.counter"));
    }

    /**
     * A timer reads as its total time in milliseconds, summed over its tags; this is how the
     * total garbage collection pause is read from {@code jvm.gc.pause}.
     */
    @Test
    public void testTimerReadsTotalTimeInMilliseconds() {
        Timer.builder("jvm.gc.pause").tag("gc", "young").register(registry).record(Duration.ofMillis(120));
        Timer.builder("jvm.gc.pause").tag("gc", "old").register(registry).record(Duration.ofMillis(30));

        assertEquals(150.0, reader.read("jvm.gc.pause").getAsDouble(), 0.001);
    }

    /** Registers a gauge with a fixed value. */
    private void gauge(final String name, final Tags tags, final double value) {
        Gauge.builder(name, () -> value).tags(tags).register(registry);
    }
}
