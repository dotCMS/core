package com.dotcms.observability;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotmarketing.exception.DotDataException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

/**
 * The identity of the node that answered, which every portlet view names (FR-004). It is read
 * from the server registry once and then held, so answering a request costs no database call.
 */
public class NodeIdentityTest {

    /**
     * Given Scenario: the server registry knows this node's id and name.
     * Expected Result: both are reported, and the registry is read only once however often
     * they are asked for.
     */
    @Test
    public void testIdentity_WhenAskedRepeatedly_ShouldReadRegistryOnce() throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4")).thenReturn(
                Server.builder().withServerId("a1b2c3d4").withName("dotcms-node-1").build());
        final NodeIdentity identity = new NodeIdentity(serverAPI);

        for (int i = 0; i < 3; i++) {
            assertEquals("a1b2c3d4", identity.serverId());
            assertEquals("dotcms-node-1", identity.name());
        }

        verify(serverAPI, times(1)).readServerId();
        verify(serverAPI, times(1)).getServer("a1b2c3d4");
    }

    /**
     * Given Scenario: the node's registry row has no name but has a host.
     * Expected Result: the host is used as the name.
     */
    @Test
    public void testName_WhenNoNameInRegistry_ShouldUseHost() throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4")).thenReturn(
                Server.builder().withServerId("a1b2c3d4").withHost("node-host-1").build());

        assertEquals("node-host-1", new NodeIdentity(serverAPI).name());
    }

    /**
     * Given Scenario: the node's registry row has neither a name nor a host.
     * Expected Result: the server id is used as the name, so the node is always named.
     */
    @Test
    public void testName_WhenNoNameOrHost_ShouldUseServerId() throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4")).thenReturn(
                Server.builder().withServerId("a1b2c3d4").build());

        assertEquals("a1b2c3d4", new NodeIdentity(serverAPI).name());
    }

    /**
     * Given Scenario: reading the node's registry row fails.
     * Expected Result: the server id is used as the name and no error reaches the caller.
     */
    @Test
    public void testName_WhenRegistryReadFails_ShouldUseServerId() throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4")).thenThrow(new DotDataException("database unavailable"));

        assertEquals("a1b2c3d4", new NodeIdentity(serverAPI).name());
    }

    /**
     * Given Scenario: reading the node's registry row fails once and then works again.
     * Expected Result: the server id is the name until the next attempt, which is made no sooner
     * than a minute later, so a failing registry is read at most once a minute; once the registry
     * answers, its name is used and held, and the registry is not read again.
     */
    @Test
    public void testName_WhenRegistryRecovers_ShouldUseItsNameAfterTheNextAttempt()
            throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4"))
                .thenThrow(new DotDataException("database unavailable"))
                .thenReturn(Server.builder().withServerId("a1b2c3d4").withName("dotcms-node-1").build());
        final AtomicLong nanos = new AtomicLong();
        final NodeIdentity identity = new NodeIdentity(serverAPI, nanos::get);

        assertEquals("a1b2c3d4", identity.name());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(59));
        assertEquals("a1b2c3d4", identity.name());
        verify(serverAPI, times(1)).getServer("a1b2c3d4");

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertEquals("dotcms-node-1", identity.name());
        nanos.addAndGet(TimeUnit.MINUTES.toNanos(5));
        assertEquals("dotcms-node-1", identity.name());
        assertEquals("a1b2c3d4", identity.serverId());

        verify(serverAPI, times(2)).getServer("a1b2c3d4");
        verify(serverAPI, times(1)).readServerId();
    }

    /**
     * Given Scenario: the registry read finds no row for this node, which is also what the
     * registry returns when its database query fails, and a later read finds the row.
     * Expected Result: the missing row is treated like a failed read: the server id is the name
     * until the next attempt, made no sooner than a minute later, and the name found then is
     * used and held.
     */
    @Test
    public void testName_WhenRegistryHasNoRow_ShouldReadAgainLikeAFailedRead()
            throws DotDataException {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.readServerId()).thenReturn("a1b2c3d4");
        when(serverAPI.getServer("a1b2c3d4"))
                .thenReturn(null)
                .thenReturn(Server.builder().withServerId("a1b2c3d4").withName("dotcms-node-1").build());
        final AtomicLong nanos = new AtomicLong();
        final NodeIdentity identity = new NodeIdentity(serverAPI, nanos::get);

        assertEquals("a1b2c3d4", identity.name());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(59));
        assertEquals("a1b2c3d4", identity.name());
        verify(serverAPI, times(1)).getServer("a1b2c3d4");

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertEquals("dotcms-node-1", identity.name());
        nanos.addAndGet(TimeUnit.MINUTES.toNanos(5));
        assertEquals("dotcms-node-1", identity.name());

        verify(serverAPI, times(2)).getServer("a1b2c3d4");
    }
}
