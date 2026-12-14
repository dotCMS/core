import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';
import { describe, expect, it } from 'vitest';

import { DotActiveJobEntry, DotJobStatusAnswer } from '@dotcms/dotcms-models';

import { DotJobQueueService } from './dot-job-queue.service';

describe('DotJobQueueService', () => {
    let spectator: SpectatorHttp<DotJobQueueService>;
    const createHttp = createHttpFactory(DotJobQueueService);

    const read = () => {
        let runs: string[] | undefined;

        spectator.service
            .readActiveJobs<
                { label?: string },
                string
            >('someQueue', (job: DotActiveJobEntry<{ label?: string }>) => `${job.id}:${job.parameters?.label}`)
            .subscribe((value) => (runs = value));

        return { runs: () => runs };
    };

    it("should read the queue's active listing in one large page", () => {
        spectator = createHttp();
        read();

        const req = spectator.expectOne(
            '/api/v1/jobs/someQueue/active?pageSize=100',
            HttpMethod.GET
        );

        expect(req.request.params.get('pageSize')).toBe('100');
    });

    it('should keep only the runs still working, mapped by the caller', () => {
        // The listing answers every run not in a terminal state, failed and abandoned included.
        spectator = createHttp();
        const { runs } = read();

        spectator.expectOne('/api/v1/jobs/someQueue/active?pageSize=100', HttpMethod.GET).flush({
            entity: {
                jobs: [
                    { id: 'a', state: 'RUNNING', parameters: { label: 'one' } },
                    { id: 'b', state: 'FAILED', parameters: { label: 'two' } },
                    { id: 'c', state: 'PENDING', parameters: { label: 'three' } }
                ]
            }
        });

        expect(runs()).toEqual(['a:one', 'c:three']);
    });

    it('should answer no runs when the read fails, rather than erroring', () => {
        spectator = createHttp();
        const { runs } = read();

        spectator
            .expectOne('/api/v1/jobs/someQueue/active?pageSize=100', HttpMethod.GET)
            .flush(null, { status: 500, statusText: 'Server Error' });

        expect(runs()).toEqual([]);
    });

    it('should answer no runs when the body carries no jobs', () => {
        spectator = createHttp();
        const { runs } = read();

        spectator.expectOne('/api/v1/jobs/someQueue/active?pageSize=100', HttpMethod.GET).flush({});

        expect(runs()).toEqual([]);
    });
    describe('readJobStatus', () => {
        const readStatus = () => {
            let answer: DotJobStatusAnswer<{ label?: string }> | undefined;
            let errored = false;

            spectator.service.readJobStatus<{ label?: string }>('job-1').subscribe({
                next: (value) => (answer = value),
                error: () => (errored = true)
            });

            return { answer: () => answer, errored: () => errored };
        };

        it("should answer the job from the status read's entity", () => {
            spectator = createHttp();
            const { answer } = readStatus();

            const job = {
                id: 'job-1',
                queueName: 'someQueue',
                state: 'SUCCESS',
                parameters: { label: 'one' },
                result: { metadata: { total: 2 } }
            };

            spectator.expectOne('/api/v1/jobs/job-1/status', HttpMethod.GET).flush({ entity: job });

            expect(answer()).toEqual({ kind: 'job', job });
        });

        it('should answer gone when the server no longer knows the job', () => {
            spectator = createHttp();
            const { answer, errored } = readStatus();

            spectator
                .expectOne('/api/v1/jobs/job-1/status', HttpMethod.GET)
                .flush(null, { status: 404, statusText: 'Not Found' });

            expect(answer()).toEqual({ kind: 'gone' });
            expect(errored()).toBe(false);
        });

        it.each([
            [500, 'Server Error'],
            [403, 'Forbidden'],
            [401, 'Unauthorized']
        ])('should answer error, without erroring, on a %s', (status, statusText) => {
            spectator = createHttp();
            const { answer, errored } = readStatus();

            spectator
                .expectOne('/api/v1/jobs/job-1/status', HttpMethod.GET)
                .flush(null, { status, statusText });

            expect(answer()).toEqual({ kind: 'error' });
            expect(errored()).toBe(false);
        });

        it('should answer error, without erroring, on a network failure', () => {
            spectator = createHttp();
            const { answer, errored } = readStatus();

            spectator
                .expectOne('/api/v1/jobs/job-1/status', HttpMethod.GET)
                .error(new ProgressEvent('error'));

            expect(answer()).toEqual({ kind: 'error' });
            expect(errored()).toBe(false);
        });

        it('should answer error when the body carries no job', () => {
            spectator = createHttp();
            const { answer } = readStatus();

            spectator.expectOne('/api/v1/jobs/job-1/status', HttpMethod.GET).flush({});

            expect(answer()).toEqual({ kind: 'error' });
        });
    });
});
