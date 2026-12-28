package com.dotcms.ai.ratelimit;

import com.dotcms.ai.ratelimit.Decision.Outcome;
import org.junit.Before;
import org.junit.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link AiRateLimiterImpl}: the per-user rate, the per-user running cap and the
 * node stream ceiling, with the clock and the settings under the test's control.
 *
 * <p>Requirement ids refer to {@code specs/37155-ai-rate-limiting/spec.md}.</p>
 *
 * @author hassandotcms
 */
public class AiRateLimiterImplTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";

    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final AtomicReference<AiRateLimits> settings = new AtomicReference<>();
    private AiRateLimiterImpl limiter;

    @Before
    public void before() {
        settings.set(limits(60, 100, true, 100));
        limiter = new AiRateLimiterImpl(settings::get, clock::get);
    }

    // ---------------------------------------------------------------- rate (US1, US2)

    /**
     * Given a rate of N and an idle user
     * When the user sends N requests back to back, then one more
     * Then all N are allowed and the extra one is refused by the rate (US1-1, US1-2, SC-001)
     */
    @Test
    public void testAcquire_WhenBurstExceedsRate_ShouldAllowNThenRefuse() {
        settings.set(limits(3, 100, true, 100));

        for (int i = 0; i < 3; i++) {
            assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
        }
        final Decision refused = limiter.acquire(ALICE, 1, false);

        assertEquals(Outcome.RATE, refused.outcome());
        assertFalse(refused.allowed());
        assertTrue(refused.retryAfterSeconds() >= 1);
    }

    /**
     * Given a user refused by the rate
     * When they wait the Retry-After they were given
     * Then their next request is allowed (US1-3, FR-003)
     */
    @Test
    public void testAcquire_WhenWaitingRetryAfter_ShouldAllowNextRequest() {
        settings.set(limits(60, 100, true, 100));
        exhaust(ALICE, 60);

        final Decision refused = limiter.acquire(ALICE, 1, false);
        assertEquals(Outcome.RATE, refused.outcome());
        assertEquals("one unit at 60 a minute comes back after one second",
                1, refused.retryAfterSeconds());

        advance(Duration.ofSeconds(refused.retryAfterSeconds()));

        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
    }

    /**
     * Given a rate of 30 a minute, so one unit every two seconds
     * When an exhausted user waits one second, then another
     * Then they are refused after one second and allowed after two: refill is continuous, not
     * whole units per second (R3)
     */
    @Test
    public void testAcquire_WhenRateBelowOnePerSecond_ShouldRefillContinuously() {
        settings.set(limits(30, 100, true, 100));
        exhaust(ALICE, 30);

        final Decision refused = limiter.acquire(ALICE, 1, false);
        assertEquals(Outcome.RATE, refused.outcome());
        assertEquals(2, refused.retryAfterSeconds());

        advance(Duration.ofSeconds(1));
        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());

        advance(Duration.ofSeconds(1));
        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
    }

    /**
     * Given a rate of N
     * When a user sends requests at exactly N a minute for five minutes
     * Then none is refused (SC-005)
     */
    @Test
    public void testAcquire_WhenSteadyRateAtLimit_ShouldNeverRefuse() {
        settings.set(limits(12, 100, true, 100));

        for (int i = 0; i < 12 * 5; i++) {
            assertEquals("request " + i, Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
            advance(Duration.ofSeconds(5));
        }
    }

    /**
     * Given a user with K units available
     * When they ask for K images, then for more than they have, then for more than N
     * Then K is allowed and uses all K; more than available is refused by the rate with a wait
     * for that many; more than N can never fit (US1-6, FR-001)
     */
    @Test
    public void testAcquire_WhenRequestUsesSeveralUnits_ShouldCountEachUnit() {
        settings.set(limits(6, 100, true, 100));

        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 4, false).outcome());

        final Decision refused = limiter.acquire(ALICE, 4, false);
        assertEquals(Outcome.RATE, refused.outcome());
        assertEquals("two units are left; two more come back after 20 s at 6 a minute",
                20, refused.retryAfterSeconds());

        final Decision never = limiter.acquire(ALICE, 7, false);
        assertEquals(Outcome.TOO_MANY_UNITS, never.outcome());
        assertFalse(never.allowed());

        assertEquals("the two remaining units were not used by either refusal",
                Outcome.GRANTED, acquireAndClose(ALICE, 2, false).outcome());
    }

    /**
     * Given a user refused by the rate several times
     * When time passes
     * Then the refusals used no units: the wait is the one the first refusal gave (FR-015)
     */
    @Test
    public void testAcquire_WhenRefusedByRate_ShouldUseNoUnits() {
        settings.set(limits(60, 100, true, 100));
        exhaust(ALICE, 60);

        for (int i = 0; i < 10; i++) {
            assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());
        }
        advance(Duration.ofSeconds(1));

        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
    }

    /**
     * Given user A has used up their rate
     * When user B sends a request
     * Then B is allowed (US2-1, FR-004)
     */
    @Test
    public void testAcquire_WhenOneUserExhausted_ShouldNotAffectAnotherUser() {
        settings.set(limits(2, 100, true, 100));
        exhaust(ALICE, 2);
        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());

        assertEquals(Outcome.GRANTED, acquireAndClose(BOB, 1, false).outcome());
        assertEquals(Outcome.GRANTED, acquireAndClose(BOB, 1, false).outcome());
    }

    /**
     * Given a user whose rate is used up
     * When a request arrives carrying a clock reading older than one already applied (requests
     * read the clock before they wait for the user's lock, so readings can arrive out of order)
     * Then that stale reading does not move the refill clock backwards: the same time is never
     * credited twice, so a burst of simultaneous requests cannot exceed the rate (FR-001, FR-019)
     */
    @Test
    public void testAcquire_WhenClockReadingsArriveOutOfOrder_ShouldNotCreditTimeTwice() {
        settings.set(limits(60, 100, true, 100));
        exhaust(ALICE, 60);

        advance(Duration.ofSeconds(2));                      // two units earned
        exhaust(ALICE, 2);

        clock.addAndGet(-Duration.ofSeconds(1).toNanos());   // a stale reading, one second older
        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());

        advance(Duration.ofSeconds(1));                      // back to the latest time already applied
        assertEquals("no time has passed since the last refill, so nothing may be granted",
                Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());
    }

    /**
     * Given a high configured rate and a user whose entry is kept (a request still running)
     * When eleven days pass with no other AI traffic on the node
     * Then the user's budget is full, not negative: the refill arithmetic cannot overflow
     * (FR-001, FR-007)
     */
    @Test
    public void testAcquire_WhenIdleForDaysAtAHighRate_ShouldRefillWithoutOverflow() {
        settings.set(limits(10_000, 100, true, 100));
        final Decision held = limiter.acquire(ALICE, 1, false);

        advance(Duration.ofDays(11));

        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
        held.permit().close();
    }

    // ---------------------------------------------------------------- running cap (US3)

    /**
     * Given a running cap of 2 and a user with 2 requests running
     * When they send another
     * Then it is refused with Retry-After 5 and uses no units; once one ends, the next is allowed
     * (US3-1, FR-002, FR-015)
     */
    @Test
    public void testAcquire_WhenRunningCapReached_ShouldRefuseUntilOneEnds() {
        settings.set(limits(4, 2, true, 100));
        final Decision first = limiter.acquire(ALICE, 1, false);
        final Decision second = limiter.acquire(ALICE, 1, false);

        final Decision refused = limiter.acquire(ALICE, 1, false);
        assertEquals(Outcome.RUNNING_CAP, refused.outcome());
        assertEquals(5, refused.retryAfterSeconds());

        first.permit().close();
        assertEquals("the running-cap refusal used none of the two units left",
                Outcome.GRANTED, acquireAndClose(ALICE, 2, false).outcome());
        second.permit().close();
    }

    /**
     * Given a user whose rate is used up but who has a running slot free
     * When they are refused by the rate
     * Then the refusal holds no running slot (FR-015, R2)
     */
    @Test
    public void testAcquire_WhenRefusedByRate_ShouldHoldNoRunningSlot() {
        settings.set(limits(1, 1, true, 100));
        acquireAndClose(ALICE, 1, false);

        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());
        advance(Duration.ofMinutes(1));

        assertEquals("the cap of 1 is free: the rate refusal held nothing",
                Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
    }

    /**
     * Given a permit
     * When it is closed twice
     * Then its slot is given back once (R5, SC-004)
     */
    @Test
    public void testPermitClose_WhenCalledTwice_ShouldReleaseOnce() {
        settings.set(limits(100, 2, true, 100));
        final Decision held = limiter.acquire(ALICE, 1, false);
        final Decision closedTwice = limiter.acquire(ALICE, 1, false);

        closedTwice.permit().close();
        closedTwice.permit().close();

        assertEquals(Outcome.GRANTED, limiter.acquire(ALICE, 1, false).outcome());
        assertEquals("one slot held, one taken again: a second close must not free a third",
                Outcome.RUNNING_CAP, limiter.acquire(ALICE, 1, false).outcome());
        held.permit().close();
    }

    /**
     * Given 100 requests, each taking a running slot and a stream slot and ending by a different
     * path (normal close, close after an exception, closed only by the request-end backstop)
     * When they have all ended
     * Then the user can again hold the full cap and the node the full stream ceiling (SC-004)
     */
    @Test
    public void testPermits_WhenEndingManyWays_ShouldLeaveNoSlotTaken() {
        settings.set(limits(1000, 3, true, 3));

        for (int i = 0; i < 100; i++) {
            final Decision decision = limiter.acquire(ALICE, 1, true);
            assertTrue("request " + i, decision.allowed());
            switch (i % 3) {
                case 0:
                    decision.permit().close();
                    break;
                case 1:
                    try (Permit permit = decision.permit()) {
                        throw new IllegalStateException("provider failed");
                    } catch (final IllegalStateException expected) {
                        // the permit was closed by try-with-resources
                    }
                    break;
                default:
                    // the stream was never written; only the backstop closes it
                    decision.permit().close();
                    decision.permit().close();
            }
        }

        final List<Permit> held = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final Decision decision = limiter.acquire(i == 0 ? ALICE : "user" + i, 1, true);
            assertTrue(decision.allowed());
            held.add(decision.permit());
        }
        held.forEach(Permit::close);
    }

    /**
     * Given a rate of N and a running cap of M
     * When N+5 requests from one idle user arrive at the same moment and are held
     * Then at most M are allowed and every other one is refused; afterwards nothing is held
     * (SC-009, FR-019, US1-7, US3-4)
     */
    @Test
    public void testAcquire_WhenManyArriveAtOnce_ShouldNeverExceedCapOrRate() throws Exception {
        final int perMinute = 8;
        final int maxRunning = 3;
        settings.set(limits(perMinute, maxRunning, true, 100));

        final List<Decision> decisions = simultaneously(perMinute + 5, () -> limiter.acquire(ALICE, 1, false));

        final long allowed = decisions.stream().filter(Decision::allowed).count();
        assertTrue("at most " + maxRunning + " run at once, got " + allowed, allowed <= maxRunning);
        assertTrue("at least one is allowed", allowed >= 1);
        decisions.forEach(d -> assertTrue(d.allowed() || d.outcome() == Outcome.RUNNING_CAP
                || d.outcome() == Outcome.RATE));
        decisions.forEach(d -> d.permit().close());

        // Same burst with nothing held: no more than N in total.
        settings.set(limits(perMinute, 1000, true, 100));
        final List<Decision> second = simultaneously(perMinute + 5,
                () -> acquireAndClose(BOB, 1, false));
        assertTrue(second.stream().filter(Decision::allowed).count() <= perMinute);
    }

    /**
     * Given a user with requests running
     * When more than a minute passes, so the idle sweep has run
     * Then the user is still at their cap: an entry is never dropped while requests run (R4)
     */
    @Test
    public void testSweep_WhenUserHasRequestsRunning_ShouldKeepTheirCount() {
        settings.set(limits(60, 1, true, 100));
        final Decision running = limiter.acquire(ALICE, 1, false);

        advance(Duration.ofMinutes(5));
        acquireAndClose(BOB, 1, false);

        assertEquals(Outcome.RUNNING_CAP, limiter.acquire(ALICE, 1, false).outcome());
        running.permit().close();
        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
    }

    // ---------------------------------------------------------------- node stream ceiling (US4)

    /**
     * Given a node at its stream ceiling
     * When a user asks for a stream, then for a whole answer
     * Then the stream is refused with Retry-After 5, holds no running slot and keeps its unit
     * used; the whole answer is allowed (US4-1, US4-2, US4-3, FR-015)
     */
    @Test
    public void testAcquire_WhenNodeAtStreamCeiling_ShouldRefuseStreamsOnly() {
        settings.set(limits(3, 1, true, 1));
        final Decision open = limiter.acquire(BOB, 1, true);
        assertEquals(Outcome.GRANTED, open.outcome());

        final Decision refused = limiter.acquire(ALICE, 1, true);
        assertEquals(Outcome.NODE_CEILING, refused.outcome());
        assertEquals(5, refused.retryAfterSeconds());

        assertEquals("the refused stream holds none of Alice's running cap of 1",
                Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
        assertEquals("the refused stream used one of Alice's three units, the whole answer one more",
                Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());

        open.permit().close();
    }

    /**
     * Given the per-user limits turned off and a node at its stream ceiling
     * When a user asks for a stream, then sends a burst of whole requests
     * Then the stream is still refused and the burst is not (FR-007, US5-3)
     */
    @Test
    public void testAcquire_WhenPerUserLimitsOff_ShouldStillApplyStreamCeiling() {
        settings.set(limits(1, 1, false, 1));
        final Decision open = limiter.acquire(BOB, 1, true);
        assertEquals(Outcome.DISABLED, open.outcome());

        assertEquals(Outcome.NODE_CEILING, limiter.acquire(ALICE, 1, true).outcome());
        for (int i = 0; i < 10; i++) {
            assertEquals(Outcome.DISABLED, limiter.acquire(ALICE, 1, false).outcome());
        }

        open.permit().close();
        assertEquals(Outcome.DISABLED, acquireAndClose(ALICE, 1, true).outcome());
    }

    /**
     * Given a stream ceiling of S
     * When S+5 stream requests from different users arrive at the same moment and are held
     * Then at most S are allowed (FR-019)
     */
    @Test
    public void testAcquire_WhenManyStreamsArriveAtOnce_ShouldNeverExceedCeiling() throws Exception {
        final int ceiling = 4;
        settings.set(limits(100, 100, true, ceiling));
        final AtomicLong ids = new AtomicLong();

        final List<Decision> decisions = simultaneously(ceiling + 5,
                () -> limiter.acquire("user" + ids.incrementAndGet(), 1, true));

        assertTrue(decisions.stream().filter(Decision::allowed).count() <= ceiling);
        decisions.forEach(d -> d.permit().close());
        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, true).outcome());
    }

    // ---------------------------------------------------------------- settings changes (US5)

    /**
     * Given a rate and a cap
     * When an operator raises the rate and lowers the cap
     * Then the next request follows the new numbers, and a lowered rate caps units already held
     * (US5-1, US5-2, FR-002)
     */
    @Test
    public void testAcquire_WhenSettingsChange_ShouldApplyToNextRequest() {
        settings.set(limits(2, 3, true, 100));
        exhaust(ALICE, 2);
        assertEquals(Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());

        settings.set(limits(60, 3, true, 100));
        advance(Duration.ofSeconds(10));
        assertEquals("ten seconds at the raised rate of 60 earn ten units",
                Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());

        final Decision one = limiter.acquire(ALICE, 1, false);
        final Decision two = limiter.acquire(ALICE, 1, false);
        settings.set(limits(60, 1, true, 100));
        assertEquals("two running, cap lowered to one: nothing is cut off, new ones refused",
                Outcome.RUNNING_CAP, limiter.acquire(ALICE, 1, false).outcome());
        one.permit().close();
        assertEquals(Outcome.RUNNING_CAP, limiter.acquire(ALICE, 1, false).outcome());
        two.permit().close();
        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());

        advance(Duration.ofMinutes(2));
        settings.set(limits(1, 10, true, 100));
        assertEquals(Outcome.GRANTED, acquireAndClose(ALICE, 1, false).outcome());
        assertEquals("a lowered rate caps the units already held at the new rate",
                Outcome.RATE, limiter.acquire(ALICE, 1, false).outcome());
    }

    /**
     * Given requests taken while the limits were on
     * When the limits are turned off and back on and the numbers change before they end
     * Then once they end nothing is held and no count is below zero (US5-4, FR-002)
     */
    @Test
    public void testPermits_WhenSettingsFlipWhileRunning_ShouldLeaveNothingHeld() {
        settings.set(limits(100, 2, true, 2));
        final Decision a = limiter.acquire(ALICE, 1, true);
        final Decision b = limiter.acquire(ALICE, 1, false);

        settings.set(limits(100, 2, false, 2));
        final Decision c = limiter.acquire(ALICE, 1, true);
        settings.set(limits(50, 1, true, 1));
        a.permit().close();
        b.permit().close();
        c.permit().close();
        settings.set(limits(100, 2, true, 2));

        final Decision x = limiter.acquire(ALICE, 1, true);
        final Decision y = limiter.acquire(ALICE, 1, true);
        assertEquals(Outcome.GRANTED, x.outcome());
        assertEquals(Outcome.GRANTED, y.outcome());
        assertEquals("exactly the cap is free again, not more",
                Outcome.RUNNING_CAP, limiter.acquire(ALICE, 1, true).outcome());
        assertEquals("exactly the ceiling is free again, not more",
                Outcome.NODE_CEILING, limiter.acquire(BOB, 1, true).outcome());
        x.permit().close();
        y.permit().close();
    }

    // ---------------------------------------------------------------- helpers

    private static List<Decision> simultaneously(final int count, final Callable<Decision> call)
            throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<Decision>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            final List<Decision> decisions = new ArrayList<>();
            for (final Future<Decision> future : futures) {
                decisions.add(future.get(10, TimeUnit.SECONDS));
            }
            return decisions;
        } finally {
            pool.shutdownNow();
        }
    }

    private static AiRateLimits limits(final int perMinute, final int maxRunning,
                                       final boolean enabled, final int maxStreams) {
        return new AiRateLimits(perMinute, maxRunning, enabled, maxStreams);
    }

    private Decision acquireAndClose(final String user, final int units, final boolean stream) {
        final Decision decision = limiter.acquire(user, units, stream);
        decision.permit().close();
        return decision;
    }

    private void exhaust(final String user, final int units) {
        for (int i = 0; i < units; i++) {
            assertEquals(Outcome.GRANTED, acquireAndClose(user, 1, false).outcome());
        }
    }

    private void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }
}
