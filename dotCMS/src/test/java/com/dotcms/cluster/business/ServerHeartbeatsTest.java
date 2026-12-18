package com.dotcms.cluster.business;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.cluster.bean.Server;
import com.dotmarketing.util.Config;
import java.time.Instant;
import org.junit.After;
import org.junit.Test;

/**
 * Tests {@link ServerHeartbeats}, the rule that says when a server's heartbeat is too old for the server to count as
 * running. The Network portlet ({@code ClusterNodeMapper}) and the observability portlet share it.
 */
public class ServerHeartbeatsTest {

    private static final String STALE = "CLUSTER_NODE_STALE_HEARTBEAT_SECONDS";
    private static final String INTERVAL = "SERVER_HEARTBEAT_RUN_EVERY_SECONDS";

    @After
    public void clearSettings() {
        Config.setProperty(STALE, null);
        Config.setProperty(INTERVAL, null);
    }

    /**
     * Given: neither setting is present.
     * When:  the threshold is read.
     * Then:  it is three heartbeat intervals of 60 seconds, 180 seconds.
     */
    @Test
    public void staleThreshold_defaultsTo180Seconds() {
        Config.setProperty(STALE, null);
        Config.setProperty(INTERVAL, null);

        assertEquals(180L, ServerHeartbeats.staleThresholdSeconds());
    }

    /**
     * Given: a 20-second heartbeat interval and no explicit threshold, then an explicit threshold.
     * When:  the threshold is read.
     * Then:  it follows three intervals, and the explicit setting wins.
     */
    @Test
    public void staleThreshold_followsTheSettings() {
        Config.setProperty(INTERVAL, "20");
        assertEquals(60L, ServerHeartbeats.staleThresholdSeconds());

        Config.setProperty(STALE, "45");
        assertEquals(45L, ServerHeartbeats.staleThresholdSeconds());
    }

    /**
     * Given: the default 180-second threshold.
     * When:  a heartbeat exactly 180 seconds old, and one 181 seconds old, is checked.
     * Then:  the first is fresh and the second is not.
     */
    @Test
    public void isFresh_isTrueAtTheBoundaryAndFalsePastIt() {
        final Instant now = Instant.parse("2026-12-09T14:00:00Z");

        assertTrue(ServerHeartbeats.isFresh(serverWithHeartbeat(now.minusSeconds(180)), now));
        assertFalse(ServerHeartbeats.isFresh(serverWithHeartbeat(now.minusSeconds(181)), now));
        assertTrue(ServerHeartbeats.isFresh(serverWithHeartbeat(now), now));
    }

    private static Server serverWithHeartbeat(final Instant heartbeat) {
        return Server.builder().withServerId("s1").withLastHeartBeat(heartbeat.toEpochMilli()).build();
    }
}
