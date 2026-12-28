package com.dotcms.metrics.binders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.metrics.RequestTracker;
import com.dotcms.observability.ObservabilityFeature;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import java.util.Map;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Unit tests for {@link HttpRequestMetrics}: a request value that cannot be read is reported as
 * NaN (not reported), a genuine 0 stays 0, and the total tracked request duration is published so
 * an average over a recent interval can be computed.
 *
 * Tomcat is not running in a unit test, so the request processor MBean is a stand-in registered
 * under the {@code Catalina} domain on the platform MBean server.
 */
public class HttpRequestMetricsUnreadableTest {

    private static final String PROCESSOR = "observability-metrics-test";

    private final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
    private ObjectName processor;

    @Before
    public void featureOn() {
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void tearDown() throws Exception {
        ObservabilityFeature.setEnabledForTesting(null);
        if (processor != null && server.isRegistered(processor)) {
            server.unregisterMBean(processor);
        }
    }

    /**
     * Method to test: the new {@code dotcms.http.requests.duration.total_ms_tracked} gauge.
     * Given Scenario: the binder is bound to a registry.
     * Expected Result: the gauge exists and reads the request tracker's total duration.
     */
    @Test
    public void testTotalTrackedDurationGaugeExists() {
        final SimpleMeterRegistry registry = bind();

        final Gauge total = registry.find("dotcms.http.requests.duration.total_ms_tracked").gauge();
        assertNotNull("dotcms.http.requests.duration.total_ms_tracked should be registered", total);
        assertEquals(RequestTracker.getInstance().getTotalDuration(), total.value(), 0);
    }

    /**
     * Method to test: the {@code dotcms.http.requests.total} and {@code errors} gauges.
     * Given Scenario: the processor has handled no requests.
     * Expected Result: 0, a real zero.
     */
    @Test
    public void testGenuineZeroIsZero() throws Exception {
        registerProcessor(0, 0);
        final SimpleMeterRegistry registry = bind();

        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.total").value(), 0);
        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.errors").value(), 0);
    }

    /**
     * Method to test: the processor gauges, including the computed average.
     * Given Scenario: the processor MBean disappears after the gauges were registered.
     * Expected Result: NaN for the raw values and for the average computed from them, not 0.
     */
    @Test
    public void testFailedReadIsNaN() throws Exception {
        registerProcessor(10, 1);
        final SimpleMeterRegistry registry = bind();
        assertEquals(10.0, processorGauge(registry, "dotcms.http.requests.total").value(), 0);

        server.unregisterMBean(processor);

        assertNaN(processorGauge(registry, "dotcms.http.requests.total").value());
        assertNaN(processorGauge(registry, "dotcms.http.requests.errors").value());
        assertNaN(processorGauge(registry, "dotcms.http.requests.duration.avg_ms").value());
        assertNaN(processorGauge(registry, "dotcms.http.requests.duration.max_ms").value());
    }

    /**
     * Method to test: the Tomcat-wide performance gauges.
     * Given Scenario: no Tomcat request processor exists, so there is no source to read.
     * Expected Result: NaN, not 0.
     */
    @Test
    public void testMissingSourceIsNaN() {
        final SimpleMeterRegistry registry = bind();

        assertNaN(registry.find("dotcms.http.performance.error_rate_tomcat").gauge().value());
        assertNaN(registry.find("dotcms.http.performance.throughput_rpm").gauge().value());
    }

    /**
     * Method to test: the request gauges and the tracked-duration gauge.
     * Given Scenario: the Observability feature is off, which is the default, and the processor
     * disappears or never existed.
     * Expected Result: the binder reports as it always has: 0 for a value it cannot read, and no
     * {@code total_ms_tracked} gauge.
     */
    @Test
    public void testFeatureOffReportsAsBefore() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        registerProcessor(10, 1);
        final SimpleMeterRegistry registry = bind();
        assertNull(registry.find("dotcms.http.requests.duration.total_ms_tracked").gauge());

        server.unregisterMBean(processor);

        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.total").value(), 0);
        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.errors").value(), 0);
        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.duration.avg_ms").value(), 0);
        assertEquals(0.0, processorGauge(registry, "dotcms.http.requests.duration.max_ms").value(), 0);
        assertEquals(0.0, registry.find("dotcms.http.performance.error_rate_tomcat").gauge().value(), 0);
        assertEquals(0.0, registry.find("dotcms.http.performance.throughput_rpm").gauge().value(), 0);
    }

    /** Registers the stand-in request processor with the given counts. */
    private void registerProcessor(final int requests, final int errors) throws Exception {
        processor = new ObjectName("Catalina:type=GlobalRequestProcessor,name=" + PROCESSOR);
        server.registerMBean(new FakeMBean(Map.of("requestCount", requests, "errorCount", errors,
                "processingTime", requests * 20L, "maxTime", requests > 0 ? 50L : 0L,
                "bytesReceived", 0L, "bytesSent", 0L)), processor);
    }

    /** Binds a fresh {@link HttpRequestMetrics} to a new in-memory registry. */
    private static SimpleMeterRegistry bind() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new HttpRequestMetrics().bindTo(registry);
        return registry;
    }

    /** Finds a processor gauge for the stand-in processor. */
    private static Gauge processorGauge(final SimpleMeterRegistry registry, final String name) {
        final Gauge gauge = registry.find(name).tag("processor", PROCESSOR).gauge();
        assertNotNull(name + " should be registered for " + PROCESSOR, gauge);
        return gauge;
    }

    private static void assertNaN(final double value) {
        assertTrue("expected NaN but was " + value, Double.isNaN(value));
    }
}
