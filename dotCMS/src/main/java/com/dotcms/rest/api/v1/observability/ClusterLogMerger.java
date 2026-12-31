package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.cluster.NodeAnswer;
import com.dotcms.observability.cluster.NodeReply;
import com.dotcms.observability.logviewer.InvalidLogFilterException;
import com.dotmarketing.util.Logger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Joins the Log viewer answers of every node into one list ordered by time, then node name, then sequence number,
 * each entry labelled with its node (FR-053, SC-014).
 */
final class ClusterLogMerger {

    private static final Comparator<ClusterLogEntryView> ORDER = Comparator
            .comparingLong(ClusterLogEntryView::timestamp)
            .thenComparing(ClusterLogEntryView::nodeName)
            .thenComparingLong(ClusterLogEntryView::seq);

    private ClusterLogMerger() {
    }

    /**
     * Merges the nodes' replies.
     *
     * @param self the node building the answer
     * @param generatedAt when the answer was built, ISO-8601
     * @param replies one reply per node, whose answered bodies are {@link LogEntriesView}s
     * @return the merged view
     */
    static ClusterLogEntriesView merge(final NodeView self, final String generatedAt, final List<NodeReply> replies) {
        final List<ClusterLogEntryView> entries = new ArrayList<>();
        final Map<String, Long> cursors = new LinkedHashMap<>();
        final List<ClusterLogEntriesView.NodeLogsView> nodes = new ArrayList<>();
        final Set<LogEntriesView.LevelNoteView> notes = new LinkedHashSet<>();
        long matched = 0;
        long skipped = 0;
        long missed = 0;
        long maxBytes = 0;
        long notHeldCount = 0;
        int held = 0;
        int maxEntries = 0;
        boolean reset = false;
        Long earliest = null;
        Long notHeldFirst = null;
        Long notHeldLast = null;
        for (final NodeReply reply : replies) {
            final LogEntriesView page = page(reply);
            if (page == null) {
                nodes.add(new ClusterLogEntriesView.NodeLogsView(reply.serverId(), reply.name(), reply.self(),
                        reply.answer() == NodeAnswer.ANSWERED ? NodeAnswer.FAILED : reply.answer(), null, null,
                        null, null, null));
                continue;
            }
            page.entries().forEach(e -> entries.add(ClusterLogEntryView.of(e, reply.serverId(), reply.name())));
            cursors.put(reply.serverId(), page.cursor());
            nodes.add(new ClusterLogEntriesView.NodeLogsView(reply.serverId(), reply.name(), reply.self(),
                    NodeAnswer.ANSWERED, page.earliestTimestamp(), page.heldEntries(), page.matched(),
                    page.capturingSince(), page.maxEntries()));
            notes.addAll(page.levelNotes());
            matched += page.matched();
            skipped += page.skipped();
            missed += page.missed();
            held += page.heldEntries();
            maxEntries += page.maxEntries();
            maxBytes += page.maxBytes();
            reset |= page.reset();
            earliest = min(earliest, page.earliestTimestamp());
            notHeldCount += page.notHeld().count();
            notHeldFirst = min(notHeldFirst, page.notHeld().first());
            notHeldLast = notHeldLast == null || page.notHeld().last() != null && page.notHeld().last() > notHeldLast
                    ? page.notHeld().last() : notHeldLast;
        }
        entries.sort(ORDER);
        return new ClusterLogEntriesView(self, generatedAt, entries, matched, skipped, missed, cursors, reset,
                earliest, held, null, maxEntries, maxBytes,
                new LogEntriesView.NotHeldView(notHeldCount, notHeldFirst, notHeldLast), List.copyOf(notes), nodes);
    }

    /**
     * Reads the {@code after} parameter of an all-nodes poll: {@code serverId:seq} pairs separated by commas.
     *
     * @param after the parameter; {@code null}, blank or {@code -1} means no node has a cursor yet
     * @return each node's cursor by server id
     * @throws InvalidLogFilterException with {@code INVALID_LOG_PAGING} when the value is malformed
     */
    static Map<String, Long> parseCursors(final String after) {
        final Map<String, Long> cursors = new LinkedHashMap<>();
        if (after == null || after.isBlank() || "-1".equals(after.trim())) {
            return cursors;
        }
        for (final String pair : after.split(",")) {
            final int colon = pair.lastIndexOf(':');
            final String serverId = colon > 0 ? pair.substring(0, colon).trim() : "";
            final Long seq = colon > 0 ? parseSeq(pair.substring(colon + 1)) : null;
            if (serverId.isEmpty() || seq == null || cursors.putIfAbsent(serverId, seq) != null) {
                throw new InvalidLogFilterException("INVALID_LOG_PAGING", "after");
            }
        }
        return cursors;
    }

    /**
     * Reads a node's answer as a Log viewer page.
     *
     * @param reply the node's reply
     * @return the page, or {@code null} when the node did not answer or its answer could not be read
     */
    private static LogEntriesView page(final NodeReply reply) {
        if (reply.answer() != NodeAnswer.ANSWERED) {
            return null;
        }
        try {
            return reply.body(LogEntriesView.class);
        } catch (final IllegalArgumentException e) {
            Logger.debug(ClusterLogMerger.class, () -> "Unreadable log answer from node " + reply.serverId());
            return null;
        }
    }

    private static Long parseSeq(final String value) {
        try {
            final long seq = Long.parseLong(value.trim());
            return seq < -1 ? null : seq;
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    private static Long min(final Long current, final Long candidate) {
        return current == null || candidate != null && candidate < current ? candidate : current;
    }
}
