import { PolicyError, ValidationError } from '../sandbox/errors';

import type { RequestMeter } from './request-engine';

/** The most requests one `run(code)` (one `execute` or `search` call) may make, by default. */
export const DEFAULT_REQUESTS_PER_CALL = 20;

/** The most requests one turn (a user message and the agent loop answering it) may make, by default. */
export const DEFAULT_REQUESTS_PER_TURN = 50;

/** The two limits of a {@link RequestBudget}. Each defaults to its `DEFAULT_REQUESTS_PER_*`. */
export interface RequestLimits {
    /** The most requests one `run(code)` may make. */
    perCall?: number;
    /** The most requests all runs together may make between two `startTurn()` calls. */
    perTurn?: number;
}

/**
 * Caps the requests model-written code makes through `api.request`: so many per call, so many
 * per turn. Give one to a runtime or a connection as `budget`; without one, nothing is capped.
 *
 * The library does not know what a turn is, so the host says when one starts: it creates one
 * budget for the conversation and calls {@link startTurn} for each user message.
 *
 * Every request the code asks for counts, including one the policy refuses or the user denies;
 * a malformed path fails before it is counted.
 * A request over a limit is refused with a `PolicyError` before the policy or the user is asked,
 * and does not count. The runtime's own reads of the instance context do not count either.
 */
export interface RequestBudget {
    readonly perCall: number;
    readonly perTurn: number;
    /** Starts a new turn: the per-turn count goes back to zero. */
    startTurn(): void;
    /** The meter for one `run(code)`: its per-call count starts at zero. Used by the runtime. */
    startCall(): RequestMeter;
}

/**
 * A {@link RequestBudget} with these limits, each a positive whole number (`Infinity` turns one
 * off). A limit that is not throws a `ValidationError`: this bounds what model code can do, so a
 * typo must fail loudly rather than switch the bound off.
 */
export function createRequestBudget(limits: RequestLimits = {}): RequestBudget {
    const perCall = checkLimit('perCall', limits.perCall ?? DEFAULT_REQUESTS_PER_CALL);
    const perTurn = checkLimit('perTurn', limits.perTurn ?? DEFAULT_REQUESTS_PER_TURN);
    let usedThisTurn = 0;

    return {
        perCall,
        perTurn,
        startTurn() {
            usedThisTurn = 0;
        },
        startCall() {
            let usedThisCall = 0;

            return ({ method, path }) => {
                // The turn first: once it is used up, no other call can help either.
                if (usedThisTurn >= perTurn) {
                    throw new PolicyError(
                        `Request ${method} ${path} refused: the requests for this user message ` +
                            `are used up (${perTurn} requests per turn). Do not try again in ` +
                            `this turn; tell the user what was done and what is left.`,
                        method,
                        path
                    );
                }
                if (usedThisCall >= perCall) {
                    throw new PolicyError(
                        `Request ${method} ${path} refused: this call already made the most ` +
                            `requests one call may make (${perCall} requests per call). Do the ` +
                            `work in fewer requests (a batch endpoint, a search instead of one ` +
                            `read per item), or narrow it and continue in another call.`,
                        method,
                        path
                    );
                }
                usedThisCall++;
                usedThisTurn++;
            };
        }
    };
}

function checkLimit(name: keyof RequestLimits, value: number): number {
    if (value === Infinity || (Number.isInteger(value) && value > 0)) {
        return value;
    }

    throw new ValidationError(
        `Request budget \`${name}\` must be a positive whole number or Infinity, got ${value}.`
    );
}
