package com.dotcms.rest.api.v1.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.elasticsearch.business.ContentletIndexAPI;
import com.dotcms.content.index.IndexAPI;
import com.dotcms.content.index.domain.ClusterStats;
import com.dotcms.content.index.domain.NodeStats;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotmarketing.business.APILocator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Tests {@code GET /api/v1/esindex/cluster} ({@link ESIndexResource#getClusterStats}).
 *
 * <p>The endpoint answers one flat object: {@code clusterName} plus the stats of one node. Up to
 * now it wrote every node's stats under the same keys, which made the response map throw on the
 * second node, so any cluster of two or more nodes got an error instead of an answer (#38999).
 * These tests pin the response shape, which must not change, and the node it reports.</p>
 */
class ESIndexResourceClusterStatsTest {

    /**
     * Given a cluster of two nodes, the endpoint answers instead of failing, and the flat keys
     * hold the master node's stats even when the master is not the first node listed.
     */
    @Test
    void testGetClusterStats_WhenTwoNodes_ShouldReportTheMasterNode() {
        final NodeStats replica = node("node-b", false, 1_200L, "1gb");
        final NodeStats master = node("node-a", true, 3_400L, "2gb");

        final Map<String, Object> entity = callEndpoint(cluster(replica, master));

        assertEquals(expectedEntity(master), entity);
    }

    /**
     * Given a cluster of a single node, the response is exactly what the endpoint answered
     * before the fix: the same seven keys with the same values.
     */
    @Test
    void testGetClusterStats_WhenOneNode_ShouldKeepTheSameResponse() {
        final NodeStats only = node("node-a", true, 5_600L, "1gb");

        final Map<String, Object> entity = callEndpoint(cluster(only));

        assertEquals(expectedEntity(only), entity);
    }

    /**
     * Given several nodes and none flagged as master (a stats call can come back without the
     * flag), the endpoint still answers, reporting the first node listed.
     */
    @Test
    void testGetClusterStats_WhenNoNodeIsMaster_ShouldReportTheFirstNode() {
        final NodeStats first = node("node-a", false, 10L, "1kb");
        final NodeStats second = node("node-b", false, 20L, "2kb");

        final Map<String, Object> entity = callEndpoint(cluster(first, second));

        assertEquals(expectedEntity(first), entity);
    }

    /**
     * Given no node stats at all, only the cluster name is reported, as before.
     */
    @Test
    void testGetClusterStats_WhenNoNodes_ShouldReportOnlyTheClusterName() {
        final Map<String, Object> entity = callEndpoint(cluster());

        assertEquals(Map.of("clusterName", "test-cluster"), entity);
    }

    /**
     * Calls the endpoint with authentication stubbed out and {@link APILocator} answering the
     * given cluster stats, and returns the entity of the response.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> callEndpoint(final ClusterStats stats) {
        final IndexAPI indexAPI = mock(IndexAPI.class);
        when(indexAPI.getClusterStats()).thenReturn(stats);

        try (MockedStatic<APILocator> api = Mockito.mockStatic(APILocator.class)) {
            api.when(APILocator::getESIndexAPI).thenReturn(indexAPI);
            api.when(APILocator::getContentletIndexAPI).thenReturn(mock(ContentletIndexAPI.class));

            final ESIndexResource resource =
                    new ESIndexResource(indexAPI, null, null, null, null) {
                        @Override
                        protected InitDataObject auth(final HttpServletRequest request,
                                final HttpServletResponse response) {
                            return mock(InitDataObject.class);
                        }
                    };

            final Response response = resource.getClusterStats(
                    mock(HttpServletRequest.class), mock(HttpServletResponse.class));

            assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
            return (Map<String, Object>) ((ResponseEntityView<?>) response.getEntity()).getEntity();
        }
    }

    /**
     * The response the endpoint is expected to answer when it reports the given node.
     */
    private static Map<String, Object> expectedEntity(final NodeStats node) {
        final Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("clusterName", "test-cluster");
        expected.put("name", node.name());
        expected.put("master", node.master());
        expected.put("host", node.host());
        expected.put("address", node.transportAddress());
        expected.put("size", node.size());
        expected.put("count", node.docCount());
        return expected;
    }

    private static ClusterStats cluster(final NodeStats... nodes) {
        return ClusterStats.builder().clusterName("test-cluster").nodeStats(List.of(nodes)).build();
    }

    private static NodeStats node(final String name, final boolean master, final long docCount,
            final String size) {
        return NodeStats.builder()
                .name(name)
                .host(name + ".local")
                .transportAddress("10.0.0." + name.length() + ":9300")
                .master(master)
                .docCount(docCount)
                .sizeRaw(docCount * 10)
                .size(size)
                .build();
    }
}
