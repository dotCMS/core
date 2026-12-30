import {
    DotFolderBulkDeleteCompletedEvent,
    DotFolderDeleteActiveRun,
    DotFolderDeleteFailureReason,
    DotJob,
    DotJobState
} from '@dotcms/dotcms-models';

import { isJobCompletionState, toBatchOutcome } from '../dot-job-queue/dot-job-outcome';

/** The parameters a bulk folder delete job is submitted with, as far as the Drive reads them. */
export interface DotFolderBulkDeleteJobParameters {
    userId?: string;
    paths?: { path?: string }[];
}

/**
 * A bulk folder delete job as the run whose folders the Drive marks busy. A run with no readable
 * paths marks nothing, which is the same outcome as not knowing about it.
 */
export const toFolderDeleteActiveRun = (
    job: Pick<DotJob<DotFolderBulkDeleteJobParameters>, 'id' | 'state' | 'parameters'>
): DotFolderDeleteActiveRun => ({
    id: job.id,
    state: job.state,
    userId: job.parameters?.userId,
    paths: (job.parameters?.paths ?? [])
        .map((entry) => entry?.path)
        .filter((path): path is string => !!path)
});

/** A finished bulk folder delete job as the completion event the Drive reads. */
export const toFolderDeleteCompletedEvent = (
    job: DotJob<DotFolderBulkDeleteJobParameters>
): DotFolderBulkDeleteCompletedEvent => ({
    jobId: job.id,
    state: job.state,
    ...toBatchOutcome<DotFolderDeleteFailureReason>(job)
});

/** Whether a bulk folder delete in this state is over, with its outcome to show. */
export const settlesFolderDelete = (state: DotJobState): boolean => isJobCompletionState(state);
