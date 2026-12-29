package com.dotcms.observability;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import io.vavr.Lazy;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The identity of this node, as every observability answer names it: the server id and a readable name. Both are
 * read from the server registry the first time they are asked for and then held, so answering a request costs no
 * database call. When reading the registry fails or finds no entry for this node, the server id stands in as the
 * name and the registry is read again on a later request, at most once a minute.
 */
public class NodeIdentity {

    private static final Lazy<NodeIdentity> INSTANCE = Lazy.of(() -> new NodeIdentity(APILocator.getServerAPI()));

    /** How long to wait after a failed registry read before reading it again. */
    private static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final ServerAPI serverAPI;
    private final LongSupplier nanoClock;
    private final Lazy<String> serverId;
    /** The name read from the registry; null until a read succeeds. */
    private volatile String resolvedName;
    /** When a registry read may next be attempted, on {@link #nanoClock}'s scale. */
    private long nextAttemptNanos;
    /** Whether a registry read has been attempted yet. */
    private boolean attempted;

    /**
     * Creates an identity that reads the given server registry on first use.
     *
     * @param serverAPI the server registry
     */
    public NodeIdentity(final ServerAPI serverAPI) {
        this(serverAPI, System::nanoTime);
    }

    /**
     * Creates an identity that reads the given server registry on first use, timing retries with the given clock.
     *
     * @param serverAPI the server registry
     * @param nanoClock a monotonic clock in nanoseconds
     */
    @VisibleForTesting
    NodeIdentity(final ServerAPI serverAPI, final LongSupplier nanoClock) {
        this.serverAPI = serverAPI;
        this.nanoClock = nanoClock;
        this.serverId = Lazy.of(serverAPI::readServerId);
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
        return serverId.get();
    }

    /**
     * Returns this node's readable name: the name in the server registry, else its host, else the server id.
     *
     * @return the node name, never empty
     */
    public String name() {
        final String known = resolvedName;
        return known != null ? known : resolveName();
    }

    /**
     * Reads the registry when no read has been attempted yet or the last failed read is at least a minute old, and
     * holds the result once a read succeeds. Until then the server id is the name.
     *
     * @return the node name, never empty
     */
    private synchronized String resolveName() {
        if (resolvedName != null) {
            return resolvedName;
        }
        final long now = nanoClock.getAsLong();
        if (attempted && now - nextAttemptNanos < 0) {
            return serverId();
        }
        attempted = true;
        final Optional<String> read = read();
        if (read.isPresent()) {
            resolvedName = read.get();
            return resolvedName;
        }
        nextAttemptNanos = now + RETRY_NANOS;
        return serverId();
    }

    /**
     * Reads this node's registry entry. A missing entry counts as a failed read, because the registry also answers
     * with no entry when its database query fails.
     *
     * @return the name, else the host, else the server id; empty when the read failed or found no entry
     */
    private Optional<String> read() {
        final String id = serverId();
        try {
            final Server server = serverAPI.getServer(id);
            if (server == null) {
                return Optional.empty();
            }
            if (UtilMethods.isSet(server.getName())) {
                return Optional.of(server.getName());
            }
            if (UtilMethods.isSet(server.getHost())) {
                return Optional.of(server.getHost());
            }
            return Optional.of(id);
        } catch (final Exception e) {
            Logger.debug(NodeIdentity.class, () -> "Could not read this node's registry entry: " + e.getMessage());
            return Optional.empty();
        }
    }
}
