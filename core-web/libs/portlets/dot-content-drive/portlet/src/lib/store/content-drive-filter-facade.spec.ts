import { patchState } from '@ngrx/signals';
import { unprotected } from '@ngrx/signals/testing';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute } from '@angular/router';

import {
    DotContentTypeService,
    AddToBundleService,
    DotBulkRefreshService,
    DotContentDriveService,
    DotCurrentUserService,
    DotFolderService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotPropertiesService,
    DotWorkflowActionsFireService,
    DotWorkflowService,
    PushPublishService
} from '@dotcms/data-access';
import { DotCMSBaseTypesContentTypes } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { testFilterFacadeConformance } from '@dotcms/ui/testing';
import { mockLocales } from '@dotcms/utils-testing';

import { createContentDriveFilterFacade } from './content-drive-filter-facade';
import { DotContentDriveStore } from './dot-content-drive.store';

import { DEFAULT_PAGE, MAP_BASE_TYPES_TO_NUMBERS } from '../shared/constants';

/**
 * Content Drive's half of the shared conformance suite.
 *
 * The point of running the *same* suite here and on the AssetPicker is that these two surfaces
 * store filters differently — Content Drive encodes base types as the numeric keys its URL needs,
 * the picker keeps names — and one shared suite is what stops the two encodings drifting apart.
 *
 * `mockLocales[0]` is the default language (`id: 1`), which the store resolves on init and seeds
 * into the `languageId` filter, so that plus the shared-assets toggle is what "cleared" looks like.
 */
describe('Content Drive filter facade', () => {
    let spectator: SpectatorService<InstanceType<typeof DotContentDriveStore>>;

    const createService = createServiceFactory({
        service: DotContentDriveStore,
        providers: [
            // The store checks the content types an address names (#38089, FR-008c).
            mockProvider(DotContentTypeService, {
                getContentTypeWithPermissions: vi.fn(() => of({ contentType: {}, permissions: [] }))
            }),
            mockProvider(DotWorkflowService, {
                get: vi.fn(() => of([])),
                getSchemesByContentTypes: vi.fn(() => of([]))
            }),
            mockProvider(ActivatedRoute, { snapshot: { queryParams: {} } }),
            mockProvider(GlobalStore, { siteDetails: vi.fn().mockReturnValue(undefined) }),
            mockProvider(DotContentDriveService),
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn().mockReturnValue(of({ roles: [] }))
            }),
            mockProvider(DotFolderService, {
                getFolders: vi.fn().mockReturnValue(of([]))
            }),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(AddToBundleService),
            mockProvider(PushPublishService, { getEnvironments: vi.fn(() => of([])) }),
            mockProvider(DotBulkRefreshService),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(Location, {
                subscribe: vi.fn().mockReturnValue({ unsubscribe: vi.fn() })
            }),
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of({}))
            }),
            // Answers synchronously so the default-language seed is in place before the suite runs.
            mockProvider(DotLanguagesService, {
                get: vi.fn().mockReturnValue(of(mockLocales))
            }),
            // Paired with the testing backend: a real HttpClient in jsdom dials
            // localhost for every relative URL and the request dies with
            // "socket hang up", asynchronously — Jest dropped that, Vitest counts it.
            // Nothing asserts on these requests; they just must not leave the process.
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    testFilterFacadeConformance(
        'Content Drive',
        () => {
            spectator = createService();
            const store = spectator.service;
            // The default language is seeded by the store's init effect, and every default the
            // suite asserts depends on it having landed.
            spectator.flushEffects();

            return {
                facade: createContentDriveFilterFacade(store),
                readRawBag: () => store.filters() as Record<string, unknown>,
                readPage: () => store.pagination().page,
                goToPage2: () => {
                    // The page is appended alongside the pagination change, as the
                    // store's own paging path does. `setPagination` alone leaves `pages`
                    // holding only page 1 while the `$request` computed reads
                    // `pages()[page - 1]` unguarded — an undefined entry there threw
                    // inside a signal computation, which Jest dropped and Vitest counts
                    // as an unhandled error. It is a state the store never produces.
                    patchState(unprotected(store), {
                        pages: [...store.pages(), DEFAULT_PAGE]
                    });
                    store.setPagination({ ...store.pagination(), page: 2 });
                },
                // What `withFilterDefaults` produces: the environment language, plus the
                // shared-assets toggle written out explicitly so the URL always states it.
                expectedDefaults: {
                    languageId: ['1'],
                    sharedAssets: 'true'
                },
                // Names in, names out — but stored as the numeric keys the URL round-trips. This is
                // the assertion the picker also runs, and passing it here proves the translation is
                // lossless in both directions.
                encodedFilter: {
                    key: 'baseType',
                    value: [DotCMSBaseTypesContentTypes.DOTASSET]
                },
                writeRaw: (key: string, value: unknown) =>
                    patchState(unprotected(store), {
                        filters: { ...store.filters(), [key]: value as string | string[] }
                    }),
                // A base-type key no map entry covers. It must be dropped on the way out, not
                // handed to a chip that would render it as a selected option nobody can clear.
                unmappableRawValue: ['9999'],
                // Content Drive imposes none — it is the unrestricted surface, which is exactly why
                // running O8 here is still worth it: it proves the facade invents no restriction.
                restrictedKeys: []
            };
        },
        // Base-type names cross a real boundary here, so O7's "drop the unmappable" applies.
        { normalizes: true }
    );

    it('should store base types as the numeric keys the URL round-trips', () => {
        spectator = createService();
        const store = spectator.service;
        spectator.flushEffects();
        const facade = createContentDriveFilterFacade(store);

        facade.patchFilters({ baseType: [DotCMSBaseTypesContentTypes.DOTASSET] });

        // The whole reason the facade exists: chips never see this encoding.
        expect(store.getFilterValue('baseType')).toEqual([
            MAP_BASE_TYPES_TO_NUMBERS[DotCMSBaseTypesContentTypes.DOTASSET]
        ]);
    });

    it('asks every filter overlay to close on a site switch', () => {
        spectator = createService();
        const store = spectator.service;
        spectator.flushEffects();
        const facade = createContentDriveFilterFacade(store);
        const beforeSwitch = facade.$closeOverlays?.();

        patchState(unprotected(store), { siteSwitchCount: store.siteSwitchCount() + 1 });

        // The chips' panels were opened for the old site (#38089, FR-007).
        expect(facade.$closeOverlays?.()).toBeDefined();
        expect(facade.$closeOverlays?.()).not.toBe(beforeSwitch);
    });
});
