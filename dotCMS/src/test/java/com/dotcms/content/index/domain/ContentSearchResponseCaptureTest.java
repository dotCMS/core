package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.apache.lucene.search.TotalHits.Relation;
import org.elasticsearch.action.OriginalIndices;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.action.search.SearchResponseSections;
import org.elasticsearch.action.search.ShardSearchFailure;
import org.elasticsearch.index.shard.ShardId;
import org.elasticsearch.search.SearchShardTarget;
import org.junit.Test;

/**
 * Capture of the run status of a search (time-out, early termination, shard counts and failures)
 * into the neutral {@link ContentSearchResponse}, from both engines (#38766).
 *
 * <p>The Velocity compatibility wrapper (#38914) serves {@code $resp.timedOut},
 * {@code $resp.totalShards} and friends from this value, so it has to survive the conversion. It is
 * captured additively: the previous ways of building the record keep working and the neutral Jackson
 * shape does not change.</p>
 */
public class ContentSearchResponseCaptureTest {

    /**
     * Method to test: {@link ContentSearchResponse#from(SearchResponse)}
     * Given scenario: an Elasticsearch response from 5 shards where 3 succeeded, 1 was skipped and 1
     *          failed on node {@code node-1}; the query timed out and terminated early.
     * Expected result: {@code getRunStatus()} carries every value, and the failure keeps its index,
     *          shard, node, status and reason message.
     */
    @Test
    public void from_elasticsearch_capturesRunStatus() {
        final ShardSearchFailure failure = new ShardSearchFailure(
                new IllegalStateException("boom"),
                new SearchShardTarget("node-1", new ShardId("live_idx", "uuid", 2), null,
                        OriginalIndices.NONE));
        final SearchResponseSections sections = new SearchResponseSections(
                new org.elasticsearch.search.SearchHits(new org.elasticsearch.search.SearchHit[0],
                        new org.apache.lucene.search.TotalHits(0, Relation.EQUAL_TO), Float.NaN),
                null, null, true, Boolean.TRUE, null, 1);
        final SearchResponse esResponse = new SearchResponse(sections, null, 5, 3, 1, 15L,
                new ShardSearchFailure[]{failure}, SearchResponse.Clusters.EMPTY);

        final SearchRunStatus status = ContentSearchResponse.from(esResponse).getRunStatus();

        assertNotNull("the run status must be captured", status);
        assertTrue(status.isTimedOut());
        assertEquals(Boolean.TRUE, status.getTerminatedEarly());
        assertEquals(5, status.getTotalShards());
        assertEquals(3, status.getSuccessfulShards());
        assertEquals(Integer.valueOf(1), status.getSkippedShards());
        assertEquals(1, status.getFailedShards());
        assertEquals(1, status.getShardFailures().size());

        final ShardFailureInfo info = status.getShardFailures().get(0);
        assertEquals("live_idx", info.getIndex());
        assertEquals(2, info.getShard());
        assertEquals("node-1", info.getNode());
        assertEquals(failure.status().name(), info.getStatus());
        assertTrue("only the reason message is kept", info.getReason().contains("boom"));
    }

    /**
     * Method to test: {@link ContentSearchResponse#from(org.opensearch.client.opensearch.core.SearchResponse)}
     * Given scenario: an OpenSearch response from 2 shards, both successful, no skipped count, not
     *          timed out, and no early-termination flag.
     * Expected result: {@code getRunStatus()} carries the counts; the values OpenSearch did not
     *          return ({@code terminatedEarly}, {@code skipped}) stay absent, and the failure list is
     *          empty, never {@code null}.
     */
    @Test
    public void from_openSearch_capturesRunStatus_absentValuesStayNull() {
        final org.opensearch.client.opensearch.core.SearchResponse<Object> osResponse =
                org.opensearch.client.opensearch.core.SearchResponse.searchResponseOf(r -> r
                        .took(7L)
                        .timedOut(false)
                        .shards(s -> s.total(2).successful(2).failed(0))
                        .hits(h -> h.hits(List.of())));

        final SearchRunStatus status = ContentSearchResponse.from(osResponse).getRunStatus();

        assertNotNull("the run status must be captured", status);
        assertFalse(status.isTimedOut());
        assertNull("an early-termination flag OpenSearch did not return stays absent",
                status.getTerminatedEarly());
        assertEquals(2, status.getTotalShards());
        assertEquals(2, status.getSuccessfulShards());
        assertNull("a skipped count OpenSearch did not return stays absent", status.getSkippedShards());
        assertEquals(0, status.getFailedShards());
        assertNotNull(status.getShardFailures());
        assertTrue(status.getShardFailures().isEmpty());
    }

    /**
     * Method to test: {@link ContentSearchResponse#from(org.opensearch.client.opensearch.core.SearchResponse)}
     * Given scenario: an OpenSearch response where one shard failed on {@code node-2}.
     * Expected result: the failure keeps its index, shard, node, status and reason message.
     */
    @Test
    public void from_openSearch_capturesShardFailures() {
        final org.opensearch.client.opensearch.core.SearchResponse<Object> osResponse =
                org.opensearch.client.opensearch.core.SearchResponse.searchResponseOf(r -> r
                        .took(7L)
                        .timedOut(false)
                        .shards(s -> s.total(2).successful(1).failed(1)
                                .failures(f -> f.index("live_idx").shard(1).node("node-2")
                                        .status("INTERNAL_SERVER_ERROR")
                                        .reason(e -> e.type("illegal_state_exception").reason("boom"))))
                        .hits(h -> h.hits(List.of())));

        final ShardFailureInfo info = ContentSearchResponse.from(osResponse).getRunStatus()
                .getShardFailures().get(0);

        assertEquals("live_idx", info.getIndex());
        assertEquals(1, info.getShard());
        assertEquals("node-2", info.getNode());
        assertEquals("INTERNAL_SERVER_ERROR", info.getStatus());
        assertEquals("boom", info.getReason());
    }

    /**
     * Method to test: the previous {@link ContentSearchResponse} constructor and its builder.
     * Given scenario: code compiled before the capture builds the record the old way.
     * Expected result: it still compiles and runs, and the run status is simply absent (FR-013).
     */
    @Test
    public void previousConstructorAndBuilder_stillWork_withoutRunStatus() {
        final ContentSearchResponse viaConstructor =
                new ContentSearchResponse(SearchHits.empty(), null, 3L, Map.of(), Map.of());
        final ContentSearchResponse viaBuilder =
                ContentSearchResponse.builder().hits(SearchHits.empty()).tookMillis(3L).build();

        assertNull(viaConstructor.getRunStatus());
        assertNull(viaBuilder.getRunStatus());
        assertEquals(3L, viaConstructor.tookMillis());
    }

    /**
     * Method to test: Jackson serialization of {@link ContentSearchResponse}.
     * Given scenario: a response that carries a run status.
     * Expected result: the neutral Jackson JSON does not gain a {@code runStatus} key, so caches and
     *          REST paths that serialize the record see the same shape as before.
     */
    @Test
    public void jackson_doesNotSerializeRunStatus() throws Exception {
        final ObjectMapper mapper = DotObjectMapperProvider.createDefaultMapper();
        final ContentSearchResponse response = ContentSearchResponse.builder()
                .hits(SearchHits.empty()).tookMillis(1L)
                .runStatus(new SearchRunStatus(false, null, 1, 1, null, 0, List.of()))
                .build();

        final JsonNode root = mapper.readTree(mapper.writeValueAsString(response));

        assertFalse("runStatus must stay out of the neutral Jackson JSON", root.has("runStatus"));
    }
}
