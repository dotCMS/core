import { UveEditorPage } from '@pages';
import { expect, type Page, test } from '@playwright/test';
import { findWorkingContentlet } from '@requests/contentlets';
import { type ContentType, createPageContentType, deleteContentType } from '@requests/contentType';
import { findOrCreateSecondLanguage, type Language } from '@requests/languages';
import { uniqueSuffix } from '@utils/utils';

import { SidePanel } from './helpers/side-panel';
import { createUvePage, removeUvePage, type UvePage, uvePagePath } from './helpers/uve-page';

/** The page-exists check: the UVE offers to create a version in any language it answers false for. */
const LANGUAGES_CHECK = /^\/api\/v1\/page\/[^/]+\/languages$/;

/** What else moves the page between languages or versions: page loads, the save, locks. */
const PAGE_TRAFFIC =
    /^\/api\/(v1\/page\/|v1\/graphql|v1\/workflow\/actions\/|content\/(un)?lock\/)/;

/**
 * Records, in order, the page's language checks with what each answered, the page loads, the save
 * and the main frame's URL changes, so a failure can show which answer showed or hid the
 * missing-language banner and when. The record is only read after a failure.
 *
 * @param page - The page under test
 * @returns The record, filled while the test runs
 */
function trackPageChecks(page: Page): string[] {
    const record: string[] = [];
    const startedAt = Date.now();
    const at = () => `+${Date.now() - startedAt}ms`;

    page.on('framenavigated', (frame) => {
        if (frame === page.mainFrame()) {
            record.push(`${at()} url ${frame.url()}`);
        }
    });
    page.on('requestfailed', (request) => {
        const { pathname } = new URL(request.url());
        if (PAGE_TRAFFIC.test(pathname)) {
            record.push(
                `${at()} ${request.method()} ${pathname} failed: ${request.failure()?.errorText}`
            );
        }
    });
    page.on('response', async (response) => {
        const { pathname, search } = new URL(response.url());
        if (!PAGE_TRAFFIC.test(pathname)) {
            return;
        }

        const line = `${at()} ${response.request().method()} ${pathname}${search} ${response.status()}`;
        const index = record.push(line) - 1;

        if (LANGUAGES_CHECK.test(pathname)) {
            record[index] = `${line} answered ${await languagesAnswer(response.text())}`;
        }
    });

    return record;
}

/**
 * The page-exists check's answer, reduced to each language id and whether the page has a version
 * in it; the raw body when it is not the expected shape.
 *
 * @param body - The response body, as the browser read it
 * @returns The answer, one `id=translated` pair per language
 */
async function languagesAnswer(body: Promise<string>): Promise<string> {
    let text: string;
    try {
        text = await body;
    } catch (error) {
        return `(body unreadable: ${(error as Error).message})`;
    }

    try {
        const { entity } = JSON.parse(text) as { entity: { id: number; translated: boolean }[] };

        return entity.map(({ id, translated }) => `${id}=${translated}`).join(' ');
    } catch {
        return text.slice(0, 500);
    }
}

/**
 * #38303, T178: the UVE's "create a new language version" opens the editor the page's type uses.
 * On a page type with the new editor, the page opens in it in the asked language, and the editor
 * offers to copy the page into the translation or start from scratch, as its own locale switch does.
 * The first save creates the translation and the UVE shows the page in that language.
 */
test.describe('The UVE translates a page in the editor its type uses', () => {
    let pageType: ContentType | null = null;
    let uvePage: UvePage | null = null;
    let otherLanguage: Language;
    let other: Language | undefined;
    let pageChecks: string[] = [];

    // The empty starter CI runs has only the default language: the spec adds one and keeps it.
    test.beforeAll(async ({ request }) => {
        other = await findOrCreateSecondLanguage(request);
    });

    test.beforeEach(async ({ request }) => {
        expect(other, 'the instance needs a second language to translate into').toBeDefined();
        otherLanguage = other as Language;

        const suffix = uniqueSuffix();
        pageType = await createPageContentType(request, `E2ETranslatePage${suffix}`, true);
        uvePage = await createUvePage(request, suffix, {
            contentTypeIds: [],
            pageType: pageType.variable
        });
    });

    test.afterEach(async ({ page, request }, testInfo) => {
        // Failure path only: what the page-exists check answered, and when, against the save
        // and the page loads around it. Reported as an assertion after the cleanup rather than
        // attached: CI's console reporter cuts text attachments at 300 characters.
        let record: string | null = null;
        if (testInfo.status !== testInfo.expectedStatus) {
            const bannerShown = await page
                .getByTestId('missing-language-banner')
                .isVisible()
                .catch((error: Error) => `(unreadable: ${error.message})`);
            record = [
                `Translating into language ${otherLanguage?.id}. Missing-language banner shown at the end: ${bannerShown}`,
                'Language checks (language id=has a version), page loads, the save and URL changes, oldest first:',
                ...pageChecks.map((entry) => `  ${entry}`)
            ].join('\n');
        }
        pageChecks = [];

        if (uvePage) {
            await removeUvePage(request, uvePage);
            uvePage = null;
        }

        if (pageType) {
            await deleteContentType(request, pageType.id);
            pageType = null;
        }

        // Soft, so it is reported next to the failure: a thrown error would be dropped.
        expect.soft(record, 'page language checks on this failure').toBeNull();
    });

    test('creates the translation in the new editor, copied from the page @critical', async ({
        page,
        request
    }) => {
        const uve = new UveEditorPage(page);
        const sidePanel = new SidePanel(page);
        const created = uvePage as UvePage;
        pageChecks = trackPageChecks(page);

        // Picking a language the page has no version in loads the page in it, through language
        // fallback, with a banner offering to create that version.
        await uve.open(uvePagePath(created));
        await expect(uve.canvas).toBeVisible({ timeout: 20000 });
        await uve.pickLanguage(otherLanguage.language);
        await expect(page).toHaveURL(new RegExp(`language_id=${otherLanguage.id}`));

        const banner = page.getByTestId('missing-language-banner');
        await expect(banner).toBeVisible({ timeout: 20000 });
        await page.getByTestId('missing-language-banner-create').click();

        // The new editor, not the legacy one, offering to copy the page or start from scratch.
        await sidePanel.expectOpen();
        const startWith = page.getByRole('dialog', { name: 'No translation found' });
        await expect(startWith).toBeVisible({ timeout: 20000 });
        await expect(sidePanel.front.getByTestId('legacy-screen-iframe')).toHaveCount(0);

        await startWith.getByTestId('option1').click();
        await startWith.getByRole('button', { name: 'Continue' }).click();
        await expect(startWith).toBeHidden();

        // Copied from the page: its URL is already there.
        await expect(sidePanel.front.getByTestId('url')).toHaveValue(
            new RegExp(created.page.title)
        );

        await sidePanel.form.save();

        // The translation exists, copied from the page, and the UVE shows the page in that
        // language.
        await expect
            .poll(
                async () =>
                    (
                        await findWorkingContentlet(request, {
                            identifier: created.page.identifier,
                            languageId: otherLanguage.id
                        })
                    )?.title ?? null,
                { timeout: 20000 }
            )
            .toBe(created.page.title);
        await expect(page).toHaveURL(new RegExp(`language_id=${otherLanguage.id}`));
        await expect(banner).toBeHidden();
    });
});
