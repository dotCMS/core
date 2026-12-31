package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.cluster.NodeAnswer;
import com.dotcms.observability.cluster.NodeReply;
import com.dotcms.observability.logviewer.InvalidLogFilterException;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Tests {@link ClusterLogMerger}, which joins the Log viewer answers of every node into one list ordered by time,
 * each entry labelled with its node, and lists the nodes that did not answer (FR-053, SC-014).
 */
public class ClusterLogMergerTest {

    private static final NodeView SELF = new NodeView("a", "node-1");

    /**
     * Given: three nodes, two with entries written in the same second and one not answering; one node's answer came
     *        over HTTP as JSON.
     * When:  the answers are merged.
     * Then:  the entries are ordered by time, then node name, then sequence, each with its node; the counts are
     *        summed; the cursors name each answering node; and the silent node is listed as not answering.
     */
    @Test
    public void merge_ordersByTimeThenNodeAndListsSilentNodes() {
        final LogEntriesView first = page("a", "node-1", 100, List.of(entry(10, 1_000), entry(11, 1_002)));
        final JsonNode second = DotObjectMapperProvider.getInstance().getDefaultObjectMapper()
                .valueToTree(page("b", "node-2", 200, List.of(entry(20, 1_000), entry(21, 1_001))));

        final ClusterLogEntriesView merged = ClusterLogMerger.merge(SELF, "now", List.of(
                new NodeReply("a", "node-1", true, NodeAnswer.ANSWERED, first),
                new NodeReply("b", "node-2", false, NodeAnswer.ANSWERED, second),
                new NodeReply("c", "node-3", false, NodeAnswer.NOT_ANSWERING, null)));

        assertEquals(List.of("node-1:10", "node-2:20", "node-2:21", "node-1:11"), merged.entries().stream()
                .map(e -> e.nodeName() + ":" + e.seq()).collect(Collectors.toList()));
        assertEquals("b", merged.entries().get(1).serverId());
        assertEquals(4, merged.matched());
        assertEquals(Map.of("a", 100L, "b", 200L), merged.cursors());
        assertEquals(List.of(NodeAnswer.ANSWERED, NodeAnswer.ANSWERED, NodeAnswer.NOT_ANSWERING),
                merged.nodes().stream().map(ClusterLogEntriesView.NodeLogsView::answer).collect(Collectors.toList()));
        final ClusterLogEntriesView.NodeLogsView silent = merged.nodes().get(2);
        assertEquals("node-3", silent.name());
        assertNull(silent.matched());
        assertTrue(merged.nodes().get(0).self());
        assertEquals(SELF, merged.node());
        assertEquals(Long.valueOf(500), merged.nodes().get(0).capturingSince());
        assertNull(silent.capturingSince());
        assertFalse(merged.reset());
    }

    /**
     * Given: two nodes whose buffers hold different numbers of entries, and one that does not answer.
     * When:  the answers are merged.
     * Then:  each answering node is listed with its own capacity, the silent one with none, and the merged capacity
     *        is their sum.
     */
    @Test
    public void merge_carriesEachNodesCapacity() {
        final ClusterLogEntriesView merged = ClusterLogMerger.merge(SELF, "now", List.of(
                new NodeReply("a", "node-1", true, NodeAnswer.ANSWERED,
                        page("a", "node-1", 1, List.of(entry(1, 1_000)), 20_000)),
                new NodeReply("b", "node-2", false, NodeAnswer.ANSWERED,
                        page("b", "node-2", 1, List.of(entry(1, 1_001)), 50_000)),
                new NodeReply("c", "node-3", false, NodeAnswer.NOT_ANSWERING, null)));

        assertEquals(Integer.valueOf(20_000), merged.nodes().get(0).maxEntries());
        assertEquals(Integer.valueOf(50_000), merged.nodes().get(1).maxEntries());
        assertNull(merged.nodes().get(2).maxEntries());
        assertEquals(70_000, merged.maxEntries());
    }

    /**
     * Given: one node whose answer says it was reset, as after a restart.
     * When:  the answers are merged.
     * Then:  the merged answer is reset too, so the viewer starts over.
     */
    @Test
    public void merge_isResetWhenANodeWasReset() {
        final LogEntriesView reset = new LogEntriesView(new NodeView("b", "node-2"), "now", List.of(), 0, 0, 0, 5,
                true, null, 0, 1L, 25_000, 1L, new LogEntriesView.NotHeldView(0, null, null), List.of());

        final ClusterLogEntriesView merged = ClusterLogMerger.merge(SELF, "now",
                List.of(new NodeReply("b", "node-2", false, NodeAnswer.ANSWERED, reset)));

        assertTrue(merged.reset());
    }

    /**
     * Given: the after parameter of a poll.
     * When:  it is parsed.
     * Then:  each node's sequence number is read; nothing means no cursors; a malformed value is refused as
     *        INVALID_LOG_PAGING.
     */
    @Test
    public void parseCursors_readsEachNode() {
        assertEquals(Map.of("a", 100L, "b", 7L), ClusterLogMerger.parseCursors("a:100,b:7"));
        assertEquals(Map.of(), ClusterLogMerger.parseCursors(null));
        assertEquals(Map.of(), ClusterLogMerger.parseCursors("-1"));
        for (final String bad : List.of("a", "a:x", ":5", "a:-2", "a:1,a:2")) {
            final InvalidLogFilterException refused = assertThrows(InvalidLogFilterException.class,
                    () -> ClusterLogMerger.parseCursors(bad));
            assertEquals("INVALID_LOG_PAGING", refused.errorCode());
        }
    }

    private static LogEntriesView page(final String id, final String name, final long cursor,
            final List<LogEntryView> entries) {
        return page(id, name, cursor, entries, 25_000);
    }

    private static LogEntriesView page(final String id, final String name, final long cursor,
            final List<LogEntryView> entries, final int maxEntries) {
        return new LogEntriesView(new NodeView(id, name), "now", entries, entries.size(), 0, 0, cursor, false,
                entries.isEmpty() ? null : entries.get(0).timestamp(), entries.size(), 500L, maxEntries, 1L,
                new LogEntriesView.NotHeldView(0, null, null), List.of());
    }

    private static LogEntryView entry(final long seq, final long time) {
        return new LogEntryView(seq, time, "INFO", "com.example", "main", "message " + seq, null, false, false);
    }
}
