import { ConfigurationPage, LoginPage } from '@pages';
import { APIRequestContext, Browser, BrowserContext, Page, expect, test } from '@playwright/test';
import {
    getBranding,
    getBrandingAs,
    saveBrandingAs,
    toBrandingForm
} from '@requests/configuration';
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
        if (layoutId) {
            await takeLayoutsFromRole(request, role.id, [layoutId]);
            await deleteLayout(request, layoutId);
        }
        await deleteRole(request, role.id);
        throw error;
    }
}

async function deleteScopedUser(request: APIRequestContext, scoped: ScopedUser): Promise<void> {
    await deleteUser(request, scoped.user.userId);
    await takeLayoutsFromRole(request, scoped.role.id, [scoped.layoutId]);
    await deleteLayout(request, scoped.layoutId);
    await deleteRole(request, scoped.role.id);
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

    test('open the portlet from the menu and see every section @critical', async ({
        page,
        request
    }) => {
        const { group, label } = await findMenuEntry(request, CONFIGURATION_BETA);
        const configuration = new ConfigurationPage(page);
        await page.goto(Portlet.Content);

        const loaded = configuration.waitForBrandingRead();
        await new SideMenuComponent(page).navigate(group, label);
        await loaded;

        await expect(page).toHaveURL(/\/dotAdmin\/#\/configuration-beta/);
        await expect(configuration.root).toBeVisible();
        await expect(configuration.sectionsContainer).toBeVisible();
        for (const section of configuration.sections) {
            await expect(section).toBeVisible();
        }
        await expect(configuration.loading).toBeHidden();
        await expect(configuration.loadError).toBeHidden();
        await expect(configuration.accessDenied).toBeHidden();
        await expect(configuration.actionBar).toBeVisible();
    });

    test('show the values the server returns @critical', async ({ page, request }) => {
        const stored = await getBranding(request);
        const configuration = new ConfigurationPage(page);

        await configuration.goto();

        await expect(configuration.portalUrl).toHaveValue(stored.portalURL);
        await expect(configuration.email).toHaveValue(stored.emailAddress);
        await expect(configuration.colorInput('primary')).toHaveValue(stored.primaryColor ?? '');
        await expect(configuration.colorInput('secondary')).toHaveValue(
            stored.secondaryColor ?? ''
        );
    });

    test('start with no pending changes @smoke', async ({ page }) => {
        const configuration = new ConfigurationPage(page);

        await configuration.goto();

        await expect(configuration.root).toBeVisible();
        await expect(configuration.saveButton).toBeDisabled();
        await expect(configuration.cancelButton).toBeDisabled();
        await expect(configuration.restoreButton).toBeEnabled();
    });

    test('open the portlet from its address', async ({ page }) => {
        const configuration = new ConfigurationPage(page);

        await configuration.goto();

        await expect(configuration.root).toBeVisible();
        for (const section of configuration.sections) {
            await expect(section).toBeVisible();
        }
    });
});

test.describe('Back-end user without the portlet', () => {
    let scoped: ScopedUser | null = null;

    test.beforeEach(async ({ request }) => {
        // A navigation section that lists neither configuration-beta nor the legacy configuration.
        scoped = await createScopedUser(request, 'no_portlet', ['content']);
    });

    test.afterEach(async ({ request }) => {
        if (scoped) {
            await deleteScopedUser(request, scoped);
        }
        scoped = null;
    });

    test('not list the portlet in the menu @critical', async ({ browser, baseURL }) => {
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
        } finally {
            await context.close();
        }
    });

    test('not show the configuration page on direct navigation @critical', async ({
        browser,
        baseURL
    }) => {
        const { user } = scoped as ScopedUser;
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            const configuration = new ConfigurationPage(page);

            await page.goto(Portlet.ConfigurationBeta);

            // The menu guard rejects the route and sends the user to their first portlet.
            await expect(page).not.toHaveURL(/#\/configuration-beta/);
            await expect(configuration.root).toHaveCount(0);
            await expect(configuration.sectionsContainer).toHaveCount(0);
            for (const section of configuration.sections) {
                await expect(section).toHaveCount(0);
            }
        } finally {
            await context.close();
        }
    });

    test('refuse the configuration API with 401 @critical', async ({ playwright, baseURL }) => {
        const { user } = scoped as ScopedUser;
        const api = await playwright.request.newContext({
            baseURL,
            storageState: { cookies: [], origins: [] }
        });
        try {
            const response = await getBrandingAs(api, {
                username: user.email,
                password: user.password
            });

            expect(response.status()).toBe(401);
            const body = await response.text();
            expect(body).not.toContain('portalURL');
            expect(body).not.toContain('emailAddress');
        } finally {
            await api.dispose();
        }
    });

    test('refuse a branding save with 401 and keep the stored values', async ({
        playwright,
        baseURL,
        request
    }) => {
        const { user } = scoped as ScopedUser;
        const before = await getBranding(request);
        const api = await playwright.request.newContext({
            baseURL,
            storageState: { cookies: [], origins: [] }
        });
        try {
            const response = await saveBrandingAs(
                api,
                { username: user.email, password: user.password },
                { ...toBrandingForm(before), portalURL: `https://${Date.now()}.e2e.dotcms.test` }
            );

            expect(response.status()).toBe(401);
            const after = await getBranding(request);
            expect(after.portalURL).toBe(before.portalURL);
            expect(after.emailAddress).toBe(before.emailAddress);
            expect(after.primaryColor).toBe(before.primaryColor);
            expect(after.secondaryColor).toBe(before.secondaryColor);
        } finally {
            await api.dispose();
        }
    });
});

test.describe('Unauthenticated request', () => {
    test('refuse the configuration API with 401', async ({ playwright, baseURL }) => {
        const api = await playwright.request.newContext({
            baseURL,
            storageState: { cookies: [], origins: [] }
        });
        try {
            const response = await getBrandingAs(api);

            expect(response.status()).toBe(401);
        } finally {
            await api.dispose();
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

    test('show the access-denied state and no section @critical', async ({ browser, baseURL }) => {
        const { user } = scoped as ScopedUser;
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            const configuration = new ConfigurationPage(page);

            await page.goto(Portlet.ConfigurationBeta);

            await expect(configuration.accessDenied).toBeVisible();
            await expect(configuration.sectionsContainer).toHaveCount(0);
            for (const section of configuration.sections) {
                await expect(section).toHaveCount(0);
            }
            await expect(configuration.actionBar).toHaveCount(0);
        } finally {
            await context.close();
        }
    });

    test('keep the user signed in after the access-denied state @critical', async ({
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
            // Every main-frame navigation is recorded from here on, so a sign-out the logout
            // interceptor triggers while the user moves on is caught below.
            await expect(page).toHaveURL(/#\/configuration-beta/);

            await new SideMenuComponent(page).navigate(layoutName, contentLabel);

            await expect(page).toHaveURL(/#\/c\/content/);
            await expect(page.getByTestId('navigation-sidebar')).toBeVisible();
            expect(visited.filter((url) => /public\/login|logout/i.test(url))).toEqual([]);
            await expect(page).not.toHaveURL(/public\/login|logout/i);
        } finally {
            await context.close();
        }
    });

    test('answer the user with 401 and keep the session', async ({ browser, baseURL }) => {
        const { user } = scoped as ScopedUser;
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            // page.request carries the browser session's cookies.
            const refused = await getBrandingAs(page.request);
            expect(refused.status()).toBe(401);

            const current = await page.request.get('/api/v1/users/current');
            expect(current.status()).toBe(200);
        } finally {
            await context.close();
        }
    });

    test('keep the access-denied state and the session on reload', async ({ browser, baseURL }) => {
        const { user } = scoped as ScopedUser;
        const { context, page } = await signInAs(browser, baseURL, user);
        try {
            const configuration = new ConfigurationPage(page);
            await page.goto(Portlet.ConfigurationBeta);
            await expect(configuration.accessDenied).toBeVisible();

            await page.reload();

            await expect(configuration.accessDenied).toBeVisible();
            await expect(page).not.toHaveURL(/public\/login|logout/i);
            await expect(page.getByTestId('navigation-sidebar')).toBeVisible();
        } finally {
            await context.close();
        }
    });
});
