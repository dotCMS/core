package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.cluster.NodeAnswer;
import com.dotcms.observability.cluster.NodeQueryClient;
import com.dotcms.observability.cluster.NodeReply;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.BadRequestException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Tests the all-nodes Log viewer endpoints of {@link ObservabilityLogResource}: {@code GET /logs/cluster}, which asks
 * every node for its next page from its own cursor, at most 2,000 entries each, and merges them; and
 * {@code GET /logs/download?nodes=all}, which writes every node's matching entries in time order, each with its
 * node, and names the nodes that did not answer (FR-051, FR-053).
 */
public class ObservabilityLogResourceClusterTest {

    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private final WebResource webResource = mock(WebResource.class);
    private final NodeQueryClient client = mock(NodeQueryClient.class);
    private ObservabilityLogResource resource;

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(true);
        final InitDataObject init = mock(InitDataObject.class);
        final User admin = mock(User.class);
        when(admin.getUserId()).thenReturn("dotcms.org.1");
        when(init.getUser()).thenReturn(admin);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(init);
        final NodeIdentity identity = mock(NodeIdentity.class);
        when(identity.serverId()).thenReturn("a");
        when(identity.name()).thenReturn("node-1");
        resource = new ObservabilityLogResource(webResource, client, identity);
        when(client.askAll(eq("logs"), any(), eq("dotcms.org.1"), any(), eq(LogEntriesView.class))).thenReturn(List.of(
                new NodeReply("a", "node-1", true, NodeAnswer.ANSWERED,
                        page("a", "node-1", 12, List.of(entry(11, 2_000, "on one"), entry(12, 4_000, "later")))),
                new NodeReply("b", "node-2", false, NodeAnswer.ANSWERED,
                        page("b", "node-2", 30, List.of(entry(30, 3_000, "on two")))),
                new NodeReply("c", "node-3", false, NodeAnswer.NOT_ANSWERING, null)));
    }

    @After
    public void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given: a poll that carries a cursor for node a only.
     * When:  the all-nodes list is read.
     * Then:  node a is asked from its cursor and node b from the start, both with the filter and a limit of 2,000,
     *        and the merged answer holds every answering node's entries in time order.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void getClusterLogs_asksEachNodeFromItsCursorAndMerges() {
        final Response answer = resource.getClusterLogs(request, response, "WARN", null, null, null, null, null,
                "a:10");

        assertEquals(200, answer.getStatus());
        final ClusterLogEntriesView view = ((ResponseEntityClusterLogEntriesView) answer.getEntity()).getEntity();
        assertEquals(List.of("on one", "on two", "later"),
                view.entries().stream().map(ClusterLogEntryView::message).toList());
        assertEquals(NodeAnswer.NOT_ANSWERING, view.nodes().get(2).answer());

        final ArgumentCaptor<Function<String, Map<String, String>>> params = ArgumentCaptor.forClass(Function.class);
        verify(client).askAll(eq("logs"), params.capture(), anyString(), any(), any());
        assertEquals(Map.of("level", "WARN", "after", "10", "limit", "2000"), params.getValue().apply("a"));
        assertEquals(Map.of("level", "WARN", "after", "-1", "limit", "2000"), params.getValue().apply("b"));
    }

    /**
     * Given: three nodes, one not answering.
     * When:  every node's entries are downloaded.
     * Then:  the file holds the entries of both answering nodes in time order, each naming its node, every node is
     *        asked for every matching entry, and the file ends with a line naming the node that did not answer.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void downloadLogs_allNodesMergesByTimeAndNamesSilentNodes() throws Exception {
        final Response answer = resource.downloadLogs(request, response, null, null, null, null, null, null, "all",
                "UTC");

        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ((StreamingOutput) answer.getEntity()).write(out);
        final List<String> lines = out.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(4, lines.size());
        assertTrue(lines.get(0), lines.get(0).contains(" node-1 ") && lines.get(0).endsWith("on one"));
        assertTrue(lines.get(1), lines.get(1).contains(" node-2 ") && lines.get(1).endsWith("on two"));
        assertTrue(lines.get(2), lines.get(2).endsWith("later"));
        assertTrue(lines.get(3), lines.get(3).contains("node-3") && lines.get(3).contains("did not answer"));
        assertTrue(answer.getHeaderString("Content-Disposition").contains("dotcms-log-all-nodes-"));

        final ArgumentCaptor<Function<String, Map<String, String>>> params = ArgumentCaptor.forClass(Function.class);
        verify(client).askAll(eq("logs"), params.capture(), anyString(), any(), any());
        assertEquals("all", params.getValue().apply("b").get("limit"));
    }

    /**
     * Given: a malformed cursor, and then the feature turned off.
     * When:  the all-nodes list is read.
     * Then:  the cursor is refused before any node is asked, and with the feature off the endpoint answers 404.
     */
    @Test
    public void getClusterLogs_refusesBadInputBeforeAskingAnyNode() {
        try (MockedStatic<LanguageUtil> ignored = mockStatic(LanguageUtil.class)) {
            final BadRequestException refused = assertThrows(BadRequestException.class,
                    () -> resource.getClusterLogs(request, response, null, null, null, null, null, null, "a:x"));
            final ResponseEntityView<?> body = (ResponseEntityView<?>) refused.getResponse().getEntity();
            assertEquals("INVALID_LOG_PAGING", body.getErrors().get(0).getErrorCode());
        }

        ObservabilityFeature.setEnabledForTesting(false);
        assertThrows(NotFoundException.class, () -> resource.getClusterLogs(request, response, null, null, null,
                null, null, null, null));
        verifyNoInteractions(client);
    }

    /**
     * Given: an all-nodes download that is still collecting the nodes' answers.
     * When:  a second all-nodes download is written.
     * Then:  it asks no node until the first one has finished, so one download at a time is held in memory.
     */
    @Test(timeout = 20_000)
    public void downloadLogs_allNodesRunsOneAtATime() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger asked = new AtomicInteger();
        when(client.askAll(eq("logs"), any(), eq("dotcms.org.1"), any(), any())).thenAnswer(call -> {
            asked.incrementAndGet();
            release.await();
            return List.of();
        });
        final ExecutorService downloads = Executors.newFixedThreadPool(2);
        try {
            final List<Future<?>> written = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                written.add(downloads.submit(() -> {
                    final Response answer = resource.downloadLogs(request, response, null, null, null, null, null,
                            null, "all", "UTC");
                    ((StreamingOutput) answer.getEntity()).write(new ByteArrayOutputStream());
                    return null;
                }));
            }
            Thread.sleep(500);
            assertEquals(1, asked.get());

            release.countDown();
            for (final Future<?> download : written) {
                download.get(5, TimeUnit.SECONDS);
            }
            assertEquals(2, asked.get());
        } finally {
            release.countDown();
            downloads.shutdownNow();
        }
    }

    private static LogEntriesView page(final String id, final String name, final long cursor,
            final List<LogEntryView> entries) {
        return new LogEntriesView(new NodeView(id, name), "now", entries, entries.size(), 0, 0, cursor, false,
                entries.get(0).timestamp(), entries.size(), 1L, 25_000, 1L,
                new LogEntriesView.NotHeldView(0, null, null), List.of());
    }

    private static LogEntryView entry(final long seq, final long time, final String message) {
        return new LogEntryView(seq, time, "WARN", "com.example", "main", message, null, false, false);
    }
}
