import { type Route } from '@playwright/test';
import { type ContentType } from '@requests/contentType';
import { createFakePayloadHostFolderField } from '@utils/dot-content-types.mock';
import { Portlet } from '@utils/portlets';

import { CARDINALITY, expect, test } from '../../../../fixtures/relationship.fixture';
import { HostFolderField } from '../host-folder-field/helpers/host-folder-field';
import { AddRelationshipsDialog } from '../relationship-field/helpers/add-relationships-dialog';
import { RelationshipField } from '../relationship-field/helpers/relationship-field';

/** The new editor's unsaved-changes prompt (`edit.content.unsaved.changes.keep`). */
const KEEP_EDITING = 'Keep editing';

/** The Host/Folder field's site list request (`GET /api/v1/site?filter=…`), not `/currentSite`. */
const isSitesPageRequest = (url: URL): boolean => url.pathname === '/api/v1/site';

/**
 * #38884 AC6: a field that loads must not leave the form dirty. The Host/Folder sites request is
 * held while the author opens and cancels the Relationship dialog; once everything has loaded,
 * leaving the untouched form asks nothing.
 */
test.describe('Field loading keeps the form pristine', () => {
    let authorType: ContentType | null = null;
    let blogType: ContentType | null = null;

    /** A Blog type with a Relationship field (`authors`) and a Host/Folder field. */
    test.beforeEach(async ({ apiHelpers, testSuffix }) => {
        authorType = await apiHelpers.createContentType(
            apiHelpers.authorPayload(`Pristine_${testSuffix}`)
        );
        const blogPayload = apiHelpers.blogPayload(
            `Pristine_${testSuffix}`,
            'E2E_Blog_Pristine',
            'E2EBlogPristine',
            authorType.variable,
            'authors',
            CARDINALITY.ONE_TO_MANY
        );
        blogType = await apiHelpers.createContentType({
            ...blogPayload,
            fields: [
                ...(blogPayload.fields ?? []),
                createFakePayloadHostFolderField({
                    name: 'Site Or Folder',
                    variable: 'siteOrFolder',
                    sortOrder: 3
                })
            ]
        });
    });

    test.afterEach(async ({ apiHelpers }) => {
        if (blogType) {
            await apiHelpers.deleteContentType(blogType.id);
            blogType = null;
        }

        if (authorType) {
            await apiHelpers.deleteContentType(authorType.id);
            authorType = null;
        }
    });

    test('leave an untouched form after slow fields load without an unsaved-changes prompt @critical', async ({
        adminPage
    }) => {
        let releaseSites: () => void = () => undefined;
        const sitesHeld = new Promise<void>((resolve) => (releaseSites = resolve));
        const holdSites = async (route: Route) => {
            await sitesHeld;
            await route.continue();
        };

        try {
            await adminPage.route(isSitesPageRequest, holdSites);

            await adminPage.goto(`/dotAdmin/#/content/new/${blogType?.variable}`);
            await adminPage.getByTestId('title').waitFor({ state: 'visible', timeout: 15000 });

            const hostFolder = new HostFolderField(adminPage);
            const skeleton = hostFolder.root.getByTestId('host-folder-trigger-skeleton');
            await expect(skeleton).toBeVisible();

            // While Host/Folder is still loading, open the Relationship dialog and cancel it.
            const relationship = new RelationshipField(adminPage, 'authors');
            const dialog = new AddRelationshipsDialog(adminPage);
            await relationship.clickRelateExisting();
            await dialog.waitForVisible();
            await dialog.clickCancel();
            await dialog.expectClosed();

            releaseSites();
            await expect(skeleton).toBeHidden({ timeout: 15000 });

            await adminPage.goto(Portlet.ContentDrive);

            await expect(adminPage).toHaveURL(/content-drive/);
            await expect(adminPage.getByRole('button', { name: KEEP_EDITING })).toHaveCount(0);
        } finally {
            releaseSites();
            await adminPage.unroute(isSitesPageRequest, holdSites);
        }
    });

    // The opposite case, so the guard above cannot pass because no prompt can ever show.
    test('leave a form the author typed in with an unsaved-changes prompt', async ({
        adminPage
    }) => {
        await adminPage.goto(`/dotAdmin/#/content/new/${blogType?.variable}`);
        const title = adminPage.getByTestId('title');
        await title.waitFor({ state: 'visible', timeout: 15000 });
        await expect(
            new HostFolderField(adminPage).root.getByTestId('host-folder-trigger-skeleton')
        ).toBeHidden({ timeout: 15000 });

        await title.fill('Typed by the author');
        await adminPage.goto(Portlet.ContentDrive);

        await expect(adminPage.getByRole('button', { name: KEEP_EDITING })).toBeVisible();
    });
});
