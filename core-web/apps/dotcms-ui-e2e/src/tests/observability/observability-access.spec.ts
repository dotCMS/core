import { LoginPage, ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { createLayoutWithPortlets, deleteLayout } from '@requests/layouts';
import {
    createRole,
    deleteRole,
    grantRoleLayouts,
    takeLayoutsFromRole,
    TestRole
} from '@requests/roles';
import { createUser, deleteUser, TestUser } from '@requests/users';
import { uniqueSuffix } from '@utils/utils';

/**
 * A back-end user without the CMS Administrator role, whose role's layout holds the portlet, can
 * open its route but sees only the access message, and the browser asks the observability API
 * for nothing (FR-001, FR-002, SC-008).
 */
test.describe('Observability access', () => {
    let role: TestRole | null = null;
    let layoutId: string | null = null;
    let user: TestUser | null = null;

    test.beforeEach(async ({ request }) => {
        const suffix = uniqueSuffix();
        role = await createRole(request, `E2EObservability${suffix}`, { canEditLayouts: true });
        layoutId = await createLayoutWithPortlets(request, `E2E Observability ${suffix}`, [
            'observability-beta'
        ]);
        await grantRoleLayouts(request, role.id, [layoutId]);
        // The role's key is its name, which is how createUser gives the user the role.
        user = await createUser(
            request,
            {
                firstName: `E2EObservability${suffix}`,
                lastName: 'User',
                email: `e2eobservability${suffix}@dotcms.test`,
                active: true
            },
            [role.name]
        );
    });

    test.afterEach(async ({ request }) => {
        if (user) {
            await deleteUser(request, user.userId);
        }
        if (role && layoutId) {
            await takeLayoutsFromRole(request, role.id, [layoutId]);
        }
        if (layoutId) {
            await deleteLayout(request, layoutId);
        }
        if (role) {
            await deleteRole(request, role.id);
        }
        user = null;
        role = null;
        layoutId = null;
    });

    test('non-administrator with the portlet in their layout sees the access message @critical', async ({
        browser,
        baseURL
    }) => {
        // A fresh context: the project's stored admin session must not be reused here. A context
        // made by hand does not inherit the project's base URL, so it is passed on.
        const context = await browser.newContext({
            baseURL,
            storageState: { cookies: [], origins: [] }
        });
        const page = await context.newPage();
        try {
            await new LoginPage(page).login((user as TestUser).email, (user as TestUser).password);
            const observability = new ObservabilityPage(page);
            const requests = observability.recordObservabilityRequests();

            await observability.goto();

            await expect(observability.accessDenied).toBeVisible();
            await expect(observability.accessDenied).toContainText(
                'needs the CMS Administrator role'
            );
            await expect(observability.tab('overview')).toHaveCount(0);
            // The message renders only after the access check has answered, and the page has finished loading,
            // so any request the portlet would send on start has been sent by now.
            await page.waitForLoadState('load');
            expect(requests).toEqual([]);
        } finally {
            await context.close();
        }
    });
});
