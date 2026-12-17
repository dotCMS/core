import {
    DotBulkUploadActiveRun,
    DotBulkUploadCompletedEvent,
    DotBulkUploadFailureReason,
    DotJob,
    DotJobState
} from '@dotcms/dotcms-models';

import { isJobCompletionState, toBatchOutcome } from '../dot-job-queue/dot-job-outcome';

/** The parameters a bulk upload job is submitted with, as far as the Drive reads them. */
export interface DotBulkUploadJobParameters {
    userId?: string;
    baseType?: string;
    stagedFiles?: unknown[];
}

/** A bulk upload job as the batch the Drive restores while it runs. */
export const toBulkUploadActiveRun = (
    job: Pick<DotJob<DotBulkUploadJobParameters>, 'id' | 'parameters'>
): DotBulkUploadActiveRun => ({
    id: job.id,
    userId: job.parameters?.userId,
    fileCount: job.parameters?.stagedFiles?.length ?? 0,
    baseType: job.parameters?.baseType
});

/** A finished bulk upload job as the `BULK_UPLOAD_COMPLETED` event the server sends for it. */
export const toBulkUploadCompletedEvent = (
    job: DotJob<DotBulkUploadJobParameters>
): DotBulkUploadCompletedEvent => ({
    jobId: job.id,
    state: job.state,
    ...toBatchOutcome<DotBulkUploadFailureReason>(job)
});

/** Whether a bulk upload in this state is over, with its outcome to show. */
export const settlesBulkUpload = (state: DotJobState): boolean => isJobCompletionState(state);
