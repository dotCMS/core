package com.dotcms.content.index.migration.drift;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * The time budget of one drift call, consulted before every statement and every OpenSearch request so
 * that no new work starts once the deadline has passed.
 *
 * <p>From the first request of the call, work asked for past the deadline is refused with
 * {@link DriftDeadlineReached}, and each OpenSearch request gets a cancel interval strictly shorter
 * than the time left. A request whose interval would be too short for a search to finish is refused as
 * well, since OpenSearch would only cancel it. The call's transaction, and the table read locks it
 * holds, therefore end at most one statement limit after the deadline. A call refused before it
 * finished a step returns no rows and its unchanged cursor; following the cursor retries it.</p>
 */
public class DriftBudget {

    private final Clock clock;
    private DriftLimits limits;
    private Instant deadline;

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
        return deadline;
    }

    /**
     * Called before a statement or a request.
     *
     * @throws DriftDeadlineReached when the deadline has passed
     */
    public void beforeWork() {
        if (deadline != null && !clock.instant().isBefore(deadline)) {
            throw new DriftDeadlineReached();
        }
    }

    /**
     * The cancel interval for the next OpenSearch request.
     *
     * @return the interval
     * @throws DriftDeadlineReached when the deadline has passed, or the interval that fits in the time
     *                              left is shorter than {@link DriftLimits#minUsefulOsCancel()}
     */
    public Duration osCancel() {
        beforeWork();
        final Duration left = Duration.between(clock.instant(), deadline);
        if (left.minus(DriftLimits.OS_CANCEL_MARGIN).compareTo(limits.minUsefulOsCancel()) < 0) {
            // No interval both fits and lets the search run: refuse rather than send one that
            // OpenSearch would cancel before the search could finish.
            throw new DriftDeadlineReached();
        }
        return limits.osCancelWithin(left);
    }
}
