import { UsersDialogPage, UsersListPage } from '@pages';
import { expect, test } from '@playwright/test';
import { deleteUser, findUserIdByEmail } from '@requests/users';
import { uniqueSuffix } from '@utils/utils';

/**
 * Creating a user from the Users portlet: New → Profile → Create, then the user is in the list.
 */
test.describe('Users create', () => {
    let email = '';

    test.afterEach(async ({ request }) => {
        const userId = email ? await findUserIdByEmail(request, email) : null;
        if (userId) {
            await deleteUser(request, userId);
        }
        email = '';
    });

    test('create a user from the dialog @critical', async ({ page }) => {
        const name = `E2ECreate${uniqueSuffix()}`;
        email = `${name.toLowerCase()}@dotcms.test`;
        const usersList = new UsersListPage(page);
        const dialog = new UsersDialogPage(page);
        await usersList.goto();

        await usersList.openNew();
        await dialog.waitForReady();
        await dialog.fillName(name, 'Created');
        await dialog.fillEmail(email);
        await dialog.generatePassword();
        await dialog.save();

        await usersList.search(name);
        await expect(usersList.rows()).toHaveCount(1);
        await expect(usersList.rowFor(email)).toContainText(`${name} Created`);
    });
});
