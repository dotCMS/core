package com.dotcms.observability.metrics;

import com.dotmarketing.util.Logger;
import io.micrometer.core.instrument.Metrics;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import javax.annotation.PreDestroy;
import javax.enterprise.context.ApplicationScoped;

/**
 * Keeps the readings behind every "last minute" figure of the observability portlet (FR-012).
 *
 * <p>Every 5 seconds it reads each {@link SampledCounter} and keeps just over one minute of
 * samples: every sample newer than 60 seconds plus the newest older one, normally 13. A figure
 * compares the live reading with the newest sample at least 60 seconds old,
 * and states the real interval (normally 60 to 65 seconds). A node up for less than a minute uses
 * its oldest sample if that is at least 5 seconds old, and states the shorter interval. Samples
 * live only in memory, so a restarted node shows "not enough data yet" until it has one.</p>
 *
 * <p>Each tick reads in-process values only, so one platform daemon thread runs it.</p>
 */
@ApplicationScoped
public class MetricsSampler {

    /** Seconds between two samples. */
    static final int SAMPLE_INTERVAL_SECONDS = 5;

    /** Samples normally held: one minute of history plus the one being replaced. */
    static final int CAPACITY = 13;

    private static final long TARGET_AGE_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long MIN_AGE_NANOS = TimeUnit.SECONDS.toNanos(SAMPLE_INTERVAL_SECONDS);
    private static final SampledCounter[] COUNTERS = SampledCounter.values();

    private final MeterReader reader;
    private final LongSupplier nanoTime;
    private final Deque<Sample> samples = new ArrayDeque<>(CAPACITY + 1);
    private ScheduledExecutorService scheduler;

    /** Creates the sampler over Micrometer's global registry, where the metric binders register. */
    public MetricsSampler() {
        this(new MeterReader(Metrics.globalRegistry), System::nanoTime);
    }

    /**
     * Creates a sampler over the given reader and clock; used by tests with a fake clock.
     *
     * @param reader the reader the counters are read through
     * @param nanoTime a monotonic clock in nanoseconds
     */
    public MetricsSampler(final MeterReader reader, final LongSupplier nanoTime) {
        this.reader = reader;
        this.nanoTime = nanoTime;
    }

    /**
     * Starts taking a sample every 5 seconds, the first one now. Calling it again does nothing.
     */
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "dotcms-observability-metrics-sampler");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleAtFixedRate(this::sampleSafely, 0, SAMPLE_INTERVAL_SECONDS, TimeUnit.SECONDS);
        Logger.info(this, "Observability metrics sampler started, one sample every "
                + SAMPLE_INTERVAL_SECONDS + " seconds");
    }

    /** Stops sampling when the application shuts down. */
    @PreDestroy
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    /** Takes one sample, keeping a failure from stopping the schedule. */
    private void sampleSafely() {
        try {
            sample();
        } catch (RuntimeException e) {
            Logger.warnEveryAndDebug(MetricsSampler.class, "Observability metrics sample failed: "
                    + e.getMessage(), e, 300_000);
        }
    }

    /**
     * Reads every counter now and keeps the result. The oldest sample is dropped only while the
     * next one is itself at least 60 seconds old, so a sample old enough to be a full minute's
     * baseline is always kept, even when a late tick leaves the samples unevenly spaced. With
     * ticks on time this holds 13 samples.
     */
    public void sample() {
        final Sample sample = new Sample(nanoTime.getAsLong(), readAll());
        synchronized (samples) {
            samples.addLast(sample);
            while (samples.size() > 1 && sample.nanos() - secondOldest().nanos() >= TARGET_AGE_NANOS) {
                samples.removeFirst();
            }
        }
    }

    /** Returns the second oldest sample; the caller holds the lock and there are at least two. */
    private Sample secondOldest() {
        final Iterator<Sample> oldestFirst = samples.iterator();
        oldestFirst.next();
        return oldestFirst.next();
    }

    /**
     * Returns how many samples are held.
     *
     * @return the number of samples, normally 13
     */
    public int sampleCount() {
        synchronized (samples) {
            return samples.size();
        }
    }

    /**
     * Compares the live readings with the baseline sample: the newest one at least 60 seconds
     * old, otherwise the oldest one if it is at least 5 seconds old.
     *
     * @return the window; with no usable sample every delta is {@link MetricState#NOT_ENOUGH_DATA}
     */
    public Window window() {
        final long now = nanoTime.getAsLong();
        final Sample baseline = baseline(now);
        return new Window(baseline == null ? null : baseline.values(), readAll(),
                baseline == null ? 0 : now - baseline.nanos());
    }

    /** Picks the baseline sample for a window ending at {@code now}, or null when none is usable. */
    private Sample baseline(final long now) {
        synchronized (samples) {
            final Iterator<Sample> newestFirst = samples.descendingIterator();
            while (newestFirst.hasNext()) {
                final Sample sample = newestFirst.next();
                if (now - sample.nanos() >= TARGET_AGE_NANOS) {
                    return sample;
                }
            }
            final Sample oldest = samples.peekFirst();
            return oldest != null && now - oldest.nanos() >= MIN_AGE_NANOS ? oldest : null;
        }
    }

    /** Reads every counter, NaN for one that cannot be read. */
    private double[] readAll() {
        final double[] values = new double[COUNTERS.length];
        for (final SampledCounter counter : COUNTERS) {
            values[counter.ordinal()] = reader.read(counter.meterName()).orElse(Double.NaN);
        }
        return values;
    }

    /** One sample: when it was taken and each counter's reading, NaN when unreadable. */
    private record Sample(long nanos, double[] values) {
    }

    /**
     * The live readings compared with one baseline sample, so every figure of one answer covers
     * the same interval.
     *
     * @param baseline the baseline readings, or null when there is no usable sample
     * @param live the readings now
     * @param intervalNanos the time between the baseline and now
     */
    public record Window(double[] baseline, double[] live, long intervalNanos) {

        /**
         * Returns the change of one counter over the window.
         *
         * @param counter the counter
         * @return the change; {@link MetricState#NOT_ENOUGH_DATA} with no baseline, and
         *         {@link MetricState#NOT_REPORTED} when either reading is missing or the counter
         *         went down (for example after a reset)
         */
        public Delta delta(final SampledCounter counter) {
            if (baseline == null) {
                return new Delta(MetricState.NOT_ENOUGH_DATA, Double.NaN, 0);
            }
            final double before = baseline[counter.ordinal()];
            final double now = live[counter.ordinal()];
            if (!Double.isFinite(before) || !Double.isFinite(now) || now < before) {
                return new Delta(MetricState.NOT_REPORTED, Double.NaN, intervalNanos);
            }
            return new Delta(MetricState.OK, now - before, intervalNanos);
        }
    }

    /**
     * The change of one counter over a window.
     *
     * @param state OK when {@code change} is usable
     * @param change how much the counter grew, NaN unless OK
     * @param intervalNanos the length of the window
     */
    public record Delta(MetricState state, double change, long intervalNanos) {

        /**
         * Returns the window's length in whole seconds, as shown next to the figure.
         *
         * @return the interval in seconds, rounded
         */
        public int intervalSeconds() {
            return (int) Math.round(intervalNanos / 1e9);
        }

        /**
         * Returns the window's length in milliseconds.
         *
         * @return the interval in milliseconds
         */
        public double intervalMillis() {
            return intervalNanos / 1e6;
        }

        /**
         * Returns the change scaled to one minute.
         *
         * @return the change per minute, NaN unless OK
         */
        public double perMinute() {
            return change * TimeUnit.MINUTES.toNanos(1) / intervalNanos;
        }
    }
}
