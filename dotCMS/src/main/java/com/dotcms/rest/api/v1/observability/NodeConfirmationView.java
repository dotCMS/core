package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.logging.NodeConfirmation;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Whether one node applied a logging write.
 *
 * @param serverId    the node's server id
 * @param name        the node's name
 * @param self        whether it is the node that answered the request
 * @param state       CONFIRMED, NOT_CONFIRMED, FAILED, HEARTBEAT_STALE, or RESTARTED when the node started after a
 *                    change that lasts until restart was made, so the change ended there by design
 * @param confirmedAt when it applied the write, ISO-8601, or {@code null}
 * @param message     the error the node reported, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record NodeConfirmationView(String serverId, String name, boolean self, String state, String confirmedAt,
        String message) {

    /**
     * Maps a node's confirmation.
     *
     * @param node the confirmation
     * @return the view
     */
    public static NodeConfirmationView from(final NodeConfirmation node) {
        return new NodeConfirmationView(node.serverId(), node.name(), node.self(), node.state().name(),
                node.confirmedAt().map(Object::toString).orElse(null), node.message().orElse(null));
    }
}
