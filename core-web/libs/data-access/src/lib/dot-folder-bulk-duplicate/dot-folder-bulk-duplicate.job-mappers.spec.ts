import { describe, expect, it } from 'vitest';

import { DOT_JOB_STATES, DotJob, DotJobState } from '@dotcms/dotcms-models';

import {
    settlesFolderDuplicate,
    toFolderDuplicateActiveRun,
    toFolderDuplicateCompletedEvent
} from './dot-folder-bulk-duplicate.job-mappers';

type Parameters = { userId?: string; assetPaths?: string[] };

const job = (overrides: Partial<DotJob<Parameters>> = {}): DotJob<Parameters> => ({
    id: 'job-1',
    state: 'SUCCESS',
    parameters: { userId: 'u1', assetPaths: ['//site/a/'] },
    ...overrides
});

describe('folder duplicate job mappers', () => {
    it('should map a job to the run the active listing restores', () => {
        expect(toFolderDuplicateActiveRun(job())).toEqual({
            id: 'job-1',
            userId: 'u1',
            assetPaths: ['//site/a/']
        });
    });

    it('should map a finished job to the completion event the Drive reads', () => {
        const results = [{ key: '//site/a/', status: 'FAILED', reason: 'IN_USE' }];

        expect(
            toFolderDuplicateCompletedEvent(
                job({
                    state: 'CANCELED',
                    result: {
                        metadata: {
                            total: 3,
                            processed: 2,
                            successCount: 1,
                            failedCount: 1,
                            skippedCount: 1,
                            results,
                            stoppedAt: '//site/c/'
                        }
                    }
                })
            )
        ).toEqual({
            jobId: 'job-1',
            state: 'CANCELED',
            total: 3,
            processed: 2,
            successCount: 1,
            failedCount: 1,
            skippedCount: 1,
            results
        });
    });

    it('should carry only the job id and state when the job recorded no outcome', () => {
        expect(toFolderDuplicateCompletedEvent(job({ state: 'ABANDONED_PERMANENTLY' }))).toEqual({
            jobId: 'job-1',
            state: 'ABANDONED_PERMANENTLY'
        });
    });

    it('should settle only on the states the completion event is sent for', () => {
        const settling: DotJobState[] = [
            'SUCCESS',
            'FAILED_PERMANENTLY',
            'ABANDONED_PERMANENTLY',
            'CANCELED'
        ];

        expect(DOT_JOB_STATES.filter((state) => settlesFolderDuplicate(state))).toEqual(settling);
    });
});
