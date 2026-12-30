package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.Confirmation;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Which running nodes applied a logging write.
 *
 * @param changeId     the change written
 * @param version      the version of the write
 * @param requested    the running nodes expected to confirm
 * @param confirmed    how many confirmed
 * @param complete     whether every requested node confirmed
 * @param waitedMillis how long the write waited for confirmations
 * @param nodes        one entry per node
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ConfirmationView(String changeId, long version, int requested, int confirmed, boolean complete,
        long waitedMillis, List<NodeConfirmationView> nodes) {

    /**
     * Maps a confirmation.
     *
     * @param confirmation the confirmation, or {@code null}
     * @return the view, or {@code null}
     */
    public static ConfirmationView from(final Confirmation confirmation) {
        if (confirmation == null) {
            return null;
        }
        return new ConfirmationView(confirmation.changeId(), confirmation.version(), confirmation.requested(),
                confirmation.confirmed(), confirmation.complete(), confirmation.waitedMillis(),
                confirmation.nodes().stream().map(NodeConfirmationView::from).collect(Collectors.toList()));
    }
}
