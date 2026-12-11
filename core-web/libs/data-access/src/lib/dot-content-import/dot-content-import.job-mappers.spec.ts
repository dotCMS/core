import { describe, expect, it } from 'vitest';

import { DOT_JOB_STATES, DotImportJobParameters, DotJob, DotJobState } from '@dotcms/dotcms-models';

import {
    settlesImport,
    toActiveImport,
    toImportCompletedEvent
} from './dot-content-import.job-mappers';

const job = (
    overrides: Partial<DotJob<DotImportJobParameters>> = {}
): DotJob<DotImportJobParameters> => ({
    id: 'job-1',
    state: 'SUCCESS',
    parameters: { cmd: 'publish', userId: 'u1', contentType: 'Blog', fileName: 'posts.csv' },
    ...overrides
});

describe('CSV import job mappers', () => {
    it('should map a publish job to the import the active listing restores', () => {
        expect(toActiveImport(job())).toEqual({ id: 'job-1', userId: 'u1', fileName: 'posts.csv' });
    });

    it("should name the import after its content type when the file name wasn't recorded", () => {
        expect(
            toActiveImport(
                job({ parameters: { cmd: 'publish', userId: 'u1', contentType: 'Blog' } })
            )?.fileName
        ).toBe('Blog');
    });

    it('should leave a preview out', () => {
        expect(toActiveImport(job({ parameters: { cmd: 'preview', userId: 'u1' } }))).toBeNull();
    });

    it('should map a finished job to the completion event the server sends', () => {
        expect(
            toImportCompletedEvent(
                job({
                    state: 'SUCCESS',
                    result: {
                        metadata: { data: { summary: { created: 4, updated: 2, failed: 1 } } }
                    }
                })
            )
        ).toEqual({
            jobId: 'job-1',
            state: 'SUCCESS',
            cmd: 'publish',
            created: 4,
            updated: 2,
            failed: 1
        });
    });

    it("should carry the job's error message when it failed", () => {
        expect(
            toImportCompletedEvent(
                job({ state: 'FAILED', result: { errorDetail: { message: 'Bad header' } } })
            )
        ).toEqual({ jobId: 'job-1', state: 'FAILED', cmd: 'publish', message: 'Bad header' });
    });

    it('should settle on the states the completion event is sent for, failed included', () => {
        const settling: DotJobState[] = [
            'SUCCESS',
            'FAILED',
            'FAILED_PERMANENTLY',
            'ABANDONED_PERMANENTLY',
            'CANCELED'
        ];

        expect(DOT_JOB_STATES.filter((state) => settlesImport(state))).toEqual(settling);
    });
});
