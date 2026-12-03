package com.dotcms.content.index.migration.drift;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Once its deadline has passed, a drift call must not start a new statement or OpenSearch request; it
 * returns what it has instead. These tests prove the budget refuses new work after the deadline, but
 * only once the call has made progress (so every call moves the walk forward), and that each
 * OpenSearch request is told to give up strictly before the time left runs out.
 */
class DriftBudgetTest {

    private static final DriftLimits LIMITS =
            new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-03T10:00:00Z");

        void advance(final Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private MutableClock clock;
    private DriftBudget budget;

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        budget = new DriftBudget(clock);
    }

    /** The deadline is the start plus the call's budget. */
    @Test
    void start_returnsDeadline() {
        assertEquals(clock.instant().plusSeconds(10), budget.start(LIMITS));
    }

    /** Before the first step finishes the call is never stopped, so every call makes progress. */
    @Test
    void beforeProgress_neverRefused() {
        budget.start(LIMITS);
        clock.advance(Duration.ofSeconds(20));
        assertDoesNotThrow(budget::beforeWork);
        assertEquals(LIMITS.osCancel(), budget.osCancel());
    }

    /** After progress, work asked for past the deadline is refused. */
    @Test
    void afterProgress_pastDeadline_refused() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofSeconds(11));
        assertThrows(DriftDeadlineReached.class, budget::beforeWork);
        assertThrows(DriftDeadlineReached.class, budget::osCancel);
    }

    /** With two seconds left, OpenSearch is told to give up before those two seconds run out. */
    @Test
    void afterProgress_cancelStrictlyShorterThanTimeLeft() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofSeconds(8));
        final Duration cancel = budget.osCancel();
        assertTrue(cancel.compareTo(Duration.ofSeconds(2)) < 0, cancel.toString());
        assertTrue(cancel.isPositive(), cancel.toString());
    }

    /** With plenty of time left, the configured cancel interval applies. */
    @Test
    void afterProgress_cancelCappedAtLimit() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofSeconds(1));
        assertEquals(LIMITS.osCancel(), budget.osCancel());
    }

    /** Within the deadline, work goes on. */
    @Test
    void afterProgress_beforeDeadline_allowed() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofSeconds(9));
        assertDoesNotThrow(budget::beforeWork);
    }

    /**
     * Less time left than a useful search needs: the request is refused instead of being sent with a
     * cancel interval OpenSearch fires before any real search can finish. Seen on a 300,000-row walk,
     * where requests sent with 1 ms and then 7 ms of cancel failed the call with 503 instead of
     * returning the rows already found.
     */
    @Test
    void afterProgress_lessThanUsefulCancelLeft_refused() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofSeconds(10).minus(DriftLimits.OS_CANCEL_MARGIN.dividedBy(2)));
        assertThrows(DriftDeadlineReached.class, budget::osCancel);
    }

    /** 1.05 s left leaves 950 ms of cancel interval, under the useful minimum: refused. */
    @Test
    void afterProgress_justUnderUsefulCancel_refused() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofMillis(8_950));
        assertThrows(DriftDeadlineReached.class, budget::osCancel);
    }

    /** 1.2 s left leaves 1.1 s of cancel interval, at least the useful minimum: sent. */
    @Test
    void afterProgress_atLeastUsefulCancel_sent() {
        budget.start(LIMITS);
        budget.progressMade();
        clock.advance(Duration.ofMillis(8_800));
        assertEquals(Duration.ofMillis(1_100), budget.osCancel());
    }

    /** A configured cancel interval below the useful minimum is honoured as long as it fits. */
    @Test
    void afterProgress_shortConfiguredCancel_sentWhileItFits() {
        final DriftLimits shortCancel =
                new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofMillis(300));
        budget.start(shortCancel);
        budget.progressMade();
        clock.advance(Duration.ofMillis(9_500));
        assertEquals(Duration.ofMillis(300), budget.osCancel());
    }
}
