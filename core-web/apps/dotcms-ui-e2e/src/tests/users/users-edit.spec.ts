import { UsersDialogPage, UsersListPage } from '@pages';
import { expect, test } from '@playwright/test';
import { createUser, deleteUser, TestUser } from '@requests/users';
import { uniqueSuffix } from '@utils/utils';

/**
 * Editing a user from the Users portlet: open the row, change the name and deactivate, save, and
 * the list reflects both.
 */
test.describe('Users edit', () => {
    let user: TestUser | null = null;

    test.beforeEach(async ({ request }) => {
        const name = `E2EEdit${uniqueSuffix()}`;
        user = await createUser(request, {
            firstName: name,
            lastName: 'Before',
            email: `${name.toLowerCase()}@dotcms.test`,
            active: true
        });
    });

    test.afterEach(async ({ request }) => {
        if (user) {
            await deleteUser(request, user.userId);
        }
        user = null;
    });

    test('rename and deactivate a user from the dialog @critical', async ({ page }) => {
        const target = user as TestUser;
        const usersList = new UsersListPage(page);
        const dialog = new UsersDialogPage(page);
        await usersList.goto();
        await usersList.search(target.firstName);
        await expect(usersList.rowFor(target.email).getByTestId('users-inactive-chip')).toHaveCount(
            0
        );

        await usersList.openUser(target.email);
        await dialog.waitForReady();
        await dialog.fillName(target.firstName, 'After');
        await dialog.toggleActive();
        await dialog.save();

        const row = usersList.rowFor(target.email);
        await expect(row).toContainText(`${target.firstName} After`);
        await expect(row.getByTestId('users-inactive-chip')).toBeVisible();
    });
});
