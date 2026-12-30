import { describe, expect, it } from 'vitest';

import { DOT_JOB_STATES, DotJob, DotJobState } from '@dotcms/dotcms-models';

import {
    settlesBulkUpload,
    toBulkUploadActiveRun,
    toBulkUploadCompletedEvent
} from './dot-upload-file.job-mappers';

type UploadParameters = { userId?: string; baseType?: string; stagedFiles?: unknown[] };

const job = (overrides: Partial<DotJob<UploadParameters>> = {}): DotJob<UploadParameters> => ({
    id: 'job-1',
    state: 'SUCCESS',
    parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}, {}, {}] },
    ...overrides
});

describe('bulk upload job mappers', () => {
    it('should map a job to the run the active listing restores', () => {
        expect(toBulkUploadActiveRun(job())).toEqual({
            id: 'job-1',
            userId: 'u1',
            fileCount: 3,
            baseType: 'FILEASSET'
        });
    });

    it('should count no files when the job recorded none', () => {
        expect(toBulkUploadActiveRun(job({ parameters: {} })).fileCount).toBe(0);
    });

    it('should map a finished job to the completion event the server sends', () => {
        const results = [{ key: 'a.png', status: 'SUCCESS' }];

        expect(
            toBulkUploadCompletedEvent(
                job({
                    state: 'SUCCESS',
                    result: {
                        metadata: {
                            total: 3,
                            processed: 3,
                            successCount: 2,
                            failedCount: 1,
                            skippedCount: 0,
                            results,
                            duplicateSubmission: false
                        }
                    }
                })
            )
        ).toEqual({
            jobId: 'job-1',
            state: 'SUCCESS',
            total: 3,
            processed: 3,
            successCount: 2,
            failedCount: 1,
            skippedCount: 0,
            results,
            duplicateSubmission: false
        });
    });

    it('should carry only the job id and state when the job recorded no outcome', () => {
        expect(toBulkUploadCompletedEvent(job({ state: 'FAILED_PERMANENTLY' }))).toEqual({
            jobId: 'job-1',
            state: 'FAILED_PERMANENTLY'
        });
    });

    it('should settle only on the states the completion event is sent for', () => {
        const settling: DotJobState[] = [
            'SUCCESS',
            'FAILED_PERMANENTLY',
            'ABANDONED_PERMANENTLY',
            'CANCELED'
        ];

        expect(DOT_JOB_STATES.filter((state) => settlesBulkUpload(state))).toEqual(settling);
    });
});
