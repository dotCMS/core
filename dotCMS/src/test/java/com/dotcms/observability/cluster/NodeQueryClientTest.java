package com.dotcms.observability.cluster;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.cluster.bean.Server;
import com.dotcms.cluster.business.ServerAPI;
import com.dotcms.observability.NodeIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link NodeQueryClient}, which asks every running node one query in parallel: the local node answers
 * in-process, a node that passes the per-node deadline or refuses the connection is not answering, and any other
 * failure is failed. The other nodes are stub HTTP servers on this
 * machine.
 */
public class NodeQueryClientTest {

    private static final Duration PER_NODE = Duration.ofMillis(700);
    private static final long REPLY_LIMIT = 1024 * 1024;

    private final List<HttpServer> stubs = new ArrayList<>();
    private final Map<String, Integer> ports = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> headersSeen = new ConcurrentHashMap<>();
    private final Map<String, String> querySeen = new ConcurrentHashMap<>();
    private final NodeCallTokens tokens = new NodeCallTokens(() -> "secret".getBytes(StandardCharsets.UTF_8),
            Clock.systemUTC());
    private final NodeIdentity self = mock(NodeIdentity.class);

    @Before
    public void setUp() {
        when(self.serverId()).thenReturn("self");
        when(self.name()).thenReturn("node-self");
    }

    @After
    public void tearDown() {
        stubs.forEach(stub -> stub.stop(0));
    }

    /**
     * Given: a fast node, a node slower than the per-node deadline, a node that refuses connections and a node that
     *        answers 500.
     * When:  every node is asked.
     * Then:  the local node and the fast node answered, the slow and refusing nodes are not answering, the 500 is
     *        failed, and the whole call returned soon after the one deadline.
     */
    @Test
    public void askAll_marksEachNodeByHowItAnswered() throws Exception {
        stub("fast", 200, 0, "{\"value\":42}");
        stub("slow", 200, 5_000, "{\"value\":1}");
        stub("broken", 500, 0, "{}");
        ports.put("refusing", closedPort());
        final NodeQueryClient client = client(List.of(server("self"), server("fast"), server("slow"),
                server("refusing"), server("broken")));

        final long started = System.nanoTime();
        final List<NodeReply> replies = client.askAll("metrics", id -> Map.of(), "dotcms.org.1",
                () -> Map.of("value", 7), JsonNode.class);
        final Duration took = Duration.ofNanos(System.nanoTime() - started);

        final Map<String, NodeAnswer> answers = replies.stream()
                .collect(Collectors.toMap(NodeReply::serverId, NodeReply::answer));
        assertEquals(NodeAnswer.ANSWERED, answers.get("self"));
        assertEquals(NodeAnswer.ANSWERED, answers.get("fast"));
        assertEquals(NodeAnswer.NOT_ANSWERING, answers.get("slow"));
        assertEquals(NodeAnswer.NOT_ANSWERING, answers.get("refusing"));
        assertEquals(NodeAnswer.FAILED, answers.get("broken"));
        assertTrue("took " + took, took.compareTo(PER_NODE.plusSeconds(1)) < 0);

        final NodeReply local = reply(replies, "self");
        assertTrue(local.self());
        assertEquals(7, local.body(JsonNode.class).get("value").asInt());
        assertEquals(42, reply(replies, "fast").body(JsonNode.class).get("value").asInt());
        assertNull(reply(replies, "slow").body(JsonNode.class));
        assertEquals("self", replies.get(0).serverId());
    }

    /**
     * Given: a node that answers.
     * When:  it is asked with parameters.
     * Then:  the call goes to the internal endpoint with the parameters, carries a node-call token in its own header
     *        and nothing in Authorization, and the token is valid only for that node and that query.
     */
    @Test
    public void askAll_sendsATokenForThatNodeAndQueryInItsOwnHeader() throws Exception {
        stub("fast", 200, 0, "{}");
        final NodeQueryClient client = client(List.of(server("self"), server("fast")));

        client.askAll("logs", id -> Map.of("level", "WARN"), "dotcms.org.1", Map::of, JsonNode.class);

        final Map<String, String> headers = headersSeen.get("fast");
        assertNull(headers.get("authorization"));
        assertEquals("level=WARN", querySeen.get("fast"));
        final String token = headers.get("x-dotcms-node-call");
        assertEquals(Optional.empty(), tokens.verify(token, "other", "logs"));
        assertEquals(Optional.of("dotcms.org.1"), tokens.verify(token, "fast", "logs"));
    }

    /**
     * Given: two running nodes.
     * When:  one is asked by id, and then an id that is not running.
     * Then:  only that node is called, and the unknown id gives nothing.
     */
    @Test
    public void askOne_callsOnlyThatNode() throws Exception {
        stub("fast", 200, 0, "{\"value\":42}");
        stub("other", 200, 0, "{\"value\":1}");
        final NodeQueryClient client = client(List.of(server("self"), server("fast"), server("other")));

        final Optional<NodeReply> reply = client.askOne("fast", "metrics", Map.of(), "dotcms.org.1", Map::of);

        assertEquals(NodeAnswer.ANSWERED, reply.orElseThrow().answer());
        assertTrue(headersSeen.containsKey("fast"));
        assertTrue(!headersSeen.containsKey("other"));
        assertEquals(Optional.empty(), client.askOne("gone", "metrics", Map.of(), "dotcms.org.1", Map::of));
    }

    /**
     * Given: the running-node list does not hold this node, as before its first refresh.
     * When:  every node is asked.
     * Then:  this node still answers, first.
     */
    @Test
    public void askAll_alwaysIncludesThisNode() throws Exception {
        final NodeQueryClient client = client(List.of());

        final List<NodeReply> replies = client.askAll("metrics", id -> Map.of(), "dotcms.org.1",
                () -> Map.of("v", 1), JsonNode.class);

        assertEquals(1, replies.size());
        assertEquals("self", replies.get(0).serverId());
        assertEquals("node-self", replies.get(0).name());
    }

    /**
     * Given: the address template and servers with IPv4 and IPv6 addresses.
     * When:  their addresses are built.
     * Then:  the address is put in the template, an IPv6 one in brackets.
     */
    @Test
    public void address_fillsTheTemplate() {
        assertEquals(URI.create("http://10.0.0.5:8080"),
                NodeQueryClient.address("http://{ipAddress}:8080", Server.builder().withIpAddress("10.0.0.5").build()));
        assertEquals(URI.create("https://[fd00::5]:8443"),
                NodeQueryClient.address("https://{ipAddress}:8443", Server.builder().withIpAddress("fd00::5").build()));
    }

    /**
     * Given: a node that sends its response headers at once and then stalls before the body.
     * When:  it is asked.
     * Then:  it is not answering once the per-node deadline has passed.
     */
    @Test
    public void askOne_boundsTheBodyByThePerNodeDeadline() throws Exception {
        stubStallingBody("stalled");
        final NodeQueryClient client = client(List.of(server("self"), server("stalled")));

        final long started = System.nanoTime();
        final NodeReply reply = client.askOne("stalled", "metrics", Map.of(), "dotcms.org.1", Map::of).orElseThrow();
        final Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertEquals(NodeAnswer.NOT_ANSWERING, reply.answer());
        assertTrue("took " + took, took.compareTo(Duration.ofSeconds(3)) < 0);
    }

    /**
     * Given: a JVM whose default proxy selector names a proxy that is not there.
     * When:  a node is asked.
     * Then:  the call goes straight to the node and is answered.
     */
    @Test
    public void askOne_doesNotGoThroughAProxy() throws Exception {
        stub("fast", 200, 0, "{}");
        final ProxySelector before = ProxySelector.getDefault();
        ProxySelector.setDefault(ProxySelector.of(new InetSocketAddress("127.0.0.1", closedPort())));
        try {
            final NodeQueryClient client = client(List.of(server("self"), server("fast")));

            assertEquals(NodeAnswer.ANSWERED,
                    client.askOne("fast", "metrics", Map.of(), "dotcms.org.1", Map::of).orElseThrow().answer());
        } finally {
            ProxySelector.setDefault(before);
        }
    }

    /**
     * Given: a node whose address cannot be built, asked on several polls, then built, then failing again.
     * When:  it is asked each time.
     * Then:  a warning is written when it starts failing, not on every poll.
     */
    @Test
    public void askOne_warnsOnceWhileACallCannotBePrepared() throws Exception {
        stub("fast", 200, 0, "{}");
        final AtomicBoolean broken = new AtomicBoolean(true);
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.getAliveServers()).thenReturn(List.of(server("self"), server("fast")));
        final RunningNodes nodes = new RunningNodes(serverAPI, Clock.systemUTC());
        nodes.refresh();
        final NodeQueryClient client = new NodeQueryClient(nodes, self, tokens,
                server -> URI.create(broken.get() ? "no scheme" : "http://127.0.0.1:" + ports.get("fast")),
                PER_NODE, REPLY_LIMIT);
        final List<String> warnings = warningsOf(() -> {
            for (final boolean fails : new boolean[] {true, true, true, false, true, true}) {
                broken.set(fails);
                client.askOne("fast", "metrics", Map.of(), "dotcms.org.1", Map::of);
            }
        });

        assertEquals(warnings.toString(), 2, warnings.size());
    }

    /**
     * Given: a node that answers, asked with a type to read the answer as, and a client with a small reply limit.
     * When:  every node is asked.
     * Then:  the answer is read straight into that type, and an answer over the limit is failed.
     */
    @Test
    public void askAll_readsTheTypeAskedForAndRefusesAnOversizedReply() throws Exception {
        stub("fast", 200, 0, "{\"value\":42}");
        stub("big", 200, 0, "{\"value\":\"" + "x".repeat(2_000) + "\"}");
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.getAliveServers()).thenReturn(List.of(server("fast"), server("big")));
        final RunningNodes nodes = new RunningNodes(serverAPI, Clock.systemUTC());
        nodes.refresh();
        final NodeQueryClient client = new NodeQueryClient(nodes, self, tokens,
                server -> URI.create("http://127.0.0.1:" + ports.get(server.getServerId())), PER_NODE, 1_000);

        final List<NodeReply> replies = new ArrayList<>();
        final List<String> warnings = warningsOf(() -> {
            for (int i = 0; i < 2; i++) {
                replies.clear();
                replies.addAll(client.askAll("logs", id -> Map.of(), "dotcms.org.1", () -> new Value(1),
                        Value.class));
            }
        });

        assertEquals(warnings.toString(), 1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("1000 bytes"));

        assertEquals(new Value(42), reply(replies, "fast").body(Value.class));
        assertEquals(NodeAnswer.FAILED, reply(replies, "big").answer());
    }

    /** A typed answer of the stub nodes. */
    record Value(int value) {
    }

    /**
     * Given: the log buffer's memory setting small, at its default and raised far above it.
     * When:  the reply limit is worked out.
     * Then:  it is 128 MiB, or three times the buffer when that is more.
     */
    @Test
    public void maxReplyBytes_followsTheBufferSetting() {
        assertEquals(128L * 1024 * 1024, NodeQueryClient.maxReplyBytes(16L * 1024 * 1024));
        assertEquals(144L * 1024 * 1024, NodeQueryClient.maxReplyBytes(48L * 1024 * 1024));
        assertEquals(3 * 512L * 1024 * 1024, NodeQueryClient.maxReplyBytes(512L * 1024 * 1024));
    }

    /** Runs the calls and returns the warnings the client wrote meanwhile. */
    private static List<String> warningsOf(final Runnable calls) {
        final List<String> warnings = new CopyOnWriteArrayList<>();
        final org.apache.logging.log4j.core.Logger logger =
                (org.apache.logging.log4j.core.Logger) LogManager.getLogger(NodeQueryClient.class);
        final AbstractAppender appender = new AbstractAppender("warnings", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel() == Level.WARN) {
                    warnings.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        final Level before = logger.getLevel();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        try {
            calls.run();
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(before);
        }
        return warnings;
    }

    private void stubStallingBody(final String id) throws IOException {
        final HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        stub.createContext("/api/v1/observability/_node/", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().flush();
            try {
                Thread.sleep(5_000);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        stub.start();
        stubs.add(stub);
        ports.put(id, stub.getAddress().getPort());
    }

    private NodeQueryClient client(final List<Server> running) throws Exception {
        final ServerAPI serverAPI = mock(ServerAPI.class);
        when(serverAPI.getAliveServers()).thenReturn(running);
        final RunningNodes nodes = new RunningNodes(serverAPI, Clock.systemUTC());
        nodes.refresh();
        return new NodeQueryClient(nodes, self, tokens,
                server -> URI.create("http://127.0.0.1:" + ports.get(server.getServerId())), PER_NODE, REPLY_LIMIT);
    }

    private void stub(final String id, final int status, final long delayMs, final String body) throws IOException {
        final HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        stub.createContext("/api/v1/observability/_node/", exchange -> {
            headersSeen.put(id, exchange.getRequestHeaders().entrySet().stream().collect(Collectors.toMap(
                    e -> e.getKey().toLowerCase(), e -> e.getValue().get(0))));
            final String query = exchange.getRequestURI().getRawQuery();
            querySeen.put(id, query == null ? "" : query);
            try {
                Thread.sleep(delayMs);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            } catch (final IOException ignored) {
                // the client gave up on a slow stub
            }
        });
        stub.start();
        stubs.add(stub);
        ports.put(id, stub.getAddress().getPort());
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Server server(final String id) {
        return Server.builder().withServerId(id).withName("node-" + id).withIpAddress("127.0.0.1")
                .withLastHeartBeat(Instant.now().toEpochMilli()).build();
    }

    private static NodeReply reply(final List<NodeReply> replies, final String id) {
        return replies.stream().filter(r -> r.serverId().equals(id)).findFirst().orElseThrow();
    }
}
