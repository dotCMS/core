package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.TestChanges.level;
import static com.dotcms.observability.logging.TestChanges.profile;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.cluster.bean.Server;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotcms.observability.logging.TestChanges.MutableClock;
import com.dotcms.observability.logging.TestLog4j.CapturingAppender;
import com.dotcms.observability.logviewer.LogCapture;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;

/**
 * Tests {@link LoggingStateReconciler}, which keeps each node's loggers matching the stored logging state: it re-reads
 * the store on events, on a timer capped at 30 seconds and after its own writes, ends changes locally at their end
 * time without a database read, serves the active changes and the record of changes from memory, and reports what it
 * applied (FR-014, FR-022, FR-024, FR-030, FR-034, SC-003). Two instances over one in-memory store play two nodes.
 */
public class LoggingStateReconcilerTest {

    private static final Instant START = Instant.parse("2026-12-09T14:00:00Z");
    private static final String RECONCILE_SECONDS = "OBSERVABILITY_LOGGING_RECONCILE_SECONDS";

    private MutableClock clock;
    private InMemoryLoggingStore store;
    private LogLevelEngine engine;
    private RunningNodes runningNodes;
    private ScheduledExecutorService scheduler;

    @Before
    public void setUp() throws Exception {
        clock = new MutableClock(START);
        store = newStore();
        engine = mockEngine();
        runningNodes = mock(RunningNodes.class);
        when(runningNodes.list()).thenReturn(List.of(server("self", START.minus(Duration.ofHours(1)))));
        scheduler = mockScheduler();
    }

    @After
    public void clearSettings() throws Exception {
        Config.setProperty(RECONCILE_SECONDS, null);
    }

    private InMemoryLoggingStore newStore() {
        return mock(InMemoryLoggingStore.class,
                withSettings().useConstructor(clock).defaultAnswer(CALLS_REAL_METHODS));
    }

    private static LogLevelEngine mockEngine() {
        final LogLevelEngine engine = mock(LogLevelEngine.class);
        when(engine.reconcile(anyCollection())).thenReturn(ImmutableReconcileResult.builder()
                .reloaded(false).loggersUpdated(false).build());
        return engine;
    }

    @SuppressWarnings("unchecked")
    private static ScheduledExecutorService mockScheduler() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> mock(ScheduledFuture.class));
        when(scheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> mock(ScheduledFuture.class));
        return scheduler;
    }

    private LoggingStateReconciler reconciler(final String serverId, final LogLevelEngine engine) {
        return new LoggingStateReconciler(store, engine, runningNodes, serverId, clock, scheduler);
    }

    private static Server server(final String id, final Instant startup) {
        return Server.builder().withServerId(id).withName("node-" + id).withStartupTime(startup.toEpochMilli())
                .withLastHeartBeat(startup.toEpochMilli()).build();
    }

    @SuppressWarnings("unchecked")
    private List<String> lastAppliedIds(final LogLevelEngine engine) {
        final ArgumentCaptor<Collection<LoggingChange>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(engine, atLeastOnce()).reconcile(captor.capture());
        return captor.getValue().stream().map(LoggingChange::id).collect(Collectors.toList());
    }

    private static List<String> ids(final List<LoggingChange> changes) {
        return changes.stream().map(LoggingChange::id).collect(Collectors.toList());
    }

    /**
     * Given: the store holds a live change, a change whose end time has passed but is still ACTIVE, and a turned-off
     *        change.
     * When:  the node reconciles.
     * Then:  only the live change is applied and served as active.
     */
    @Test
    public void reconcile_appliesOnlyLiveActiveChanges() throws Exception {
        store.put(profile("live", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        store.put(profile("past", 2, START.minus(Duration.ofHours(1)), START.minusSeconds(1), "pkg.b"));
        store.put(ImmutableLoggingChange.copyOf(profile("off", 3, START, START.plus(Duration.ofMinutes(30)), "pkg.c"))
                .withStatus(ChangeStatus.TURNED_OFF));
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();

        assertEquals(List.of("live"), lastAppliedIds(engine));
        assertEquals(List.of("live"), ids(node.activeChanges()));
    }

    /**
     * Given: the store changes, and the node then receives events out of order and twice.
     * When:  each event is handled.
     * Then:  every handling re-reads the store, so the last application is the store's state whatever the order.
     */
    @Test
    public void events_outOfOrderAndDuplicated_endInTheStateOfTheStore() throws Exception {
        final LoggingStateReconciler node = reconciler("self", engine);
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        store.put(profile("p2", 2, START, START.plus(Duration.ofMinutes(30)), "pkg.b"));

        node.onEvent(new LoggingStateChangedEvent(2, "other"));
        node.onEvent(new LoggingStateChangedEvent(1, "other"));
        node.onEvent(new LoggingStateChangedEvent(2, "other"));

        assertEquals(List.of("p1", "p2"), lastAppliedIds(engine));
        verify(store, times(3)).readSnapshot();
    }

    /**
     * Given: a reconciled change ending in 10 minutes.
     * When:  the one-shot timer the reconcile scheduled at that end time fires.
     * Then:  the change is no longer applied or served as active, and the snapshot was not read again.
     */
    @Test
    public void expiryTimer_endsTheChangeLocally_withoutReadingTheSnapshot() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
        store.put(profile("p2", 2, START, START.plus(Duration.ofMinutes(50)), "pkg.b"));
        final LoggingStateReconciler node = reconciler("self", engine);
        node.reconcile();

        final ArgumentCaptor<Runnable> timer = ArgumentCaptor.forClass(Runnable.class);
        final ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
        final ArgumentCaptor<TimeUnit> unit = ArgumentCaptor.forClass(TimeUnit.class);
        verify(scheduler, atLeastOnce()).schedule(timer.capture(), delay.capture(), unit.capture());
        assertEquals(Duration.ofMinutes(10).toMillis(), unit.getValue().toMillis(delay.getValue()));

        clock.advance(Duration.ofMinutes(10));
        timer.getValue().run();

        verify(store, times(1)).readSnapshot();
        assertEquals(List.of("p2"), lastAppliedIds(engine));
        assertEquals(List.of("p2"), ids(node.activeChanges()));
    }

    /** Puts a blocking answer on one store call. */
    private interface Stub {
        void on(Answer<Object> blocking) throws Exception;
    }

    /**
     * Given: a reconciled change whose end time has passed, and a reconcile that is waiting on a snapshot read that
     *        does not return.
     * When:  the one-shot timer fires on its own thread while that read is still pending.
     * Then:  the timer ends the change and applies the result without waiting for the read.
     */
    @Test(timeout = 20_000)
    public void expiryTimer_whileAReconcileReadIsBlocked_stillEndsTheChange() throws Exception {
        expiryTimer_endsTheChangeWhileTheReconcileIsBlocked(true,
                blocking -> doAnswer(blocking).when(store).readSnapshot());
    }

    /**
     * Given: as above, but the reconcile has settled and is waiting on the read of the record of changes.
     * When:  the one-shot timer fires on its own thread while that read is still pending.
     * Then:  the timer ends the change and applies the result without waiting for the read.
     */
    @Test(timeout = 20_000)
    public void expiryTimer_whileTheRecordReadIsBlocked_stillEndsTheChange() throws Exception {
        expiryTimer_endsTheChangeWhileTheReconcileIsBlocked(false,
                blocking -> doAnswer(blocking).when(store).readRecords(any(Instant.class)));
    }

    /**
     * Given: as above, but the reconcile is waiting on the write of this node's applied state.
     * When:  the one-shot timer fires on its own thread while that write is still pending.
     * Then:  the timer ends the change and applies the result without waiting for the write.
     */
    @Test(timeout = 20_000)
    public void expiryTimer_whileTheNodeStateWriteIsBlocked_stillEndsTheChange() throws Exception {
        expiryTimer_endsTheChangeWhileTheReconcileIsBlocked(false, blocking -> doAnswer(blocking).when(store)
                .upsertNodeState(any(), anyLong(), any(Instant.class), any()));
    }

    /**
     * Blocks one store call of a second reconcile and fires the timer. The timer must finish while the call is
     * blocked. When the reconcile is blocked before it settles, the timer's own effect is also checked, since only
     * the timer can have ended the change by then; a reconcile blocked after settling has already ended it too, so
     * there the finish in time is the evidence.
     */
    private void expiryTimer_endsTheChangeWhileTheReconcileIsBlocked(final boolean blockedBeforeSettling,
            final Stub block) throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
        final LoggingStateReconciler node = reconciler("self", engine);
        node.reconcile();
        final ArgumentCaptor<Runnable> timer = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, atLeastOnce()).schedule(timer.capture(), anyLong(), any(TimeUnit.class));
        // a newer version, so the second reconcile reads the record of changes again
        store.put(profile("p2", 2, START, START.plus(Duration.ofMinutes(50)), "pkg.b"));
        clock.advance(Duration.ofMinutes(10));

        final CountDownLatch callStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        block.on(invocation -> {
            callStarted.countDown();
            release.await();
            return invocation.callRealMethod();
        });
        final ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            final Future<?> blocked = threads.submit(node::reconcile);
            assertTrue(callStarted.await(5, TimeUnit.SECONDS));

            final Future<?> expiry = threads.submit(timer.getValue());
            try {
                expiry.get(3, TimeUnit.SECONDS);
            } catch (final TimeoutException e) {
                fail("the expiry timer waited for the blocked reconcile");
            }
            if (blockedBeforeSettling) {
                assertEquals(List.of(), ids(node.activeChanges()));
                verify(engine).reconcile(argThat(Collection::isEmpty));
            }
            release.countDown();
            blocked.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
    }

    /**
     * Given: a reconciled change ending in 10 minutes, extended by 30 minutes in the store without this node hearing of
     *        it.
     * When:  the timer scheduled at the old end time fires.
     * Then:  the change stays applied and active with its new end time, and the timer is armed for that time.
     */
    @Test
    public void expiryTimer_changeExtendedWithoutThisNodeHearing_staysActiveAndRearms() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
        final LoggingStateReconciler node = reconciler("self", engine);
        node.reconcile();
        final ArgumentCaptor<Runnable> timer = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, atLeastOnce()).schedule(timer.capture(), anyLong(), any(TimeUnit.class));
        final LoggingChange extended = profile("p1", 2, START, START.plus(Duration.ofMinutes(40)), "pkg.a");
        store.put(extended);

        clock.advance(Duration.ofMinutes(10));
        timer.getValue().run();

        assertEquals(List.of("p1"), ids(node.activeChanges()));
        assertEquals(extended.endsAt(), node.activeChanges().get(0).endsAt());
        assertEquals(List.of("p1"), lastAppliedIds(engine));
        final ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
        final ArgumentCaptor<TimeUnit> unit = ArgumentCaptor.forClass(TimeUnit.class);
        verify(scheduler, atLeastOnce()).schedule(any(Runnable.class), delay.capture(), unit.capture());
        assertEquals(Duration.ofMinutes(30).toMillis(), unit.getValue().toMillis(delay.getValue()));
    }

    /**
     * Given: a node starting while the store holds a change with 20 minutes left and an ended change.
     * When:  it starts.
     * Then:  it applies the live change, schedules its end for the time that remains, and the periodic reconcile.
     */
    @Test
    public void start_appliesActiveChangesForTheTimeThatRemains() throws Exception {
        store.put(profile("live", 1, START.minus(Duration.ofMinutes(10)), START.plus(Duration.ofMinutes(20)), "pkg.a"));
        store.put(ImmutableLoggingChange.copyOf(profile("ended", 2, START.minus(Duration.ofHours(2)),
                START.minus(Duration.ofHours(1)), "pkg.b")).withStatus(ChangeStatus.ENDED_BY_TIME));
        final LoggingStateReconciler node = reconciler("self", engine);

        node.start();

        assertEquals(List.of("live"), lastAppliedIds(engine));
        verify(scheduler).schedule(any(Runnable.class), eq(Duration.ofMinutes(20).toMillis()),
                eq(TimeUnit.MILLISECONDS));
        verify(scheduler).scheduleWithFixedDelay(any(Runnable.class), anyLong(), eq(30L), eq(TimeUnit.SECONDS));
    }

    /**
     * Given: an unchanged store.
     * When:  two periodic cycles run.
     * Then:  the engine is called on both, so a configuration reload is re-applied within one cycle.
     */
    @Test
    public void everyCycle_callsTheEngine_soAReloadIsReappliedWithinOneCycle() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();
        node.reconcile();

        verify(engine, times(2)).reconcile(anyCollection());
    }

    /**
     * Given: a reconciler with a log capture.
     * When:  two cycles run.
     * Then:  each asks the log capture to make sure it is attached, the backstop for a configuration reload
     *        (research R-07, R-28).
     */
    @Test
    public void everyCycle_callsLogCaptureEnsureAttached() throws Exception {
        final LogCapture logCapture = mock(LogCapture.class);
        final LoggingStateReconciler node =
                new LoggingStateReconciler(store, engine, runningNodes, "self", clock, scheduler, logCapture);

        node.reconcile();
        node.reconcile();

        verify(logCapture, times(2)).ensureAttached();
    }

    /**
     * Given: a log capture whose ensureAttached throws.
     * When:  a cycle runs.
     * Then:  the reconcile still applies the active changes.
     */
    @Test
    public void logCaptureFailure_doesNotStopTheReconcile() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        final LogCapture logCapture = mock(LogCapture.class);
        doThrow(new IllegalStateException("capture")).when(logCapture).ensureAttached();
        final LoggingStateReconciler node =
                new LoggingStateReconciler(store, engine, runningNodes, "self", clock, scheduler, logCapture);

        node.reconcile();

        assertEquals(List.of("p1"), lastAppliedIds(engine));
    }

    /**
     * Given: the interval setting absent, at 10 and at 120 seconds.
     * When:  the interval is read.
     * Then:  it is 30, 10 and 30: values above 30 are lowered so FR-024's 60 seconds holds.
     */
    @Test
    public void reconcileInterval_isCappedAt30Seconds() throws Exception {
        assertEquals(30, LoggingStateReconciler.reconcileIntervalSeconds());
        Config.setProperty(RECONCILE_SECONDS, "10");
        assertEquals(10, LoggingStateReconciler.reconcileIntervalSeconds());
        Config.setProperty(RECONCILE_SECONDS, "120");
        assertEquals(30, LoggingStateReconciler.reconcileIntervalSeconds());
    }

    /**
     * Given: an engine that fails to apply the changes on two cycles in a row, then succeeds, then fails again.
     * When:  the cycles run.
     * Then:  one WARN line is logged for each run of failures, not one per cycle.
     */
    @Test
    public void applyFailing_warnsOncePerRunOfFailures() throws Exception {
        final CapturingAppender warnings = attachAppender(LoggingStateReconciler.class.getName());
        try {
            store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
            final LoggingStateReconciler node = reconciler("self", engine);
            doThrow(new IllegalStateException("update failed")).when(engine).reconcile(anyCollection());
            node.reconcile();
            node.reconcile();
            assertEquals(1, warnings.events.stream().filter(e -> e.getLevel() == Level.WARN).count());

            doReturn(ImmutableReconcileResult.builder().reloaded(false).loggersUpdated(false).build())
                    .when(engine).reconcile(anyCollection());
            node.reconcile();
            doThrow(new IllegalStateException("update failed")).when(engine).reconcile(anyCollection());
            node.reconcile();
            assertEquals(2, warnings.events.stream().filter(e -> e.getLevel() == Level.WARN).count());
        } finally {
            detachAppender(LoggingStateReconciler.class.getName());
        }
    }

    /**
     * Given: a reconciled change ending in 10 minutes, then a database outage over three cycles, a recovery, and a
     *        second outage.
     * When:  the cycles run and the end time passes during the outage.
     * Then:  no cycle throws, the last snapshot is kept, the change still ends on time, and one WARN line is logged
     *        per outage.
     */
    @Test
    public void databaseOutage_keepsTheLastSnapshot_andWarnsOncePerOutage() throws Exception {
        final CapturingAppender warnings = attachAppender(LoggingStateReconciler.class.getName());
        try {
            store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
            final LoggingStateReconciler node = reconciler("self", engine);
            node.reconcile();

            doThrow(new DotDataException("connection refused")).when(store).readSnapshot();
            node.reconcile();
            node.reconcile();
            assertEquals(List.of("p1"), ids(node.activeChanges()));
            clock.advance(Duration.ofMinutes(11));
            node.reconcile();
            assertEquals(List.of(), ids(node.activeChanges()));
            assertEquals(List.of(), lastAppliedIds(engine));
            assertEquals(1, warnings.events.stream().filter(e -> e.getLevel() == Level.WARN).count());

            doCallRealMethod().when(store).readSnapshot();
            node.reconcile();
            doThrow(new DotDataException("connection refused")).when(store).readSnapshot();
            node.reconcile();
            assertEquals(2, warnings.events.stream().filter(e -> e.getLevel() == Level.WARN).count());
        } finally {
            detachAppender(LoggingStateReconciler.class.getName());
        }
    }

    /**
     * Given: a reconciled node.
     * When:  the active changes and the record of changes are read many times.
     * Then:  no read reaches the store.
     */
    @Test
    public void activeChangesAndRecord_areServedFromMemory() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        store.addRecord("p1", RecordAction.TURNED_ON);
        final LoggingStateReconciler node = reconciler("self", engine);
        node.reconcile();

        for (int i = 0; i < 5; i++) {
            assertEquals(1, node.activeChanges().size());
            assertEquals(1, node.records().size());
        }

        verify(store, times(1)).readSnapshot();
        verify(store, times(1)).readRecords(any(Instant.class));
    }

    /**
     * Given: a reconciled node.
     * When:  cycles run with nothing changed, after an ENDED_BY_TIME entry (new record id, same version), and after an
     *        extension (new version).
     * Then:  the record copy is reloaded only in the last two cases.
     */
    @Test
    public void recordCopy_reloadsOnlyWhenVersionOrRecordIdChanges() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        store.addRecord("p1", RecordAction.TURNED_ON);
        final LoggingStateReconciler node = reconciler("self", engine);
        node.reconcile();
        node.reconcile();
        verify(store, times(1)).readRecords(any(Instant.class));

        store.addRecord("p1", RecordAction.ENDED_BY_TIME);
        node.reconcile();
        verify(store, times(2)).readRecords(any(Instant.class));
        assertEquals(RecordAction.ENDED_BY_TIME, node.records().get(0).action());

        store.put(ImmutableLoggingChange.copyOf(store.changes.get("p1")).withVersion(2));
        node.reconcile();
        verify(store, times(3)).readRecords(any(Instant.class));
    }

    /**
     * Given: a node.
     * When:  it reconciles twice.
     * Then:  the running-node list is refreshed each time and the node records the version it applied.
     */
    @Test
    public void reconcile_refreshesRunningNodes_andRecordsTheAppliedVersion() throws Exception {
        store.put(profile("p1", 7, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();
        node.reconcile();

        verify(runningNodes, times(2)).refresh();
        final NodeState state = store.nodeStates.get("self");
        assertEquals(7L, state.appliedVersion());
        assertEquals(Optional.empty(), state.lastError());
    }

    /**
     * Given: an engine that fails to apply the snapshot.
     * When:  the node reconciles.
     * Then:  the cycle does not throw and the node's state carries the exception class and message, so the
     *        requesting node reports it as FAILED.
     */
    @Test
    public void engineFailure_isRecordedAsTheNodesLastError() throws Exception {
        store.put(profile("p1", 3, START, START.plus(Duration.ofMinutes(30)), "pkg.a"));
        when(engine.reconcile(anyCollection())).thenThrow(new IllegalStateException("boom"));
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();

        assertEquals(Optional.of("java.lang.IllegalStateException: boom"), store.nodeStates.get("self").lastError());
    }

    /**
     * Given: two nodes over one store and a change whose end time has passed.
     * When:  both reconcile.
     * Then:  exactly one ENDED_BY_TIME record entry is written, and both stop applying the change.
     */
    @Test
    public void twoNodes_writeExactlyOneEndedByTimeEntry() throws Exception {
        store.put(profile("p1", 1, START, START.plus(Duration.ofMinutes(10)), "pkg.a"));
        final LogLevelEngine otherEngine = mockEngine();
        final LoggingStateReconciler one = reconciler("one", engine);
        final LoggingStateReconciler two = reconciler("two", otherEngine);
        one.reconcile();
        two.reconcile();

        clock.advance(Duration.ofMinutes(10));
        one.reconcile();
        two.reconcile();

        assertEquals(1, store.records.stream().filter(r -> r.action() == RecordAction.ENDED_BY_TIME).count());
        assertEquals(List.of(), lastAppliedIds(engine));
        assertEquals(List.of(), lastAppliedIds(otherEngine));
    }

    /**
     * Given: an until-restart change created at START.
     * When:  a node reconciles while every running node started after START, and again while one started before it.
     * Then:  the first moves the change to ENDED_BY_RESTART; the second leaves it ACTIVE.
     */
    @Test
    public void untimedChange_endsByRestartOnlyWhenNoRunningNodeStartedBeforeIt() throws Exception {
        store.put(level("w", 1, "WARN", START, Optional.empty(), "pkg.a"));
        when(runningNodes.list()).thenReturn(List.of(server("one", START.minusSeconds(60)),
                server("two", START.plusSeconds(60))));
        final LoggingStateReconciler node = reconciler("two", engine);

        node.reconcile();
        verify(store, never()).endByRestart("w");
        assertEquals(ChangeStatus.ACTIVE, store.changes.get("w").status());

        when(runningNodes.list()).thenReturn(List.of(server("two", START.plusSeconds(60)),
                server("three", START.plusSeconds(120))));
        node.reconcile();
        assertEquals(ChangeStatus.ENDED_BY_RESTART, store.changes.get("w").status());
    }

    /**
     * Given: an until-restart change that every running node started after, and a store that fails the first update
     *        that ends it.
     * When:  the node reconciles twice.
     * Then:  the change is not applied after either cycle, since every node that held it has restarted, and the second
     *        cycle ends it in the store.
     */
    @Test
    public void untimedChange_endByRestartFails_isNotAppliedAndIsEndedOnTheNextCycle() throws Exception {
        store.put(level("w", 1, "WARN", START, Optional.empty(), "pkg.a"));
        when(runningNodes.list()).thenReturn(List.of(server("two", START.plusSeconds(60))));
        doThrow(new DotDataException("connection refused")).doCallRealMethod().when(store).endByRestart("w");
        final LoggingStateReconciler node = reconciler("two", engine);

        node.reconcile();
        assertEquals(ChangeStatus.ACTIVE, store.changes.get("w").status());
        assertEquals(List.of(), ids(node.activeChanges()));
        assertEquals(List.of(), lastAppliedIds(engine));

        node.reconcile();
        assertEquals(ChangeStatus.ENDED_BY_RESTART, store.changes.get("w").status());
        assertEquals(List.of(), lastAppliedIds(engine));
    }

    /**
     * Given: a change whose end time has passed in the snapshot just read, extended by another node before this node
     *        ends it, so ending it by time finds nothing to end.
     * When:  the node reconciles.
     * Then:  the change stays active with its new end time, on screen and in the engine.
     */
    @Test
    public void expiredChange_extendedMeanwhile_staysActive() throws Exception {
        store.put(level("x", 1, "DEBUG", START.minus(Duration.ofMinutes(31)), Optional.of(START.minusSeconds(1)),
                "pkg.a"));
        final LoggingChange extended = level("x", 1, "DEBUG", START.minus(Duration.ofMinutes(31)),
                Optional.of(START.plus(Duration.ofMinutes(30))), "pkg.a");
        doAnswer(invocation -> {
            store.put(extended);
            return false;
        }).when(store).endByTime(eq("x"), any());
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();

        assertEquals(List.of("x"), ids(node.activeChanges()));
        assertEquals(extended.endsAt(), node.activeChanges().get(0).endsAt());
        assertEquals(List.of("x"), lastAppliedIds(engine));
    }

    /**
     * Given: an until-restart change created at START, a running node that started after it, and a node whose
     *        heartbeat is stale that started before it.
     * When:  a node reconciles.
     * Then:  the change stays ACTIVE, because the node with the stale heartbeat may still be running.
     */
    @Test
    public void untimedChange_staysActiveWhileANodeWithAStaleHeartbeatStartedBeforeIt() throws Exception {
        store.put(level("w", 1, "WARN", START, Optional.empty(), "pkg.a"));
        when(runningNodes.list()).thenReturn(List.of(server("two", START.plusSeconds(60))));
        when(runningNodes.stale()).thenReturn(List.of(server("one", START.minusSeconds(60))));

        reconciler("two", engine).reconcile();

        verify(store, never()).endByRestart("w");
        assertEquals(ChangeStatus.ACTIVE, store.changes.get("w").status());
    }

    /**
     * Given: the entry points the scheduler, the event thread and the expiry timer call.
     * When:  their annotations are read.
     * Then:  each closes the thread's database connection when it returns, so a pool thread never keeps one open.
     */
    @Test
    public void scheduledEntryPoints_closeTheDatabaseConnection() throws Exception {
        assertTrue(LoggingStateReconciler.class.getMethod("reconcile").isAnnotationPresent(CloseDBIfOpened.class));
        assertTrue(LoggingStateReconciler.class.getDeclaredMethod("expireLocally")
                .isAnnotationPresent(CloseDBIfOpened.class));
    }

    /**
     * Given: a node.
     * When:  it reconciles now, an hour later and a day later.
     * Then:  the retention sweep runs on the first and the last only.
     */
    @Test
    public void retention_runsOncePerDay() throws Exception {
        final LoggingStateReconciler node = reconciler("self", engine);

        node.reconcile();
        clock.advance(Duration.ofHours(1));
        node.reconcile();
        verify(store, times(1)).purge(any(Instant.class));

        clock.advance(Duration.ofHours(24));
        node.reconcile();
        verify(store, times(2)).purge(any(Instant.class));
    }

    private static CapturingAppender attachAppender(final String loggerName) {
        final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        final CapturingAppender appender = new CapturingAppender();
        final LoggerConfig config = new LoggerConfig(loggerName, Level.WARN, false);
        config.addAppender(appender, null, null);
        context.getConfiguration().addLogger(loggerName, config);
        context.updateLoggers();
        return appender;
    }

    private static void detachAppender(final String loggerName) {
        final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        context.getConfiguration().removeLogger(loggerName);
        context.updateLoggers();
    }
}
