import { ConfigurationPage } from '@pages';
import { APIRequestContext, Browser, Page, expect, test } from '@playwright/test';
import {
    CompanyConfiguration,
    LocaleSnapshot,
    getAuthType,
    getBranding,
    getDotcmsLogoStatus,
    getLocale,
    restoreAuthType,
    restoreBranding,
    restoreLocale,
    saveBranding,
    toBrandingForm
} from '@requests/configuration';
import { ensurePortletInMenu } from '@requests/menu';

import fs from 'fs';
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
const BUNDLED_BACKGROUNDS = '/html/images/backgrounds/';

/** The values Restore Defaults puts back, as the dotCMS starter ships them. */
const DEFAULTS = {
    portalURL: 'localhost',
    emailAddress: 'dotCMS Website <website@dotcms.com>',
    primaryColor: '#576be8',
    secondaryColor: '#2f3e6c'
};

let counter = 0;

/** A value unique to this run: `e2e-configuration-<timestamp>-<n>`. */
function unique(): string {
    counter += 1;

    return `e2e-configuration-${Date.now()}-${counter}`;
}

/** A random lowercase `#rrggbb` color, never one of the defaults. */
function randomColor(): string {
    let color = '';
    do {
        color = `#${Math.floor(Math.random() * 0xffffff)
            .toString(16)
            .padStart(6, '0')}`;
    } while (color === DEFAULTS.primaryColor || color === DEFAULTS.secondaryColor);

    return color;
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

function escapeRegExp(value: string): string {
    return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * What Restore Defaults leaves as the login logo: the stock dotCMS logo when the instance has one
 * (`dotcmsLogo` answers 200), otherwise the current logo plus one info message.
 */
function expectedLoginLogoAfterRestore(
    dotcmsLogo: { status: number; path: string | null },
    configured: CompanyConfiguration
): { src: string; messages: number } {
    if (dotcmsLogo.status === 200 && dotcmsLogo.path) {
        return { src: dotcmsLogo.path, messages: 0 };
    }

    return { src: configured.loginScreenLogo ?? '', messages: 1 };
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

        test('store the saved values on the server @smoke', async ({ page, request }) => {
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

            const stored = await getBranding(request);
            expect(stored.portalURL).toBe(portalURL);
            expect(stored.emailAddress).toBe(emailAddress);
            expect(stored.primaryColor).toBe(primaryColor);
            expect(stored.secondaryColor).toBe(secondaryColor);
        });

        test('save a color chosen with the color picker @smoke', async ({ page }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();
            const before = await configuration.colorInput('primary').inputValue();

            await configuration.pickColor('primary');
            await expect(configuration.colorInput('primary')).not.toHaveValue(before);
            const picked = await configuration.colorInput('primary').inputValue();
            await configuration.save();
            await configuration.reload();

            await expect(configuration.colorInput('primary')).toHaveValue(picked);
        });

        test('drop an unsaved change on reload', async ({ page }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();
            const original = await configuration.email.inputValue();

            await configuration.email.fill(`E2E Configuration <${unique()}@dotcms.test>`);
            await configuration.reload();

            await expect(configuration.email).toHaveValue(original);
        });

        test('leave the other branding values untouched when one is saved', async ({
            page,
            request
        }) => {
            const before = snapshot as CompanyConfiguration;
            const configuration = new ConfigurationPage(page);
            const secondaryColor = randomColor();
            await configuration.goto();

            await configuration.setColor('secondary', secondaryColor);
            await configuration.save();
            await configuration.reload();

            await expect(configuration.colorInput('secondary')).toHaveValue(secondaryColor);
            await expect(configuration.portalUrl).toHaveValue(before.portalURL);
            await expect(configuration.email).toHaveValue(before.emailAddress);
            await expect(configuration.colorInput('primary')).toHaveValue(
                before.primaryColor ?? ''
            );
            const stored = await getBranding(request);
            expect(stored.loginScreenLogo).toBe(before.loginScreenLogo);
            expect(stored.backgroundImage).toBe(before.backgroundImage);
        });
    });

    test.describe('Login logo and background', () => {
        /** The configuration each test starts from, after the set-up below. */
        let current: CompanyConfiguration | null = null;

        test.beforeEach(async ({ request }) => {
            current = snapshot;
            // The previews and the "no background" case need a bundled background to start from.
            // The change is undone by the snapshot restore.
            if (snapshot && !snapshot.backgroundImage) {
                current = await saveBranding(request, {
                    ...toBrandingForm(snapshot),
                    backgroundImage: `${BUNDLED_BACKGROUNDS}bg-1.jpg`
                });
            }
        });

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
            expect(stored.loginScreenLogo).not.toBe(current?.loginScreenLogo);
            expect(stored.backgroundImage).toBe(background);
            const newLogo = await assetBytes(request, stored.loginScreenLogo as string);

            await withLoginPage(browser, baseURL, async (loginPage) => {
                await expect(loginLogo(loginPage)).toBeVisible();
                expect((await loginLogoBytes(loginPage)).equals(newLogo)).toBe(true);
                await expect.poll(() => rootBackground(loginPage)).toContain(background);
            });
        });

        test('show the dialog choices in the form before saving @smoke', async ({ page }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.chooseLoginLogoFile(LOGO_FILE);
            const uploaded = await configuration.logoDialogPreview.getAttribute('src');
            await configuration.logoApplyButton.click();

            await expect(configuration.loginLogoPreview).toHaveAttribute('src', uploaded ?? '');
            await expect(configuration.saveButton).toBeEnabled();

            const background = await configuration.chooseOtherBackground();
            await configuration.applyBackground();

            await expect(configuration.backgroundPreview).toHaveAttribute(
                'style',
                new RegExp(escapeRegExp(background))
            );
        });

        test('keep the saved logo and background after reload @smoke', async ({ page }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.applyLoginLogoFile(LOGO_FILE);
            const logo = (await configuration.loginLogoPreview.getAttribute('src')) ?? '';
            const background = await configuration.chooseOtherBackground();
            await configuration.applyBackground();
            await configuration.save();
            await configuration.reload();

            await expect(configuration.loginLogoPreview).toHaveAttribute('src', logo);
            await expect(configuration.backgroundPreview).toHaveAttribute(
                'style',
                new RegExp(escapeRegExp(background))
            );
        });

        test('store "no background" for the login page', async ({
            page,
            request,
            browser,
            baseURL
        }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.openBackgroundDialog();
            await configuration.chooseNoBackground();
            await configuration.applyBackground();
            await configuration.save();

            expect((await getBranding(request)).backgroundImage ?? '').toBe('');
            await withLoginPage(browser, baseURL, async (loginPage) => {
                await expect
                    .poll(() => rootBackground(loginPage))
                    .not.toContain(BUNDLED_BACKGROUNDS);
            });
        });

        test('keep unsaved dialog choices off the login page', async ({
            page,
            browser,
            baseURL
        }) => {
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.applyLoginLogoFile(LOGO_FILE);
            const background = await configuration.chooseOtherBackground();
            await configuration.applyBackground();
            await expect(configuration.saveButton).toBeEnabled();

            const uploadedLogo = fs.readFileSync(LOGO_FILE);
            await withLoginPage(browser, baseURL, async (loginPage) => {
                await expect(loginLogo(loginPage)).toBeVisible();
                expect((await loginLogoBytes(loginPage)).equals(uploadedLogo)).toBe(false);
                // Wait for the login page to apply the stored background before comparing.
                await expect
                    .poll(() => rootBackground(loginPage))
                    .toContain(current?.backgroundImage ?? '');
                expect(await rootBackground(loginPage)).not.toContain(background);
            });
        });
    });

    test.describe('Restore Defaults', () => {
        let nonDefault: CompanyConfiguration | null = null;
        let dotcmsLogo: { status: number; path: string | null } = { status: 404, path: null };
        let locale: LocaleSnapshot | null = null;
        let authType: string | null = null;

        test.beforeEach(async ({ request }) => {
            // Save after Restore Defaults also stores the locale and sign-in defaults.
            locale = await getLocale(request);
            authType = await getAuthType(request);
            nonDefault = await saveBranding(request, {
                ...toBrandingForm(snapshot as CompanyConfiguration),
                portalURL: `https://${unique()}.dotcms.test`,
                emailAddress: `E2E Configuration <${unique()}@dotcms.test>`,
                primaryColor: randomColor(),
                secondaryColor: randomColor()
            });
            dotcmsLogo = await getDotcmsLogoStatus(request);
        });

        test.afterEach(async ({ request }) => {
            if (locale) {
                await restoreLocale(request, locale);
            }
            if (authType) {
                await restoreAuthType(request, authType);
            }
            locale = null;
            authType = null;
            nonDefault = null;
        });

        test('restore, save and reload to the dotCMS defaults @critical', async ({ page }) => {
            const configured = nonDefault as CompanyConfiguration;
            const configuration = new ConfigurationPage(page);
            await configuration.goto();
            await expect(configuration.portalUrl).toHaveValue(configured.portalURL);

            await configuration.restoreDefaults(true);
            await configuration.save();
            await configuration.reload();

            await expect(configuration.portalUrl).toHaveValue(DEFAULTS.portalURL);
            await expect(configuration.email).toHaveValue(DEFAULTS.emailAddress);
            await expect(configuration.colorInput('primary')).toHaveValue(DEFAULTS.primaryColor);
            await expect(configuration.colorInput('secondary')).toHaveValue(
                DEFAULTS.secondaryColor
            );
        });

        test('change only the form until Save @smoke', async ({ page, request }) => {
            const configured = nonDefault as CompanyConfiguration;
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            await configuration.restoreDefaults(true);

            await expect(configuration.portalUrl).toHaveValue(DEFAULTS.portalURL);
            await expect(configuration.email).toHaveValue(DEFAULTS.emailAddress);
            await expect(configuration.colorInput('primary')).toHaveValue(DEFAULTS.primaryColor);
            await expect(configuration.colorInput('secondary')).toHaveValue(
                DEFAULTS.secondaryColor
            );
            await expect(configuration.saveButton).toBeEnabled();

            await configuration.reload();

            await expect(configuration.portalUrl).toHaveValue(configured.portalURL);
            await expect(configuration.email).toHaveValue(configured.emailAddress);
            const stored = await getBranding(request);
            expect(stored.portalURL).toBe(configured.portalURL);
            expect(stored.emailAddress).toBe(configured.emailAddress);
            expect(stored.primaryColor).toBe(configured.primaryColor);
            expect(stored.secondaryColor).toBe(configured.secondaryColor);
        });

        test('replace the login logo with the stock dotCMS logo, or keep it when there is none', async ({
            page
        }) => {
            const configured = nonDefault as CompanyConfiguration;
            const configuration = new ConfigurationPage(page);
            await configuration.goto();

            const logoLookup = page.waitForResponse((response) =>
                response.url().includes('/api/v1/configuration/dotcmsLogo')
            );
            await configuration.restoreDefaults(true);
            await logoLookup;

            // The instance decides which branch applies; the test passes on both.
            const expected = expectedLoginLogoAfterRestore(dotcmsLogo, configured);
            await expect(configuration.loginLogoPreview).toHaveAttribute('src', expected.src);
            await expect(configuration.dotcmsLogoKeptMessage).toHaveCount(expected.messages);
        });
    });
});
