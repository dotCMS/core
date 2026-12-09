package com.dotcms.content.index.domain;

import javax.annotation.Nullable;

/**
 * One shard that failed during a search, as both engines report it. Only the reason message is
 * kept, not the engine's exception type, so nothing vendor-specific leaks out (#38766).
 *
 * @param getIndex  the index of the failed shard
 * @param getShard  the shard number
 * @param getNode   the node the shard was on, or {@code null} when not reported
 * @param getStatus the engine's status name for the failure (for example {@code INTERNAL_SERVER_ERROR})
 * @param getReason the reason message
 */
public record ShardFailureInfo(
        String getIndex,
        int getShard,
        @Nullable String getNode,
        String getStatus,
        String getReason) {
}
