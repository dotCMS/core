import { UsersListPage } from '@pages';
import { expect, test } from '@playwright/test';
import { createUser, deleteUser, TestUser } from '@requests/users';
import { uniqueSuffix } from '@utils/utils';

/**
 * End-to-end coverage for the Users list Status filter (#38075).
 *
 * One journey, on purpose: it is the only layer that proves the whole chain — chip, store,
 * service, `GET /api/v1/users/filter?status=…`, SQL and the rendered rows — works together.
 * Active, combinations with search/Role and the access rule are covered by the integration and
 * unit tests.
 *
 * The two users share a unique name and the test searches for it, so the rows are only these two
 * whatever else is in the instance or running on another worker.
 */
test.describe('Users status filter', () => {
    let activeUser: TestUser | null = null;
    let inactiveUser: TestUser | null = null;
    let name = '';

    test.beforeEach(async ({ request }) => {
        name = `E2EStatus${uniqueSuffix()}`;
        activeUser = await createUser(request, {
            firstName: name,
            lastName: 'Active',
            email: `${name.toLowerCase()}.active@dotcms.test`,
            active: true
        });
        inactiveUser = await createUser(request, {
            firstName: name,
            lastName: 'Inactive',
            email: `${name.toLowerCase()}.inactive@dotcms.test`,
            active: false
        });
    });

    test.afterEach(async ({ request }) => {
        for (const user of [activeUser, inactiveUser]) {
            if (user) {
                await deleteUser(request, user.userId);
            }
        }
        activeUser = null;
        inactiveUser = null;
    });

    test('filter the list to inactive users and back to all @critical', async ({ page }) => {
        const usersList = new UsersListPage(page);
        await usersList.goto();
        await usersList.search(name);
        await expect(usersList.rows()).toHaveCount(2);

        await usersList.pickStatus('Inactive');

        await expect(usersList.statusChip()).toContainText('Status: Inactive');
        await expect(usersList.rows()).toHaveCount(1);
        const inactiveRow = usersList.rowFor((inactiveUser as TestUser).email);
        await expect(inactiveRow).toBeVisible();
        await expect(inactiveRow.getByTestId('users-inactive-chip')).toBeVisible();

        await usersList.removeStatus();

        await expect(usersList.rows()).toHaveCount(2);
        await expect(usersList.rowFor((activeUser as TestUser).email)).toBeVisible();
        await expect(usersList.statusChip().getByTestId('chip-values')).toHaveCount(0);
    });
});
