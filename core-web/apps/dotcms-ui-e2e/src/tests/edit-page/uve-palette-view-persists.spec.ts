import { UveEditorPage } from '@pages';
import { expect, test } from '@playwright/test';
import { deleteContentlets } from '@requests/contentlets';
import { createPage, Page as PageContentlet } from '@requests/pages';
import { createTemplate, removeTemplate } from '@requests/templates';

/**
 * The palette's layout is a saved preference (spec User Story 1): a user who picks the list view
 * finds the list view again after reloading the editor.
 */

const SYSTEM_CONTAINER = 'SYSTEM_CONTAINER';

// TemplateResource requires `theme` to be a real folder; SYSTEM_FOLDER always is (see
// layout-concurrent-save.spec.ts for the details).
const THEME = 'SYSTEM_FOLDER';

let templateIdentifier: string;
let pageContentlet: PageContentlet;

test.beforeEach(async ({ request }) => {
    const suffix = Date.now();
    const title = `e2e palette-view template ${suffix}`;

    const template = await createTemplate(request, {
        title,
        friendlyName: 'e2e palette-view template',
        drawed: true,
        body: 'placeholder',
        theme: THEME,
        image: '',
        layout: {
            width: '100%',
            title,
            header: true,
            footer: true,
            body: {
                rows: [
                    {
                        columns: [
                            {
                                containers: [{ identifier: SYSTEM_CONTAINER, uuid: '1' }],
                                width: 12,
                                leftOffset: 1
                            }
                        ]
                    }
                ]
            },
            sidebar: { containers: [], location: '', width: '' }
        }
    });
    templateIdentifier = template.identifier;

    const pageTitle = `e2e-palette-view-${suffix}`;
    pageContentlet = await createPage(request, {
        title: pageTitle,
        url: pageTitle,
        friendlyName: pageTitle,
        template: templateIdentifier,
        contentType: 'htmlpageasset',
        cachettl: 0
    });
});

test.afterEach(async ({ page, request }) => {
    // Put the saved layout back so later specs start from the default grid.
    await page
        .evaluate(() => {
            Object.keys(localStorage)
                .filter((key) => key.endsWith(':uve.palette.layout'))
                .forEach((key) => localStorage.removeItem(key));
        })
        .catch(() => undefined);

    // Best effort: teardown must not turn an already-failing test into a second error.
    await deleteContentlets(request, [pageContentlet.identifier]).catch(() => undefined);
    await removeTemplate(request, templateIdentifier).catch(() => undefined);
});

test('keep the palette list view after a reload @critical', async ({ page }) => {
    const uve = new UveEditorPage(page);

    await uve.open(pageContentlet.url);
    await expect.poll(() => uve.paletteView()).toBe('grid');

    await uve.setPaletteView('list');
    await expect.poll(() => uve.paletteView()).toBe('list');

    await page.reload();

    await expect.poll(() => uve.paletteView()).toBe('list');
});
