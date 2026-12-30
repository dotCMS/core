import {
    DotFolderBulkDuplicateCompletedEvent,
    DotFolderBulkDuplicateReason,
    DotFolderDuplicateActiveRun,
    DotJob,
    DotJobState
} from '@dotcms/dotcms-models';

import { isJobCompletionState, toBatchOutcome } from '../dot-job-queue/dot-job-outcome';

/** The parameters a folder duplicate job is submitted with, as far as the Drive reads them. */
export interface DotFolderBulkDuplicateJobParameters {
    userId?: string;
    assetPaths?: string[];
}

/** A folder duplicate job as the run the Drive restores while it runs. */
export const toFolderDuplicateActiveRun = (
    job: Pick<DotJob<DotFolderBulkDuplicateJobParameters>, 'id' | 'parameters'>
): DotFolderDuplicateActiveRun => ({
    id: job.id,
    userId: job.parameters?.userId,
    assetPaths: job.parameters?.assetPaths ?? []
});

/** A finished folder duplicate job as the completion event the Drive reads. */
export const toFolderDuplicateCompletedEvent = (
    job: DotJob<DotFolderBulkDuplicateJobParameters>
): DotFolderBulkDuplicateCompletedEvent => ({
    jobId: job.id,
    state: job.state,
    ...toBatchOutcome<DotFolderBulkDuplicateReason>(job)
});

/** Whether a folder duplicate in this state is over, with its outcome to show. */
export const settlesFolderDuplicate = (state: DotJobState): boolean => isJobCompletionState(state);
