package com.dotcms.observability.logging;

import com.dotcms.cluster.bean.Server;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;

/**
 * Waits after a write for the running nodes to report, in {@code logging_node_state}, that they applied it. It polls
 * every 500 ms for up to {@code OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS} (default 10) and stops as soon as every
 * running node has answered. Nodes alive in the registry but with a stale heartbeat are listed and not waited for.
 */
@ApplicationScoped
public class ConfirmationCollector {

    static final String WAIT_SECONDS = "OBSERVABILITY_LOGGING_CONFIRM_WAIT_SECONDS";
    private static final Duration POLL = Duration.ofMillis(500);

    /** Pauses between polls; replaced by a fake in tests. */
    @FunctionalInterface
    public interface Sleeper {

        /**
         * Pauses the calling thread.
         *
         * @param pause how long
         * @throws InterruptedException when the thread is interrupted
         */
        void sleep(Duration pause) throws InterruptedException;
    }

    private final LoggingChangeFactory factory;
    private final RunningNodes runningNodes;
    private final String serverId;
    private final Clock clock;
    private final Sleeper sleeper;

    /** For CDI proxies only. */
    protected ConfirmationCollector() {
        this(null, null, null, null, null);
    }

    /**
     * The collector of this node.
     *
     * @param factory      the logging tables
     * @param runningNodes the running nodes
     */
    @Inject
    public ConfirmationCollector(final LoggingChangeFactory factory, final RunningNodes runningNodes) {
        this(factory, runningNodes, APILocator.getServerAPI().readServerId(), Clock.systemUTC(),
                pause -> Thread.sleep(pause.toMillis()));
    }

    /**
     * @param factory      the logging tables
     * @param runningNodes the running nodes
     * @param serverId     this node's server id
     * @param clock        the clock the wait is measured with
     * @param sleeper      the pause between polls
     */
    public ConfirmationCollector(final LoggingChangeFactory factory, final RunningNodes runningNodes,
            final String serverId, final Clock clock, final Sleeper sleeper) {
        this.factory = factory;
        this.runningNodes = runningNodes;
        this.serverId = serverId;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /**
     * Waits for the running nodes to apply a change's version and reports which did.
     *
     * @param change the change written, at the version of the write
     * @return the confirmation, complete when at least one running node was asked and every one asked confirmed
     */
    public Confirmation collect(final LoggingChange change) {
        final Instant start = clock.instant();
        final Duration wait = Duration.ofSeconds(Math.max(0, Config.getIntProperty(WAIT_SECONDS, 10)));
        while (true) {
            final List<NodeConfirmation> nodes = read(change);
            final boolean everyNodeAnswered = nodes.stream()
                    .noneMatch(n -> n.state() == NodeConfirmation.State.NOT_CONFIRMED);
            final Duration waited = Duration.between(start, clock.instant());
            if (everyNodeAnswered || waited.compareTo(wait) >= 0 || !pause()) {
                return result(change, nodes, waited.toMillis());
            }
        }
    }

    /**
     * Reports which running nodes have applied a version, without waiting.
     *
     * @param change the change, at the version of its last write
     * @return the confirmation as it stands now
     */
    public Confirmation current(final LoggingChange change) {
        return result(change, read(change), 0);
    }

    private boolean pause() {
        try {
            sleeper.sleep(POLL);
            return true;
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private List<NodeConfirmation> read(final LoggingChange change) {
        Map<String, NodeState> states;
        try {
            states = factory.readNodeStates().stream().collect(Collectors.toMap(NodeState::serverId, s -> s));
        } catch (final DotDataException e) {
            Logger.warn(this, "Could not read the logging node states: " + e.getMessage());
            states = Map.of();
        }
        final List<NodeConfirmation> nodes = new ArrayList<>();
        for (final Server server : runningNodes.list()) {
            nodes.add(confirmation(server, states.get(server.getServerId()), change));
        }
        for (final Server server : runningNodes.stale()) {
            nodes.add(node(server).state(NodeConfirmation.State.HEARTBEAT_STALE).build());
        }
        return nodes;
    }

    /**
     * Judges one node. A node that started after an until-restart change was made is RESTARTED whatever version it
     * has read: its engine skips the change, so the change is not in force there. This is decided from the node's
     * start time and the change's creation time, the same comparison the engine makes, so nothing is stored for it.
     * A change that was turned off is judged by version like any other, since the turn-off needs nothing from a node
     * that never held the change. A state row written before the node's current start is left over from its previous
     * run, so the node is NOT_CONFIRMED until it reconciles again.
     *
     * @param server the running node
     * @param state  the node's state row, or {@code null} when it has none
     * @param change the change being confirmed
     * @return the node's answer
     */
    private NodeConfirmation confirmation(final Server server, final NodeState state, final LoggingChange change) {
        final ImmutableNodeConfirmation.Builder node = node(server);
        if (change.endsAt().isEmpty() && change.status() != ChangeStatus.TURNED_OFF
                && Instant.ofEpochMilli(server.getStartupTime()).isAfter(change.createdAt())) {
            return node.state(NodeConfirmation.State.RESTARTED).build();
        }
        if (state == null || state.appliedVersion() < change.version()
                || state.appliedAt().isBefore(Instant.ofEpochMilli(server.getStartupTime()))) {
            return node.state(NodeConfirmation.State.NOT_CONFIRMED).build();
        }
        node.confirmedAt(state.appliedAt());
        return state.lastError().isPresent()
                ? node.state(NodeConfirmation.State.FAILED).message(state.lastError()).build()
                : node.state(NodeConfirmation.State.CONFIRMED).build();
    }

    private ImmutableNodeConfirmation.Builder node(final Server server) {
        return ImmutableNodeConfirmation.builder().serverId(server.getServerId())
                .name(server.getName() == null ? server.getServerId() : server.getName())
                .self(server.getServerId().equals(serverId));
    }

    /**
     * Builds the answer: the nodes asked are those with neither a stale heartbeat nor a restart since the change, and
     * the result is complete only when at least one node was asked and every one asked confirmed.
     */
    private static Confirmation result(final LoggingChange change, final List<NodeConfirmation> nodes,
            final long waitedMillis) {
        final int requested = (int) nodes.stream().filter(n -> n.state() != NodeConfirmation.State.HEARTBEAT_STALE
                && n.state() != NodeConfirmation.State.RESTARTED).count();
        final int confirmed = (int) nodes.stream().filter(n -> n.state() == NodeConfirmation.State.CONFIRMED).count();
        return ImmutableConfirmation.builder().changeId(change.id()).version(change.version()).requested(requested)
                .confirmed(confirmed).complete(requested > 0 && confirmed == requested).waitedMillis(waitedMillis)
                .nodes(nodes).build();
    }
}
