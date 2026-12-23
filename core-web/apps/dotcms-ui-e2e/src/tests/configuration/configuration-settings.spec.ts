import { ConfigurationPage } from '@pages';
import { APIRequestContext, Browser, Page, expect, test } from '@playwright/test';
import { CompanyConfiguration, getBranding, restoreBranding } from '@requests/configuration';
import { ensurePortletInMenu } from '@requests/menu';

import path from 'path';

/**
 * Saving the company configuration from Configuration (Beta). The configuration is global to the
 * instance, so these tests run one after another, each one snapshots it first and writes the full
 * snapshot back afterwards, pass or fail. Only the portal URL, system email, colors, login logo and
 * login background are changed.
 */
test.describe.configure({ mode: 'serial' });

const LOGO_FILE = path.join(
    __dirname,
    '..',
    '..',
    'fixtures',
    'files',
    'configuration-login-logo.png'
);
const LOGIN_PAGE = '/dotAdmin/#/public/login';

let counter = 0;

/** A value unique to this run: `e2e-configuration-<timestamp>-<n>`. */
function unique(): string {
    counter += 1;

    return `e2e-configuration-${Date.now()}-${counter}`;
}

/** A random lowercase `#rrggbb` color. */
function randomColor(): string {
    return `#${Math.floor(Math.random() * 0xffffff)
        .toString(16)
        .padStart(6, '0')}`;
}

/**
 * Opens the login page in a fresh, signed-out context and hands it to the check, closing the
 * context afterwards. A context made by hand does not inherit the base URL.
 */
async function withLoginPage(
    browser: Browser,
    baseURL: string | undefined,
    check: (page: Page) => Promise<void>
): Promise<void> {
    const context = await browser.newContext({
        baseURL,
        storageState: { cookies: [], origins: [] }
    });
    try {
        const page = await context.newPage();
        const loginForm = page.waitForResponse((response) =>
            response.url().includes('/api/v1/loginform')
        );
        await page.goto(LOGIN_PAGE);
        await loginForm;
        await expect(page.getByTestId('userNameInput')).toBeVisible();
        await check(page);
    } finally {
        await context.close();
    }
}

/** The login page logo, an `<img>` named by its alt text. */
function loginLogo(page: Page) {
    return page.getByRole('img', { name: 'DotCMS - Hybrid CMS' });
}

/** The CSS background image the login page puts on the root element. */
function rootBackground(page: Page): Promise<string> {
    return page.evaluate(() => document.documentElement.style.backgroundImage);
}

/**
 * Downloads the image the login page shows as its logo. Its address is the company logo servlet,
 * which forwards to the stored asset, so the bytes are what prove which logo it is.
 */
async function loginLogoBytes(page: Page): Promise<Buffer> {
    await expect(loginLogo(page)).toHaveAttribute('src', /.+/);
    const src = await loginLogo(page).evaluate((img) => (img as HTMLImageElement).src);
    const response = await page.request.get(src);
    expect(response.status()).toBe(200);

    return response.body();
}

/** Downloads an asset as the admin. */
async function assetBytes(request: APIRequestContext, assetPath: string): Promise<Buffer> {
    const response = await request.get(assetPath);
    expect(response.status(), `could not read ${assetPath}`).toBe(200);

    return response.body();
}

test.describe('Configuration settings', () => {
    let snapshot: CompanyConfiguration | null = null;

    test.beforeEach(async ({ request, page }) => {
        await ensurePortletInMenu(request, 'configuration-beta');
        snapshot = await getBranding(request);
        // A reload with unsaved changes may ask before leaving; let it leave.
        page.on('dialog', (dialog) => dialog.accept().catch(() => undefined));
    });

    test.afterEach(async ({ request }) => {
        if (snapshot) {
            await restoreBranding(request, snapshot);
        }
        snapshot = null;
    });

    test.describe('Branding and outbound', () => {
        test('save the portal URL, email and colors and keep them after reload @critical', async ({
            page
        }) => {
            const configuration = new ConfigurationPage(page);
            const portalURL = `https://${unique()}.dotcms.test`;
            const emailAddress = `E2E Configuration <${unique()}@dotcms.test>`;
            const primaryColor = randomColor();
            const secondaryColor = randomColor();
            await configuration.goto();

            await configuration.portalUrl.fill(portalURL);
            await configuration.email.fill(emailAddress);
            await configuration.setColor('primary', primaryColor);
            await configuration.setColor('secondary', secondaryColor);
            await configuration.save();

            await expect(configuration.saveButton).toBeDisabled();

            await configuration.reload();

            await expect(configuration.portalUrl).toHaveValue(portalURL);
            await expect(configuration.email).toHaveValue(emailAddress);
            await expect(configuration.colorInput('primary')).toHaveValue(primaryColor);
            await expect(configuration.colorInput('secondary')).toHaveValue(secondaryColor);
        });
    });

    test.describe('Login logo and background', () => {
        test('use the saved logo and background on the login page @critical', async ({
            page,
            request,
            browser,
            baseURL
        }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.applyLoginLogoFile(LOGO_FILE);
            const background = await configuration.chooseOtherBackground();
            await configuration.applyBackground();
            await configuration.save();

            const stored = await getBranding(request);
            expect(stored.loginScreenLogo).toMatch(/^\/dA\//);
            expect(stored.loginScreenLogo).not.toBe(snapshot?.loginScreenLogo);
            expect(stored.backgroundImage).toBe(background);
            const newLogo = await assetBytes(request, stored.loginScreenLogo as string);

            await withLoginPage(browser, baseURL, async (loginPage) => {
                await expect(loginLogo(loginPage)).toBeVisible();
                expect((await loginLogoBytes(loginPage)).equals(newLogo)).toBe(true);
                await expect.poll(() => rootBackground(loginPage)).toContain(background);
            });
        });
    });
});
