package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Only one drift call may run on a node, and a rejected call must not even borrow a database
 * connection. These tests prove the second concurrent call is turned away before the transaction is
 * opened, that the node permit comes back however the call ends, and that the limits are read once per
 * call and reach the walk as the transaction adjusted them.
 */
class DriftCallGuardTest {

    private static final DriftLimits LIMITS =
            new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));
    private static final DriftLimits ADJUSTED =
            new DriftLimits(Duration.ofSeconds(7), Duration.ofSeconds(5), Duration.ofSeconds(5));

    /** A transaction that counts how often it is opened and hands the walk adjusted limits. */
    private static final class FakeTransaction implements DriftTransaction {
        final AtomicInteger opened = new AtomicInteger();
        volatile boolean busy;

        @Override
        public <T> T run(final DriftLimits limits, final Function<DriftLimits, T> walk) {
            opened.incrementAndGet();
            if (busy) {
                throw new DriftException(DriftException.Kind.BUSY, "another node");
            }
            return walk.apply(ADJUSTED);
        }
    }

    private Semaphore permit;
    private FakeTransaction transaction;
    private AtomicInteger limitReads;
    private DriftCallGuard guard;

    @BeforeEach
    void setUp() {
        permit = new Semaphore(1);
        transaction = new FakeTransaction();
        limitReads = new AtomicInteger();
        guard = new DriftCallGuard(permit, () -> {
            limitReads.incrementAndGet();
            return LIMITS;
        }, transaction);
    }

    /** The walk runs inside the transaction and sees the limits the transaction adjusted. */
    @Test
    void runsWalk_withAdjustedLimits() {
        assertEquals(ADJUSTED, guard.run(limits -> limits));
        assertEquals(1, transaction.opened.get());
        assertEquals(1, permit.availablePermits());
    }

    /** The configuration is read once per call, not once per iteration. */
    @Test
    void limitsReadOncePerCall() {
        guard.run(limits -> limits);
        guard.run(limits -> limits);
        assertEquals(2, limitReads.get());
    }

    /** A second call while the first runs on this node: 429, and no connection is borrowed for it. */
    @Test
    void concurrentCallOnNode_busy_withoutOpeningTransaction() throws Exception {
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CompletableFuture<Object> first = CompletableFuture.supplyAsync(() -> guard.run(limits -> {
            inside.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "first";
        }));
        assertTrue(inside.await(10, TimeUnit.SECONDS));

        final DriftException second = assertThrows(DriftException.class,
                () -> guard.run(limits -> "second"));
        assertEquals(DriftException.Kind.BUSY, second.kind());
        assertEquals(1, transaction.opened.get(), "the rejected call opened no transaction");

        release.countDown();
        assertEquals("first", first.get(10, TimeUnit.SECONDS));
        assertEquals(1, permit.availablePermits());
    }

    /** A walk that fails still gives the permit back. */
    @Test
    void walkFails_permitReleased() {
        assertThrows(IllegalStateException.class, () -> guard.run(limits -> {
            throw new IllegalStateException("boom");
        }));
        assertEquals(1, permit.availablePermits());
        assertEquals("next", guard.run(limits -> "next"));
    }

    /** Another node holds the cluster lock: 429, and the permit is given back. */
    @Test
    void clusterBusy_propagates_permitReleased() {
        transaction.busy = true;
        final DriftException e = assertThrows(DriftException.class, () -> guard.run(limits -> "x"));
        assertEquals(DriftException.Kind.BUSY, e.kind());
        assertEquals(1, permit.availablePermits());
    }

    /** A rejected call on this node does not take the permit away from the running call. */
    @Test
    void rejectedCall_doesNotReleaseTheRunningCallsPermit() {
        permit.acquireUninterruptibly();
        assertThrows(DriftException.class, () -> guard.run(limits -> "x"));
        assertEquals(0, permit.availablePermits(), "the permit still belongs to the running call");
        assertFalse(transaction.opened.get() > 0);
    }
}
