import { DotBatchOutcome, DotJob, DotJobState } from '@dotcms/dotcms-models';

/**
 * The states a job's completion event is sent for: success, a cancel that went through, and the
 * two permanent failures. `FAILED` and `ABANDONED` are left out: the server either runs the job
 * again or moves it to a permanent state and sends the event then.
 */
const COMPLETION_STATES: readonly DotJobState[] = [
    'SUCCESS',
    'FAILED_PERMANENTLY',
    'ABANDONED_PERMANENTLY',
    'CANCELED'
];

/** Whether a job in this state has had, or would have had, its completion event sent. */
export const isJobCompletionState = (state: DotJobState): boolean =>
    COMPLETION_STATES.includes(state);

const BATCH_OUTCOME_KEYS = [
    'total',
    'processed',
    'successCount',
    'failedCount',
    'skippedCount',
    'results',
    'duplicateSubmission'
] as const;

/**
 * The batch outcome a finished job recorded in `result.metadata`, with only the keys it has: a
 * job that recorded nothing yields `{}`, which the Drive reads as "no outcome", as it does for an
 * event without counters.
 */
export function toBatchOutcome<TReason extends string>(
    job: DotJob<unknown>
): Partial<DotBatchOutcome<TReason>> {
    const metadata = job.result?.metadata ?? {};

    return Object.fromEntries(
        BATCH_OUTCOME_KEYS.filter(
            (key) => metadata[key] !== undefined && metadata[key] !== null
        ).map((key) => [key, metadata[key]])
    ) as Partial<DotBatchOutcome<TReason>>;
}
