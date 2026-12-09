package com.dotcms.observability.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.FunctionTimer;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.TimeGauge;
import io.micrometer.core.instrument.Timer;
import java.util.Collection;
import java.util.OptionalDouble;
import java.util.concurrent.TimeUnit;

/**
 * Reads Micrometer meters as plain numbers for the observability portlet. A reading that is
 * absent, NaN or infinite becomes empty, so it can be shown as not reported and never as 0.
 */
public class MeterReader {

    private final MeterRegistry registry;

    /**
     * Creates a reader over one registry.
     *
     * @param registry the registry to read, normally Micrometer's global registry
     */
    public MeterReader(final MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * Reads the sum of every meter with the given name, such as one gauge per connection pool.
     *
     * @param name the meter name
     * @return the sum, or empty when no such meter exists or any of them cannot be read
     */
    public OptionalDouble read(final String name) {
        return read(name, Tags.empty());
    }

    /**
     * Reads the sum of every meter with the given name that carries the given tags, for example
     * {@code jvm.memory.used} with {@code area=heap}.
     *
     * @param name the meter name
     * @param tags the tags a meter must carry to be included
     * @return the sum, or empty when no such meter exists or any of them cannot be read; a partial
     *         sum would understate the figure without saying so
     */
    public OptionalDouble read(final String name, final Iterable<Tag> tags) {
        return sum(name, tags, false);
    }

    /**
     * Like {@link #read(String, Iterable)}, but skips negative readings, which some sources use
     * for "not defined" (the JVM reports a memory pool with no maximum as -1).
     *
     * @param name the meter name
     * @param tags the tags a meter must carry to be included
     * @return the sum of the defined readings, or empty when none is defined or any cannot be read
     */
    public OptionalDouble readDefined(final String name, final Iterable<Tag> tags) {
        return sum(name, tags, true);
    }

    /** Sums the matching meters; empty when there is none to sum or one cannot be read. */
    private OptionalDouble sum(final String name, final Iterable<Tag> tags, final boolean skipNegative) {
        final Collection<Meter> meters = registry.find(name).tags(tags).meters();
        double sum = 0;
        boolean any = false;
        for (final Meter meter : meters) {
            final double value = valueOf(meter);
            if (!Double.isFinite(value)) {
                return OptionalDouble.empty();
            }
            if (skipNegative && value < 0) {
                continue;
            }
            sum += value;
            any = true;
        }
        return any ? OptionalDouble.of(sum) : OptionalDouble.empty();
    }

    /**
     * Returns one meter's reading: a gauge's value, a counter's count, or a timer's total time in
     * milliseconds. NaN for any other kind of meter or when the reading fails.
     */
    private static double valueOf(final Meter meter) {
        try {
            return switch (meter) {
                case TimeGauge timeGauge -> timeGauge.value(TimeUnit.MILLISECONDS);
                case Gauge gauge -> gauge.value();
                case Counter counter -> counter.count();
                case FunctionCounter counter -> counter.count();
                case Timer timer -> timer.totalTime(TimeUnit.MILLISECONDS);
                case FunctionTimer timer -> timer.totalTime(TimeUnit.MILLISECONDS);
                default -> Double.NaN;
            };
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }
}
