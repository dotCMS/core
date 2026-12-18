package com.dotcms.metrics.binders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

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
 * Unit tests for {@link TomcatMetrics}: a Tomcat value that cannot be read is reported as NaN
 * (not reported), while a genuine 0 stays 0.
 *
 * Tomcat is not running in a unit test, so the test registers a stand-in session manager MBean
 * under the {@code Catalina} domain on the platform MBean server, binds the metrics, and then
 * removes the MBean to make the source disappear.
 */
public class TomcatMetricsTest {

    private static final String CONTEXT = "/observability-metrics-test";

    private final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
    private ObjectName manager;

    @Before
    public void featureOn() {
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void tearDown() throws Exception {
        ObservabilityFeature.setEnabledForTesting(null);
        if (manager != null && server.isRegistered(manager)) {
            server.unregisterMBean(manager);
        }
    }

    /**
     * Method to test: the {@code dotcms.tomcat.sessions.active} gauge.
     * Given Scenario: the session manager reports no active sessions.
     * Expected Result: 0, a real zero.
     */
    @Test
    public void testGenuineZeroSessionsIsZero() throws Exception {
        registerManager(0);
        final SimpleMeterRegistry registry = bind();

        assertEquals(0.0, sessionsGauge(registry).value(), 0);
    }

    /**
     * Method to test: the {@code dotcms.tomcat.sessions.active} gauge.
     * Given Scenario: the session manager disappears after the gauge was registered, so the read
     * fails.
     * Expected Result: NaN, not 0.
     */
    @Test
    public void testFailedReadIsNaN() throws Exception {
        registerManager(7);
        final SimpleMeterRegistry registry = bind();
        final Gauge sessions = sessionsGauge(registry);
        assertEquals(7.0, sessions.value(), 0);

        server.unregisterMBean(manager);

        assertTrue("expected NaN but was " + sessions.value(), Double.isNaN(sessions.value()));
        final Gauge created = registry.find("dotcms.tomcat.sessions.created").tag("context", CONTEXT).gauge();
        assertNotNull(created);
        assertTrue(Double.isNaN(created.value()));
    }

    /**
     * Method to test: the {@code dotcms.tomcat.sessions.*} gauges.
     * Given Scenario: the Observability feature is off, which is the default, and the session
     * manager disappears after the gauges were registered.
     * Expected Result: 0, as the binder has always reported a value it cannot read.
     */
    @Test
    public void testFeatureOffReportsAsBefore() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        registerManager(7);
        final SimpleMeterRegistry registry = bind();

        server.unregisterMBean(manager);

        assertEquals(0.0, sessionsGauge(registry).value(), 0);
        assertEquals(0.0, registry.find("dotcms.tomcat.sessions.created").tag("context", CONTEXT).gauge().value(), 0);
    }

    /** Registers the stand-in session manager with the given number of active sessions. */
    private void registerManager(final int activeSessions) throws Exception {
        manager = new ObjectName("Catalina:type=Manager,host=localhost,context=" + CONTEXT);
        server.registerMBean(new FakeMBean(Map.of("activeSessions", activeSessions,
                "maxActive", activeSessions, "sessionCounter", (long) activeSessions)), manager);
    }

    /** Binds a fresh {@link TomcatMetrics} to a new in-memory registry. */
    private static SimpleMeterRegistry bind() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new TomcatMetrics().bindTo(registry);
        return registry;
    }

    /** Finds the active-sessions gauge for the stand-in context. */
    private static Gauge sessionsGauge(final SimpleMeterRegistry registry) {
        final Gauge gauge = registry.find("dotcms.tomcat.sessions.active").tag("context", CONTEXT).gauge();
        assertNotNull("dotcms.tomcat.sessions.active should be registered for " + CONTEXT, gauge);
        return gauge;
    }
}
