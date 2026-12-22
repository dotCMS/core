package com.dotcms.ai.ratelimit;

/**
 * One user's state on this node: the units they can spend now and the requests they have running.
 *
 * <p>Every field is read and written only while holding this object's monitor, so the two counts
 * always change together. Nothing inside a locked section does I/O.</p>
 *
 * @author hassandotcms
 */
final class UserBudget {

    private static final double NANOS_PER_MINUTE = 60_000_000_000d;

    /** Units the user can spend now, 0 up to the rate; fractions accrue between requests. */
    private double available;
    /** Clock reading at which {@link #available} was last brought up to date. */
    private long lastRefillNanos;
    /** Covered requests this user has running now; may exceed a lowered cap until they end. */
    private int running;
    /** Set once the idle sweep has dropped this entry; a caller holding it must look it up again. */
    private boolean removed;

    /**
     * @param available units available at creation, the full rate for a new user
     * @param nowNanos  the clock reading now
     */
    UserBudget(final double available, final long nowNanos) {
        this.available = available;
        this.lastRefillNanos = nowNanos;
    }

    /**
     * Adds the units earned since the last refill, never above the rate. Also caps units already
     * held at a rate an operator has just lowered.
     *
     * @param nowNanos          the clock reading now
     * @param requestsPerMinute the rate N
     */
    void refill(final long nowNanos, final int requestsPerMinute) {
        // Callers read the clock before they wait for this budget's lock, so readings can arrive
        // out of order. A reading older than the last one applied earns nothing and must not move
        // the refill time back, or the same interval would be credited again by the next caller.
        if (nowNanos - lastRefillNanos <= 0) {
            available = Math.min(requestsPerMinute, available);
            return;
        }
        // In double arithmetic: elapsed nanoseconds times the rate overflows a long after a long
        // idle period at a high rate, which would leave the budget negative.
        final double earned = (double) (nowNanos - lastRefillNanos) * requestsPerMinute
                / NANOS_PER_MINUTE;
        available = Math.min(requestsPerMinute, available + earned);
        lastRefillNanos = nowNanos;
    }

    /** @return units available now, as of the last refill */
    double available() {
        return available;
    }

    /** @param units units to spend; the caller has checked they are available */
    void spend(final int units) {
        available -= units;
    }

    /** @return requests running now */
    int running() {
        return running;
    }

    /** Takes a running slot. */
    void startRunning() {
        running++;
    }

    /** Gives a running slot back, never going below zero. */
    void stopRunning() {
        if (running > 0) {
            running--;
        }
    }

    /** @return whether the idle sweep has dropped this entry */
    boolean removed() {
        return removed;
    }

    /** Marks this entry as dropped by the idle sweep. */
    void markRemoved() {
        removed = true;
    }
}
