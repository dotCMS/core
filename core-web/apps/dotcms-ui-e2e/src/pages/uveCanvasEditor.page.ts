import { expect, Locator, Page } from '@playwright/test';

import { UveEditorPage } from './uveEditor.page';

const CONFIG_API = '**/api/v1/configuration/config*';
const FEATURE_FLAG = 'FEATURE_FLAG_UVE_CANVAS';

/**
 * Page object for the page editor that changes the layout on the page itself. It is off by default,
 * so a spec turns it on for its own browser with {@link turnOn}, before it opens a page.
 */
export class UveCanvasEditorPage extends UveEditorPage {
    readonly #page: Page;

    constructor(page: Page) {
        super(page);
        this.#page = page;
    }

    /** Makes the configuration endpoint report the feature flag as on, and other keys as they are. */
    async turnOn() {
        await this.#page.route(CONFIG_API, async (route) => {
            if (!route.request().url().includes(FEATURE_FLAG)) {
                return route.fallback();
            }

            const response = await route.fetch();
            const body = await response.json();
            await route.fulfill({
                response,
                json: { ...body, entity: { ...body.entity, [FEATURE_FLAG]: 'true' } }
            });
        });
    }

    /** The buttons over the page that add a row before, between and after its rows. */
    get addRowButtons(): Locator {
        return this.#page.getByTestId('layout-add-row').getByRole('button');
    }

    /** The question of what layout changes apply to, asked before the first one. */
    get layoutScopeQuestion(): Locator {
        return this.#page.getByTestId('layout-scope-question');
    }

    /** The question asked before containers are taken out of the layout. */
    get layoutDeleteQuestion(): Locator {
        return this.#page.getByTestId('layout-delete-question');
    }

    /** Says that a layout change is being saved, and then that it is saved. */
    get layoutSaveStatus(): Locator {
        return this.#page.getByTestId('layout-save-status');
    }

    /** The rows, columns and containers of the page in the Layers tab. */
    get layers(): Locator {
        return this.#page.getByTestId('palette').locator('dot-row-reorder');
    }

    /** Opens the Layers tab of the palette. */
    async openLayers() {
        await this.#page.getByTestId('palette').getByRole('tab').last().click();
        await expect(this.layers).toBeVisible();
    }

    /**
     * Answers what layout changes apply to.
     *
     * @param scope - `page` for just this page, `template` for every page on its template
     */
    async chooseLayoutScope(scope: 'page' | 'template') {
        const mode = scope === 'page' ? 'this-page' : 'all-pages';
        await this.layoutScopeQuestion.getByTestId(`copy-mode-${mode}`).click();
    }

    /** Goes on with taking containers out of the layout. */
    async confirmLayoutDelete() {
        await this.layoutDeleteQuestion.getByTestId('layout-delete-confirm').click();
    }
}
