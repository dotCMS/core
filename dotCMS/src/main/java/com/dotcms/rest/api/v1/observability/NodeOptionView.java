package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.cluster.NodeQueryClient;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A running node the administrator can choose to look at.
 *
 * @param serverId the node's server id
 * @param name     the node's readable name
 * @param self     whether it is the node that answered
 */
@Schema(description = "A running node the administrator can choose to look at")
public record NodeOptionView(
        @Schema(description = "Server id of the node", example = "a1b2c3d4") String serverId,
        @Schema(description = "Readable name of the node", example = "dotcms-node-1") String name,
        @Schema(description = "Whether it is the node that answered this request") boolean self) {

    /**
     * Makes the view of a node.
     *
     * @param node the node
     * @return the view
     */
    static NodeOptionView of(final NodeQueryClient.Node node) {
        return new NodeOptionView(node.serverId(), node.name(), node.self());
    }
}
