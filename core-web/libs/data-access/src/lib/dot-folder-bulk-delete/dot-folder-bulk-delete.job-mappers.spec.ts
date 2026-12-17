import { describe, expect, it } from 'vitest';

import { DOT_JOB_STATES, DotJob, DotJobState } from '@dotcms/dotcms-models';

import {
    settlesFolderDelete,
    toFolderDeleteActiveRun,
    toFolderDeleteCompletedEvent
} from './dot-folder-bulk-delete.job-mappers';

type Parameters = { userId?: string; paths?: { path?: string }[] };

const job = (overrides: Partial<DotJob<Parameters>> = {}): DotJob<Parameters> => ({
    id: 'job-1',
    state: 'SUCCESS',
    parameters: { paths: [{ path: '//site/a/' }, {}, { path: '//site/b/' }] },
    ...overrides
});

describe('folder delete job mappers', () => {
    it('should map a job to the run the active listing restores', () => {
        expect(toFolderDeleteActiveRun(job())).toEqual({
            id: 'job-1',
            state: 'SUCCESS',
            paths: ['//site/a/', '//site/b/']
        });
    });

    it("should carry who submitted the run, so the Drive can tell its author's own", () => {
        expect(
            toFolderDeleteActiveRun(
                job({ parameters: { userId: 'u1', paths: [{ path: '//site/a/' }] } })
            )
        ).toEqual({ id: 'job-1', state: 'SUCCESS', userId: 'u1', paths: ['//site/a/'] });
    });

    it('should map a finished job to the completion event the Drive reads', () => {
        const results = [{ key: '//site/a/', status: 'FAILED', reason: 'IN_USE' }];

        expect(
            toFolderDeleteCompletedEvent(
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
        expect(toFolderDeleteCompletedEvent(job({ state: 'ABANDONED_PERMANENTLY' }))).toEqual({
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

        expect(DOT_JOB_STATES.filter((state) => settlesFolderDelete(state))).toEqual(settling);
    });
});
