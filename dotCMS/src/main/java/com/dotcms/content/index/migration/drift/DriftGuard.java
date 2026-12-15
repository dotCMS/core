package com.dotcms.content.index.migration.drift;

import java.util.function.Function;

/**
 * Runs a drift walk under the limits that keep it from degrading the instance: at most one call at a
 * time, one database transaction, and a time budget. The walk receives the limits that apply to it.
 */
public interface DriftGuard {

    /**
     * Runs the walk, or rejects it when another one is running.
     *
     * @param walk the walk, given the limits it must respect
     * @param <T>  what the walk returns
     * @return the walk's result
     * @throws DriftException of kind {@link DriftException.Kind#BUSY} when another call holds the guard
     */
    <T> T run(Function<DriftLimits, T> walk);
}
