package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.dotcms.cluster.bean.Server;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotcms.observability.logging.TestChanges.MutableClock;
import com.dotmarketing.util.Config;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link ConfirmationCollector}, which waits after a write for the running nodes to report that they applied it
 * (FR-022, FR-031, US2 scenario 5). The clock and the pause between polls are fakes, so the test runs instantly.
 */
public class ConfirmationCollectorTest {

    private static final Instant START = Instant.parse("2026-12-09T14:00:00Z");
    private static final String WAIT = "OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS";

    private MutableClock clock;
    private InMemoryLoggingStore store;
    private RunningNodes runningNodes;
    private final List<Duration> pauses = new ArrayList<>();
    /** Runs at each pause with the number of pauses so far, to let a node confirm part-way. */
    private Function<Integer, Void> duringPause = n -> null;

    @Before
    public void setUp() {
        clock = new MutableClock(START);
        store = mock(InMemoryLoggingStore.class, withSettings().useConstructor(clock).defaultAnswer(CALLS_REAL_METHODS));
        runningNodes = mock(RunningNodes.class);
        when(runningNodes.stale()).thenReturn(List.of());
    }

    @After
    public void clearSettings() {
        Config.setProperty(WAIT, null);
    }

    private ConfirmationCollector collector() {
        return new ConfirmationCollector(store, runningNodes, "self", clock, pause -> {
            pauses.add(pause);
            clock.advance(pause);
            duringPause.apply(pauses.size());
        });
    }

    /** A profile change turned on at the start of the test, ending in 30 minutes, at the given version. */
    private static LoggingChange change(final long version) {
        return ImmutableLoggingChange.copyOf(TestChanges.profile("c1", 1, START, TestChanges.plus30(START), "pkg"))
                .withVersion(version);
    }

    /** A level change that lasts until restart, made at the start of the test, at the given version. */
    private static LoggingChange untimed(final long version) {
        return ImmutableLoggingChange.copyOf(TestChanges.level("c1", 1, "DEBUG", START, Optional.empty(), "pkg"))
                .withVersion(version);
    }

    /** Starts a node the given time after the start of the test. */
    private static Server startedAfter(final String id, final Duration after) {
        return Server.builder().withServerId(id).withName("node-" + id)
                .withStartupTime(START.plus(after).toEpochMilli()).build();
    }

    private void running(final String... ids) {
        final List<Server> servers = new ArrayList<>();
        for (final String id : ids) {
            servers.add(Server.builder().withServerId(id).withName("node-" + id).build());
        }
        when(runningNodes.list()).thenReturn(servers);
    }

    private void applied(final String serverId, final long version, final String error) {
        store.upsertNodeState(serverId, version, clock.instant(), Optional.ofNullable(error));
    }

    private static Map<String, NodeConfirmation.State> states(final Confirmation confirmation) {
        return confirmation.nodes().stream()
                .collect(Collectors.toMap(NodeConfirmation::serverId, NodeConfirmation::state));
    }

    /**
     * Given: two running nodes that both applied version 5.
     * When:  the confirmations of version 5 are collected.
     * Then:  both are CONFIRMED, the result is complete, and no pause was taken.
     */
    @Test
    public void everyNodeConfirms_returnsAtOnce() {
        running("self", "n2");
        applied("self", 5, null);
        applied("n2", 6, null);

        final Confirmation result = collector().collect(change(5));

        assertEquals(Map.of("self", NodeConfirmation.State.CONFIRMED, "n2", NodeConfirmation.State.CONFIRMED),
                states(result));
        assertEquals(2, result.requested());
        assertEquals(2, result.confirmed());
        assertTrue(result.complete());
        assertEquals(0L, result.waitedMillis());
        assertTrue(pauses.isEmpty());
        assertTrue(result.nodes().stream().filter(n -> n.serverId().equals("self")).findFirst().orElseThrow().self());
    }

    /**
     * Given: no running node is known, as before the first refresh of the running-node list.
     * When:  confirmations are collected.
     * Then:  no node was asked, and the result is not reported as complete.
     */
    @Test
    public void noRunningNode_isNotComplete() {
        running();

        final Confirmation result = collector().collect(change(5));

        assertEquals(0, result.requested());
        assertFalse(result.complete());
    }

    /**
     * Given: a second node that never applies the write.
     * When:  the confirmations are collected with the default wait.
     * Then:  it polls every 500 ms for 10 seconds, then reports that node as NOT_CONFIRMED and the result incomplete.
     */
    @Test
    public void silentNode_isNotConfirmedAfterTheWait() {
        running("self", "n2");
        applied("self", 5, null);
        applied("n2", 4, null);

        final Confirmation result = collector().collect(change(5));

        assertEquals(NodeConfirmation.State.NOT_CONFIRMED, states(result).get("n2"));
        assertFalse(result.complete());
        assertEquals(1, result.confirmed());
        assertEquals(10_000L, result.waitedMillis());
        assertEquals(20, pauses.size());
        assertTrue(pauses.stream().allMatch(p -> p.equals(Duration.ofMillis(500))));
    }

    /**
     * Given: a second node that applies the write during the third pause.
     * When:  the confirmations are collected.
     * Then:  polling stops as soon as every node confirmed.
     */
    @Test
    public void lateConfirmation_stopsThePolling() {
        running("self", "n2");
        applied("self", 5, null);
        duringPause = n -> {
            if (n == 3) {
                applied("n2", 5, null);
            }
            return null;
        };

        final Confirmation result = collector().collect(change(5));

        assertTrue(result.complete());
        assertEquals(1_500L, result.waitedMillis());
        assertEquals(3, pauses.size());
    }

    /**
     * Given: a node that is alive in the registry but whose heartbeat is stale.
     * When:  the confirmations are collected.
     * Then:  it is listed as HEARTBEAT_STALE and not counted in {@code requested}.
     */
    @Test
    public void staleNode_isListedButNotRequested() {
        running("self");
        when(runningNodes.stale()).thenReturn(List.of(Server.builder().withServerId("old").withName("node-old").build()));
        applied("self", 5, null);

        final Confirmation result = collector().collect(change(5));

        assertEquals(NodeConfirmation.State.HEARTBEAT_STALE, states(result).get("old"));
        assertEquals(1, result.requested());
        assertTrue(result.complete());
    }

    /**
     * Given: a second node that reports an error applying version 5.
     * When:  the confirmations are collected.
     * Then:  it is FAILED with the error as its message, and the wait ends because every node answered.
     */
    @Test
    public void nodeReportingAnError_isFailed() {
        running("self", "n2");
        applied("self", 5, null);
        applied("n2", 5, "java.lang.IllegalStateException: boom");

        final Confirmation result = collector().collect(change(5));

        final NodeConfirmation n2 = result.nodes().stream().filter(n -> n.serverId().equals("n2")).findFirst()
                .orElseThrow();
        assertEquals(NodeConfirmation.State.FAILED, n2.state());
        assertEquals(Optional.of("java.lang.IllegalStateException: boom"), n2.message());
        assertFalse(result.complete());
        assertTrue(pauses.isEmpty());
    }

    /**
     * Given: the wait set to 3 seconds and a silent node.
     * When:  the confirmations are collected.
     * Then:  the wait ends at 3 seconds.
     */
    @Test
    public void waitFollowsTheSetting() {
        Config.setProperty(WAIT, "3");
        running("self", "n2");
        applied("self", 5, null);

        final Confirmation result = collector().collect(change(5));

        assertEquals(3_000L, result.waitedMillis());
    }

    /**
     * Given: a single node that applied the write.
     * When:  the confirmations are collected.
     * Then:  the result comes back at once, complete.
     */
    @Test
    public void singleNode_returnsAtOnce() {
        running("self");
        applied("self", 5, null);

        final Confirmation result = collector().collect(change(5));

        assertTrue(result.complete());
        assertEquals(1, result.requested());
        assertTrue(pauses.isEmpty());
    }

    /**
     * Given: a change that lasts until restart, a node that started before it and applied it, and a node that started
     *        after it, which skips it, although the version it read reached the change's.
     * When:  the confirmations are collected.
     * Then:  the later node is RESTARTED, not CONFIRMED and not waited for, and is left out of both counts, so the
     *        figure is one of one.
     */
    @Test
    public void nodeStartedAfterAnUntimedChange_isRestartedNotConfirmed() {
        final Server older = Server.builder().withServerId("self").withName("node-self")
                .withStartupTime(START.minus(Duration.ofHours(1)).toEpochMilli()).build();
        when(runningNodes.list()).thenReturn(List.of(older, startedAfter("n2", Duration.ofMinutes(5))));
        applied("self", 5, null);
        applied("n2", 9, null);

        final Confirmation result = collector().collect(untimed(5));

        assertEquals(Map.of("self", NodeConfirmation.State.CONFIRMED, "n2", NodeConfirmation.State.RESTARTED),
                states(result));
        assertEquals(1, result.requested());
        assertEquals(1, result.confirmed());
        assertTrue(result.complete());
        assertTrue(pauses.isEmpty());
    }

    /**
     * Given: a node that started after a change that has a duration.
     * When:  the confirmations are collected.
     * Then:  the node is judged by its version, as before: a timed change is not skipped for starting later.
     */
    @Test
    public void nodeStartedAfterATimedChange_isJudgedByItsVersion() {
        when(runningNodes.list()).thenReturn(List.of(startedAfter("n2", Duration.ofMinutes(5))));
        clock.advance(Duration.ofMinutes(6));
        applied("n2", 5, null);

        assertEquals(NodeConfirmation.State.CONFIRMED, states(collector().collect(change(5))).get("n2"));
    }

    /**
     * Given: an untimed change that was turned off, and a node that started after it was made.
     * When:  the confirmations of the turn-off are collected.
     * Then:  the node is CONFIRMED by its version: the turn-off needs nothing from a node that never held the change.
     */
    @Test
    public void nodeStartedAfterATurnedOffChange_isJudgedByItsVersion() {
        when(runningNodes.list()).thenReturn(List.of(startedAfter("n2", Duration.ofMinutes(5))));
        clock.advance(Duration.ofMinutes(6));
        applied("n2", 6, null);
        final LoggingChange off = ImmutableLoggingChange.copyOf(untimed(6)).withStatus(ChangeStatus.TURNED_OFF);

        assertEquals(NodeConfirmation.State.CONFIRMED, states(collector().collect(off)).get("n2"));
    }

    /**
     * Given: a restarted node whose state row, with a high enough version, was written before this start, because it
     *        has not reconciled yet.
     * When:  the confirmations are collected.
     * Then:  it is NOT_CONFIRMED until it writes a row after its start.
     */
    @Test
    public void rowWrittenBeforeTheNodeStarted_isNotConfirmed() {
        applied("n2", 5, null);
        when(runningNodes.list()).thenReturn(List.of(startedAfter("n2", Duration.ofMinutes(5))));

        assertEquals(NodeConfirmation.State.NOT_CONFIRMED, states(collector().current(change(5))).get("n2"));

        clock.advance(Duration.ofMinutes(6));
        applied("n2", 5, null);

        assertEquals(NodeConfirmation.State.CONFIRMED, states(collector().current(change(5))).get("n2"));
    }
}
