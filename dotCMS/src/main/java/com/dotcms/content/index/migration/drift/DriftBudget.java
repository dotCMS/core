package com.dotcms.content.index.migration.drift;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * The time budget of one drift call, consulted before every statement and every OpenSearch request so
 * that no new work starts once the deadline has passed.
 *
 * <p>Until the call has finished one step it is never stopped: every call moves the walk forward, and
 * its overrun is bounded by one statement limit or one OpenSearch cancel interval. After that, work
 * asked for past the deadline is refused with {@link DriftDeadlineReached}, and each OpenSearch request
 * gets a cancel interval strictly shorter than the time left. A request whose interval would be too
 * short for a search to finish is refused as well, since OpenSearch would only cancel it.</p>
 */
public class DriftBudget {

    private final Clock clock;
    private DriftLimits limits;
    private Instant deadline;
    private boolean progress;

    /**
     * Creates the budget of one call.
     *
     * @param clock the clock the deadline is measured with
     */
    public DriftBudget(final Clock clock) {
        this.clock = clock;
    }

    /**
     * Starts the call's budget.
     *
     * @param limits the call's limits
     * @return the deadline
     */
    public Instant start(final DriftLimits limits) {
        this.limits = limits;
        this.deadline = clock.instant().plus(limits.deadline());
        this.progress = false;
        return deadline;
    }

    /** Records that a step finished, so from now on the deadline is enforced before new work. */
    public void progressMade() {
        progress = true;
    }

    /**
     * Called before a statement or a request.
     *
     * @throws DriftDeadlineReached when the deadline has passed and the call has made progress
     */
    public void beforeWork() {
        if (progress && deadline != null && !clock.instant().isBefore(deadline)) {
            throw new DriftDeadlineReached();
        }
    }

    /**
     * The cancel interval for the next OpenSearch request.
     *
     * @return the interval
     * @throws DriftDeadlineReached when the call has made progress and the interval that fits in the
     *                              time left is shorter than {@link DriftLimits#minUsefulOsCancel()}
     */
    public Duration osCancel() {
        beforeWork();
        if (!progress) {
            // The first step always runs; its overrun is bounded by one cancel interval.
            return limits.osCancel();
        }
        final Duration left = Duration.between(clock.instant(), deadline);
        if (left.minus(DriftLimits.OS_CANCEL_MARGIN).compareTo(limits.minUsefulOsCancel()) < 0) {
            // No interval both fits and lets the search run: refuse rather than send one that
            // OpenSearch would cancel before the search could finish.
            throw new DriftDeadlineReached();
        }
        return limits.osCancelWithin(left);
    }
}
