import { expect, Locator, Page } from '@playwright/test';

/**
 * The create / edit user dialog of the Users portlet: Profile and Roles tabs, the Save button and
 * the delete confirmation. Opened from {@link UsersListPage}.
 */
export class UsersDialogPage {
    constructor(private page: Page) {}

    dialog(): Locator {
        return this.page
            .getByRole('dialog')
            .filter({ has: this.page.getByTestId('users-dialog-body') });
    }

    /** Waits for the dialog to finish loading the user (or the empty form for a new one). */
    async waitForReady() {
        await expect(this.page.getByTestId('users-profile-first-name')).toBeVisible();
        await expect(this.page.getByTestId('users-dialog-loading')).toHaveCount(0);
    }

    async fillName(firstName: string, lastName: string) {
        await this.page.getByTestId('users-profile-first-name').fill(firstName);
        await this.page.getByTestId('users-profile-last-name').fill(lastName);
    }

    async fillEmail(email: string) {
        await this.page.getByTestId('users-profile-email').fill(email);
    }

    /** Fills password and confirmation with a policy-compliant password, as the button does for a user. */
    async generatePassword() {
        await this.page.getByTestId('users-profile-generate-password').click();
    }

    /** Flips the Active switch of the Profile tab. */
    async toggleActive() {
        await this.page.getByTestId('users-profile-active-toggle').click();
    }

    async openRolesTab() {
        await this.page.getByTestId('users-dialog-tab-roles').click();
        await expect(this.page.getByTestId('users-roles-available-col')).toBeVisible();
    }

    /** Ticks a role in the available tree (after filtering it by name) and moves it to Granted. */
    async grantRole(roleName: string) {
        await this.page.getByTestId('users-roles-available-filter').fill(roleName);
        const node = this.page
            .getByTestId('users-roles-available-body')
            .getByRole('treeitem', { name: roleName });
        await node.locator('.p-tree-node-checkbox, .p-checkbox').first().click();
        await this.page.getByTestId('users-roles-grant-btn').click();
        await expect(this.page.getByTestId('users-roles-granted-body')).toContainText(roleName);
    }

    /**
     * Clicks Save (labelled "Create" for a new user) and waits for the save request to succeed and
     * the dialog to close.
     */
    async save() {
        // POST /api/v1/users creates, PUT /api/v1/users updates; the list's own reads are GETs
        const saved = this.page.waitForResponse(
            (response) =>
                new URL(response.url()).pathname === '/api/v1/users' &&
                ['POST', 'PUT'].includes(response.request().method())
        );
        await this.page.getByTestId('users-dialog-save-btn').locator('button').click();
        expect((await saved).ok()).toBe(true);
        await expect(this.page.getByTestId('users-dialog-body')).toHaveCount(0);
    }

    /**
     * Deletes the open user from the Profile tab: picks the replacement who inherits their
     * content, types their email to confirm, and waits for the delete request.
     */
    async deleteUser(email: string, replacementSearch: string) {
        await this.page.getByTestId('users-profile-delete-btn').click();
        // The confirmation's test id sits on PrimeNG's p-dialog host, which never counts as visible;
        // wait for the replacement field inside it instead
        const picker = this.page.locator('#users-delete-replacement-picker');
        await expect(picker).toBeVisible();
        await picker.fill(replacementSearch);
        await this.page.getByRole('option').filter({ hasText: replacementSearch }).first().click();

        await this.page.getByTestId('users-delete-confirm-input').fill(email);
        const deleted = this.page.waitForResponse(
            (response) =>
                response.url().includes('/api/v1/users/') &&
                response.request().method() === 'DELETE'
        );
        await this.page.getByTestId('users-delete-confirm-btn').locator('button').click();
        expect((await deleted).ok()).toBe(true);
    }
}
