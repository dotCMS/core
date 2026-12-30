package com.dotcms.content.index.migration.drift;

import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The guard every drift call runs under. A node-local permit rejects a concurrent call on this node
 * before it borrows a database connection; the {@link DriftTransaction} then rejects a concurrent call
 * on any other node. The permit is always released, whatever the walk does.
 */
public class DriftCallGuard implements DriftGuard {

    private final Semaphore nodePermit;
    private final Supplier<DriftLimits> limits;
    private final DriftTransaction transaction;

    /**
     * Creates the guard.
     *
     * @param nodePermit  the node's single permit, shared by every call on this node
     * @param limits      reads the call's limits; invoked once per call
     * @param transaction the cluster-wide transaction
     */
    public DriftCallGuard(final Semaphore nodePermit, final Supplier<DriftLimits> limits,
            final DriftTransaction transaction) {
        this.nodePermit = nodePermit;
        this.limits = limits;
        this.transaction = transaction;
    }

    @Override
    public <T> T run(final Function<DriftLimits, T> walk) {
        if (!nodePermit.tryAcquire()) {
            throw busy();
        }
        try {
            return transaction.run(limits.get(), walk);
        } finally {
            nodePermit.release();
        }
    }

    /** The refusal of a call that finds another one running, on this node or any other. */
    static DriftException busy() {
        return new DriftException(DriftException.Kind.BUSY,
                "Another drift report call is running; try again when it finishes.");
    }
}
