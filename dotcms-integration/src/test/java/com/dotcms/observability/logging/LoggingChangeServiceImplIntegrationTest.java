package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.LoggingTestSupport.created;
import static com.dotcms.observability.logging.LoggingTestSupport.records;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.cluster.bean.Server;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotcms.datagen.TestUserUtils;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.util.Config;
import com.liferay.portal.model.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.Mockito;

/**
 * Integration tests for {@link LoggingChangeServiceImpl} on the real database: the change and its record entry are
 * written together, concurrent turn-ons of one profile give one ACTIVE change, the extension cap holds, versions follow
 * commit order, and the audit sink sees committed entries only and cannot affect a change (FR-022, FR-025, FR-034,
 * FR-035, SC-010). Commit listeners run synchronously here; the asynchronous path is covered by
 * {@code LoggingChangeServiceImplTest}.
 */
public class LoggingChangeServiceImplIntegrationTest {

    private static final String PKG = "com.dotcms.observability.it.service";
    private static User admin;

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
        admin = TestUserUtils.getAdminUser();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        LoggingTestSupport.cleanUp();
    }

    /** A sink that records each entry and whether its change was visible from another connection when called. */
    private static final class RecordingSink implements LoggingChangeAuditSink {
        final List<LoggingChangeRecord> received = new CopyOnWriteArrayList<>();
        final List<Boolean> committedWhenCalled = new CopyOnWriteArrayList<>();

        @Override
        public void recorded(final LoggingChangeRecord entry) {
            received.add(entry);
            committedWhenCalled.add(visibleFromAnotherConnection(entry.changeId()));
        }
    }

    private static boolean visibleFromAnotherConnection(final String changeId) {
        try (Connection connection = DbConnectionFactory.getDataSource().getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id FROM logging_change WHERE id = ?")) {
            statement.setString(1, changeId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (final Exception e) {
            return false;
        }
    }

    private static LoggingChangeService serviceWith(final LoggingChangeAuditSink sink) {
        return new LoggingChangeServiceImpl(
                CDIUtils.getBeanThrows(LoggingChangeFactory.class),
                CDIUtils.getBeanThrows(LogLevelEngine.class),
                CDIUtils.getBeanThrows(LoggingStateReconciler.class),
                CDIUtils.getBeanThrows(ConfirmationCollector.class),
                CDIUtils.getBeanThrows(LogProfileCatalog.class),
                sink);
    }

    private static LoggingChangeService service() {
        return CDIUtils.getBeanThrows(LoggingChangeService.class);
    }

    /**
     * Given: a level change made through the service.
     * When:  the stored rows are read.
     * Then:  the change is ACTIVE with sequence equal to version, and exactly one LEVEL_SET entry names it.
     */
    @Test
    public void write_storesTheChangeAndItsRecordEntryTogether() throws Exception {
        final LoggingChangeResult result = service().setLevel(List.of(PKG + ".together"), "DEBUG", Optional.of(5),
                ChangeOrigin.PORTLET, admin);
        final LoggingChange change = result.change();
        created(change.id());

        final LoggingChange stored = service().find(change.id()).orElseThrow();
        assertEquals(ChangeStatus.ACTIVE, stored.status());
        assertEquals(stored.sequence(), stored.version());
        assertEquals(1, records(change.id(), RecordAction.LEVEL_SET));
    }

    /**
     * Given: an outer transaction around a write, which is then rolled back.
     * When:  the rows and the sink are checked.
     * Then:  neither the change nor its record entry exists, and the sink was never called.
     */
    @Test
    public void rolledBackWrite_leavesNothing_andNeverReachesTheSink() throws Exception {
        final RecordingSink sink = new RecordingSink();
        final LoggingChangeService service = serviceWith(sink);
        String changeId = null;
        HibernateUtil.startTransaction();
        try {
            changeId = service.setLevel(List.of(PKG + ".rolledback"), "DEBUG", Optional.of(5), ChangeOrigin.PORTLET,
                    admin).change().id();
        } finally {
            HibernateUtil.rollbackTransaction();
            DbConnectionFactory.closeSilently();
        }
        CDIUtils.getBeanThrows(LoggingStateReconciler.class).reconcile();

        assertFalse(visibleFromAnotherConnection(changeId));
        assertEquals(0, records(changeId, RecordAction.LEVEL_SET));
        assertTrue(sink.received.isEmpty());
    }

    /**
     * Given: a recording sink.
     * When:  a change is turned on, extended and turned off.
     * Then:  the sink got the three entries in order, each only once its change was committed.
     */
    @Test
    public void auditSink_isCalledAfterCommit_forEveryEntry() throws Exception {
        final RecordingSink sink = new RecordingSink();
        final LoggingChangeService service = serviceWith(sink);
        final String changeId = created(service.setLevel(List.of(PKG + ".audited"), "DEBUG", Optional.of(5),
                ChangeOrigin.PORTLET, admin).change().id());
        service.extend(changeId, 5, admin);
        service.turnOff(changeId, admin);

        assertEquals(List.of(RecordAction.LEVEL_SET, RecordAction.EXTENDED, RecordAction.LEVEL_REVERTED),
                sink.received.stream().map(LoggingChangeRecord::action).collect(Collectors.toList()));
        assertTrue(sink.committedWhenCalled.stream().allMatch(Boolean::booleanValue));
        assertTrue(sink.received.stream().allMatch(r -> r.changeId().equals(changeId)));
    }

    /**
     * Given: a sink that always throws.
     * When:  a change is written.
     * Then:  the write succeeds and the change is ACTIVE.
     */
    @Test
    public void throwingSink_doesNotAffectTheChange() throws Exception {
        final LoggingChangeService service = serviceWith(entry -> {
            throw new IllegalStateException("sink unavailable");
        });

        final String changeId = created(service.setLevel(List.of(PKG + ".throwing"), "DEBUG", Optional.of(5),
                ChangeOrigin.PORTLET, admin).change().id());

        assertEquals(ChangeStatus.ACTIVE, service().find(changeId).orElseThrow().status());
        assertEquals(1, records(changeId, RecordAction.LEVEL_SET));
    }

    /**
     * Given: two administrators turning on the same profile at the same moment.
     * When:  both requests run concurrently.
     * Then:  one succeeds, the other is refused as PROFILE_ALREADY_ACTIVE carrying the active change, and there is one
     *        ACTIVE row for the profile.
     */
    @Test
    public void concurrentTurnOns_giveOneActiveChange() throws Exception {
        final CountDownLatch go = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final List<Future<Object>> outcomes = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                outcomes.add(pool.submit(() -> {
                    go.await();
                    try {
                        return service().turnOnProfile("workflow", Optional.of(5), admin).change();
                    } catch (final LoggingChangeException refusal) {
                        return refusal;
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                }));
            }
            go.countDown();

            final List<LoggingChange> succeeded = new ArrayList<>();
            final List<LoggingChangeException> refused = new ArrayList<>();
            for (final Future<Object> outcome : outcomes) {
                final Object value = outcome.get(60, TimeUnit.SECONDS);
                if (value instanceof LoggingChange) {
                    created(((LoggingChange) value).id());
                    succeeded.add((LoggingChange) value);
                } else {
                    refused.add((LoggingChangeException) value);
                }
            }

            assertEquals(1, succeeded.size());
            assertEquals(1, refused.size());
            assertEquals(LoggingChangeError.PROFILE_ALREADY_ACTIVE, refused.get(0).error());
            assertEquals(succeeded.get(0).id(), refused.get(0).currentChange().orElseThrow().id());
            final List<Map<String, Object>> active = new DotConnect().setSQL(
                    "SELECT id FROM logging_change WHERE profile_id = 'workflow' AND status = 'ACTIVE'")
                    .loadObjectResults();
            assertEquals(1, active.size());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Given: a change turned on for 200 minutes.
     * When:  it is extended by 30 minutes, then by 20 more.
     * Then:  the first moves the end to 230 minutes after turn-on; the second would pass 240 and is refused as
     *        END_TIME_BEYOND_MAXIMUM.
     */
    @Test
    public void extension_pastFirstTurnOnPlus240Minutes_isRefused() throws Exception {
        final LoggingChange change = service().setLevel(List.of(PKG + ".extended"), "DEBUG", Optional.of(200),
                ChangeOrigin.PORTLET, admin).change();
        created(change.id());

        final LoggingChange extended = service().extend(change.id(), 30, admin).change();
        assertEquals(change.createdAt().plusSeconds(230 * 60), extended.endsAt().orElseThrow());
        assertEquals(change.sequence(), extended.sequence());
        assertTrue(extended.version() > change.version());

        try {
            service().extend(change.id(), 20, admin);
            fail("an end past first turn-on plus 240 minutes must be refused");
        } catch (final LoggingChangeException refusal) {
            assertEquals(LoggingChangeError.END_TIME_BEYOND_MAXIMUM, refusal.error());
        }
    }

    /**
     * Given: six level changes written concurrently.
     * When:  their versions and the ids of their record entries are compared.
     * Then:  ordering by version and ordering by record id agree, so a node that has seen a version has seen every
     *        lower one.
     */
    @Test
    public void versions_followCommitOrder() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(6);
        final CountDownLatch go = new CountDownLatch(1);
        try {
            final List<Future<LoggingChange>> writes = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final String name = PKG + ".order" + i;
                writes.add(pool.submit(() -> {
                    go.await();
                    try {
                        return service().setLevel(List.of(name), "DEBUG", Optional.of(5), ChangeOrigin.API, admin)
                                .change();
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                }));
            }
            go.countDown();
            final List<String> byVersion = new ArrayList<>();
            final List<LoggingChange> changes = new ArrayList<>();
            for (final Future<LoggingChange> write : writes) {
                changes.add(write.get(60, TimeUnit.SECONDS));
            }
            changes.forEach(c -> created(c.id()));
            changes.stream().sorted((a, b) -> Long.compare(a.version(), b.version()))
                    .forEach(c -> byVersion.add(c.id()));

            final Map<String, Long> recordIds = new java.util.HashMap<>();
            for (final LoggingChange change : changes) {
                recordIds.put(change.id(), ((Number) new DotConnect().setSQL(
                                "SELECT id FROM logging_change_record WHERE change_id = ? AND action = 'LEVEL_SET'")
                        .addParam(change.id()).loadObjectResults().get(0).get("id")).longValue());
            }
            final List<String> byRecordId = changes.stream().map(LoggingChange::id)
                    .sorted((a, b) -> Long.compare(recordIds.get(a), recordIds.get(b))).collect(Collectors.toList());

            assertEquals(byVersion, byRecordId);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Given: a change that lasts until restart, made on the real tables, a node that started before it and applied
     *        it, and a node that started after it and has read a version past the change's.
     * When:  the confirmation of the change is read.
     * Then:  the later node is RESTARTED and left out of both counts, the earlier one is CONFIRMED, so the figure is
     *        one of one and the later node is not counted as having the level.
     */
    @Test
    public void untimedChange_nodeStartedAfterIt_isRestartedNotConfirmed() throws Exception {
        final LoggingChangeFactory factory = CDIUtils.getBeanThrows(LoggingChangeFactory.class);
        final LoggingChange change = service().setLevel(List.of(PKG + ".restarted"), "WARN", Optional.empty(),
                ChangeOrigin.PORTLET, admin).change();
        created(change.id());
        final String earlier = "it-logging-earlier-node";
        final String later = "it-logging-later-node";
        final RunningNodes nodes = Mockito.mock(RunningNodes.class);
        Mockito.when(nodes.list()).thenReturn(List.of(
                Server.builder().withServerId(earlier).withName(earlier)
                        .withStartupTime(change.createdAt().minus(Duration.ofHours(1)).toEpochMilli()).build(),
                Server.builder().withServerId(later).withName(later)
                        .withStartupTime(change.createdAt().plus(Duration.ofMinutes(1)).toEpochMilli()).build()));
        Mockito.when(nodes.stale()).thenReturn(List.of());
        try {
            factory.upsertNodeState(earlier, change.version(), change.createdAt(), Optional.empty());
            factory.upsertNodeState(later, change.version() + 5, change.createdAt(), Optional.empty());
            DbConnectionFactory.commit();

            final Confirmation confirmation = new ConfirmationCollector(factory, nodes, earlier, Clock.systemUTC(),
                    pause -> { }).current(change);

            assertEquals(NodeConfirmation.State.CONFIRMED, state(confirmation, earlier));
            assertEquals(NodeConfirmation.State.RESTARTED, state(confirmation, later));
            assertEquals(1, confirmation.requested());
            assertEquals(1, confirmation.confirmed());
            assertTrue(confirmation.complete());
        } finally {
            new DotConnect().setSQL("DELETE FROM logging_node_state WHERE server_id IN (?, ?)").addParam(earlier)
                    .addParam(later).loadResult();
            DbConnectionFactory.commit();
        }
    }

    private static NodeConfirmation.State state(final Confirmation confirmation, final String serverId) {
        return confirmation.nodes().stream().filter(n -> n.serverId().equals(serverId)).findFirst().orElseThrow()
                .state();
    }

    private static boolean debugEnabled(final String name) {
        return LogManager.getLogger(name).isDebugEnabled();
    }

    private static boolean activeOnThisNode(final String changeId) {
        return CDIUtils.getBeanThrows(LoggingStateReconciler.class).activeChanges().stream()
                .anyMatch(change -> change.id().equals(changeId));
    }

    /**
     * Given: a caller that opens its own transaction around a level change.
     * When:  the change is written, and then the caller commits.
     * Then:  the level is not applied while the transaction is open, and is applied as soon as it commits.
     */
    @Test
    public void writeInCallersTransaction_appliesTheLevelOnlyAfterTheCommit() throws Exception {
        final String name = PKG + ".callercommit";
        final String changeId;
        HibernateUtil.startTransaction();
        try {
            changeId = service().setLevel(List.of(name), "DEBUG", Optional.of(5), ChangeOrigin.PORTLET, admin)
                    .change().id();
            assertFalse("applied before the commit", debugEnabled(name));
            assertFalse("active on this node before the commit", activeOnThisNode(changeId));
            HibernateUtil.closeAndCommitTransaction();
        } finally {
            DbConnectionFactory.closeSilently();
        }
        created(changeId);

        assertTrue("applied after the commit", debugEnabled(name));
        assertTrue(activeOnThisNode(changeId));
    }

    /**
     * Given: a caller that opens its own transaction around a level change.
     * When:  the caller rolls the transaction back, with no reconcile run afterwards.
     * Then:  the level was never applied, and no change is active or stored.
     */
    @Test
    public void writeInCallersTransaction_rolledBack_appliesNothing() throws Exception {
        final String name = PKG + ".callerrollback";
        final String changeId;
        HibernateUtil.startTransaction();
        try {
            changeId = service().setLevel(List.of(name), "DEBUG", Optional.of(5), ChangeOrigin.PORTLET, admin)
                    .change().id();
            assertFalse("applied before the rollback", debugEnabled(name));
        } finally {
            HibernateUtil.rollbackTransaction();
            DbConnectionFactory.closeSilently();
        }

        assertFalse("applied after the rollback", debugEnabled(name));
        assertFalse(activeOnThisNode(changeId));
        assertFalse(visibleFromAnotherConnection(changeId));
    }

    /**
     * Given: no transaction open when the service is called, as with both REST callers.
     * When:  a level change is written.
     * Then:  the level is applied on this node before the call returns.
     */
    @Test
    public void writeWithNoTransaction_appliesTheLevelBeforeReturning() throws Exception {
        final String name = PKG + ".notransaction";
        final String changeId = created(service().setLevel(List.of(name), "DEBUG", Optional.of(5),
                ChangeOrigin.PORTLET, admin).change().id());

        assertTrue(debugEnabled(name));
        assertTrue(activeOnThisNode(changeId));
    }

    /**
     * Given: a caller that opens its own transaction around a level change, and a ten second confirmation window.
     * When:  the change is written.
     * Then:  the call returns well before the window ends, and reports the nodes as not yet confirmed, because no
     *        node can apply the change before the caller commits.
     */
    @Test
    public void writeInCallersTransaction_returnsWithoutWaitingForConfirmations() throws Exception {
        final String name = PKG + ".callerwait";
        final String previousWait = Config.getStringProperty(ConfirmationCollector.WAIT_SECONDS, "2");
        Config.setProperty(ConfirmationCollector.WAIT_SECONDS, "10");
        final LoggingChangeResult result;
        final long elapsedMillis;
        HibernateUtil.startTransaction();
        try {
            final long start = System.nanoTime();
            result = service().setLevel(List.of(name), "DEBUG", Optional.of(5), ChangeOrigin.PORTLET, admin);
            elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            HibernateUtil.closeAndCommitTransaction();
        } finally {
            DbConnectionFactory.closeSilently();
            Config.setProperty(ConfirmationCollector.WAIT_SECONDS, previousWait);
        }
        created(result.change().id());

        assertTrue("took " + elapsedMillis + " ms", elapsedMillis < 5_000);
        final Confirmation confirmation = result.confirmation().orElseThrow();
        assertFalse(confirmation.complete());
        assertEquals(0, confirmation.confirmed());
    }

    /**
     * Given: a profile whose change is still ACTIVE in the store although its end time has passed, because no reconcile
     *        has ended it yet.
     * When:  the profile is turned on again.
     * Then:  the old change is ended by time in the same write and the new change is ACTIVE.
     */
    @Test
    public void turnOnProfile_whoseChangeExpiredButIsStillActive_endsItAndTurnsOn() throws Exception {
        final String first = created(service().turnOnProfile("scheduled-jobs", Optional.of(5), admin).change().id());
        new DotConnect().executeUpdate(
                "UPDATE logging_change SET ends_at = now() - interval '1 minute' WHERE id = ?", first);

        final LoggingChange second = service().turnOnProfile("scheduled-jobs", Optional.of(5), admin).change();
        created(second.id());

        assertEquals(ChangeStatus.ENDED_BY_TIME, service().find(first).orElseThrow().status());
        assertEquals(1, records(first, RecordAction.ENDED_BY_TIME));
        assertEquals(ChangeStatus.ACTIVE, service().find(second.id()).orElseThrow().status());
    }
}
