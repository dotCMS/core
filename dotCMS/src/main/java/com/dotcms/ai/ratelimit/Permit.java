package com.dotcms.ai.ratelimit;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What one allowed request took from the limits, and the means to give it back.
 *
 * <p>Gives back exactly what it took — a running slot, a stream slot, both or neither — whatever
 * the settings are when it is closed, so turning the limits off and on or changing a number while
 * requests run can never leave a slot taken or a count below zero. Rate units are never given
 * back: a request that ran has spent them.</p>
 *
 * <p>Closing is idempotent. A request can reach its end by more than one path (the resource's
 * {@code finally}, a stream's {@code finally}, and the request-end listener as a backstop), and
 * only the first close gives anything back.</p>
 *
 * @author hassandotcms
 */
public final class Permit implements AutoCloseable {

    /** A permit that holds nothing; closing it does nothing. */
    public static final Permit NONE = new Permit(null, null);

    private final UserBudget budget;
    private final AtomicInteger nodeStreams;
    private final AtomicBoolean released = new AtomicBoolean();

    /**
     * @param budget      the user budget whose running slot this permit holds, or null for none
     * @param nodeStreams the node stream count whose slot this permit holds, or null for none
     */
    Permit(final UserBudget budget, final AtomicInteger nodeStreams) {
        this.budget = budget;
        this.nodeStreams = nodeStreams;
    }

    /**
     * Gives back what this permit holds, the first time it is called; later calls do nothing.
     */
    @Override
    public void close() {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        if (budget != null) {
            synchronized (budget) {
                budget.stopRunning();
            }
        }
        if (nodeStreams != null) {
            nodeStreams.decrementAndGet();
        }
    }
}
