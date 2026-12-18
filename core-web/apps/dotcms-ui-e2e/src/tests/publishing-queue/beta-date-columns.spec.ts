import { type APIRequestContext, type Locator, expect, test } from '@playwright/test';
import {
    createBundleWithAssets,
    deleteBundle,
    futureDate,
    pushBundle,
    resolveEnvironmentId
} from '@requests/bundles';
import { deleteFolders } from '@requests/folders';
import { ensurePortletInMenu } from '@requests/menu';
import { getDefaultSite } from '@requests/sites';
import { admin1 } from '@utils/credentials';
import { generateBase64Credentials } from '@utils/generateBase64Credential';
import { Portlet } from '@utils/portlets';
import { uniqueSuffix } from '@utils/utils';

/** The Angular Publishing Queue's portlet id. */
const PUBLISHING_QUEUE_PORTLET = 'publishing-queue-beta';

/** The narrowest desktop width the spec promises full dates at (FR-010). */
const VIEWPORT = { width: 1280, height: 800 };

/**
 * FR-010: at 1280 px and wider, Date Entered and Last Update show their whole value. jsdom has no
 * layout, so this is checked in a real browser: each date cell must fit its text and must not sit
 * under the actions column, which is pinned to the right edge and paints over whatever scrolls
 * beneath it. The Status column must not be hidden under it either.
 */
test.describe('Publishing Queue (Beta) — date columns are never clipped', () => {
    const bundleIds: string[] = [];
    let suffix: string;
    let folderPath: string | null = null;
    /** The site the seeded folder lives on: the instance's default, since CI runs the empty starter. */
    let siteName: string;

    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, PUBLISHING_QUEUE_PORTLET);

        suffix = uniqueSuffix();
        siteName = (await getDefaultSite(request)).hostname;
        // A folder, not content: a bundle may hold any asset, and a folder needs no workflow, so
        // the seed does not depend on how content publishing is configured on the server.
        folderPath = `/e2e-pq-dates-${suffix}`;
        const assetId = await createFolderIdentifier(request, siteName, folderPath);

        // One unsent bundle (a New row) and one scheduled bundle (a sent row).
        bundleIds.push(await createBundleWithAssets(request, `e2e-dates-new-${suffix}`, [assetId]));
        const scheduledId = await createBundleWithAssets(request, `e2e-dates-sent-${suffix}`, [
            assetId
        ]);
        bundleIds.push(scheduledId);
        await pushBundle(request, scheduledId, futureDate(), await resolveEnvironmentId(request));
    });

    test.afterEach(async ({ request }) => {
        // Bundles first: deleting the content does not remove them or their queue rows.
        for (const bundleId of bundleIds.splice(0)) {
            await deleteBundle(request, bundleId);
        }

        if (folderPath) {
            await deleteFolders(request, siteName, [folderPath]);
            folderPath = null;
        }
    });

    test('shows full dates and the Status column at 1280 px @critical', async ({ page }) => {
        await page.setViewportSize(VIEWPORT);
        await page.goto(Portlet.PublishingQueueBeta);
        await page.getByTestId('pq-search-input').fill(suffix);

        // Every row, not only ours: the search also narrows the New rows, and it is debounced, so
        // measuring before it settles would measure rows that are about to go away.
        const rows = page.getByTestId('pq-bundles-row');
        await expect(rows).toHaveCount(2);
        await expect(rows.filter({ hasText: suffix })).toHaveCount(2);

        for (const row of await rows.all()) {
            const actions = row.getByTestId('pq-bundles-actions').locator('xpath=ancestor::td[1]');

            for (const testId of [
                'pq-bundles-created',
                'pq-bundles-modified',
                'pq-bundles-status'
            ]) {
                const cell = row.getByTestId(testId);
                await expect(cell, `${testId} is visible`).toBeVisible();
                await expectFitsItsText(cell, testId);
                await expectLeftOf(cell, actions, testId);
            }
        }
    });
});

/**
 * Creates a folder and answers its identifier, which is what a bundle stores for it (the shared
 * `createFolder` helper answers the inode).
 *
 * @param siteName the site's hostname, e.g. the instance's default site
 * @param path the folder path, leading slash included
 */
async function createFolderIdentifier(
    request: APIRequestContext,
    siteName: string,
    path: string
): Promise<string> {
    const response = await request.post(`/api/v1/folder/createfolders/${siteName}`, {
        data: [path],
        headers: {
            Authorization: generateBase64Credentials(admin1.username, admin1.password),
            'Content-Type': 'application/json'
        }
    });
    expect(response.status(), `failed to create folder ${path}`).toBe(200);
    const { entity } = (await response.json()) as { entity: { identifier: string }[] };

    return entity[0].identifier;
}

/** The cell's content is not wider than the cell, so nothing is cut off inside it. */
async function expectFitsItsText(cell: Locator, label: string): Promise<void> {
    const { scrollWidth, clientWidth } = await cell.evaluate((el) => ({
        scrollWidth: el.scrollWidth,
        clientWidth: el.clientWidth
    }));
    expect(scrollWidth, `${label} content overflows its cell`).toBeLessThanOrEqual(clientWidth);
}

/** The cell ends before the pinned actions column starts, so the actions column does not cover it. */
async function expectLeftOf(cell: Locator, actions: Locator, label: string): Promise<void> {
    const cellBox = await cell.boundingBox();
    const actionsBox = await actions.boundingBox();
    expect(cellBox, `${label} has no box`).not.toBeNull();
    expect(actionsBox, 'the actions cell has no box').not.toBeNull();
    expect(
        (cellBox?.x ?? 0) + (cellBox?.width ?? 0),
        `${label} runs under the pinned actions column`
    ).toBeLessThanOrEqual((actionsBox?.x ?? 0) + 1);
}
