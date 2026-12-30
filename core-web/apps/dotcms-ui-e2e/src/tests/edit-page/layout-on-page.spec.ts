import { UveCanvasEditorPage } from '@pages';
import { APIRequestContext, expect, test } from '@playwright/test';
import { deleteContentlets } from '@requests/contentlets';
import { createPage, getPageTemplateIdentifier, Page as PageContentlet } from '@requests/pages';
import { createTemplate, getTemplate, removeTemplate } from '@requests/templates';

/**
 * Editing the layout of a page on the page itself, for every page on its template and for just one.
 *
 * It also keeps the coverage of dotCMS/core#36197: a change made while another one is being saved
 * must not lose containers. The save is held open by route interception, so nothing races real
 * timing.
 */

const SYSTEM_CONTAINER = 'SYSTEM_CONTAINER';

// TemplateResource requires `theme` to resolve to a real Folder via FolderAPI.find
// (dotCMS/.../rest/api/v1/template/TemplateResource.java, ~line 587 — "theme must be a
// folder identifier"). Theme.SYSTEM_THEME is a synthetic, non-persisted sentinel (never a
// real folder row) and would fail this check. FolderAPI.SYSTEM_FOLDER, in contrast, is a
// real folder row that dotCMS actively keeps seeded/repaired on every instance
// (FolderAPIImpl's folderIdsNeedFixing/fixFolderIds upgrade check) — safe to use here
// without creating any fixture folder.
const THEME = 'SYSTEM_FOLDER';

/** The part of a saved layout these tests read. */
interface SavedLayout {
    body: { rows: { columns: { containers: unknown[] }[] }[] };
}

let templateIdentifier: string;
let pages: PageContentlet[];

const column = (uuid: string, leftOffset: number) => ({
    containers: [{ identifier: SYSTEM_CONTAINER, uuid }],
    width: 6,
    leftOffset
});

/** How many containers each column of each row holds, in the layout the page uses now. */
const savedContainers = async (request: APIRequestContext, { url }: PageContentlet) => {
    const template = await getTemplate(request, await getPageTemplateIdentifier(request, url));
    const { body } = template.layout as unknown as SavedLayout;

    return body.rows.map(({ columns }) => columns.map(({ containers }) => containers.length));
};

test.beforeEach(async ({ request }) => {
    const suffix = Date.now();
    const template = await createTemplate(request, {
        title: `e2e layout template ${suffix}`,
        friendlyName: 'e2e layout template',
        drawed: true,
        body: 'placeholder',
        theme: THEME,
        image: '',
        layout: {
            width: '100%',
            title: `e2e layout template ${suffix}`,
            header: true,
            footer: true,
            // `width` counts grid columns out of 12, and `leftOffset` is the first one, from 1
            body: { rows: [{ columns: [column('1', 1), column('2', 7)] }] },
            sidebar: { containers: [], location: '', width: '' }
        }
    });
    templateIdentifier = template.identifier;
    pages = [];

    for (const name of ['first', 'second']) {
        const title = `e2e-layout-${name}-${suffix}`;
        pages.push(
            await createPage(request, {
                title,
                url: title,
                friendlyName: title,
                template: templateIdentifier,
                contentType: 'htmlpageasset',
                cachettl: 0
            })
        );
    }
});

test.afterEach(async ({ request }) => {
    // Best effort: teardown must not turn an already-failing test into a confusing second error.
    // A page that got its own layout has its own template, so both are removed. The pages go
    // first: a template that a page still references cannot be deleted.
    const templates = new Set([templateIdentifier]);

    for (const { url } of pages) {
        templates.add(
            await getPageTemplateIdentifier(request, url).catch(() => templateIdentifier)
        );
    }
    await deleteContentlets(
        request,
        pages.map(({ identifier }) => identifier)
    ).catch(() => undefined);

    for (const identifier of templates) {
        await removeTemplate(request, identifier).catch(() => undefined);
    }
});

test('add a row on every page that uses the template @critical', async ({ page, request }) => {
    const [first, second] = pages;
    const uve = new UveCanvasEditorPage(page);
    await uve.turnOn();
    await uve.open(first.url);

    // Before, and after, the only row
    await expect(uve.addRowButtons).toHaveCount(2, { timeout: 20_000 });
    await uve.addRowButtons.last().click();
    await uve.chooseLayoutScope('template');
    await expect(uve.layoutSaveStatus).toHaveText('Template saved', { timeout: 20_000 });

    expect(await savedContainers(request, first)).toEqual([[1, 1], [0]]);
    expect(await savedContainers(request, second)).toEqual([[1, 1], [0]]);
    expect(await getPageTemplateIdentifier(request, first.url)).toBe(templateIdentifier);
});

test('remove a container from just one page, one save at a time @critical', async ({
    page,
    request
}) => {
    const [first, second] = pages;
    let saves = 0;
    let releaseSave: () => void = () => undefined;
    const saveHeld = new Promise<void>((resolve) => {
        releaseSave = resolve;
    });

    // Only the save itself, not the questions under `/layout/`
    await page.route(/\/api\/v1\/page\/[^/]+\/layout(\?|$)/, async (route) => {
        if (route.request().method() === 'POST') {
            saves += 1;
            await saveHeld;
        }
        await route.continue();
    });

    const uve = new UveCanvasEditorPage(page);
    await uve.turnOn();
    await uve.open(first.url);
    await uve.openLayers();
    await uve.layers.getByTestId('row-toggle').click();
    await uve.layers.getByTestId('column-toggle').first().click();
    await uve.layers.getByTestId('container-remove').getByRole('button').click();
    await uve.chooseLayoutScope('page');
    await uve.confirmLayoutDelete();

    // No other change can start until this one is saved.
    await expect(uve.layoutSaveStatus).toHaveText('Saving template...');
    await expect(uve.layers.getByTestId('add-row').getByRole('button')).toBeDisabled();
    releaseSave();
    await expect(uve.layoutSaveStatus).toHaveText('Template saved', { timeout: 20_000 });
    await expect(uve.layers.getByTestId('add-row').getByRole('button')).toBeEnabled();
    expect(saves).toBe(1);

    // Only the container that was removed is gone, and only from this page.
    expect(await savedContainers(request, first)).toEqual([[0, 1]]);
    expect(await savedContainers(request, second)).toEqual([[1, 1]]);
});
