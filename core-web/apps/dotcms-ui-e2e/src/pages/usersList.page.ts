import { Locator, Page } from '@playwright/test';
import { Portlet } from '@utils/portlets';

const LIST_REQUEST = '/api/v1/users/filter';

/**
 * The Users portlet list (Angular, `#/users`): search box, Role and Status chips, and the table.
 * Every action that reloads the list waits for the list request to answer, never for a fixed delay.
 */
export class UsersListPage {
    constructor(private page: Page) {}

    /** Opens the Users list and waits for its first load. */
    async goto() {
        const loaded = this.waitForList();
        await this.page.goto(Portlet.Users);
        await loaded;
    }

    /** Types in the search box and waits for the (debounced) request that carries the text. */
    async search(text: string) {
        const loaded = this.waitForList((url) => url.includes(`query=${encodeURIComponent(text)}`));
        await this.page.getByTestId('users-search-input').fill(text);
        await loaded;
    }

    /** Picks an option of the Status chip the way a user does: open the chip, click the option. */
    async pickStatus(label: 'All' | 'Active' | 'Inactive') {
        await this.statusChip().click();
        const loaded = this.waitForList();
        await this.page
            .getByTestId('users-filter-status-item')
            .filter({ hasText: new RegExp(`^\\s*${label}\\s*$`) })
            .click();
        await loaded;
        await this.page.keyboard.press('Escape');
    }

    /** Clears the Status chip with its remove button. */
    async removeStatus() {
        const loaded = this.waitForList();
        await this.statusChip().getByTestId('chip-remove').click();
        await loaded;
    }

    /** Opens the create dialog from the New button. */
    async openNew() {
        await this.page.getByTestId('users-new-btn').locator('button').click();
    }

    /** Opens the edit dialog of the user in the given row. */
    async openUser(email: string) {
        await this.rowFor(email).getByTestId('users-cell-user').click();
    }

    statusChip(): Locator {
        return this.page.getByTestId('users-filter-status-chip');
    }

    rows(): Locator {
        return this.page.getByTestId('users-row');
    }

    rowFor(email: string): Locator {
        return this.rows().filter({ hasText: email });
    }

    private waitForList(matches: (url: string) => boolean = () => true) {
        return this.page.waitForResponse(
            (response) => response.url().includes(LIST_REQUEST) && matches(response.url())
        );
    }
}
