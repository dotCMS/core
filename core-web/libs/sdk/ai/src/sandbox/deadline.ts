import type { SandboxResult } from './types';

/** The result of an execution that ran out of its (unheld) time. */
export function timedOut<T>(timeout: number, startTime: number): SandboxResult<T> {
    return {
        success: false,
        error: {
            name: 'TimeoutError',
            code: 'TIMEOUT',
            message: `Execution timed out after ${timeout}ms`
        },
        logs: [],
        executionTime: performance.now() - startTime
    };
}

/** The result of an execution its caller cancelled. */
export function aborted<T>(startTime: number): SandboxResult<T> {
    return {
        success: false,
        error: { name: 'AbortError', code: 'ABORT', message: 'Execution was cancelled' },
        logs: [],
        executionTime: performance.now() - startTime
    };
}

/**
 * Stops a sandbox's wall-clock timeout while the host holds it, for host work that is not the
 * code's own time: waiting for a person to approve a request, say. Holds nest; the clock runs
 * again when the last one is released. One per execution.
 */
export class TimeoutHold {
    #holds = 0;
    readonly #listeners = new Set<(held: boolean) => void>();

    /** Whether at least one hold is in force. */
    get held(): boolean {
        return this.#holds > 0;
    }

    /** Stop the clock until the returned function is called. Calling it twice releases once. */
    hold(): () => void {
        if (this.#holds++ === 0) {
            this.#emit(true);
        }
        let released = false;

        return () => {
            if (released) {
                return;
            }
            released = true;
            if (--this.#holds === 0) {
                this.#emit(false);
            }
        };
    }

    /** Be told when the clock stops (`true`) and starts again (`false`). Returns an unsubscribe. */
    subscribe(listener: (held: boolean) => void): () => void {
        this.#listeners.add(listener);

        return () => this.#listeners.delete(listener);
    }

    #emit(held: boolean): void {
        for (const listener of this.#listeners) {
            listener(held);
        }
    }
}

export interface DeadlineOptions {
    /** Unheld milliseconds before `onExpire`. */
    ms: number;
    /** Pauses the countdown while held. */
    hold?: TimeoutHold;
    /** Ends the execution early, through `onAbort`. */
    signal?: AbortSignal;
    onExpire(): void;
    onAbort(): void;
}

/**
 * The countdown both worker backends run: `onExpire` after `ms` of time the host did not
 * hold, or `onAbort` as soon as `signal` aborts (at once if it already has). Returns the
 * function that cancels both, called when the execution settles on its own.
 */
export function startDeadline({
    ms,
    hold,
    signal,
    onExpire,
    onAbort
}: DeadlineOptions): () => void {
    let remaining = ms;
    let startedAt = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;

    const run = () => {
        startedAt = performance.now();
        timer = setTimeout(onExpire, remaining);
    };
    const pause = () => {
        if (timer !== undefined) {
            clearTimeout(timer);
            timer = undefined;
            remaining = Math.max(0, remaining - (performance.now() - startedAt));
        }
    };

    const unsubscribe = hold?.subscribe((held) => (held ? pause() : run()));
    if (!hold?.held) {
        run();
    }

    signal?.addEventListener('abort', onAbort, { once: true });
    if (signal?.aborted) {
        queueMicrotask(onAbort);
    }

    return () => {
        pause();
        unsubscribe?.();
        signal?.removeEventListener('abort', onAbort);
    };
}
