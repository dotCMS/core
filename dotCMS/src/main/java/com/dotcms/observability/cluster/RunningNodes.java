package com.dotcms.observability.cluster;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotcms.cluster.business.ServerHeartbeats;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;

/**
 * The servers that count as running, held in memory: those the cluster registry reports alive whose last heartbeat is
 * no older than {@link ServerHeartbeats#staleThresholdSeconds()}. Reading the list makes no database call; it changes
 * only on {@link #refresh()}, which runs at start-up and with every logging reconcile.
 */
@ApplicationScoped
public class RunningNodes {

    private final ServerAPI serverAPI;
    private final Clock clock;
    private volatile Snapshot snapshot = new Snapshot(List.of(), List.of());

    /**
     * The list of this node, over the cluster registry and the system clock.
     */
    @Inject
    public RunningNodes() {
        this(APILocator.getServerAPI(), Clock.systemUTC());
    }

    /**
     * @param serverAPI the cluster registry
     * @param clock     the clock the heartbeat ages are measured with
     */
    public RunningNodes(final ServerAPI serverAPI, final Clock clock) {
        this.serverAPI = serverAPI;
        this.clock = clock;
    }

    /**
     * Re-reads the alive servers and replaces both lists.
     *
     * @throws DotDataException when the registry cannot be read; the previous lists are kept
     */
    public void refresh() throws DotDataException {
        final Instant now = clock.instant();
        final List<Server> running = new ArrayList<>();
        final List<Server> stale = new ArrayList<>();
        for (final Server server : serverAPI.getAliveServers()) {
            (ServerHeartbeats.isFresh(server, now) ? running : stale).add(server);
        }
        snapshot = new Snapshot(List.copyOf(running), List.copyOf(stale));
    }

    /**
     * Returns the running servers as of the last refresh.
     *
     * @return the servers alive with a fresh heartbeat; empty before the first refresh
     */
    public List<Server> list() {
        return snapshot.running;
    }

    /**
     * Returns the servers that are alive but whose heartbeat is stale, as of the last refresh.
     *
     * @return the stale servers
     */
    public List<Server> stale() {
        return snapshot.stale;
    }

    private static final class Snapshot {
        private final List<Server> running;
        private final List<Server> stale;

        private Snapshot(final List<Server> running, final List<Server> stale) {
            this.running = running;
            this.stale = stale;
        }
    }
}
