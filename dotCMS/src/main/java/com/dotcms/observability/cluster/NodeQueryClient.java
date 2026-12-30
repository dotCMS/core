package com.dotcms.observability.cluster;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.cluster.bean.Server;
import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.logviewer.LogEntryBuffer;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.io.ByteStreams;
import com.google.common.io.CountingInputStream;
import io.vavr.Lazy;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Asks running nodes one query each, in parallel, over HTTP between nodes on the application port, at
 * {@code GET <address>/api/v1/observability/_node/<query>}. This node answers in-process. Each call carries a
 * node-call token for that node and query and has a 5-second deadline for the whole call, its answer's body
 * included; the calls run together, so 5 seconds bound them all. A reply over 128 MiB, or three times this node's
 * log buffer when that is more, is failed, and no proxy is used. A node that passes its deadline or refuses the
 * connection is {@link NodeAnswer#NOT_ANSWERING}, any other failure {@link NodeAnswer#FAILED}. The nodes come from
 * {@link RunningNodes}, so finding them makes no database call. A node's address is
 * {@code OBSERVABILITY_NODE_URL_TEMPLATE}, default {@code http://{ipAddress}:8080}, with the server's address put in.
 */
public class NodeQueryClient {

    /** The property holding the address template of a node. */
    public static final String URL_TEMPLATE_PROPERTY = "OBSERVABILITY_NODE_URL_TEMPLATE";
    static final String DEFAULT_URL_TEMPLATE = "http://{ipAddress}:8080";
    private static final String PATH = "/api/v1/observability/_node/";

    /** How long one node is waited for. */
    public static final Duration PER_NODE_DEADLINE = Duration.ofSeconds(5);
    /** The least the reply limit is, well above a full log buffer of the default 48 MiB written as JSON. */
    private static final long MIN_REPLY_BYTES = 128L * 1024 * 1024;

    /**
     * Returns the most bytes read of one node's reply: three times the log buffer, room for every held entry written
     * as JSON, and never under 128 MiB. Nodes are expected to be configured alike.
     *
     * @param bufferBytes the most memory the log buffer holds
     * @return the limit in bytes
     */
    static long maxReplyBytes(final long bufferBytes) {
        return Math.max(MIN_REPLY_BYTES, 3 * bufferBytes);
    }

    private static final Lazy<NodeQueryClient> INSTANCE = Lazy.of(
            () -> new NodeQueryClient(CDIUtils.getBeanThrows(RunningNodes.class)));

    private final RunningNodes runningNodes;
    private final NodeIdentity identity;
    private final NodeCallTokens tokens;
    private final Function<Server, URI> address;
    private final Duration perNode;
    private final long maxReplyBytes;
    private final HttpClient http;
    /** The nodes whose call cannot be prepared, so that is warned about when it starts rather than on every poll. */
    private final Set<String> unprepared = ConcurrentHashMap.newKeySet();
    /** The nodes whose reply is over the limit, warned about the same way. */
    private final Set<String> oversized = ConcurrentHashMap.newKeySet();
    private final ObjectMapper mapper = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();

    /**
     * A node a query can be sent to.
     *
     * @param serverId the server id
     * @param name     the readable name
     * @param self     whether it is this node
     */
    public record Node(String serverId, String name, boolean self) {
    }

    /**
     * The client of this node, with the configured address template and the standard deadlines.
     *
     * @param runningNodes the running nodes
     */
    public NodeQueryClient(final RunningNodes runningNodes) {
        this(runningNodes, NodeIdentity.getInstance(), NodeCallTokens.getInstance(),
                server -> address(Config.getStringProperty(URL_TEMPLATE_PROPERTY, DEFAULT_URL_TEMPLATE), server),
                PER_NODE_DEADLINE, maxReplyBytes(LogEntryBuffer.configuredMaxBytes()));
    }

    /**
     * @param runningNodes  the running nodes
     * @param identity      this node's identity
     * @param tokens        issues the node-call tokens
     * @param address       the base address of a node
     * @param perNode       how long one node is waited for
     * @param maxReplyBytes the most bytes read of one node's reply
     */
    NodeQueryClient(final RunningNodes runningNodes, final NodeIdentity identity, final NodeCallTokens tokens,
            final Function<Server, URI> address, final Duration perNode, final long maxReplyBytes) {
        this.runningNodes = runningNodes;
        this.identity = identity;
        this.tokens = tokens;
        this.address = address;
        this.perNode = perNode;
        this.maxReplyBytes = maxReplyBytes;
        // Redirects are not followed, so a token is never sent anywhere but the node it names.
        // No proxy: these calls stay between the nodes, whatever proxy the server uses for other traffic.
        this.http = HttpClient.newBuilder().connectTimeout(perNode).followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY).build();
    }

    /**
     * Returns the client of this node, shared by every caller so its connections are reused.
     *
     * @return the shared client
     */
    public static NodeQueryClient getInstance() {
        return INSTANCE.get();
    }

    /**
     * Fills the address template with a server's address, in brackets when it is an IPv6 address.
     *
     * @param template the template, holding {@code {ipAddress}}
     * @param server   the server
     * @return the node's base address
     */
    public static URI address(final String template, final Server server) {
        final String ip = server.getIpAddress();
        return URI.create(template.replace("{ipAddress}", ip.contains(":") ? "[" + ip + "]" : ip));
    }

    /**
     * Lists the nodes a query can be sent to: this node first, then the other running nodes. Makes no call.
     *
     * @return the nodes
     */
    public List<Node> nodes() {
        final String self = identity.serverId();
        final List<Node> nodes = new ArrayList<>();
        nodes.add(new Node(self, identity.name(), true));
        for (final Server server : runningNodes.list()) {
            if (!self.equals(server.getServerId())) {
                nodes.add(new Node(server.getServerId(), name(server), false));
            }
        }
        return nodes;
    }

    /**
     * Asks every running node, this one first.
     *
     * @param query  the query name
     * @param params the query parameters for each node, by server id
     * @param userId the requesting user's id, carried in each token
     * @param local  this node's answer
     * @param bodyType the type each other node's answer is read as
     * @return one reply per node, this node first
     */
    public List<NodeReply> askAll(final String query, final Function<String, Map<String, String>> params,
            final String userId, final Supplier<Object> local, final Class<?> bodyType) {
        final List<Server> others = runningNodes.list().stream()
                .filter(server -> !identity.serverId().equals(server.getServerId()))
                .collect(Collectors.toList());
        return ask(query, params, userId, local, true, others, bodyType);
    }

    /**
     * Asks one node.
     *
     * @param serverId the node's server id
     * @param query    the query name
     * @param params   the query parameters
     * @param userId   the requesting user's id, carried in the token
     * @param local    this node's answer, used when the id is this node's
     * @return its reply, or empty when no running node has that id
     */
    public Optional<NodeReply> askOne(final String serverId, final String query, final Map<String, String> params,
            final String userId, final Supplier<Object> local) {
        if (identity.serverId().equals(serverId)) {
            return Optional.of(ask(query, id -> params, userId, local, true, List.of(), JsonNode.class).get(0));
        }
        return runningNodes.list().stream().filter(server -> server.getServerId().equals(serverId)).findFirst()
                .map(server -> ask(query, id -> params, userId, local, false, List.of(server), JsonNode.class)
                        .get(0));
    }

    private List<NodeReply> ask(final String query, final Function<String, Map<String, String>> params,
            final String userId, final Supplier<Object> local, final boolean includeSelf, final List<Server> others,
            final Class<?> bodyType) {
        // The calls start together, so one deadline holds for each node and for them all. It is enforced here
        // because the request's own timeout ends once the response headers have arrived.
        final long deadline = System.nanoTime() + perNode.toNanos();
        final List<NodeReply> replies = new ArrayList<>();
        final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();
        try {
            final List<Future<NodeReply>> pending = new ArrayList<>();
            for (final Server server : others) {
                pending.add(calls.submit(
                        () -> call(server, query, params.apply(server.getServerId()), userId, bodyType)));
            }
            if (includeSelf) {
                replies.add(answerLocally(local));
            }
            for (int i = 0; i < others.size(); i++) {
                replies.add(collect(others.get(i), pending.get(i), deadline));
            }
        } finally {
            // Calls still running past the deadline are interrupted rather than waited for.
            calls.shutdownNow();
        }
        return replies;
    }

    private NodeReply answerLocally(final Supplier<Object> local) {
        try {
            return new NodeReply(identity.serverId(), identity.name(), true, NodeAnswer.ANSWERED, local.get());
        } catch (final RuntimeException e) {
            Logger.warn(NodeQueryClient.class, "This node could not answer its own query: " + e.getMessage());
            return new NodeReply(identity.serverId(), identity.name(), true, NodeAnswer.FAILED, null);
        }
    }

    private NodeReply collect(final Server server, final Future<NodeReply> pending, final long deadline) {
        try {
            return pending.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (final TimeoutException e) {
            pending.cancel(true);
            return reply(server, NodeAnswer.NOT_ANSWERING, null);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return reply(server, NodeAnswer.NOT_ANSWERING, null);
        } catch (final ExecutionException e) {
            Logger.debug(NodeQueryClient.class, () -> "Node " + server.getServerId() + " failed: " + e.getCause());
            return reply(server, NodeAnswer.FAILED, null);
        }
    }

    private NodeReply call(final Server server, final String query, final Map<String, String> params,
            final String userId, final Class<?> bodyType) {
        final URI uri;
        final String token;
        try {
            uri = URI.create(address.apply(server) + PATH + query + queryString(params));
            token = tokens.issue(userId, server.getServerId(), query);
        } catch (final RuntimeException e) {
            if (unprepared.add(server.getServerId())) {
                Logger.warn(NodeQueryClient.class, "Could not prepare the call to node " + server.getServerId()
                        + ": " + e.getMessage() + ". Check " + URL_TEMPLATE_PROPERTY + " and the signing secret.");
            }
            return reply(server, NodeAnswer.FAILED, null);
        }
        unprepared.remove(server.getServerId());
        final HttpRequest request = HttpRequest.newBuilder(uri).timeout(perNode).header(NodeCallTokens.HEADER, token)
                .header("Accept", "application/json").GET().build();
        try {
            final HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    Logger.debug(NodeQueryClient.class, () -> "Node " + server.getServerId() + " answered "
                            + response.statusCode());
                    return reply(server, NodeAnswer.FAILED, null);
                }
                return read(server, body, bodyType);
            }
        } catch (final HttpTimeoutException | ConnectException e) {
            return reply(server, NodeAnswer.NOT_ANSWERING, null);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return reply(server, NodeAnswer.NOT_ANSWERING, null);
        } catch (final Exception e) {
            Logger.debug(NodeQueryClient.class, () -> "Node " + server.getServerId() + " failed: " + e);
            return reply(server, NodeAnswer.FAILED, null);
        }
    }

    /**
     * Reads a node's reply as the type asked for. No more than the limit is read; a longer reply is failed and
     * warned about.
     */
    private NodeReply read(final Server server, final InputStream body, final Class<?> bodyType) throws IOException {
        // One byte more than the limit, so a reply over it can be told from one that fills it.
        final CountingInputStream counted = new CountingInputStream(ByteStreams.limit(body, maxReplyBytes + 1));
        Object answer = null;
        IOException unreadable = null;
        try {
            answer = mapper.readValue(counted, bodyType);
        } catch (final IOException e) {
            unreadable = e;
        }
        if (counted.getCount() > maxReplyBytes) {
            if (oversized.add(server.getServerId())) {
                Logger.warn(NodeQueryClient.class, "The reply of node " + server.getServerId() + " is over the limit"
                        + " of " + maxReplyBytes + " bytes and is not read; the limit follows"
                        + " OBSERVABILITY_LOG_BUFFER_MAX_MB of this node.");
            }
            return reply(server, NodeAnswer.FAILED, null);
        }
        if (unreadable != null) {
            throw unreadable;
        }
        oversized.remove(server.getServerId());
        return reply(server, NodeAnswer.ANSWERED, answer);
    }

    private static String queryString(final Map<String, String> params) {
        if (params.isEmpty()) {
            return "";
        }
        return "?" + params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static NodeReply reply(final Server server, final NodeAnswer answer, final Object body) {
        return new NodeReply(server.getServerId(), name(server), false, answer, body);
    }

    /**
     * A server's readable name: its registry name, else its host, else its id.
     */
    private static String name(final Server server) {
        if (UtilMethods.isSet(server.getName())) {
            return server.getName();
        }
        return UtilMethods.isSet(server.getHost()) ? server.getHost() : server.getServerId();
    }
}
