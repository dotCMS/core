package com.dotcms.ai.ratelimit;

/**
 * The answer to one limit check: whether the request may run, and if not, why and for how long
 * the caller should wait.
 *
 * <p>Carries no HTTP. Each endpoint family turns a refusal into its own error shape, so the limiter
 * stays the same whichever family asked.</p>
 *
 * @param outcome           what the check decided
 * @param retryAfterSeconds for a refusal, the whole seconds to wait before retrying; 0 otherwise
 * @param permit            for a request allowed to run, what it took and must give back;
 *                          {@link Permit#NONE} otherwise
 * @author hassandotcms
 */
public record Decision(Outcome outcome, int retryAfterSeconds, Permit permit) {

    /** What a limit check decided. */
    public enum Outcome {
        /** The request may run; the per-user limits applied. */
        GRANTED,
        /** The request may run; the per-user limits are turned off. */
        DISABLED,
        /** Refused: the user has used up their requests for now. */
        RATE,
        /** Refused: the user already has the most requests running that they may. */
        RUNNING_CAP,
        /** Refused: this node is already serving its most streamed answers. */
        NODE_CEILING,
        /** Refused: the request needs more units than the per-minute rate, so it can never fit. */
        TOO_MANY_UNITS
    }

    /**
     * @return whether the request may run
     */
    public boolean allowed() {
        return outcome == Outcome.GRANTED || outcome == Outcome.DISABLED;
    }

    /**
     * @param outcome the allowed outcome
     * @param permit  what the request took
     * @return a decision letting the request run
     */
    static Decision allow(final Outcome outcome, final Permit permit) {
        return new Decision(outcome, 0, permit);
    }

    /**
     * @param outcome           the refusal
     * @param retryAfterSeconds how long the caller should wait
     * @return a decision refusing the request; it holds nothing
     */
    static Decision refuse(final Outcome outcome, final int retryAfterSeconds) {
        return new Decision(outcome, retryAfterSeconds, Permit.NONE);
    }
}
