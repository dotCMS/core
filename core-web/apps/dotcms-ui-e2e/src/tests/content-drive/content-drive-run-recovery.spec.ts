import { ContentDrivePage } from '@pages';
import { type Page, type Response } from '@playwright/test';
import { createFakePayloadTextField } from '@utils/dot-content-types.mock';

import { FolderDuplicate } from './helpers/content-drive-duplicate';
import { EventsConnection } from './helpers/content-drive-events';
import { ImportDialog } from './helpers/content-drive-import';

import { type ContentDriveApiHelpers, expect, test } from '../../fixtures/content-drive.fixture';
import { createFakeContentType, deleteContentType } from '../../requests/contentType';

/**
 * Journey: an author whose page missed a run's completion still sees its outcome (#38378).
 *
 * The server pushes a run's completion once. A page that is reloading, or whose connection is down,
 * when that happens never receives it. The Drive remembers each run it starts and, on load or when
 * its connection comes back, reads the status of the ones it did not see finish.
 *
 * What only a browser against a real queue can prove: the run really finishes on the server while
 * the page cannot hear it, and the page then shows its outcome once, on its own. The event is kept
 * from the page (`EventsConnection`), not from the server, and each test waits for the job itself
 * to end before letting the page look, so the page always finds the run finished, never running.
 *
 * Covered elsewhere, and why:
 *
 * - A run still going at reload, restored as running and reported by its event, is the duplicate,
 *   upload and delete specs' "across a reload" tests.
 * - Every status answer (gone, failed between attempts, a server error), Login As, and records of
 *   another author are unit-tested in `with-run-recovery.spec.ts` and the store spec.
 */
// In order, one at a time: every test acts as the same admin, and a completion the server pushes
// reaches every page that user has open, so side by side one test's outcome could be another's.
test.describe.configure({ mode: 'default', timeout: 300000 });

/** A job's status read, the one request the recovery adds. */
const isStatusRead = (jobId: string) => (url: URL) =>
    url.pathname === `/api/v1/jobs/${jobId}/status`;

/** Counts the page's status reads of one job from now on. */
function countStatusReads(page: Page, jobId: string): () => number {
    let count = 0;
    const matches = isStatusRead(jobId);

    page.on('request', (request) => {
        if (matches(new URL(request.url()))) {
            count++;
        }
    });

    return () => count;
}

/** The queues the Drive reads its running jobs from on load. */
const ACTIVE_READS = [
    '/api/v1/jobs/folderBulkDelete/active',
    '/api/v1/jobs/folderBulkDuplicate/active',
    '/api/v1/jobs/assetBulkUpload/active',
    '/api/v1/jobs/importContentlets/active'
];

/**
 * Resolves once the next load's reads of running jobs have all answered: the point at which the
 * Drive decides which remembered runs to read. Register before the reload.
 */
function activeReadsAnswered(page: Page): Promise<unknown> {
    return Promise.all(
        ACTIVE_READS.map((path) =>
            page.waitForResponse((response) => new URL(response.url()).pathname === path)
        )
    );
}

/** The job id a run's submission answered, from the response the page received. */
async function jobIdOf(response: Promise<Response>): Promise<string> {
    const body = await (await response).json();
    const jobId: string | undefined = body?.entity?.jobId;
    expect(jobId, 'the submission answered no job id').toBeTruthy();

    return jobId as string;
}

/**
 * Seeds a folder holding a `source` folder, opens it with the events connection under the test's
 * control, and removes it however the test ends. A duplicate lands beside its original, so
 * deleting the folder is the whole cleanup.
 */
async function inSeededFolder(
    {
        adminPage,
        apiHelpers,
        name
    }: { adminPage: Page; apiHelpers: ContentDriveApiHelpers; name: string },
    body: (drive: ContentDrivePage, events: EventsConnection) => Promise<void>
): Promise<void> {
    const site = await apiHelpers.getDefaultSite();

    await apiHelpers.createFolders(site.hostname, [`/${name}`, `/${name}/source`]);

    try {
        const events = new EventsConnection(adminPage);
        await events.install();

        const drive = new ContentDrivePage(adminPage);
        await drive.goTo();
        await drive.openFolder(name);
        await body(drive, events);
    } finally {
        await apiHelpers.deleteFolders(site.hostname, [`/${name}`]);
    }
}

/** Duplicates `source` from its right-click menu and answers the job's id. */
async function duplicateSource(page: Page): Promise<string> {
    const submitted = page.waitForResponse(
        (response) =>
            response.request().method() === 'POST' &&
            new URL(response.url()).pathname === '/api/v1/assets/folders/_bulkduplicate'
    );
    await new FolderDuplicate(page).fromContextMenu('source');

    return jobIdOf(submitted);
}

test.describe('Content Drive run recovery', () => {
    test('shows a duplicate that finished during a reload, once @critical', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) =>
        inSeededFolder(
            { adminPage, apiHelpers, name: `cd-recover-reload-${testSuffix}` },
            async (drive, events) => {
                await events.mute();
                const jobId = await duplicateSource(adminPage);
                expect(await apiHelpers.waitForJobToSettle(jobId)).toBe('SUCCESS');

                // The page never heard the completion. After the reload, the run is no longer
                // in the queue's active listing, so only the remembered run can bring it back.
                const statusReads = countStatusReads(adminPage, jobId);
                await adminPage.reload();

                await drive.expectOutcomeContaining('Duplicate ran on 1 item');
                await drive.expectListContainsTitle('source_copy');
                expect(statusReads()).toBe(1);

                // Shown once: the next load neither reads the run again nor reports it.
                const answered = activeReadsAnswered(adminPage);
                await adminPage.reload();
                await answered;
                await drive.expectListContainsTitle('source_copy');
                expect(statusReads()).toBe(1);
                await expect(
                    drive.toasts.filter({ hasText: 'Duplicate ran on 1 item' })
                ).toHaveCount(0);
            }
        ));

    test('shows a duplicate whose completion was missed, once the connection comes back @critical', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) =>
        inSeededFolder(
            { adminPage, apiHelpers, name: `cd-recover-reconnect-${testSuffix}` },
            async (drive, events) => {
                await events.mute();
                const jobId = await duplicateSource(adminPage);
                expect(await apiHelpers.waitForJobToSettle(jobId)).toBe('SUCCESS');

                // No reload: the page is still waiting on the run, and only the reconnect tells
                // it to look.
                const statusReads = countStatusReads(adminPage, jobId);
                await events.unmuteAndDrop();

                await drive.expectOutcomeContaining('Duplicate ran on 1 item');
                await drive.expectStatusToastGone();
                await drive.expectListContainsTitle('source_copy');
                expect(statusReads()).toBe(1);
            }
        ));

    test('shows a CSV import that finished during a reload', async ({
        adminPage,
        apiHelpers,
        request,
        testSuffix
    }) => {
        const contentType = await createFakeContentType(request, {
            name: `CsvRecover ${testSuffix}`,
            variable: `CsvRecover${testSuffix.replace(/-/g, '')}`,
            fields: [
                createFakePayloadTextField({
                    name: 'Title',
                    variable: 'title',
                    sortOrder: 1,
                    required: true
                })
            ]
        });

        try {
            const events = new EventsConnection(adminPage);
            await events.install();

            const drive = new ContentDrivePage(adminPage);
            await drive.goTo();

            const dialog = new ImportDialog(adminPage);
            await dialog.open();
            await dialog.pickContentType(contentType.name);
            await dialog.pickWorkflowAction('Publish', 'System Workflow');
            await dialog.chooseCsv(
                `recover-${testSuffix}.csv`,
                `title\nFirst ${testSuffix}\nSecond ${testSuffix}\n`
            );
            await dialog.runPreview();

            // Muted only now: the preview reports through the same events.
            await events.mute();
            const submitted = adminPage.waitForResponse(
                (response) =>
                    response.request().method() === 'POST' &&
                    /\/api\/v1\/content\/_import(\?|$)/.test(response.url())
            );
            await dialog.importAndConfirm();
            const jobId = await jobIdOf(submitted);
            expect(await apiHelpers.waitForJobToSettle(jobId)).toBe('SUCCESS');

            await adminPage.reload();

            await drive.expectOutcomeContaining('2 created, 0 updated, 0 failed');
        } finally {
            await deleteContentType(request, contentType.id);
        }
    });
});
