import { ContentDrivePage, ContentTypeBuilderPage } from '@pages';
import { APIRequestContext, Page } from '@playwright/test';
import { Portlet } from '@utils/portlets';

import { expect, test } from '../../fixtures/content-drive.fixture';
import { ContentType, createFakeContentType, deleteContentType } from '../../requests/contentType';

/** The Content base type, as the `baseType` filter writes it. */
const CONTENT_BASE_TYPE = '1';

/** A content type named from the test's suffix, so parallel runs never share one. */
const createType = (request: APIRequestContext, prefix: string, testSuffix: string) => {
    const name = `${prefix}${testSuffix.replace(/[^a-zA-Z0-9]/g, '')}`;

    return createFakeContentType(request, { name, variable: name });
};

/**
 * The type the author opens in the editor, and another one the Drive already filters to. The
 * opened type's name sorts after the content type chip's first page, so the chip has never fetched
 * it when the author asks for it.
 */
const createTypes = async (request: APIRequestContext, testSuffix: string) => ({
    opened: await createType(request, 'ZzCdOffer', testSuffix),
    filtered: await createType(request, 'CdOfferOther', testSuffix)
});

/** Opens a content type in the Content Types editor, which hands it over to Content Drive. */
const openInEditor = (page: Page, type: ContentType) =>
    new ContentTypeBuilderPage(page).goToBuilder(type.id);

/** Opens Content Drive in the same tab, at an address with these filters or none. */
const openDrive = async (page: Page, filters?: string) => {
    const query = filters ? `?filters=${encodeURIComponent(filters)}` : '';

    await page.goto(`${Portlet.ContentDrive}${query}`);
    const drive = new ContentDrivePage(page);
    await expect(drive.toolbar).toBeVisible({ timeout: 20000 });

    return drive;
};

/**
 * Opens Content Drive after the editor and waits until the handed-over type has been checked, so
 * the row has had its chance to show.
 */
const openDriveAfterEditor = async (page: Page, opened: ContentType, filters?: string) => {
    const checked = page.waitForResponse((response) =>
        new URL(response.url()).pathname.endsWith(`/api/v1/contenttype/id/${opened.variable}`)
    );
    const drive = await openDrive(page, filters);
    await checked;

    return drive;
};

/** Saves these filters as the Drive's state: an address with state becomes the saved state. */
const saveFilters = async (page: Page, filters: string) => {
    const drive = await openDrive(page, filters);
    await expect
        .poll(() => drive.addressFilters(), { timeout: 20000 })
        .toEqual(expect.arrayContaining(filters.split(';')));
};

/**
 * Where the Drive's filters come from when it opens after the editor: a link that carries them,
 * or the saved state a bare address restores.
 */
const FILTER_SOURCES = [
    {
        name: 'a link with filters',
        prepare: async () => undefined,
        linkFilters: (filters: string): string | undefined => filters
    },
    {
        name: 'the saved state',
        prepare: saveFilters,
        linkFilters: (): string | undefined => undefined
    }
];

/**
 * Journey: an author opens a content type in the Content Types editor, then Content Drive, which
 * already filters to another type and a base type (#38092, User Story 5).
 *
 * The Drive must keep the filters it opened with and offer the opened type in a row instead of
 * applying it. What only a real browser can prove is the handoff itself: the editor writes it, the
 * Drive reads it in the same tab, and the type check answers from the real server. Each rule on
 * its own is the store's and the shell's specs.
 */
test.describe('Content Drive content type offer', () => {
    for (const source of FILTER_SOURCES) {
        test(`offers the opened type over ${source.name} and filters to it on request @critical`, async ({
            adminPage,
            request,
            testSuffix
        }) => {
            const { opened, filtered } = await createTypes(request, testSuffix);
            const searchTerm = `offer${testSuffix.replace(/[^a-zA-Z0-9]/g, '')}`;
            const filters = [
                `contentType:${filtered.variable}`,
                `baseType:${CONTENT_BASE_TYPE}`,
                `title:${searchTerm}`
            ].join(';');

            try {
                await source.prepare(adminPage, filters);

                await openInEditor(adminPage, opened);
                const drive = await openDriveAfterEditor(
                    adminPage,
                    opened,
                    source.linkFilters(filters)
                );

                // Scenario 1: the filters stay as they were, and the row names the opened type.
                await expect(drive.contentTypeOffer).toContainText(
                    `You just opened the ${opened.name} content type.`,
                    { timeout: 20000 }
                );
                await expect
                    .poll(() => drive.addressFilters(), { timeout: 20000 })
                    .toEqual(expect.arrayContaining(filters.split(';')));

                // Scenario 2: the Drive resets to the type alone (FR-029): no base type, no search,
                // no other type, and the row gone. The chip names the type before anything else
                // is clicked.
                await drive.contentTypeOffer
                    .getByRole('button', { name: 'Show its content' })
                    .click();

                await expect(drive.contentTypeChip).toContainText(opened.name, { timeout: 20000 });
                await expect
                    .poll(() => drive.addressFilters(), { timeout: 20000 })
                    .toContain(`contentType:${opened.variable}`);
                const address = drive.addressFilters();
                expect(address.filter((entry) => entry.startsWith('baseType:'))).toEqual([]);
                expect(address.join(';')).not.toContain(searchTerm);
                expect(address.join(';')).not.toContain(filtered.variable);
                await expect(drive.contentTypeOffer).toHaveCount(0);
            } finally {
                await deleteContentType(request, opened.id);
                await deleteContentType(request, filtered.id);
            }
        });
    }

    test('closes the offer without changing the filters', async ({
        adminPage,
        request,
        testSuffix
    }) => {
        const { opened, filtered } = await createTypes(request, testSuffix);
        const filters = `contentType:${filtered.variable};baseType:${CONTENT_BASE_TYPE}`;

        try {
            await openInEditor(adminPage, opened);
            const drive = await openDriveAfterEditor(adminPage, opened, filters);
            await expect(drive.contentTypeOffer).toBeVisible({ timeout: 20000 });
            const before = drive.addressFilters();

            // Scenario 3.
            await drive.contentTypeOffer.getByTestId('content-type-offer-close').click();

            await expect(drive.contentTypeOffer).toHaveCount(0);
            expect(drive.addressFilters()).toEqual(before);
        } finally {
            await deleteContentType(request, opened.id);
            await deleteContentType(request, filtered.id);
        }
    });

    test('offers nothing when the Drive already shows the opened type alone', async ({
        adminPage,
        request,
        testSuffix
    }) => {
        const opened = await createType(request, 'CdOffer', testSuffix);

        try {
            await openInEditor(adminPage, opened);

            // Scenario 5: the type check has answered, so a row would be showing by now.
            const drive = await openDriveAfterEditor(
                adminPage,
                opened,
                `contentType:${opened.variable}`
            );

            await expect(drive.contentTypeOffer).toHaveCount(0);
        } finally {
            await deleteContentType(request, opened.id);
        }
    });
});
