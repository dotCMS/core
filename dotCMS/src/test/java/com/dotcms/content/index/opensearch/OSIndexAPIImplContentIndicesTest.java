package com.dotcms.content.index.opensearch;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.indices.GetIndexRequest;
import org.opensearch.client.opensearch.indices.GetIndexResponse;
import org.opensearch.client.opensearch.indices.IndexState;
import org.opensearch.client.opensearch.indices.OpenSearchIndicesClient;

/**
 * The content index list of the Maintenance portlet comes from
 * {@link OSIndexAPIImpl#getIndices(boolean, boolean)} once OpenSearch serves the index list
 * (Phase 3). Every index of this install shares the cluster prefix, Site Search ones included, so
 * the list must keep only the content ({@code working_*} / {@code live_*}) indices, as
 * {@code ESIndexAPI.getIndices} does. Otherwise a Site Search index shows up as an inactive
 * content index and can be deleted from the wrong portlet (issue #38731).
 */
public class OSIndexAPIImplContentIndicesTest {

    private static final String PREFIX = "cluster_test.";

    private static final String WORKING = "working_20261203154712.os";
    private static final String LIVE = "live_20261203154712.os";
    private static final String SITE_SEARCH =
            "sitesearch_20261201120000_6f1c2a4e-1b7d-4c55-9a51-0e2d3c4b5a69.os";

    /**
     * Builds the API over a client whose index lookup answers with the given names (cluster
     * prefix included), whatever the request asks for.
     */
    private static OSIndexAPIImpl apiOverClusterWith(final String... indexNames) throws Exception {
        final Map<String, IndexState> result = new LinkedHashMap<>();
        for (final String name : indexNames) {
            result.put(PREFIX + name, mock(IndexState.class));
        }
        final GetIndexResponse response = mock(GetIndexResponse.class);
        when(response.result()).thenReturn(result);

        final OpenSearchIndicesClient indices = mock(OpenSearchIndicesClient.class);
        when(indices.get(any(GetIndexRequest.class))).thenReturn(response);
        final OpenSearchClient client = mock(OpenSearchClient.class);
        when(client.indices()).thenReturn(indices);

        final OSClientProvider provider = mock(OSClientProvider.class);
        when(provider.getClient()).thenReturn(client);
        final OSIndexAPIImpl api = spy(new OSIndexAPIImpl(provider));
        doReturn(PREFIX).when(api).getClusterPrefix();
        return api;
    }

    /**
     * Given : an OpenSearch cluster holding a working, a live and a Site Search index.
     * When  : the open content indices are listed.
     * Then  : only the working and live indices come back.
     */
    @Test
    public void testGetIndices_WhenClusterHoldsSiteSearchIndex_ShouldListOnlyContentIndices()
            throws Exception {
        final OSIndexAPIImpl api = apiOverClusterWith(WORKING, LIVE, SITE_SEARCH);

        final List<String> listed = api.getIndices(true, false);

        assertEquals(Set.of(WORKING, LIVE), new TreeSet<>(listed));
        assertEquals("no index may be listed twice", 2, listed.size());
    }

    /**
     * Given : an OpenSearch cluster whose closed indices are a working and a Site Search index.
     * When  : the closed content indices are listed.
     * Then  : only the working index comes back.
     */
    @Test
    public void testGetClosedIndexes_WhenSiteSearchIndexIsClosed_ShouldListOnlyContentIndices()
            throws Exception {
        final OSIndexAPIImpl api = apiOverClusterWith(WORKING, SITE_SEARCH);

        assertEquals(List.of(WORKING), api.getClosedIndexes());
    }
}
