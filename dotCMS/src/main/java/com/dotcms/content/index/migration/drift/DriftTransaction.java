package com.dotcms.content.index.migration.drift;

import java.util.function.Function;

/**
 * The database side of the drift guard: one read-only transaction that holds the cluster-wide drift
 * lock for the whole call.
 */
public interface DriftTransaction {

    /**
     * Opens the transaction, takes the cluster lock and runs the walk inside it.
     *
     * @param limits the call's limits
     * @param walk   the walk, given the limits as adjusted for this connection
     * @param <T>    what the walk returns
     * @return the walk's result
     * @throws DriftException of kind {@link DriftException.Kind#BUSY} when another node holds the lock;
     *                        the walk is not run
     */
    <T> T run(DriftLimits limits, Function<DriftLimits, T> walk);
}
