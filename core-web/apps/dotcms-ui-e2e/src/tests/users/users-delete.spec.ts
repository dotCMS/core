import { UsersDialogPage, UsersListPage } from '@pages';
import { expect, test } from '@playwright/test';
import { createUser, deleteUser, findUserIdByEmail, TestUser } from '@requests/users';
import { admin1 } from '@utils/credentials';
import { uniqueSuffix } from '@utils/utils';

/**
 * Deleting a user from the dialog: pick the replacement who inherits their content, type their
 * email to confirm, and the user is gone from the list.
 */
test.describe('Users delete', () => {
    let user: TestUser | null = null;

    test.beforeEach(async ({ request }) => {
        const name = `E2EDelete${uniqueSuffix()}`;
        user = await createUser(request, {
            firstName: name,
            lastName: 'User',
            email: `${name.toLowerCase()}@dotcms.test`,
            active: true
        });
    });

    test.afterEach(async ({ request }) => {
        // Only if the test failed before the delete went through
        const leftover = user ? await findUserIdByEmail(request, user.email) : null;
        if (leftover) {
            await deleteUser(request, leftover);
        }
        user = null;
    });

    test('delete a user with a replacement @critical', async ({ page }) => {
        const target = user as TestUser;
        const usersList = new UsersListPage(page);
        const dialog = new UsersDialogPage(page);
        await usersList.goto();
        await usersList.search(target.firstName);
        await expect(usersList.rows()).toHaveCount(1);

        await usersList.openUser(target.email);
        await dialog.waitForReady();
        // The list reloads on its own after the delete, keeping the search. Listen for that reload
        // before confirming: typing the same search again sends no request, and on a fast server
        // the reload can land before a listener added after the delete would see it.
        const reloaded = page.waitForResponse(
            (response) =>
                response.url().includes('/api/v1/users/filter') &&
                response.request().method() === 'GET'
        );
        await dialog.deleteUser(target.email, admin1.username);
        await reloaded;

        await expect(usersList.rows()).toHaveCount(0);
        await expect(page.getByTestId('users-empty-state')).toBeVisible();
    });
});
