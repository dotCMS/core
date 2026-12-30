package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.LoggingTestSupport.created;
import static com.dotcms.observability.logging.LoggingTestSupport.records;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.util.UUIDGenerator;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for {@link LoggingStateReconciler} with two instances, playing two nodes, on the real database:
 * a change that ends by time is recorded exactly once, and the end-by-time transaction takes the same advisory lock
 * as every other write, so record ids become visible in order (FR-034, FR-014, US5 scenario 2). Each instance has its
 * own engine on a private logger context, so the global loggers are not touched.
 */
public class LoggingStateReconcilerIntegrationTest {

    private static final String PKG = "com.dotcms.observability.it.reconciler";

    private ScheduledExecutorService scheduler;
    private LoggerContext contextA;
    private LoggerContext contextB;
    private LoggingStateReconciler nodeA;
    private LoggingStateReconciler nodeB;

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        LoggingTestSupport.cleanUp();
    }

    @Before
    public void startNodes() {
        scheduler = Executors.newSingleThreadScheduledExecutor();
        contextA = new LoggerContext("reconciler-it-a");
        contextA.start();
        contextB = new LoggerContext("reconciler-it-b");
        contextB.start();
        final LoggingChangeFactory factory = CDIUtils.getBeanThrows(LoggingChangeFactory.class);
        final RunningNodes runningNodes = new RunningNodes(APILocator.getServerAPI(), Clock.systemUTC());
        nodeA = new LoggingStateReconciler(factory, new Log4jLogLevelEngine(contextA, Clock.systemUTC()),
                runningNodes, "it-node-a-" + UUIDGenerator.shorty(), Clock.systemUTC(), scheduler);
        nodeB = new LoggingStateReconciler(factory, new Log4jLogLevelEngine(contextB, Clock.systemUTC()),
                runningNodes, "it-node-b-" + UUIDGenerator.shorty(), Clock.systemUTC(), scheduler);
    }

    @After
    public void stopNodes() throws Exception {
        scheduler.shutdownNow();
        contextA.stop();
        contextB.stop();
        new DotConnect().setSQL("DELETE FROM logging_node_state WHERE server_id LIKE 'it-node-%'").loadResult();
        DbConnectionFactory.commit();
    }

    /** Writes a timed level change of five minutes. */
    private static String timedChange(final String name) throws Exception {
        return created(CDIUtils.getBeanThrows(LoggingChangeService.class).setLevel(List.of(name),
                "DEBUG", Optional.of(5), ChangeOrigin.API, TestUserUtils.getAdminUser()).change().id());
    }

    /** Moves a change's end time into the past, as if its duration had run out. */
    private static void expire(final String changeId) throws Exception {
        new DotConnect().setSQL("UPDATE logging_change SET ends_at = now() - interval '1 second' WHERE id = ?")
                .addParam(changeId).loadResult();
        DbConnectionFactory.commit();
    }

    /** Writes a timed level change whose end time has already passed. */
    private static String expiredChange(final String name) throws Exception {
        final String changeId = timedChange(name);
        expire(changeId);
        return changeId;
    }

    /**
     * Given: two nodes that have both seen a change whose end time has passed.
     * When:  both reconcile at the same moment.
     * Then:  exactly one ENDED_BY_TIME entry is written, the change is ENDED_BY_TIME, and both record copies show it.
     */
    @Test
    public void twoNodes_writeExactlyOneEndedByTimeEntry() throws Exception {
        final String changeId = expiredChange(PKG + ".once");
        final CountDownLatch go = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (final LoggingStateReconciler node : List.of(nodeA, nodeB)) {
                pool.submit(() -> {
                    go.await();
                    try {
                        node.reconcile();
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                    return null;
                });
            }
            go.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, records(changeId, RecordAction.ENDED_BY_TIME));
        assertEquals(ChangeStatus.ENDED_BY_TIME,
                CDIUtils.getBeanThrows(LoggingChangeFactory.class).find(changeId).orElseThrow().status());
        nodeA.reconcile();
        nodeB.reconcile();
        for (final LoggingStateReconciler node : List.of(nodeA, nodeB)) {
            assertTrue(node.records().stream().anyMatch(r -> r.changeId().equals(changeId)
                    && r.action() == RecordAction.ENDED_BY_TIME));
        }
    }

    /**
     * Given: another transaction holding {@code pg_advisory_xact_lock(hashtext('logging_change'))} and about to write
     *        a record entry, and a change whose end time has passed.
     * When:  a node reconciles.
     * Then:  its end-by-time update waits for the lock; once the holder commits it completes, and the other node's
     *        record copy then holds both entries, so its record-id watermark skipped nothing.
     */
    @Test
    public void endByTime_waitsForTheAdvisoryLock() throws Exception {
        final String changeId = timedChange(PKG + ".locked");
        nodeB.reconcile();
        expire(changeId);
        final String holderChangeId = created(UUIDGenerator.generateUuid());

        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holder = DbConnectionFactory.getDataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(hashtext('logging_change'))");
                statement.execute("INSERT INTO logging_change_record (change_id, action, kind, logger_names, origin,"
                        + " occurred_at) VALUES ('" + holderChangeId + "', 'LEVEL_SET', 'LEVEL', '[]', 'API', now())");
            }

            final CountDownLatch finished = new CountDownLatch(1);
            pool.submit(() -> {
                try {
                    nodeA.reconcile();
                } finally {
                    DbConnectionFactory.closeSilently();
                    finished.countDown();
                }
                return null;
            });

            assertFalse("the end-by-time update must wait for the lock", finished.await(3, TimeUnit.SECONDS));
            assertEquals(0, records(changeId, RecordAction.ENDED_BY_TIME));

            holder.commit();
            assertTrue(finished.await(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, records(changeId, RecordAction.ENDED_BY_TIME));
        nodeB.reconcile();
        assertTrue(nodeB.records().stream().anyMatch(r -> r.changeId().equals(holderChangeId)));
        assertTrue(nodeB.records().stream().anyMatch(r -> r.changeId().equals(changeId)
                && r.action() == RecordAction.ENDED_BY_TIME));
    }
}
