package com.dotcms.metrics.binders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.db.DbConnectionFactory;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import java.util.Map;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for {@link DatabaseMetrics}: a connection pool value that cannot be read is reported
 * as NaN (not reported), while a genuine 0 stays 0.
 *
 * No database runs in a unit test. {@link DbConnectionFactory} is mocked statically so the
 * binder's constructor never opens a data source, and the HikariCP pool MBean is a stand-in
 * registered on the platform MBean server.
 */
public class DatabaseMetricsUnreadableTest {

    private static final String POOL = "observability-metrics-test";

    private final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
    private MockedStatic<DbConnectionFactory> dbConnectionFactory;
    private ObjectName pool;

    @Before
    public void setUp() {
        dbConnectionFactory = mockStatic(DbConnectionFactory.class);
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void tearDown() throws Exception {
        dbConnectionFactory.close();
        ObservabilityFeature.setEnabledForTesting(null);
        if (pool != null && server.isRegistered(pool)) {
            server.unregisterMBean(pool);
        }
    }

    /**
     * Method to test: the {@code dotcms.database.hikari.connections.active} and
     * {@code dotcms.database.hikari.threads.awaiting} gauges.
     * Given Scenario: the pool reports no active connections and no waiting threads.
     * Expected Result: 0 for both, real zeros.
     */
    @Test
    public void testGenuineZeroIsZero() throws Exception {
        dbConnectionFactory.when(DbConnectionFactory::getDataSource).thenReturn(null);
        registerPool(0);
        final SimpleMeterRegistry registry = bind();

        assertEquals(0.0, hikari(registry, "dotcms.database.hikari.connections.active").value(), 0);
        assertEquals(0.0, hikari(registry, "dotcms.database.hikari.threads.awaiting").value(), 0);
    }

    /**
     * Method to test: the {@code dotcms.database.hikari.*} gauges.
     * Given Scenario: the pool MBean disappears after the gauges were registered, so the reads
     * fail.
     * Expected Result: NaN, not 0.
     */
    @Test
    public void testFailedHikariReadIsNaN() throws Exception {
        dbConnectionFactory.when(DbConnectionFactory::getDataSource).thenReturn(null);
        registerPool(4);
        final SimpleMeterRegistry registry = bind();
        final Gauge active = hikari(registry, "dotcms.database.hikari.connections.active");
        assertEquals(4.0, active.value(), 0);

        server.unregisterMBean(pool);

        assertNaN(active.value());
        assertNaN(hikari(registry, "dotcms.database.hikari.threads.awaiting").value());
    }

    /**
     * Method to test: the {@code dotcms.database.pool.*} gauges, read through the pool proxy.
     * Given Scenario: the data source names a pool whose MBean is not registered, so every read
     * through the proxy fails.
     * Expected Result: NaN, not 0.
     */
    @Test
    public void testFailedPoolProxyReadIsNaN() {
        final HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getPoolName()).thenReturn("observability-metrics-missing-pool");
        dbConnectionFactory.when(DbConnectionFactory::getDataSource).thenReturn(dataSource);
        final SimpleMeterRegistry registry = bind();

        for (final String name : new String[] {"dotcms.database.pool.active", "dotcms.database.pool.idle",
                "dotcms.database.pool.total", "dotcms.database.pool.waiting"}) {
            final Gauge gauge = registry.find(name).gauge();
            assertNotNull(name + " should be registered", gauge);
            assertNaN(gauge.value());
        }
    }

    /**
     * Method to test: the {@code dotcms.database.hikari.*} and {@code dotcms.database.pool.*} gauges.
     * Given Scenario: the Observability feature is off, which is the default, and the pool cannot
     * be read.
     * Expected Result: 0, as the binder has always reported a value it cannot read.
     */
    @Test
    public void testFeatureOffReportsAsBefore() throws Exception {
        ObservabilityFeature.setEnabledForTesting(false);
        dbConnectionFactory.when(DbConnectionFactory::getDataSource).thenReturn(null);
        registerPool(4);
        final SimpleMeterRegistry registry = bind();
        server.unregisterMBean(pool);

        assertEquals(0.0, hikari(registry, "dotcms.database.hikari.connections.active").value(), 0);
        assertEquals(0.0, hikari(registry, "dotcms.database.hikari.threads.awaiting").value(), 0);

        final HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getPoolName()).thenReturn("observability-metrics-missing-pool");
        dbConnectionFactory.when(DbConnectionFactory::getDataSource).thenReturn(dataSource);
        final SimpleMeterRegistry proxied = bind();
        for (final String name : new String[] {"dotcms.database.pool.active", "dotcms.database.pool.idle",
                "dotcms.database.pool.total", "dotcms.database.pool.waiting"}) {
            assertEquals(0.0, proxied.find(name).gauge().value(), 0);
        }
    }

    /** Registers the stand-in pool MBean with the given number of active connections. */
    private void registerPool(final int active) throws Exception {
        pool = new ObjectName("com.zaxxer.hikari:type=Pool (" + POOL + ")");
        server.registerMBean(new FakeMBean(Map.of("ActiveConnections", active, "IdleConnections", 0,
                "TotalConnections", active, "ThreadsAwaitingConnection", 0)), pool);
    }

    /** Binds a fresh {@link DatabaseMetrics} to a new in-memory registry. */
    private static SimpleMeterRegistry bind() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new DatabaseMetrics().bindTo(registry);
        return registry;
    }

    /** Finds a HikariCP gauge for the stand-in pool. */
    private static Gauge hikari(final SimpleMeterRegistry registry, final String name) {
        final Gauge gauge = registry.find(name).tag("pool", POOL).gauge();
        assertNotNull(name + " should be registered for pool " + POOL, gauge);
        return gauge;
    }

    private static void assertNaN(final double value) {
        assertTrue("expected NaN but was " + value, Double.isNaN(value));
    }
}
