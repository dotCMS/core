package com.dotcms.observability.cluster;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Tests {@link RunningNodes}, the in-memory list of servers that count as running: alive per {@link ServerAPI} and
 * with a heartbeat no older than the stale threshold (research.md R-14). The list is read on every every-node view
 * and every confirmation, so reading it must make no database call.
 */
public class RunningNodesTest {

    private static final Instant NOW = Instant.parse("2026-12-09T14:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    /**
     * Given: three alive servers, one with a heartbeat 10 minutes old.
     * When:  the list is refreshed and read.
     * Then:  the running list holds the two fresh servers and the stale list the third.
     */
    @Test
    public void refresh_keepsAliveServersWithAFreshHeartbeat() throws Exception {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.getAliveServers()).thenReturn(List.of(
                server("a", NOW.minusSeconds(30)), server("b", NOW.minusSeconds(180)),
                server("c", NOW.minusSeconds(600))));
        final RunningNodes nodes = new RunningNodes(serverAPI, clock);

        nodes.refresh();

        assertEquals(List.of("a", "b"), ids(nodes.list()));
        assertEquals(List.of("c"), ids(nodes.stale()));
    }

    /**
     * Given: a refreshed list.
     * When:  it is read many times.
     * Then:  {@link ServerAPI} was called once, by the refresh, and never by a read; before any refresh the list is
     *        empty and nothing was called.
     */
    @Test
    public void reading_makesNoServerApiCall() throws Exception {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        final RunningNodes nodes = new RunningNodes(serverAPI, clock);

        assertTrue(nodes.list().isEmpty());
        verifyNoInteractions(serverAPI);

        when(serverAPI.getAliveServers()).thenReturn(List.of(server("a", NOW)));
        nodes.refresh();
        for (int i = 0; i < 5; i++) {
            nodes.list();
            nodes.stale();
        }

        verify(serverAPI, times(1)).getAliveServers();
    }

    /**
     * Given: a refreshed list.
     * When:  the registry changes and the list is refreshed again.
     * Then:  the new list replaces the old one entirely.
     */
    @Test
    public void refresh_replacesTheList() throws Exception {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.getAliveServers()).thenReturn(List.of(server("a", NOW), server("b", NOW)));
        final RunningNodes nodes = new RunningNodes(serverAPI, clock);
        nodes.refresh();

        when(serverAPI.getAliveServers()).thenReturn(List.of(server("c", NOW)));
        nodes.refresh();

        assertEquals(List.of("c"), ids(nodes.list()));
    }

    private static Server server(final String id, final Instant heartbeat) {
        return Server.builder().withServerId(id).withName("node-" + id).withLastHeartBeat(heartbeat.toEpochMilli())
                .build();
    }

    private static List<String> ids(final List<Server> servers) {
        return servers.stream().map(Server::getServerId).collect(Collectors.toList());
    }
}
