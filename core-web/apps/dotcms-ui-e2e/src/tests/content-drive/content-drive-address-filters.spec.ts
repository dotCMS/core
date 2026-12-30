import { ContentDrivePage } from '@pages';
import { Request } from '@playwright/test';
import { Portlet } from '@utils/portlets';

import { expect, test } from '../../fixtures/content-drive.fixture';
import { createContentlet, deleteContentlets } from '../../requests/contentlets';
import {
    createFakeContentType,
    deleteContentType,
    SYSTEM_WORKFLOW_ID
} from '../../requests/contentType';

/** The `filters` value of the address the page shows now, split into its entries. */
const addressFilters = (url: string): string[] => {
    const query = new URL(url).hash.split('?')[1] ?? '';

    return (new URLSearchParams(query).get('filters') ?? '').split(';').filter(Boolean);
};

/**
 * Journey: opening Content Drive from an address that names things that do not exist (#38089,
 * FR-008b, FR-008c), as from an old bookmark or a hand-edited link.
 *
 * Every value that does not exist is dropped from the filters and the address, and the listing is
 * searched once, already without them: the first search waits for the content type and workflow
 * checks. What only a real browser can prove is that whole sequence against the real server: the
 * 404 for the missing type, the real workflow schemes, the requests the page sends and the address
 * it ends on. Each rule on its own is the store's and the decoder's specs.
 */
test.describe('Content Drive address filters', () => {
    test('drops filter values that do not exist and searches once without them @critical', async ({
        adminPage,
        request,
        testSuffix
    }) => {
        const typeName = `CdAddress${testSuffix.replace(/[^a-zA-Z0-9]/g, '')}`;
        const missingType = `${typeName}Missing`;
        const missingScheme = `no-such-scheme-${testSuffix}`;
        const contentType = await createFakeContentType(request, {
            name: typeName,
            variable: typeName
        });
        const contentletIds: string[] = [];

        // Every search and every request about the type, from the first one the page sends.
        const searches: Request[] = [];
        const typeRequests: Request[] = [];
        adminPage.on('request', (sent) => {
            const path = new URL(sent.url()).pathname;
            if (path.endsWith('/api/v1/drive/search')) {
                searches.push(sent);
            }
            if (path.endsWith(`/api/v1/contenttype/id/${typeName}`)) {
                typeRequests.push(sent);
            }
        });

        try {
            const title = `${typeName} listed`;
            const contentlet = await createContentlet(request, {
                contentType: contentType.variable,
                title
            });
            contentletIds.push(contentlet.identifier);

            const drive = new ContentDrivePage(adminPage);
            const filters = [
                `contentType:${typeName},${missingType}`,
                `workflow:${SYSTEM_WORKFLOW_ID},${missingScheme}`,
                'baseType:1,99',
                'languageId:1,999',
                'status:BOGUS',
                'sharedAssets:maybe'
            ].join(';');

            // Armed before the page loads: the checks that could drop a value late, and the search.
            const answered = Promise.all([
                adminPage.waitForResponse((response) =>
                    new URL(response.url()).pathname.endsWith(
                        `/api/v1/contenttype/id/${missingType}`
                    )
                ),
                adminPage.waitForResponse((response) =>
                    new URL(response.url()).pathname.endsWith(
                        '/api/v1/workflow/contenttypes/schemes'
                    )
                ),
                adminPage.waitForResponse((response) =>
                    new URL(response.url()).pathname.endsWith('/api/v1/drive/search')
                )
            ]);

            await adminPage.goto(`${Portlet.ContentDrive}?filters=${encodeURIComponent(filters)}`);
            await expect(drive.toolbar).toBeVisible({ timeout: 20000 });
            await drive.expectListContainsTitle(title);

            // The address keeps what exists and loses the rest.
            await expect
                .poll(() => addressFilters(adminPage.url()), { timeout: 20000 })
                .toEqual(
                    expect.arrayContaining([
                        `contentType:${typeName}`,
                        `workflow:${SYSTEM_WORKFLOW_ID}`,
                        'baseType:1',
                        'languageId:1',
                        'sharedAssets:true'
                    ])
                );
            // The base type, language and shared assets entries above are exact, so their unknown
            // values are gone; the rest are checked here.
            const address = addressFilters(adminPage.url());
            expect(address.join(';')).not.toContain(missingType);
            expect(address.join(';')).not.toContain(missingScheme);
            expect(address.filter((entry) => entry.startsWith('status:'))).toEqual([]);

            // Both checks have answered, so a drop they caused has already asked for its search.
            await answered;

            expect(searches).toHaveLength(1);
            const body = searches[0].postData() ?? '';
            expect(body).toContain(typeName);
            expect(body).not.toContain(missingType);
            expect(body).not.toContain(missingScheme);

            // The type is asked about once, and that answer serves the whole toolbar.
            expect(typeRequests).toHaveLength(1);
            await expect(drive.toolbar.getByTestId('add-new-button')).toContainText(
                `Create ${typeName}`
            );
        } finally {
            await deleteContentlets(request, contentletIds);
            await deleteContentType(request, contentType.id);
        }
    });

    test('shows all content and says so when the folder in the address does not exist', async ({
        adminPage,
        testSuffix
    }) => {
        const missingFolder = `/no-such-folder-${testSuffix}/`;
        const drive = new ContentDrivePage(adminPage);

        await adminPage.goto(`${Portlet.ContentDrive}?path=${encodeURIComponent(missingFolder)}`);
        await expect(drive.toolbar).toBeVisible({ timeout: 20000 });

        await expect(adminPage.getByText('Folder not found')).toBeVisible({ timeout: 20000 });
        await expect.poll(() => adminPage.url(), { timeout: 20000 }).not.toContain('path=');
        // Not the failure banner: retrying could not bring the folder back.
        await expect(adminPage.getByText('Something went wrong')).toHaveCount(0);
    });
});
