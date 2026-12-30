import { expect, type Locator, type Page } from '@playwright/test';

/**
 * The site selector in the admin header: the current site for every portlet, so changing it is a
 * site switch wherever the user is.
 */
export class SiteSelectorPage {
    readonly trigger: Locator;
    readonly search: Locator;
    /** The close buttons of the toasts in the header's corner, which sit over the selector. */
    readonly toastCloseButtons: Locator;
    readonly #page: Page;

    constructor(page: Page) {
        this.#page = page;
        this.trigger = page.getByTestId('toolbar-site-selector').getByRole('combobox');
        this.search = page.getByPlaceholder('Search sites...');
        this.toastCloseButtons = page.locator('.p-toast-message').getByRole('button');
    }

    /** Opens the selector, searches for the site and picks it. */
    async switchTo(hostname: string) {
        // A toast that lands in the header's corner after login (an API token about to expire,
        // say) covers the selector and takes the click, so close any before each try.
        await expect(async () => {
            for (const close of await this.toastCloseButtons.all()) {
                await close.click({ timeout: 1000 }).catch(() => undefined);
            }
            await this.trigger.click({ timeout: 2000 });
            await expect(this.search).toBeVisible({ timeout: 2000 });
        }).toPass({ timeout: 20000 });

        await this.search.fill(hostname);
        await this.#page.getByRole('option', { name: hostname, exact: true }).click();
        await expect(this.trigger).toContainText(hostname);
    }
}
