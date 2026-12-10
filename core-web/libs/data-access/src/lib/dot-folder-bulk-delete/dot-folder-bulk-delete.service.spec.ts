import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotFolderBulkDeleteSubmitResponse, DotFolderDeleteActiveRun } from '@dotcms/dotcms-models';

import {
    DotFolderBulkDeleteRefusal,
    DotFolderBulkDeleteService
} from './dot-folder-bulk-delete.service';

/**
 * Submission half of bulk folder delete (#37063).
 *
 * The server half is specified but not yet implemented, so every expectation here is written
 * against the merged contract
 * (`specs/37063-bulk-folder-delete-frontend/contracts/client-requirements.md`) rather than against
 * anything observed. The first-contact checklist in that feature's `quickstart.md` lists what to
 * re-verify the day the real endpoint answers.
 */
describe('DotFolderBulkDeleteService', () => {
    let spectator: SpectatorHttp<DotFolderBulkDeleteService>;

    const createHttp = createHttpFactory(DotFolderBulkDeleteService);

    const SUBMIT_URL = '/api/v1/assets/folders/_bulkdelete';

    const PATH_A = '//demo.dotcms.com/old-a/';
    const PATH_B = '//demo.dotcms.com/old-b/';

    beforeEach(() => {
        spectator = createHttp();
    });

    describe('submit', () => {
        it('should send every selected path, unfiltered', () => {
            spectator.service.submit([PATH_A, PATH_B]).subscribe();

            const req = spectator.expectOne(SUBMIT_URL, HttpMethod.POST);

            // The client never drops a folder from the submission on its own reading of rights: a
            // selection the author may only partly delete goes whole and the refusals come back per
            // path (FR-004a). Silently shrinking a destructive action is the worse failure.
            expect(req.request.body).toEqual({ assetPaths: [PATH_A, PATH_B] });
        });

        it('should emit the accepted run handle', () => {
            let emitted: DotFolderBulkDeleteSubmitResponse | undefined;
            spectator.service.submit([PATH_A]).subscribe((result) => (emitted = result));

            spectator.expectOne(SUBMIT_URL, HttpMethod.POST).flush({
                entity: {
                    jobId: 'run-1',
                    statusUrl: '/api/v1/jobs/run-1/status',
                    submitted: 1
                }
            });

            expect(emitted).toEqual({
                jobId: 'run-1',
                statusUrl: '/api/v1/jobs/run-1/status',
                submitted: 1
            });
        });

        it('should carry the count the SERVER accepted, not the count submitted', () => {
            // The two disagree whenever the server drops a duplicate or a nested path. Everything
            // downstream — what gets marked, what the report counts — uses the server's number, so
            // the first screen and the last agree by construction (CR-01, CR-03).
            let emitted: DotFolderBulkDeleteSubmitResponse | undefined;
            spectator.service.submit([PATH_A, PATH_B]).subscribe((result) => (emitted = result));

            spectator.expectOne(SUBMIT_URL, HttpMethod.POST).flush({
                entity: { jobId: 'run-1', statusUrl: '/api/v1/jobs/run-1/status', submitted: 1 }
            });

            expect(emitted?.submitted).toBe(1);
        });
    });

    describe('refusals', () => {
        /**
         * The four refusals must stay distinguishable, because each needs different copy (CR-02).
         * The overlap one is the only refusal an ordinary author can actually provoke.
         */
        const refusalFor = (
            status: number,
            // The shape `flush` actually takes. `unknown` here is not "anything": the only bodies
            // this helper is ever handed are error envelopes, and saying so keeps the call sites
            // honest instead of widening the boundary.
            body: object
        ): DotFolderBulkDeleteRefusal | undefined => {
            let refusal: DotFolderBulkDeleteRefusal | undefined;

            spectator.service.submit([PATH_A]).subscribe({
                error: (error: DotFolderBulkDeleteRefusal) => (refusal = error)
            });

            spectator
                .expectOne(SUBMIT_URL, HttpMethod.POST)
                .flush(body, { status, statusText: 'refused' });

            return refusal;
        };

        /** The REST layer's `ErrorEntity` body, as the backend half pinned it. */
        const errorBody = (errorCode: string, message = 'diagnostic') => ({
            errors: [{ errorCode, message, fieldName: 'assetPaths' }]
        });

        it('should separate the two 400s by errorCode, since status cannot', () => {
            // The gap this client raised and the backend half settled: an empty selection and one
            // over the maximum both answer 400 and need different copy.
            expect(refusalFor(400, errorBody('OVER_MAX_PATHS'))?.kind).toBe('OVER_MAX_PATHS');
            expect(refusalFor(400, errorBody('EMPTY_SELECTION'))?.kind).toBe('EMPTY_SELECTION');
        });

        it('should report a caller with no entitlement as its own refusal', () => {
            expect(refusalFor(403, errorBody('NOT_ENTITLED'))?.kind).toBe('NOT_ENTITLED');
        });

        it('should report an overlapping run as its own refusal', () => {
            const refusal = refusalFor(409, errorBody('OVERLAPPING_RUN'));

            expect(refusal?.kind).toBe('OVERLAPPING_RUN');
        });

        it('should never carry who started the other run', () => {
            // The refused author cannot see that run at all, so naming its submitter would leak it.
            // The backend half answered this by construction: the body has no field a user id could
            // occupy (FR-040, backend FR-029a).
            const refusal = refusalFor(
                409,
                errorBody('OVERLAPPING_RUN', 'another deletion is already running for //d/a/')
            );

            expect(JSON.stringify(refusal)).not.toMatch(/userId|user_id|submitter/i);
        });

        it('should fall back rather than guess between the two 400s', () => {
            // An older instance, or a failure that never reached the endpoint's error handling.
            // Guessing would tell an author they selected nothing when they hit a ceiling.
            expect(refusalFor(400, {})?.kind).toBe('UNCLASSIFIED');
        });

        it('should still recognise a 403 with no body', () => {
            expect(refusalFor(403, {})?.kind).toBe('NOT_ENTITLED');
        });

        it('should fall back to an unclassified refusal rather than swallowing an unknown status', () => {
            expect(refusalFor(500, {})?.kind).toBe('UNCLASSIFIED');
        });

        it('should keep the underlying response available for logging', () => {
            const refusal = refusalFor(403, {});

            // Diagnostics belong in the console, never on screen — the same rule that keeps the
            // server's per-path `message` out of the UI (CR-04).
            expect(refusal?.response).toBeInstanceOf(HttpErrorResponse);
        });
    });

    describe('readActiveRuns', () => {
        // One large page: the listing pages at 20 by default and is not scoped to the reader, so
        // other authors' runs could otherwise push this author's own past the first page.
        const ACTIVE_URL = '/api/v1/jobs/folderBulkDelete/active?pageSize=100';

        const flushJobs = (jobs: unknown[]): void => {
            spectator.expectOne(ACTIVE_URL, HttpMethod.GET).flush({ entity: { jobs } });
        };

        it("should read the queue's active runs", () => {
            spectator.service.readActiveRuns().subscribe();

            spectator.expectOne(ACTIVE_URL, HttpMethod.GET);
        });

        it('should keep only runs that are genuinely in progress', () => {
            // THE trap in this feature (CR-10). The listing returns every NON-TERMINAL run — failed
            // and abandoned included — so reading it unfiltered marks folders whose delete already
            // failed, and they stay marked until the framework moves them on. The symptom reads in
            // QA as "sometimes folders stay marked forever", which looks like a client defect.
            let runs: DotFolderDeleteActiveRun[] | undefined;
            spectator.service.readActiveRuns().subscribe((result) => (runs = result));

            flushJobs([
                { id: 'running', state: 'RUNNING', parameters: { paths: [{ path: PATH_A }] } },
                { id: 'pending', state: 'PENDING', parameters: { paths: [{ path: PATH_B }] } },
                { id: 'failed', state: 'FAILED', parameters: { paths: [{ path: '//x/failed/' }] } },
                {
                    id: 'abandoned',
                    state: 'ABANDONED',
                    parameters: { paths: [{ path: '//x/gone/' }] }
                },
                { id: 'done', state: 'SUCCESS', parameters: { paths: [{ path: '//x/done/' }] } }
            ]);

            expect(runs?.map((run) => run.id)).toEqual(['running', 'pending']);
        });

        it("should unpack each run's folders out of the job parameters", () => {
            // The queue stores `paths: [{ path }]`, not a flat list of strings: an entry is an
            // object so it can carry more than a path, and a folder identifier is already announced
            // for it. Unpacking here is what keeps that addition out of the store.
            let runs: DotFolderDeleteActiveRun[] | undefined;
            spectator.service.readActiveRuns().subscribe((result) => (runs = result));

            flushJobs([
                {
                    id: 'two-folders',
                    state: 'RUNNING',
                    parameters: {
                        userId: 'dotcms.org.1',
                        paths: [{ path: PATH_A }, { path: PATH_B }]
                    }
                }
            ]);

            expect(runs).toEqual([
                {
                    id: 'two-folders',
                    state: 'RUNNING',
                    userId: 'dotcms.org.1',
                    paths: [PATH_A, PATH_B]
                }
            ]);
        });

        it('should keep a run whose parameters carry no readable folders', () => {
            // Marking nothing is the same outcome as not knowing about the run, and dropping it
            // would lose the id the completion signal later clears by.
            let runs: DotFolderDeleteActiveRun[] | undefined;
            spectator.service.readActiveRuns().subscribe((result) => (runs = result));

            flushJobs([{ id: 'bare', state: 'RUNNING', parameters: { userId: 'dotcms.org.1' } }]);

            expect(runs).toEqual([
                { id: 'bare', state: 'RUNNING', userId: 'dotcms.org.1', paths: [] }
            ]);
        });

        it('should treat a cancelling run as still in progress', () => {
            // The folders are still being deleted while the cancellation takes effect between them.
            let runs: DotFolderDeleteActiveRun[] | undefined;
            spectator.service.readActiveRuns().subscribe((result) => (runs = result));

            flushJobs([
                { id: 'c', state: 'CANCELLING', parameters: { paths: [{ path: PATH_A }] } }
            ]);

            expect(runs?.length).toBe(1);
        });

        it('should answer with nothing rather than failing when the listing is empty', () => {
            let runs: DotFolderDeleteActiveRun[] | undefined;
            spectator.service.readActiveRuns().subscribe((result) => (runs = result));

            spectator.expectOne(ACTIVE_URL, HttpMethod.GET).flush({ entity: { jobs: [] } });

            expect(runs).toEqual([]);
        });

        it('should degrade to nothing in flight when the read fails', () => {
            // Never an error the author sees: they did not ask for this, and a listing that renders
            // unmarked is the behaviour Content Drive has today (FR-022, SC-010).
            let runs: DotFolderDeleteActiveRun[] | undefined;
            let errored = false;
            spectator.service.readActiveRuns().subscribe({
                next: (result) => (runs = result),
                error: () => (errored = true)
            });

            spectator
                .expectOne(ACTIVE_URL, HttpMethod.GET)
                .flush({}, { status: 500, statusText: 'boom' });

            expect(errored).toBe(false);
            expect(runs).toEqual([]);
        });
    });
});
