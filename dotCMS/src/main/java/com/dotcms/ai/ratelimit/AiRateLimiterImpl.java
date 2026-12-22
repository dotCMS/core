package com.dotcms.ai.ratelimit;

import com.dotcms.ai.ratelimit.Decision.Outcome;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * In-memory, per-node implementation of {@link AiRateLimiter}.
 *
 * <p>Each user has one {@link UserBudget}, checked and updated under its own lock, so a user's
 * simultaneous requests can never get past their rate or their running cap together, and different
 * users never wait on each other. The node stream count is one shared counter, incremented and
 * then checked against the ceiling, the same pattern the inference endpoint used before it moved
 * here.</p>
 *
 * <p>Nothing is stored. Counts start from zero when the node starts, and a user who has nothing
 * running and a full budget is forgotten by an idle sweep that runs at most once a minute, on the
 * next check. Forgetting such a user changes nothing they could observe: they would start again
 * with a full budget and nothing running either way.</p>
 *
 * @author hassandotcms
 */
public final class AiRateLimiterImpl implements AiRateLimiter {

    /**
     * How long to tell a caller to wait when a slot, not the rate, is what they are short of: a
     * running slot or a node stream slot. Five seconds, the wait the inference stream ceiling has
     * always returned; a slot frees when some request ends, which nothing here can predict.
     */
    static final int SLOT_RETRY_AFTER_SECONDS = 5;

    private static final long SWEEP_EVERY_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final double SECONDS_PER_MINUTE = 60d;

    private final Supplier<AiRateLimits> settings;
    private final LongSupplier nanoClock;
    private final Map<String, UserBudget> budgets = new ConcurrentHashMap<>();
    private final AtomicInteger nodeStreams = new AtomicInteger();
    private final AtomicLong nextSweepNanos;

    /**
     * Uses the node's configuration and its monotonic clock.
     */
    public AiRateLimiterImpl() {
        this(AiRateLimits::current, System::nanoTime);
    }

    /**
     * @param settings  where the current limits are read from, on every check
     * @param nanoClock a monotonic clock in nanoseconds
     */
    AiRateLimiterImpl(final Supplier<AiRateLimits> settings, final LongSupplier nanoClock) {
        this.settings = settings;
        this.nanoClock = nanoClock;
        this.nextSweepNanos = new AtomicLong(nanoClock.getAsLong() + SWEEP_EVERY_NANOS);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Decision acquire(final String userId, final int units, final boolean stream) {
        final AiRateLimits limits = settings.get();
        final long now = nanoClock.getAsLong();
        sweepIfDue(now, limits.requestsPerMinute());

        if (!limits.enabled()) {
            if (!stream) {
                return Decision.allow(Outcome.DISABLED, Permit.NONE);
            }
            return takeStreamSlot(limits)
                    ? Decision.allow(Outcome.DISABLED, new Permit(null, nodeStreams))
                    : Decision.refuse(Outcome.NODE_CEILING, SLOT_RETRY_AFTER_SECONDS);
        }

        final int perMinute = limits.requestsPerMinute();
        if (units > perMinute) {
            return Decision.refuse(Outcome.TOO_MANY_UNITS, 0);
        }

        final UserTake take = takeUserSlot(userId, units, perMinute, limits.maxRunning());
        if (take.refusal() != null) {
            return take.refusal();
        }

        final UserBudget budget = take.budget();
        if (stream && !takeStreamSlot(limits)) {
            // The running slot is given back; the units stay used, as the spec requires.
            synchronized (budget) {
                budget.stopRunning();
            }
            return Decision.refuse(Outcome.NODE_CEILING, SLOT_RETRY_AFTER_SECONDS);
        }
        return Decision.allow(Outcome.GRANTED, new Permit(budget, stream ? nodeStreams : null));
    }

    /**
     * What {@link #takeUserSlot} did: the budget it took from, or why it refused.
     *
     * @param budget  the user's budget when a running slot and the units were taken
     * @param refusal the refusal otherwise
     */
    private record UserTake(UserBudget budget, Decision refusal) {
    }

    /**
     * Takes a running slot and the units together, or neither: the running cap is checked first,
     * then the rate, so a refusal by either uses no units and holds no slot.
     *
     * @param userId     the user
     * @param units      units the request uses
     * @param perMinute  the rate N
     * @param maxRunning the running cap M
     * @return what was taken, or the refusal
     */
    private UserTake takeUserSlot(final String userId, final int units, final int perMinute,
                                  final int maxRunning) {
        while (true) {
            final UserBudget budget = budgets.computeIfAbsent(userId,
                    id -> new UserBudget(perMinute, nanoClock.getAsLong()));
            synchronized (budget) {
                if (budget.removed()) {
                    continue; // the sweep dropped it after we looked it up; use the new entry
                }
                // The clock is read inside the lock, as Guava's RateLimiter does: readings then
                // reach the budget in the order the lock admits them, so no interval is credited
                // twice when one user's requests arrive together.
                budget.refill(nanoClock.getAsLong(), perMinute);
                if (budget.running() >= maxRunning) {
                    return new UserTake(null,
                            Decision.refuse(Outcome.RUNNING_CAP, SLOT_RETRY_AFTER_SECONDS));
                }
                if (budget.available() < units) {
                    return new UserTake(null, Decision.refuse(Outcome.RATE,
                            secondsUntil(units - budget.available(), perMinute)));
                }
                budget.spend(units);
                budget.startRunning();
                return new UserTake(budget, null);
            }
        }
    }

    /**
     * Takes a node stream slot, or refuses at the ceiling.
     *
     * @param limits the current limits
     * @return whether a slot was taken
     */
    private boolean takeStreamSlot(final AiRateLimits limits) {
        if (nodeStreams.incrementAndGet() > limits.maxConcurrentStreams()) {
            nodeStreams.decrementAndGet();
            return false;
        }
        return true;
    }

    /**
     * @param missingUnits units the user is short of
     * @param perMinute    the rate N
     * @return whole seconds until that many units have refilled, at least 1
     */
    private static int secondsUntil(final double missingUnits, final int perMinute) {
        final double seconds = missingUnits * SECONDS_PER_MINUTE / perMinute;
        // A hair of tolerance so floating-point noise never adds a whole second.
        return (int) Math.max(1, Math.ceil(seconds - 1e-9));
    }

    /**
     * Forgets users who have nothing running and a full budget, at most once a minute.
     *
     * <p>Removal is atomic with use: an entry is removed inside its own lock and marked, and a
     * caller that looked it up just before sees the mark and looks up a fresh entry. An entry with
     * requests running is never removed, so a running count is never lost.</p>
     *
     * @param now       the clock reading taken on entry, used only to decide whether the sweep is due
     * @param perMinute the rate N
     */
    private void sweepIfDue(final long now, final int perMinute) {
        final long due = nextSweepNanos.get();
        if (now - due < 0 || !nextSweepNanos.compareAndSet(due, now + SWEEP_EVERY_NANOS)) {
            return;
        }
        for (final String userId : budgets.keySet()) {
            budgets.computeIfPresent(userId, (id, budget) -> {
                synchronized (budget) {
                    budget.refill(nanoClock.getAsLong(), perMinute);
                    if (budget.running() == 0 && budget.available() >= perMinute) {
                        budget.markRemoved();
                        return null;
                    }
                    return budget;
                }
            });
        }
    }
}
