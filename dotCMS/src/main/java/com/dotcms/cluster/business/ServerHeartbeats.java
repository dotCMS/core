package com.dotcms.cluster.business;

import com.dotcms.cluster.bean.Server;
import com.dotmarketing.util.Config;
import java.time.Instant;

/**
 * The rule that says when a server's heartbeat is too old for the server to count as running. The Network portlet and
 * the observability portlet share it, so both show the same servers as running.
 */
public final class ServerHeartbeats {

    private ServerHeartbeats() {
    }

    /**
     * Returns the heartbeat age after which a server counts as stale: {@code CLUSTER_NODE_STALE_HEARTBEAT_SECONDS},
     * defaulting to three heartbeat intervals ({@code SERVER_HEARTBEAT_RUN_EVERY_SECONDS}, default 60), that is 180
     * seconds.
     *
     * @return the threshold in seconds
     */
    public static long staleThresholdSeconds() {
        return Config.getIntProperty("CLUSTER_NODE_STALE_HEARTBEAT_SECONDS",
                3 * Config.getIntProperty("SERVER_HEARTBEAT_RUN_EVERY_SECONDS", 60));
    }

    /**
     * Tells whether a server's last heartbeat is at most {@link #staleThresholdSeconds()} old.
     *
     * @param server the server, with its last heartbeat
     * @param now    the current time
     * @return {@code true} when the heartbeat is fresh
     */
    public static boolean isFresh(final Server server, final Instant now) {
        final long ageMillis = now.toEpochMilli() - server.getLastHeartBeat().getTime();
        return ageMillis <= staleThresholdSeconds() * 1000;
    }
}
