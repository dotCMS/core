import { SiteSelectorPage } from '@pages';
import { expect } from '@playwright/test';
import { createSite, deleteSite } from '@requests/sites';

import { ContentDriveBasics } from './helpers/content-drive-basics';
import { type DriveSeed, removeSeed, seedContent, seedDrive } from './helpers/content-drive-seed';

import { test } from '../../fixtures/content-drive.fixture';

/**
 * Journey: switching site from the admin header while Content Drive is open (#38089, US2). The
 * user's choices (content type filter, search, rows per page) carry over; the folder does not,
 * since it belongs to the old site, so the Drive lists all of the new site's content. The switch
 * replaces the browser history entry, so Back does not return to the old site's folder.
 *
 * Asserted on the listing request the switch sends, which is what the choices are for; the store
 * and shell specs cover the rest of the switch (panels, dialogs, menus closing).
 */
test.describe('Content Drive site switch', () => {
    let seed: DriveSeed | null = null;
    let otherSiteId: string | null = null;

    test.afterEach(async ({ request }) => {
        await removeSeed(request, seed);
        seed = null;
        if (otherSiteId) {
            await deleteSite(request, otherSiteId).catch(() => undefined);
            otherSiteId = null;
        }
    });

    test('keeps filters, search and rows per page and lists the new site from its root @critical', async ({
        adminPage,
        apiHelpers,
        request,
        testSuffix
    }) => {
        const site = await apiHelpers.getDefaultSite();
        seed = await seedDrive(request, site.hostname, 'e2e-switch', testSuffix);
        const title = `Site switch ${testSuffix}`;
        await seedContent(request, seed, title);
        const otherHost = `e2e-switch-${testSuffix}.dotcms.e2e`;
        otherSiteId = (await createSite(request, otherHost)).identifier;

        const basics = new ContentDriveBasics(adminPage);
        const drive = basics.drive;
        await drive.goTo();
        await drive.openFolder(seed.folderName);
        await drive.expectListContainsTitle(title);
        await drive.setRowsPerPage(40);
        await basics.chooseContentType(seed.contentType.name);
        await drive.captureSearchPayload(
            () => drive.searchField.fill(testSuffix),
            (payload) => payload.filters.text === testSuffix
        );
        await drive.expectListContainsTitle(title);

        const historyLength = await adminPage.evaluate(() => window.history.length);

        const afterSwitch = await drive.captureSearchPayload(
            () => new SiteSelectorPage(adminPage).switchTo(otherHost),
            (payload) => payload.assetPath === `//${otherHost}/`
        );

        expect(afterSwitch).toMatchObject({
            assetPath: `//${otherHost}/`,
            maxResults: 40,
            contentTypes: [seed.contentType.variable],
            filters: { text: testSuffix }
        });
        await drive.expectSiteHostname(otherHost);
        await expect(drive.searchField).toHaveValue(testSuffix);
        await expect(adminPage).not.toHaveURL(/[?&]path=/);
        await expect(adminPage).toHaveURL(/[?&]filters=/);
        expect(await adminPage.evaluate(() => window.history.length)).toBe(historyLength);
    });
});
