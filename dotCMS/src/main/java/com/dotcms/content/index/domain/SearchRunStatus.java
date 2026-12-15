package com.dotcms.content.index.domain;

import java.util.List;
import javax.annotation.Nullable;

/**
 * How a search ran on the cluster: whether it timed out or stopped early, and how many shards took
 * part, succeeded, were skipped or failed. Captured from both engines so the Velocity compatibility
 * wrapper can serve {@code $resp.timedOut}, {@code $resp.totalShards} and the other run-status
 * members of the old Elasticsearch response (#38766, #38914).
 *
 * <p>A value the engine did not return is {@code null}, never a default.</p>
 *
 * @param isTimedOut          whether the search hit its time-out
 * @param getTerminatedEarly  whether the search stopped early, or {@code null} when not reported
 * @param getTotalShards      shards the search ran on
 * @param getSuccessfulShards shards that answered successfully
 * @param getSkippedShards    shards skipped by the engine, or {@code null} when not reported
 * @param getFailedShards     shards that failed
 * @param getShardFailures    one entry per failed shard; empty, never {@code null}
 */
public record SearchRunStatus(
        boolean isTimedOut,
        @Nullable Boolean getTerminatedEarly,
        int getTotalShards,
        int getSuccessfulShards,
        @Nullable Integer getSkippedShards,
        int getFailedShards,
        List<ShardFailureInfo> getShardFailures) {

    /** Canonical constructor; a {@code null} failure list becomes empty. */
    public SearchRunStatus {
        getShardFailures = getShardFailures == null ? List.of() : List.copyOf(getShardFailures);
    }
}
