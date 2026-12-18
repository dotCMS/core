import { Locator, Page, Response, expect } from '@playwright/test';
import { Portlet } from '@utils/portlets';

const BRANDING_API = '/api/v1/configuration/branding';

/** The two color fields of the Branding section. */
export type ConfigurationColor = 'primary' | 'secondary';

/**
 * Page object for the Configuration (Beta) portlet: the sections, the action bar, and the login
 * logo and background dialogs.
 */
export class ConfigurationPage {
    constructor(private readonly page: Page) {}

    /** Opens the portlet by its address and waits for the configuration to load. */
    async goto(): Promise<void> {
        const loaded = this.waitForBrandingRead();
        await this.page.goto(Portlet.ConfigurationBeta);
        await loaded;
    }

    /** Reloads the page and waits for the configuration to load again. */
    async reload(): Promise<void> {
        const loaded = this.waitForBrandingRead();
        await this.page.reload();
        await loaded;
    }

    /** Resolves on the next `GET /api/v1/configuration/branding`; set it up before the trigger. */
    waitForBrandingRead(): Promise<Response> {
        return this.page.waitForResponse(
            (response) =>
                response.url().includes(BRANDING_API) && response.request().method() === 'GET'
        );
    }

    /** Resolves on the next `PUT /api/v1/configuration/branding`; set it up before the trigger. */
    waitForBrandingSave(): Promise<Response> {
        return this.page.waitForResponse(
            (response) =>
                response.url().includes(BRANDING_API) && response.request().method() === 'PUT'
        );
    }

    get root(): Locator {
        return this.page.getByTestId('configuration-page');
    }

    get sectionsContainer(): Locator {
        return this.page.getByTestId('configuration-sections');
    }

    /** Branding, Outbound Communication, Locale and Security, in that order. */
    get sections(): Locator[] {
        return [
            this.page.getByTestId('configuration-branding'),
            this.page.getByTestId('configuration-outbound'),
            this.page.getByTestId('configuration-locale'),
            this.page.getByTestId('configuration-security')
        ];
    }

    get loading(): Locator {
        return this.page.getByTestId('configuration-loading');
    }

    get loadError(): Locator {
        return this.page.getByTestId('configuration-error');
    }

    get accessDenied(): Locator {
        return this.page.getByTestId('configuration-access-denied');
    }

    get actionBar(): Locator {
        return this.page.getByTestId('configuration-action-bar');
    }

    get saveButton(): Locator {
        return this.page.getByTestId('configuration-action-bar-save-btn').getByRole('button');
    }

    get cancelButton(): Locator {
        return this.page.getByTestId('configuration-action-bar-cancel-btn').getByRole('button');
    }

    get restoreButton(): Locator {
        return this.page.getByTestId('configuration-action-bar-restore-btn').getByRole('button');
    }

    get status(): Locator {
        return this.page.getByTestId('configuration-action-bar-status');
    }

    get portalUrl(): Locator {
        return this.page.getByTestId('configuration-portal-url');
    }

    get email(): Locator {
        return this.page.getByTestId('configuration-email');
    }

    colorInput(color: ConfigurationColor): Locator {
        return this.page
            .getByTestId(`configuration-${color}-color`)
            .getByTestId('configuration-color-input');
    }

    colorPicker(color: ConfigurationColor): Locator {
        return this.page
            .getByTestId(`configuration-${color}-color`)
            .getByTestId('configuration-color-picker');
    }

    /** Types a hex value into a color field and leaves it, the way a user commits it. */
    async setColor(color: ConfigurationColor, hex: string): Promise<void> {
        const input = this.colorInput(color);
        await input.fill(hex);
        await input.press('Tab');
    }

    /**
     * Picks a color through the field's color picker: opens its overlay and clicks inside the
     * saturation/brightness area. PrimeNG's overlay has no test id, so it is found by its class.
     */
    async pickColor(color: ConfigurationColor): Promise<void> {
        await this.colorPicker(color).getByRole('textbox').click();
        const selector = this.page.locator('.p-colorpicker-color-selector').last();
        await expect(selector).toBeVisible();
        const box = await selector.boundingBox();
        await selector.click({
            position: { x: (box?.width ?? 100) * 0.3, y: (box?.height ?? 100) * 0.4 }
        });
        await this.page.keyboard.press('Escape');
    }

    get loginLogoPreview(): Locator {
        return this.page.getByTestId('configuration-login-logo-preview');
    }

    get backgroundPreview(): Locator {
        return this.page.getByTestId('configuration-background-preview');
    }

    get logoDialogPreview(): Locator {
        return this.page.getByTestId('configuration-logo-preview');
    }

    get logoApplyButton(): Locator {
        return this.page.getByTestId('configuration-logo-apply-btn').getByRole('button');
    }

    get logoCancelButton(): Locator {
        return this.page.getByTestId('configuration-logo-cancel-btn').getByRole('button');
    }

    get backgroundGallery(): Locator {
        return this.page.getByTestId('configuration-background-gallery');
    }

    get backgroundApplyButton(): Locator {
        return this.page.getByTestId('configuration-background-apply-btn').getByRole('button');
    }

    get backgroundCancelButton(): Locator {
        return this.page.getByTestId('configuration-background-cancel-btn').getByRole('button');
    }

    /** Opens the login logo dialog and uploads a file through its drop zone, up to the preview. */
    async chooseLoginLogoFile(filePath: string): Promise<void> {
        await this.page
            .getByTestId('configuration-login-logo-change-btn')
            .getByRole('button')
            .click();
        const dropzone = this.page.getByTestId('configuration-logo-dropzone');
        await expect(dropzone).toBeVisible();

        const chooser = this.page.waitForEvent('filechooser');
        await dropzone.click();
        await (await chooser).setFiles(filePath);

        await expect(this.logoDialogPreview).toBeVisible();
        await expect(this.logoDialogPreview).toHaveAttribute('src', /^\/dA\//);
    }

    /** Uploads a login logo and applies it to the form. */
    async applyLoginLogoFile(filePath: string): Promise<void> {
        await this.chooseLoginLogoFile(filePath);
        await this.logoApplyButton.click();
        await expect(this.logoDialogPreview).toBeHidden();
    }

    /**
     * Opens the background dialog and selects a bundled background other than the current one.
     *
     * @returns The background's path, e.g. `/html/images/backgrounds/bg-3.jpg`.
     */
    async chooseOtherBackground(): Promise<string> {
        await this.openBackgroundDialog();
        const tile = this.backgroundGallery
            .getByRole('radio', { checked: false })
            .and(this.page.getByTestId('configuration-background-tile'))
            .first();
        const thumbnail = (await tile.locator('img').getAttribute('src')) ?? '';
        // `tile` matches "the first unchecked tile", so once clicked it would point at another
        // one: pin the chosen tile by its thumbnail before asserting it is selected.
        const chosen = this.backgroundGallery
            .getByTestId('configuration-background-tile')
            .filter({ has: this.page.locator(`img[src="${thumbnail}"]`) });
        await chosen.click();
        await expect(chosen).toHaveAttribute('aria-checked', 'true');

        return thumbnail.replace(/-sm\.jpg$/, '.jpg');
    }

    /** Selects "no background" in the background dialog, which must be open. */
    async chooseNoBackground(): Promise<void> {
        const tile = this.page.getByTestId('configuration-background-none-tile');
        await tile.click();
        await expect(tile).toHaveAttribute('aria-checked', 'true');
    }

    async openBackgroundDialog(): Promise<void> {
        await this.page
            .getByTestId('configuration-background-change-btn')
            .getByRole('button')
            .click();
        await expect(this.backgroundGallery).toBeVisible();
    }

    /** Applies the selection of the background dialog to the form. */
    async applyBackground(): Promise<void> {
        await this.backgroundApplyButton.click();
        await expect(this.backgroundGallery).toBeHidden();
    }

    /** Clicks Save and waits for the branding save and the "saved" status. */
    async save(): Promise<void> {
        const saved = this.waitForBrandingSave();
        await this.saveButton.click();
        expect((await saved).status()).toBe(200);
        await expect(this.status).toHaveText('All changes saved');
    }

    /** The Restore Defaults confirmation, a PrimeNG confirm dialog without a test id. */
    get restoreDialog(): Locator {
        return this.page.getByRole('alertdialog', { name: 'Restore defaults?' });
    }

    /** Clicks Restore Defaults and answers the confirmation. */
    async restoreDefaults(confirm: boolean): Promise<void> {
        await this.restoreButton.click();
        await expect(this.restoreDialog).toBeVisible();
        await this.restoreDialog
            .getByRole('button', { name: confirm ? 'Restore Defaults' : 'Cancel' })
            .click();
        await expect(this.restoreDialog).toBeHidden();
    }

    /** The info message shown when Restore Defaults cannot find the stock dotCMS logo. */
    get dotcmsLogoKeptMessage(): Locator {
        return this.page.getByText('The dotCMS logo is not available on this instance');
    }
}
