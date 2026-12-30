import { UveEditorPage } from '@pages';
import { expect, test } from '@playwright/test';
import { deleteContentlets } from '@requests/contentlets';
import { createPage, Page as PageContentlet } from '@requests/pages';
import { createTemplate, removeTemplate } from '@requests/templates';

/**
 * The palette's view, sort and favorites are saved preferences (spec User Story 1): a user who
 * picks the list view, sorts Z to A and stars a content type finds all three again after
 * reloading the editor. The sort check also proves the saved sort is read before the first fetch.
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
    // Remove the saved view, sort and favorites so later specs start from the defaults.
    await page
        .evaluate(() => {
            const saved = [':uve.palette.layout', ':uve.palette.sort', ':uve.palette.favorites'];

            Object.keys(localStorage)
                .filter((key) => saved.some((suffix) => key.endsWith(suffix)))
                .forEach((key) => localStorage.removeItem(key));
        })
        .catch(() => undefined);

    // Best effort: teardown must not turn an already-failing test into a second error.
    await deleteContentlets(request, [pageContentlet.identifier]).catch(() => undefined);
    await removeTemplate(request, templateIdentifier).catch(() => undefined);
});

test('keep the palette view, sort and favorites after a reload @critical', async ({ page }) => {
    const uve = new UveEditorPage(page);

    await uve.open(pageContentlet.url);
    await expect.poll(() => uve.paletteView()).toBe('grid');

    await uve.setPaletteView('list');
    await expect.poll(() => uve.paletteView()).toBe('list');

    // The default sort is A to Z; wait for that first page before changing it.
    await expect.poll(async () => (await uve.paletteContentTypeNames()).length).toBeGreaterThan(1);
    const aToZ = await uve.paletteContentTypeNames();

    // The list empties while it reloads, so wait for a loaded page that starts elsewhere.
    await uve.setPaletteSort('name:DESC');
    await expect
        .poll(async () => {
            const names = await uve.paletteContentTypeNames();

            return names.length > 1 && names[0] !== aToZ[0];
        })
        .toBe(true);
    const zToA = await uve.paletteContentTypeNames();

    const starred = zToA[0];
    await uve.openPaletteContentTypeMenu(starred);
    await page.getByRole('menu').getByText('Add to Favorites', { exact: true }).click();

    await page.reload();

    await expect.poll(() => uve.paletteView()).toBe('list');
    await expect.poll(() => uve.paletteContentTypeNames()).toEqual(zToA);

    await uve.openPaletteContentTypeMenu(starred);
    await expect(
        page.getByRole('menu').getByText('Remove from Favorites', { exact: true })
    ).toBeVisible();
    await page.keyboard.press('Escape');
});
