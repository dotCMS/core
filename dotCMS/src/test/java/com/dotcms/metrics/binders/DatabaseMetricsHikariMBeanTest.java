package com.dotcms.metrics.binders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotmarketing.db.DbConnectionFactory;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.ObjectName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * HikariCP registers two MBeans per pool, {@code Pool (name)} with the live connection counts and
 * {@code PoolConfig (name)} with the settings. The usage gauges must read the first one.
 */
class DatabaseMetricsHikariMBeanTest {

    private static final String POOL = "jdbc/dotCMSPool";

    /** Stands in for the live-usage MBean (standard MBean: interface name is class name plus MBean). */
    public interface FakePoolMBean {
        int getActiveConnections();
        int getIdleConnections();
        int getTotalConnections();
        int getThreadsAwaitingConnection();
    }

    /** Fixed readings so the assertions do not depend on a running pool. */
    public static class FakePool implements FakePoolMBean {
        @Override public int getActiveConnections() { return 3; }
        @Override public int getIdleConnections() { return 5; }
        @Override public int getTotalConnections() { return 8; }
        @Override public int getThreadsAwaitingConnection() { return 2; }
    }

    /** Stands in for the settings MBean, which has no connection counts. */
    public interface FakePoolConfigMBean {
        int getMaximumPoolSize();
    }

    /** Fixed settings reading. */
    public static class FakePoolConfig implements FakePoolConfigMBean {
        @Override public int getMaximumPoolSize() { return 10; }
    }

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private MBeanServer server;
    private MockedStatic<ManagementFactory> management;
    private MockedStatic<DbConnectionFactory> database;

    /** Uses an isolated MBean server holding both MBeans of one pool, named as HikariCP names them. */
    @BeforeEach
    void setUp() throws Exception {
        server = MBeanServerFactory.newMBeanServer();
        server.registerMBean(new FakePoolConfig(), new ObjectName("com.zaxxer.hikari:type=PoolConfig (" + POOL + ")"));
        server.registerMBean(new FakePool(), new ObjectName("com.zaxxer.hikari:type=Pool (" + POOL + ")"));
        management = mockStatic(ManagementFactory.class);
        management.when(ManagementFactory::getPlatformMBeanServer).thenReturn(server);
        final HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getPoolName()).thenReturn(POOL);
        database = mockStatic(DbConnectionFactory.class);
        database.when(DbConnectionFactory::getDataSource).thenReturn(dataSource);
    }

    /** Releases the static mocks; the isolated MBean server is garbage collected. */
    @AfterEach
    void tearDown() {
        registry.close();
        database.close();
        management.close();
    }

    /** The per-pool usage gauges must carry the Pool MBean's readings, not the PoolConfig MBean's. */
    @Test
    void usageGauges_readThePoolMBeanNotThePoolConfigMBean() {
        new DatabaseMetrics().bindTo(registry);

        assertEquals(3.0, gauge("active"), 0.001);
        assertEquals(5.0, gauge("idle"), 0.001);
        assertEquals(8.0, gauge("total"), 0.001);
        assertEquals(2.0, registry.get("dotcms.database.hikari.threads.awaiting").tag("pool", POOL).gauge().value(), 0.001);
    }

    /** Reads one per-pool connection gauge by its short name. */
    private double gauge(final String name) {
        return registry.get("dotcms.database.hikari.connections." + name).tag("pool", POOL).gauge().value();
    }
}
