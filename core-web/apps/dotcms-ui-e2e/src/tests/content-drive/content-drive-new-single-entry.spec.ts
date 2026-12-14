import { LoginPage } from '@pages';
import { expect } from '@playwright/test';
import { findLayoutIdForPortlet } from '@requests/menu';
import {
    createRole,
    deleteRole,
    grantRoleLayouts,
    grantRolePermissions,
    type TestRole
} from '@requests/roles';
import { createUser, deleteUser, type TestUser } from '@requests/users';

import { ContentDriveBasics } from './helpers/content-drive-basics';

import { test } from '../../fixtures/content-drive.fixture';

/**
 * Journey: a user whose New menu would hold a single entry gets that entry as the button (#38089).
 * The user can open Content Drive and add folders to the site, but sees no content type, so the
 * only thing the menu could offer is Folder: the button reads "New Folder" and opens the folder
 * dialog straight away.
 */
test.describe('Content Drive New button with a single entry', () => {
    let role: TestRole | null = null;
    let user: TestUser | null = null;

    test.afterEach(async ({ request }) => {
        if (user) {
            await deleteUser(request, user.userId).catch(() => undefined);
            user = null;
        }
        if (role) {
            await deleteRole(request, role.id).catch(() => undefined);
            role = null;
        }
    });

    test('opens the folder dialog from "New Folder" when the user can create no content', async ({
        browser,
        apiHelpers,
        request,
        testSuffix
    }) => {
        const site = await apiHelpers.getDefaultSite();
        role = await createRole(request, `E2ENoTypes${testSuffix}`, {
            canEditPermissions: true,
            canEditLayouts: true
        });
        await grantRoleLayouts(request, role.id, [
            await findLayoutIdForPortlet(request, 'content-drive')
        ]);
        // The site and its folders, to see and add to; nothing on content types.
        await grantRolePermissions(request, role.id, site.identifier, {
            INDIVIDUAL: ['READ', 'CAN_ADD_CHILDREN'],
            FOLDER: ['READ', 'CAN_ADD_CHILDREN']
        });
        user = await createUser(
            request,
            {
                firstName: 'E2E',
                lastName: `NoTypes ${testSuffix}`,
                email: `e2e.no-types.${testSuffix}@example.com`,
                active: true
            },
            [role.name]
        );

        // The test's own user signs in, in a context without the admin session the suite saves.
        const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
        const page = await context.newPage();
        await new LoginPage(page).login(user.email, user.password);

        const basics = new ContentDriveBasics(page);
        const newButton = basics.drive.toolbar.getByTestId('add-new-button');
        await basics.drive.goTo();

        await expect(newButton).toHaveText('New Folder');
        await newButton.click();

        await expect(basics.folderDialogSubmit).toBeVisible();
        await expect(page.getByRole('menuitem')).toHaveCount(0);

        await context.close();
    });
});
