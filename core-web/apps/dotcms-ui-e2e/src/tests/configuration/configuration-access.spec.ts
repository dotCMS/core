import { ConfigurationPage, LoginPage } from '@pages';
import { APIRequestContext, Browser, BrowserContext, Page, expect, test } from '@playwright/test';
import { getBranding } from '@requests/configuration';
import { createLayoutWithPortlets, deleteLayout } from '@requests/layouts';
import { ensurePortletInMenu, findMenuEntry } from '@requests/menu';
import {
    createRole,
    deleteRole,
    grantRoleLayouts,
    takeLayoutsFromRole,
    TestRole
} from '@requests/roles';
import { createUser, deleteUser, TestUser } from '@requests/users';
import { Portlet } from '@utils/portlets';

import { SideMenuComponent } from '@components/sideMenu.component';

/**
 * Who can open Configuration (Beta). Nothing here changes the company configuration, so these
 * tests run in parallel with each other and with the rest of the suite.
 */

const CONFIGURATION_BETA = 'configuration-beta';
const MENU_LABEL = 'Configuration (Beta)';

/** A back-end user with their own role and navigation section, removed after the test. */
interface ScopedUser {
    user: TestUser;
    role: TestRole;
    layoutId: string;
    layoutName: string;
}

/**
 * Runs every cleanup step even when an earlier one fails, so a failed delete does not leave the
 * rest behind on the shared instance. Returns the errors, in order.
 */
async function runEach(steps: (() => Promise<unknown>)[]): Promise<unknown[]> {
    const errors: unknown[] = [];
    for (const step of steps) {
        try {
            await step();
        } catch (error) {
            errors.push(error);
        }
    }

    return errors;
}

/**
 * Creates a role whose only navigation section lists the given portlets, and a non-admin back-end
 * user in it. Names are namespaced `e2e_configuration_<timestamp>_`.
 */
async function createScopedUser(
    request: APIRequestContext,
    kind: string,
    portletIds: string[]
): Promise<ScopedUser> {
    const prefix = `e2e_configuration_${Date.now()}_${kind}`;
    const role = await createRole(request, `${prefix}_role`, { canEditLayouts: true });
    let layoutId: string | null = null;
    try {
        const layoutName = `${prefix}_layout`;
        layoutId = await createLayoutWithPortlets(request, layoutName, portletIds);
        await grantRoleLayouts(request, role.id, [layoutId]);
        // The role's key is its name, which is how createUser gives the user the role.
        const user = await createUser(
            request,
            {
                firstName: prefix,
                lastName: 'User',
                email: `${prefix}@dotcms.test`,
                active: true
            },
            [role.name]
        );

        return { user, role, layoutId, layoutName };
    } catch (error) {
        const createdLayout = layoutId;
        // Clean up what was created; the creation error is the one worth reporting.
        await runEach([
            ...(createdLayout
                ? [
                      () => takeLayoutsFromRole(request, role.id, [createdLayout]),
                      () => deleteLayout(request, createdLayout)
                  ]
                : []),
            () => deleteRole(request, role.id)
        ]);
        throw error;
    }
}

/** Deletes the user, layout and role, attempting every step and failing once at the end. */
async function deleteScopedUser(request: APIRequestContext, scoped: ScopedUser): Promise<void> {
    const errors = await runEach([
        () => deleteUser(request, scoped.user.userId),
        () => takeLayoutsFromRole(request, scoped.role.id, [scoped.layoutId]),
        () => deleteLayout(request, scoped.layoutId),
        () => deleteRole(request, scoped.role.id)
    ]);
    if (errors.length) {
        throw new Error(
            `Cleanup of ${scoped.layoutName} left ${errors.length} step(s) undone:\n` +
                errors.map((error) => String(error)).join('\n')
        );
    }
}

/**
 * Signs a user in through the login page of a fresh browser context, so the project's stored
 * admin session is not reused. A context made by hand does not inherit the base URL.
 */
async function signInAs(
    browser: Browser,
    baseURL: string | undefined,
    user: TestUser
): Promise<{ context: BrowserContext; page: Page }> {
    const context = await browser.newContext({
        baseURL,
        storageState: { cookies: [], origins: [] }
    });
    const page = await context.newPage();
    await new LoginPage(page).login(user.email, user.password);
    await page.getByTestId('navigation-sidebar').waitFor();

    return { context, page };
}

test.describe('Admin access', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, CONFIGURATION_BETA);
    });

    test('open the portlet from the menu and show the stored values @critical', async ({
        page,
        request
    }) => {
        const stored = await getBranding(request);
        const { group, label } = await findMenuEntry(request, CONFIGURATION_BETA);
        const configuration = new ConfigurationPage(page);
        await page.goto(Portlet.Content);

        const loaded = configuration.waitForBrandingRead();
        await new SideMenuComponent(page).navigate(group, label);
        await loaded;

        await expect(page).toHaveURL(/\/dotAdmin\/#\/configuration-beta/);
        for (const section of configuration.sections) {
            await expect(section).toBeVisible();
        }
        await expect(configuration.portalUrl).toHaveValue(stored.portalURL);
        await expect(configuration.email).toHaveValue(stored.emailAddress);
        await expect(configuration.colorInput('primary')).toHaveValue(stored.primaryColor ?? '');
        await expect(configuration.colorInput('secondary')).toHaveValue(
            stored.secondaryColor ?? ''
        );
    });
});

test.describe('Back-end user without Configuration (Beta)', () => {
    let scoped: ScopedUser | null = null;

    test.beforeEach(async ({ request }) => {
        // The legacy Configuration portlet does not open the Beta one: only configuration-beta in
        // the user's menu lets the route through.
        scoped = await createScopedUser(request, 'legacy_only', ['content', 'configuration']);
    });

    test.afterEach(async ({ request }) => {
        if (scoped) {
            await deleteScopedUser(request, scoped);
        }
        scoped = null;
    });

    test('hide the portlet from the menu and from its address @critical', async ({
        browser,
        baseURL
    }) => {
        const { user, layoutName } = scoped as ScopedUser;
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            const sideMenu = new SideMenuComponent(page);
            await sideMenu.openMenu();
            const sidebar = page.getByTestId('navigation-sidebar');
            await sidebar.getByText(layoutName, { exact: true }).click();

            await expect(
                sidebar.getByRole('link', { name: MENU_LABEL, includeHidden: true })
            ).toHaveCount(0);

            const configuration = new ConfigurationPage(page);
            await page.goto(Portlet.ConfigurationBeta);

            // The menu guard rejects the route and sends the user to their first portlet.
            await expect(page).not.toHaveURL(/#\/configuration-beta/);
            await expect(configuration.root).toHaveCount(0);
        } finally {
            await context.close();
        }
    });
});

test.describe('Non-administrator with the portlet in a layout', () => {
    let scoped: ScopedUser | null = null;

    test.beforeEach(async ({ request }) => {
        // configuration-beta plus another portlet the user can move to.
        scoped = await createScopedUser(request, 'with_portlet', [CONFIGURATION_BETA, 'content']);
    });

    test.afterEach(async ({ request }) => {
        if (scoped) {
            await deleteScopedUser(request, scoped);
        }
        scoped = null;
    });

    test('show the access-denied state and keep the user signed in @critical', async ({
        browser,
        baseURL,
        request
    }) => {
        const { user, layoutName } = scoped as ScopedUser;
        const { label: contentLabel } = await findMenuEntry(request, 'content');
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            const visited: string[] = [];
            page.on('framenavigated', (frame) => {
                if (frame === page.mainFrame()) {
                    visited.push(frame.url());
                }
            });
            const configuration = new ConfigurationPage(page);

            await page.goto(Portlet.ConfigurationBeta);

            await expect(configuration.accessDenied).toBeVisible();
            await expect(configuration.sectionsContainer).toHaveCount(0);
            await expect(page).toHaveURL(/#\/configuration-beta/);

            // Moving on must not sign the user out (the logout-on-401 regression).
            await new SideMenuComponent(page).navigate(layoutName, contentLabel);

            await expect(page).toHaveURL(/#\/c\/content/);
            await expect(page.getByTestId('navigation-sidebar')).toBeVisible();
            expect(visited.filter((url) => /public\/login|logout/i.test(url))).toEqual([]);
        } finally {
            await context.close();
        }
    });
});
