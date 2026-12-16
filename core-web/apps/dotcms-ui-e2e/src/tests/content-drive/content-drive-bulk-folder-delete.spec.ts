import { ContentDrivePage } from '@pages';
import { type Page } from '@playwright/test';
import { withRunTrail } from '@utils/run-trail';

import {
    FOLDER_RUN_URL,
    FolderRunPreview,
    acceptSubmissionsWithoutRunning,
    advertiseFolderCeilings,
    expectSeen,
    recordFromNextLoad,
    refuseFolderRunsWith
} from './helpers/content-drive-folder-runs';

import { type ContentDriveApiHelpers, expect, test } from '../../fixtures/content-drive.fixture';

/**
 * Journey: Content Drive bulk folder delete (#37063).
 *
 * What a unit test cannot reach, and the point of the feature:
 *
 * 1. **Both surfaces settle together.** The listing and the sidebar tree load independently, and a
 *    tree still offering a folder the listing has dropped is exactly what a component spec, holding
 *    one of the two, cannot see.
 * 2. **The run survives a reload.** jsdom has no page to reload; the in-flight set being
 *    re-established from the server is only provable in a real browser against a real queue.
 *
 * The ceiling (#37062) is advertised by an intercepted configuration, and the submissions those
 * tests make are answered without reaching the server, so nothing is deleted by them.
 */
// A delete is asynchronous end to end: the request, then a queued job, then the completion signal
// that refreshes both surfaces. A measured 20,000-file folder took about eight minutes, so the
// fixtures here stay deliberately small and the budget still has to be generous.
test.describe.configure({ timeout: 300000 });

/** Where Content Drive reads the deletes still running when it loads. */
const ACTIVE_DELETES_URL = '/api/v1/jobs/folderBulkDelete/active';

/** Where Content Drive loads its listing. */
const DRIVE_SEARCH_URL = '/api/v1/drive/search';

/**
 * How many empty subfolders the reload test seeds inside each folder it may delete.
 *
 * A delete of one bare folder is over within about a hundred milliseconds of being queued, because
 * the queue wakes a worker as soon as a job is created rather than at the end of its idle backoff.
 * A delete takes roughly twenty milliseconds per folder it removes, so this ballast keeps the run
 * going for about 0.8 seconds, far longer than the active listing's round trip. The test checks
 * that the run was listed rather than assuming it; the ballast only makes that the usual case.
 * Kept that short on purpose: a longer run widens the window in which a concurrent reset of the
 * whole permission reference table, such as an admin cache flush, can deadlock the delete and fail
 * it. It is nested under the deleted folder, so the submission still names one path.
 */
const BALLAST_FOLDERS = 40;

/**
 * The folders the reload test may delete, in the order it tries them. A second one is used only
 * when the first delete had already finished by the time the active listing answered.
 */
const RELOAD_CANDIDATES = ['run1', 'run2'];

/** The states in which the page treats a run's folders as busy. */
const RUNNING_STATES = ['PENDING', 'RUNNING'];

/** One entry of the queue's active listing, as much of it as the reload test reads. */
interface ActiveRun {
    state?: string;
    parameters?: { paths?: { path?: string }[] };
}

/** Whether an active listing has a run still working on the folder at `path` (`/container/f/`). */
function listsRunningDelete(body: { entity?: { jobs?: ActiveRun[] } }, path: string): boolean {
    return (body.entity?.jobs ?? []).some(
        (job) =>
            RUNNING_STATES.includes(job.state ?? '') &&
            (job.parameters?.paths ?? []).some((entry) => entry.path?.endsWith(path))
    );
}

/** The title of every listing row marked as busy. */
const BUSY_ROW_TITLE =
    '[data-testid="item-row"]:has([data-testid="row-busy"]) [data-testid="item-title-text"]';

/**
 * Seeds a container folder holding the given subfolders, opens it, and removes it however the
 * test ends.
 *
 * Everything lives inside the container, so deleting it is the whole cleanup, including for a test
 * whose delete did not finish. Per test rather than in an `afterEach`, because this file runs fully
 * parallel.
 */
async function inSeededContainer(
    {
        adminPage,
        apiHelpers,
        name,
        children,
        beforeOpen
    }: {
        adminPage: Page;
        apiHelpers: ContentDriveApiHelpers;
        name: string;
        children: string[];
        /** Runs before the drive loads, which is when a route has to be in place. */
        beforeOpen?: () => Promise<void>;
    },
    body: (drive: ContentDrivePage, preview: FolderRunPreview) => Promise<void>
): Promise<void> {
    const site = await apiHelpers.getDefaultSite();
    const container = `/${name}`;

    await apiHelpers.createFolders(site.hostname, [
        container,
        ...children.map((child) => `${container}/${child}`)
    ]);

    try {
        const drive = new ContentDrivePage(adminPage);
        await beforeOpen?.();
        await drive.goTo();
        await drive.openFolder(name);
        await body(drive, new FolderRunPreview(adminPage));
    } finally {
        await apiHelpers.deleteFolders(site.hostname, [container]);
    }
}

test.describe('Content Drive bulk folder delete', () => {
    test('deletes every selected folder and reports the server’s counts @critical', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) =>
        inSeededContainer(
            {
                adminPage,
                apiHelpers,
                name: `cd-del-${testSuffix}`,
                children: ['alpha', 'beta']
            },
            async (drive, preview) => {
                await preview.open('DELETE_FOLDER', ['alpha', 'beta']);

                // The confirmation names the count and says the contents go too.
                await expect(adminPage.getByTestId('delete-warning')).toContainText(
                    'Deleting 2 folder(s) also permanently deletes everything inside them'
                );

                await preview.execute();

                await drive.expectOutcomeContaining('ran on 2 item');
                await preview.expectGone('alpha');
                await preview.expectGone('beta');
            }
        ));

    test('keeps a folder marked as in-flight across a reload @critical', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) => {
        const name = `cd-del-reload-${testSuffix}`;

        const seeded = RELOAD_CANDIDATES.flatMap((folder) => [
            folder,
            ...Array.from({ length: BALLAST_FOLDERS }, (_, index) => `${folder}/b${index}`)
        ]);

        return inSeededContainer(
            { adminPage, apiHelpers, name, children: seeded },
            async (_drive, preview) => {
                const site = await apiHelpers.getDefaultSite();

                // Re-established from the queue's active listing, not remembered by the page. So the
                // page's read of that listing is held until the folders are listed and a delete is
                // queued, then answered with the server's real response. That response is checked
                // to name the run: if the delete had already finished, the page would correctly
                // mark nothing and the test would prove nothing, so the next candidate is deleted
                // instead, and the attempts are reported. The page is checked against whichever
                // run the listing named, and fails as before if it does not mark it. If the
                // handler itself fails (the listing read, its parsing, or queuing a delete), the
                // test fails with that error rather than with a claim about the deletes.
                const listed = adminPage.waitForResponse(
                    (response) => response.url().includes(DRIVE_SEARCH_URL) && response.ok()
                );
                let attempts = 0;
                let resolveListedFolder: (folder: string | undefined) => void = () => undefined;
                let rejectListedFolder: (error: unknown) => void = () => undefined;
                const listedFolder = new Promise<string | undefined>((resolve, reject) => {
                    resolveListedFolder = resolve;
                    rejectListedFolder = reject;
                });
                // Only marks the rejection as handled until the test awaits it: the handler can
                // reject while the reload is still in progress.
                listedFolder.catch(() => undefined);
                await adminPage.route(
                    (url) => url.pathname === ACTIVE_DELETES_URL,
                    async (route) => {
                        let found: string | undefined;
                        try {
                            await listed;
                            for (const folder of RELOAD_CANDIDATES) {
                                attempts++;
                                await apiHelpers.submitFolderDelete(site.hostname, [
                                    `/${name}/${folder}`
                                ]);
                                const response = await route.fetch();
                                if (!response.ok()) {
                                    // Not a listing, so it cannot say whether the delete is running.
                                    // No further folder is deleted; the handler fails with the status.
                                    throw new Error(
                                        `Precondition not met: the active listing answered HTTP ${response.status()} ` +
                                            `on attempt ${attempts}, so it could not say whether the delete was running`
                                    );
                                }
                                const body = await response.json();
                                const running = listsRunningDelete(body, `/${name}/${folder}/`);
                                if (running || attempts === RELOAD_CANDIDATES.length) {
                                    found = running ? folder : undefined;
                                    await route.fulfill({ response, json: body });
                                    break;
                                }
                            }
                            resolveListedFolder(found);
                        } catch (error) {
                            await route.abort().catch(() => undefined);
                            rejectListedFolder(error);
                        }
                    },
                    { times: 1 }
                );

                // The marker lasts only until the run ends, which can be too brief for an
                // assertion's retries to catch, so it is recorded from the moment the page loads.
                const busyRows = await recordFromNextLoad(adminPage, BUSY_ROW_TITLE);

                await adminPage.reload();
                const folder = await listedFolder;
                test.info().annotations.push({
                    type: 'delete attempts',
                    description: `${attempts} of ${RELOAD_CANDIDATES.length}`
                });
                if (folder === undefined) {
                    throw new Error(
                        `Precondition not met: each of ${attempts} deletes had finished before the ` +
                            'active listing answered, so the page had no running delete to restore'
                    );
                }

                // The run trail says, on a failure, whether the read found the run and when its
                // completion arrived.
                await withRunTrail(adminPage, () => expectSeen(busyRows, folder));

                // Every folder a delete was submitted for must be gone, not only the restored
                // run's: a delete passed over because its run was no longer listed must still
                // have removed its folder, or the test would hide a failed delete.
                for (const submitted of RELOAD_CANDIDATES.slice(0, attempts)) {
                    await preview.expectGone(submitted);
                }
            }
        );
    });

    test('runs only as many folders as one delete may carry', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) => {
        let submitted: string[][] = [];

        return inSeededContainer(
            {
                adminPage,
                apiHelpers,
                name: `cd-del-cap-${testSuffix}`,
                children: ['alpha', 'beta'],
                // The ceiling is a server setting, so the configuration advertises one of 1. The
                // submission is answered as accepted without running: nothing is deleted.
                beforeOpen: async () => {
                    await advertiseFolderCeilings(adminPage, { delete: 1 });
                    submitted = await acceptSubmissionsWithoutRunning(
                        adminPage,
                        FOLDER_RUN_URL.delete
                    );
                }
            },
            async (_drive, preview) => {
                await preview.open('DELETE_FOLDER', ['alpha', 'beta']);

                // The preview lists only what this run carries, and still lets it run.
                await preview.expectListedCount(1);

                await preview.execute();

                await expect.poll(() => submitted.length).toBe(1);
                expect(submitted[0]).toHaveLength(1);
            }
        );
    });

    test('names the limit when the server refuses a delete as too large', ({
        adminPage,
        apiHelpers,
        testSuffix
    }) =>
        inSeededContainer(
            {
                adminPage,
                apiHelpers,
                name: `cd-del-limit-${testSuffix}`,
                children: ['alpha', 'beta'],
                // Under the advertised ceiling, so the client lets it through, and the server
                // refuses it anyway: its limit changed, or the client could not know it.
                beforeOpen: async () => {
                    await advertiseFolderCeilings(adminPage, { delete: 5 });
                    await refuseFolderRunsWith(
                        adminPage,
                        FOLDER_RUN_URL.delete,
                        400,
                        'OVER_MAX_PATHS'
                    );
                }
            },
            async (drive, preview) => {
                await preview.open('DELETE_FOLDER', ['alpha', 'beta']);
                await preview.execute();

                await drive.expectToastContaining('You can delete up to 5 folders at a time');
            }
        ));
});
