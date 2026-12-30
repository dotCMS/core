import { expect } from '@playwright/test';
import { type ContentType, createFakeContentType, deleteContentType } from '@requests/contentType';
import { createFakePayloadTextField } from '@utils/dot-content-types.mock';

import { ContentDriveBasics } from './helpers/content-drive-basics';
import { type DriveSeed, removeSeed, seedDrive } from './helpers/content-drive-seed';

import { test } from '../../fixtures/content-drive.fixture';
import { SidePanel } from '../edit-content/side-panel/helpers/side-panel';

/**
 * Journey: create content from Content Drive's New menu. The type picked in the picker opens in
 * the side panel, files into the folder being browsed, and the saved content is listed there.
 */
test.describe('Content Drive create content', () => {
    let seed: DriveSeed | null = null;
    let elsewhereType: ContentType | null = null;

    test.afterEach(async ({ request }) => {
        await removeSeed(request, seed);
        seed = null;
        if (elsewhereType) {
            await deleteContentType(request, elsewhereType.id).catch(() => undefined);
            elsewhereType = null;
        }
    });

    test('creates content from the New menu in the folder being browsed @critical', async ({
        adminPage,
        apiHelpers,
        request,
        testSuffix
    }) => {
        const site = await apiHelpers.getDefaultSite();
        seed = await seedDrive(request, site.hostname, 'e2e-create', testSuffix);
        const title = `Created from New ${testSuffix}`;

        const basics = new ContentDriveBasics(adminPage);
        const sidePanel = new SidePanel(adminPage);

        await basics.drive.goTo();
        await basics.drive.openFolder(seed.folderName);

        await basics.chooseNew('All Content Types');
        await basics.pickContentType(seed.contentType.name);

        await sidePanel.expectOpen();
        await sidePanel.form.fillTextField(title);
        await sidePanel.form.save();
        await sidePanel.close();
        await sidePanel.expectClosed();

        await basics.drive.expectListContainsTitle(title);
        // Filed in this folder, not under System Host: the seed type lives on System Host, and the
        // listing also shows System Host content, marked as shared.
        await expect(basics.drive.row(title).getByTestId('shared-asset-hint')).toHaveCount(0);
        await expect(basics.status(title)).toHaveText(/Draft|Published/);
    });

    // A type with no Site or Folder field files its content on its own site and folder, here
    // System Host's root, not in the folder being browsed: the user is told where it went (#38089).
    test('tells where new content went when its type files it outside the folder being browsed', async ({
        adminPage,
        apiHelpers,
        request,
        testSuffix
    }) => {
        const site = await apiHelpers.getDefaultSite();
        seed = await seedDrive(request, site.hostname, 'e2e-elsewhere', testSuffix);
        elsewhereType = await createFakeContentType(request, {
            name: `E2E elsewhere ${testSuffix}`,
            fields: [createFakePayloadTextField({ name: 'Title', variable: 'title', sortOrder: 1 })]
        });

        const basics = new ContentDriveBasics(adminPage);
        const sidePanel = new SidePanel(adminPage);

        await basics.drive.goTo();
        await basics.drive.openFolder(seed.folderName);

        await basics.chooseNew('All Content Types');
        await basics.pickContentType(elsewhereType.name);

        await sidePanel.expectOpen();
        await sidePanel.form.fillTextField(`Saved elsewhere ${testSuffix}`);
        await sidePanel.form.save();

        await basics.drive.expectToastContaining('Saved outside this view');
        await basics.drive.expectToastContaining('It was saved at the root of System Host.');
    });

    // A click on a card creates, so the picker has no confirm footer; closing it creates nothing.
    test('closes the content type picker with Escape without creating', async ({ adminPage }) => {
        const basics = new ContentDriveBasics(adminPage);
        const sidePanel = new SidePanel(adminPage);
        const picker = adminPage.getByTestId('dialog-content-type-selector');

        await basics.drive.goTo();
        await basics.chooseNew('All Content Types');
        await expect(picker).toBeVisible();
        await expect(adminPage.getByTestId('content-type-selector-create')).toHaveCount(0);

        await adminPage.keyboard.press('Escape');

        await expect(picker).toBeHidden();
        await sidePanel.expectClosed();
    });
});
