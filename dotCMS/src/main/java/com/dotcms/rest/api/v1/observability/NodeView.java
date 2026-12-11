package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.NodeIdentity;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The node that built an observability answer.
 *
 * @param serverId the node's server id
 * @param name     the node's readable name
 */
@Schema(description = "The node that built this answer")
public record NodeView(
        @Schema(description = "Server id of the node", example = "a1b2c3d4") String serverId,
        @Schema(description = "Readable name of the node", example = "dotcms-node-1") String name) {

    /**
     * Builds the view of the given node identity.
     *
     * @param identity the node identity
     * @return the view
     */
    public static NodeView of(final NodeIdentity identity) {
        return new NodeView(identity.serverId(), identity.name());
    }
}
