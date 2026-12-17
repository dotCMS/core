import { UsersDialogPage, UsersListPage } from '@pages';
import { expect, test } from '@playwright/test';
import { createRole, deleteRole, TestRole } from '@requests/roles';
import { createUser, deleteUser, TestUser } from '@requests/users';
import { uniqueSuffix } from '@utils/utils';

/**
 * Granting a role from the Roles tab of the user dialog, and seeing it in the list's Roles column.
 * The role is created for the test, so it never depends on the demo roles.
 */
test.describe('Users roles', () => {
    let user: TestUser | null = null;
    let role: TestRole | null = null;

    test.beforeEach(async ({ request }) => {
        const suffix = uniqueSuffix();
        role = await createRole(request, `E2ERole${suffix}`);
        user = await createUser(request, {
            firstName: `E2ERoles${suffix}`,
            lastName: 'User',
            email: `e2eroles${suffix}@dotcms.test`,
            active: true
        });
    });

    test.afterEach(async ({ request }) => {
        if (user) {
            await deleteUser(request, user.userId);
        }
        if (role) {
            await deleteRole(request, role.id);
        }
        user = null;
        role = null;
    });

    test('grant a role from the Roles tab @critical', async ({ page }) => {
        const target = user as TestUser;
        const granted = role as TestRole;
        const usersList = new UsersListPage(page);
        const dialog = new UsersDialogPage(page);
        await usersList.goto();
        await usersList.search(target.firstName);

        await usersList.openUser(target.email);
        await dialog.waitForReady();
        await dialog.openRolesTab();
        await dialog.grantRole(granted.name);
        await dialog.save();

        await expect(usersList.rowFor(target.email).getByTestId('users-cell-roles')).toContainText(
            granted.name
        );
    });
});
