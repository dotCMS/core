package com.dotcms.observability;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import io.vavr.Lazy;

/**
 * The identity of this node, as every observability answer names it: the server id and a readable name. Both are
 * read from the server registry the first time they are asked for and then held, so answering a request costs no
 * database call.
 */
public class NodeIdentity {

    private static final Lazy<NodeIdentity> INSTANCE = Lazy.of(() -> new NodeIdentity(APILocator.getServerAPI()));

    private final Lazy<Resolved> resolved;

    /**
     * Creates an identity that reads the given server registry once, on first use.
     *
     * @param serverAPI the server registry
     */
    public NodeIdentity(final ServerAPI serverAPI) {
        this.resolved = Lazy.of(() -> resolve(serverAPI));
    }

    /**
     * Returns the identity of this node, shared by every caller.
     *
     * @return the node identity
     */
    public static NodeIdentity getInstance() {
        return INSTANCE.get();
    }

    /**
     * Returns this node's server id.
     *
     * @return the server id
     */
    public String serverId() {
        return resolved.get().serverId();
    }

    /**
     * Returns this node's readable name: the name in the server registry, else its host, else the server id.
     *
     * @return the node name, never empty
     */
    public String name() {
        return resolved.get().name();
    }

    private static Resolved resolve(final ServerAPI serverAPI) {
        final String serverId = serverAPI.readServerId();
        try {
            final Server server = serverAPI.getServer(serverId);
            if (server != null && UtilMethods.isSet(server.getName())) {
                return new Resolved(serverId, server.getName());
            }
            if (server != null && UtilMethods.isSet(server.getHost())) {
                return new Resolved(serverId, server.getHost());
            }
        } catch (final Exception e) {
            Logger.debug(NodeIdentity.class, () -> "Could not read this node's registry entry: " + e.getMessage());
        }
        return new Resolved(serverId, serverId);
    }

    private record Resolved(String serverId, String name) {
    }
}
