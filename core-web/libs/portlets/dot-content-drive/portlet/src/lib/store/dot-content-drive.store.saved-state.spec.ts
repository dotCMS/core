import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, Subject, throwError } from 'rxjs';
import { Mock, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Location } from '@angular/common';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

import {
    AddToBundleService,
    DOT_STORAGE,
    DotBulkRefreshService,
    DotContentDriveService,
    DotContentTypeService,
    DotCurrentUserService,
    DotFolderBulkDeleteService,
    DotFolderService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotPropertiesService,
    DotRouterService,
    DotWorkflowActionsFireService,
    DotWorkflowService,
    PushPublishService,
    dotStorage,
    setDotStorageContext
} from '@dotcms/data-access';
import { DotCMSContentType, DotCurrentUser, DotSite } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { mockLocales } from '@dotcms/utils-testing';

import { DotContentDriveStore } from './dot-content-drive.store';

import {
    CONTENT_DRIVE_URL_PARAM,
    DEFAULT_PATH,
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED,
    DIALOG_TYPE,
    SHARED_ASSETS_ENABLED_VALUE,
    SHARED_ASSETS_FILTER_KEY
} from '../shared/constants';
import { MOCK_ITEMS, MOCK_SEARCH_RESPONSE, MOCK_SITES } from '../shared/mocks';
import {
    DOT_CONTENT_DRIVE_SEARCH_SCOPE,
    DotContentDriveFilters,
    DotContentDriveSavedParams,
    DotContentDriveSortOrder
} from '../shared/models';
import { decodeFilters } from '../utils/functions';

/** The key dot-storage keeps the saved states under for user `u1`. */
const STORED_KEY = 'dotcms:u=u1:contentDrive.savedStates';
const SCREEN = 'content-drive';
const AN_IDENTIFIER = '6f2f0f56-6c7e-4c11-9f3a-0c7c1a7f2b11';
const TITLE_SORT = { field: 'title', order: DotContentDriveSortOrder.ASC };

/** The filters the store shows: the saved ones plus the defaults it seeds. */
const withSeeded = (filters: DotContentDriveFilters = {}): DotContentDriveFilters => ({
    [SHARED_ASSETS_FILTER_KEY]: SHARED_ASSETS_ENABLED_VALUE,
    languageId: ['1'],
    ...filters
});

/** The filters of {@link SAVED}, as the store shows them before seeding. */
const SAVED_FILTERS: DotContentDriveFilters = { title: 'pricing', status: ['ARCHIVED'] };

/** A saved state with every param away from its default, as text (FR-007). */
const SAVED: DotContentDriveSavedParams = {
    path: '/products/',
    filters: 'title:pricing;status:ARCHIVED',
    sort: 'title:asc',
    isTreeExpanded: 'false'
};

/** What the Drive saves when it opens on nothing: the params its address then carries. */
const DEFAULT_SAVED = { filters: withSeeded(), isTreeExpanded: String(DEFAULT_TREE_EXPANDED) };

const savedStates = () => dotStorage.get(DOT_STORAGE.contentDrive.savedStates);
const saveStates = (states: Record<string, unknown>) =>
    dotStorage.set(DOT_STORAGE.contentDrive.savedStates, states);
const storeRaw = (data: unknown) =>
    localStorage.setItem(STORED_KEY, JSON.stringify({ v: 1, at: Date.now(), d: data }));

/**
 * A screen's saved params, with the filters decoded: the address writes them in the order the
 * store holds them, which no test is about.
 */
const savedOf = (screen = SCREEN) => {
    const params = savedStates()[screen] as DotContentDriveSavedParams;

    return { ...params, filters: decodeFilters(params.filters ?? '') };
};

const found = (variable: string) =>
    of({
        contentType: { variable, name: `${variable} name` } as DotCMSContentType,
        permissions: []
    });
const failing = (status: number) => throwError(() => new HttpErrorResponse({ status }));

/**
 * Content Drive remembers the last search, filters, folder, sort and tree state per user and
 * screen (#38092).
 */
describe('DotContentDriveStore - saved state', () => {
    let spectator: SpectatorService<InstanceType<typeof DotContentDriveStore>>;
    let store: InstanceType<typeof DotContentDriveStore>;

    const routeSnapshot: { queryParams: Record<string, string> } = { queryParams: {} };
    const siteDetails = signal<DotSite | null>(MOCK_SITES[0]);
    const portlet = { id: SCREEN };
    /** The address the page shows, as `Location.path()` reports it. */
    let address = '';
    /** The answer to each content type check, by variable; every other type is found. */
    let contentTypeAnswers: Record<string, Observable<unknown>>;
    const search = vi.fn();
    const getLanguages = vi.fn();
    const getAllSchemes = vi.fn();

    const createService = createServiceFactory({
        service: DotContentDriveStore,
        providers: [
            mockProvider(ActivatedRoute, { snapshot: routeSnapshot }),
            mockProvider(GlobalStore, { siteDetails }),
            mockProvider(DotContentTypeService, {
                getContentTypeWithPermissions: vi.fn(
                    (variable: string) => contentTypeAnswers[variable] ?? found(variable)
                )
            }),
            mockProvider(DotWorkflowService, {
                get: getAllSchemes,
                getSchemesByContentTypes: vi.fn(() => of([]))
            }),
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn().mockReturnValue(of({ admin: false } as DotCurrentUser))
            }),
            mockProvider(DotContentDriveService, { search }),
            mockProvider(DotFolderService, { getFolders: vi.fn().mockReturnValue(of([])) }),
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(AddToBundleService),
            mockProvider(PushPublishService, { getEnvironments: vi.fn(() => of([])) }),
            mockProvider(DotBulkRefreshService),
            mockProvider(DotFolderBulkDeleteService, { readActiveRuns: vi.fn(() => of([])) }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(Location, {
                subscribe: vi.fn().mockReturnValue({ unsubscribe: vi.fn() }),
                path: vi.fn(() => address)
            }),
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotLanguagesService, { get: getLanguages }),
            {
                provide: DotRouterService,
                useValue: {
                    get currentPortlet() {
                        return { id: portlet.id, url: '', parentMenuId: '' };
                    },
                    // The real mapping, which reads nothing from the service.
                    getPortletId: DotRouterService.prototype.getPortletId
                }
            },
            provideHttpClient()
        ]
    });

    /** Opens Content Drive at an address, on a screen and site. */
    const open = ({
        params = {},
        portletId = SCREEN,
        site = MOCK_SITES[0]
    }: {
        params?: Record<string, string>;
        portletId?: string;
        site?: DotSite | null;
    } = {}) => {
        routeSnapshot.queryParams = params;
        portlet.id = portletId;
        siteDetails.set(site);
        spectator = createService();
        store = spectator.service;
        spectator.flushEffects();
    };

    /** A location event, as `Location` reports it. */
    const locationEvent = (url: string, type?: string) => {
        const subscribe = spectator.inject(Location).subscribe as Mock;
        const handler = subscribe.mock.lastCall?.[0] as (event: {
            url: string;
            type?: string;
        }) => void;
        handler({ url, type });
        spectator.flushEffects();
    };

    /** Browser Back or Forward to an address. */
    const popstate = (url: string) => locationEvent(url);

    /**
     * The hash change a same-page link to the Drive fires. The router opens the Drive on it, and
     * the store hears it after it was created.
     */
    const hashchange = (url: string) => locationEvent(url, 'hashchange');

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
        address = '';
        contentTypeAnswers = {};
        search.mockReset();
        search.mockReturnValue(of(MOCK_SEARCH_RESPONSE));
        getLanguages.mockReset();
        getLanguages.mockReturnValue(of(mockLocales));
        getAllSchemes.mockReset();
        getAllSchemes.mockReturnValue(of([]));
    });

    afterEach(() => setDotStorageContext({ userId: null, loginAs: false }));

    describe('opening order', () => {
        it('should restore the saved search, filters, folder, sort and tree when the address has no state (FR-002)', () => {
            saveStates({ [SCREEN]: SAVED });

            open();

            expect(store.filters()).toEqual(withSeeded(SAVED_FILTERS));
            expect(store.path()).toBe('/products/');
            expect(store.sort()).toEqual(TITLE_SORT);
            expect(store.isTreeExpanded()).toBe(false);
        });

        it('should search once on opening, with the restored state, not first with the default (FR-002, FR-003)', () => {
            saveStates({ [SCREEN]: SAVED });

            open();

            expect(search).toHaveBeenCalledTimes(1);
            expect(search).toHaveBeenCalledWith(
                expect.objectContaining({
                    sortBy: 'title:asc',
                    filters: expect.objectContaining({ text: 'pricing' })
                })
            );
        });

        it('should open on the default view when nothing is saved (FR-003)', () => {
            open();

            expect(store.filters()).toEqual(withSeeded());
            expect(store.path()).toBe(DEFAULT_PATH);
            expect(store.sort()).toEqual(DEFAULT_SORT);
            expect(store.isTreeExpanded()).toBe(DEFAULT_TREE_EXPANDED);
        });

        it('should use an address that names a folder and ignore the saved state (FR-001)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { path: '/blog/' } });

            expect(store.path()).toBe('/blog/');
            expect(store.filters()).toEqual(withSeeded());
            expect(store.sort()).toEqual(DEFAULT_SORT);
            expect(store.isTreeExpanded()).toBe(DEFAULT_TREE_EXPANDED);
        });

        it('should use an address with filters and ignore the saved state (FR-001)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { filters: 'baseType:4' } });

            expect(store.filters()).toEqual(withSeeded({ baseType: ['4'] }));
            expect(store.path()).toBe(DEFAULT_PATH);
        });

        it('should restore the saved state behind an edit panel the address opens (FR-004)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { [CONTENT_DRIVE_URL_PARAM.EDIT_CONTENT]: AN_IDENTIFIER } });

            expect(store.path()).toBe('/products/');
            expect(store.filters()).toEqual(withSeeded(SAVED_FILTERS));
        });

        it.each([['status:BOGUS'], ['garbage'], ['']])(
            'should restore and keep the saved state when the address filters %j decode to nothing (US2 #7)',
            (filters) => {
                saveStates({ [SCREEN]: SAVED });

                open({ params: { filters } });

                expect(store.path()).toBe('/products/');
                expect(store.filters()).toEqual(withSeeded(SAVED_FILTERS));
                expect(savedOf().filters).toEqual(withSeeded(SAVED_FILTERS));
            }
        );

        it('should drop a saved language that no longer exists, as from a link (FR-020)', () => {
            saveStates({ [SCREEN]: { filters: 'languageId:999,1' } });

            open();

            expect(store.filters()['languageId']).toEqual(['1']);
        });

        it('should restore and keep the saved folder when the address folder is empty', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { path: '' } });

            expect(store.path()).toBe('/products/');
            expect(store.filters()).toEqual(withSeeded(SAVED_FILTERS));
            expect(savedOf().path).toBe('/products/');
        });

        it("should let the address's tree toggle and sort win over the saved ones (FR-005)", () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { isTreeExpanded: 'true', sort: 'modUser:desc' } });

            expect(store.path()).toBe('/products/');
            expect(store.isTreeExpanded()).toBe(true);
            expect(store.sort()).toEqual({
                field: 'modUser',
                order: DotContentDriveSortOrder.DESC
            });
        });

        it("should not restore another screen's saved state (FR-014)", () => {
            saveStates({ c_blogs: SAVED });

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
        });

        it('should restore the saved state of the screen the Drive opens on (FR-014)', () => {
            saveStates({ c_blogs: SAVED });

            open({ portletId: 'c_blogs' });

            expect(store.path()).toBe('/products/');
        });

        it("should not restore another user's saved state (US3 #3)", () => {
            saveStates({ [SCREEN]: SAVED });
            setDotStorageContext({ userId: 'u2', loginAs: false });

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
        });

        it('should seed the default language into restored filters that have none', () => {
            saveStates({ [SCREEN]: { ...SAVED, filters: '' } });

            open();

            expect(store.filters()).toEqual(withSeeded());
        });

        it('should apply the saved folder once, to the site that loads after the Drive (Edge Cases)', () => {
            saveStates({ [SCREEN]: SAVED });
            open({ site: null });

            siteDetails.set(MOCK_SITES[0]);
            spectator.flushEffects();

            expect(store.currentSite()).toBe(MOCK_SITES[0]);
            expect(store.path()).toBe('/products/');
        });

        it('should keep the restored state when the link that opened the Drive reports its hash change', () => {
            saveStates({ [SCREEN]: SAVED });
            open();

            hashchange('/c/content-drive');

            expect(store.path()).toBe('/products/');
            expect(store.sort()).toEqual(TITLE_SORT);
        });

        it('should keep the restored state when that hash change comes before the site loads', () => {
            saveStates({ [SCREEN]: SAVED });
            open({ site: null });

            hashchange('/c/content-drive');
            siteDetails.set(MOCK_SITES[0]);
            spectator.flushEffects();

            expect(store.path()).toBe('/products/');
            expect(store.sort()).toEqual(TITLE_SORT);
        });

        it('should keep the saved state when Back or a link leaves the Drive for another portlet', () => {
            open({ params: { path: '/blog/', sort: 'title:asc' } });

            popstate('/content-types-angular');

            expect(store.path()).toBe('/blog/');
            expect(savedOf()).toEqual({ ...DEFAULT_SAVED, path: '/blog/', sort: 'title:asc' });
        });

        it('should not read the saved state on Back or Forward (FR-006)', () => {
            saveStates({ [SCREEN]: SAVED });
            open({ params: { path: '/blog/' } });

            popstate('/c/content-drive?isTreeExpanded=true');

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(store.sort()).toEqual(DEFAULT_SORT);
        });

        it('should not follow a state saved meanwhile, as by another tab (FR-018)', () => {
            open();

            saveStates({ [SCREEN]: SAVED });
            spectator.flushEffects();

            expect(store.path()).toBe(DEFAULT_PATH);
        });
    });

    describe('sort in the address (FR-009)', () => {
        it('should open on the sort the address carries', () => {
            open({ params: { path: '/blog/', sort: 'title:asc' } });

            expect(store.sort()).toEqual(TITLE_SORT);
        });

        it("should accept a sort on a content type's own list field", () => {
            open({ params: { sort: 'releaseDate:desc' } });

            expect(store.sort()).toEqual({
                field: 'releaseDate',
                order: DotContentDriveSortOrder.DESC
            });
        });

        it('should ignore a malformed sort and open on the default sort', () => {
            open({ params: { path: '/blog/', sort: 'title:sideways' } });

            expect(store.sort()).toEqual(DEFAULT_SORT);
        });

        it('should apply the sort Back or Forward restores', () => {
            open();

            popstate('/c/content-drive?sort=title:asc');

            expect(store.sort()).toEqual(TITLE_SORT);
        });

        it('should go back to the default sort when Back restores an address without one', () => {
            open({ params: { sort: 'title:asc' } });

            popstate('/c/content-drive?isTreeExpanded=true');

            expect(store.sort()).toEqual(DEFAULT_SORT);
        });

        it('should search again when Back or Forward changes only the sort', () => {
            open();
            search.mockClear();

            popstate('/c/content-drive?sort=title:asc');

            expect(search).toHaveBeenCalledWith(expect.objectContaining({ sortBy: 'title:asc' }));
        });
    });

    describe('saving (FR-010)', () => {
        it('should save the params the Drive opens on, even the default view (FR-007)', () => {
            open();

            expect(savedOf()).toEqual(DEFAULT_SAVED);
        });

        it('should save each param as text, exactly as the address carries it (FR-007)', () => {
            open({ params: { path: '/blog/', sort: 'title:asc', isTreeExpanded: 'false' } });

            expect(savedStates()[SCREEN]).toEqual({
                path: '/blog/',
                filters: expect.any(String),
                sort: 'title:asc',
                isTreeExpanded: 'false'
            });
        });

        it('should replace the saved state with an address with state (US2 #2)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { path: '/blog/', filters: 'contentType:news' } });

            expect(savedOf()).toEqual({
                ...DEFAULT_SAVED,
                path: '/blog/',
                filters: withSeeded({ contentType: ['news'] })
            });
        });

        it.each([
            [
                'the search term',
                (s: typeof store) => s.setGlobalSearch('pricing'),
                { filters: withSeeded({ title: 'pricing' }) }
            ],
            [
                'the search scope',
                (s: typeof store) => s.setSearchScope(DOT_CONTENT_DRIVE_SEARCH_SCOPE.ALL_FIELDS),
                { filters: withSeeded({ searchScope: DOT_CONTENT_DRIVE_SEARCH_SCOPE.ALL_FIELDS }) }
            ],
            [
                'a filter',
                (s: typeof store) => s.patchFilters({ status: ['ARCHIVED'] }),
                { filters: withSeeded({ status: ['ARCHIVED'] }) }
            ],
            ['the folder', (s: typeof store) => s.setPath('/blog/'), { path: '/blog/' }],
            ['the sort', (s: typeof store) => s.setSort(TITLE_SORT), { sort: 'title:asc' }],
            [
                "a content type's own list field as the sort",
                (s: typeof store) =>
                    s.setSort({ field: 'releaseDate', order: DotContentDriveSortOrder.ASC }),
                { sort: 'releaseDate:asc' }
            ],
            [
                'the tree toggle',
                (s: typeof store) => s.setIsTreeExpanded(false),
                { isTreeExpanded: 'false' }
            ]
        ])('should save a change to %s', (_case, change, expected) => {
            open();

            change(store);
            spectator.flushEffects();

            expect(savedOf()).toEqual({ ...DEFAULT_SAVED, ...expected });
        });

        it("should save the user's own tree toggle, not the collapse a side panel forces (US3 #5, FR-008)", () => {
            open();

            store.setTreeForceCollapsed(true);
            spectator.flushEffects();

            expect(savedOf()).toEqual(DEFAULT_SAVED);
        });

        it('should save the state Back or Forward shows (US2 #5)', () => {
            open();

            popstate('/c/content-drive?path=/blog/');

            expect(savedOf()).toEqual({ ...DEFAULT_SAVED, path: '/blog/' });
        });

        it('should save the cleared filters and keep the folder when all filters are cleared (FR-011)', () => {
            saveStates({ [SCREEN]: SAVED });
            open();

            store.clearFilters();
            spectator.flushEffects();

            expect(savedOf()).toEqual({
                path: '/products/',
                sort: 'title:asc',
                isTreeExpanded: 'false',
                filters: store.filters()
            });
            expect(savedOf().filters).not.toHaveProperty('title');
            expect(savedOf().filters).not.toHaveProperty('status');
        });

        // Each change really happens (the store state differs afterwards), so a save it caused
        // would show.
        it.each([
            [
                'changing the page',
                (s: typeof store) => s.setPagination({ limit: 20, page: 2, offset: 20 })
            ],
            [
                'changing the rows per page',
                (s: typeof store) => s.setPagination({ limit: 50, page: 1, offset: 0 })
            ],
            ['selecting an item', (s: typeof store) => s.setSelectedItems([MOCK_ITEMS[0]])],
            [
                'opening a dialog',
                (s: typeof store) => s.setDialog({ type: DIALOG_TYPE.FOLDER, header: 'New folder' })
            ],
            [
                'opening and closing a dialog',
                (s: typeof store) => {
                    s.setDialog({ type: DIALOG_TYPE.FOLDER, header: 'New folder' });
                    spectator.flushEffects();
                    s.closeDialog();
                }
            ],
            [
                'opening the Edit Code panel',
                (s: typeof store) =>
                    s.openSourceEditor({
                        inode: 'inode-1',
                        title: 'header.vtl',
                        language: 'velocity'
                    })
            ]
        ])('should not change the saved state when %s (FR-012)', (_case, change) => {
            saveStates({ [SCREEN]: SAVED });
            open();
            const before = localStorage.getItem(STORED_KEY);

            change(store);
            spectator.flushEffects();

            expect(localStorage.getItem(STORED_KEY)).toBe(before);
        });

        it("should keep the other screens' saved states (FR-014)", () => {
            saveStates({ c_blogs: SAVED });

            open();

            expect(savedStates()['c_blogs']).toEqual(SAVED);
            expect(savedOf()).toEqual(DEFAULT_SAVED);
        });

        it('should save the state a site switch leaves, with no folder (FR-022)', () => {
            saveStates({ [SCREEN]: SAVED });
            open();

            siteDetails.set(MOCK_SITES[1]);
            spectator.flushEffects();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(savedOf()).toEqual({
                filters: withSeeded(SAVED_FILTERS),
                sort: 'title:asc',
                isTreeExpanded: 'false'
            });
        });
    });

    // Sign In As and Sign Out As reload the page at its address, which belongs to the session
    // that ended. The Drive shows it but doesn't save it; the next change saves (FR-015a).
    describe('opening on the address a user switch reloaded into (FR-015a)', () => {
        const RELOADED = '/content-drive?filters=contentType:news';
        const switchReloadedInto = (reloaded: string) =>
            dotStorage.set(DOT_STORAGE.auth.switchAddress, reloaded);

        beforeEach(() => saveStates({ [SCREEN]: SAVED }));

        it('should show the address and keep the saved state', () => {
            switchReloadedInto(RELOADED);
            address = RELOADED;

            open({ params: { filters: 'contentType:news' } });

            expect(store.filters()).toEqual(withSeeded({ contentType: ['news'] }));
            expect(savedStates()[SCREEN]).toEqual(SAVED);
        });

        it('should save the next change as usual', () => {
            switchReloadedInto(RELOADED);
            address = RELOADED;
            open({ params: { filters: 'contentType:news' } });

            store.setPath('/blog/');
            spectator.flushEffects();

            expect(savedOf()).toEqual({
                ...DEFAULT_SAVED,
                path: '/blog/',
                filters: withSeeded({ contentType: ['news'] })
            });
        });

        it('should not save the opening when the default language arrives after it', () => {
            const languages$ = new Subject<typeof mockLocales>();
            getLanguages.mockReturnValue(languages$);
            switchReloadedInto(RELOADED);
            address = RELOADED;
            open({ params: { filters: 'contentType:news' } });

            languages$.next(mockLocales);
            spectator.flushEffects();

            expect(store.filters()).toEqual(withSeeded({ contentType: ['news'] }));
            expect(savedStates()[SCREEN]).toEqual(SAVED);
        });

        it('should save the next change after a default language that arrived late', () => {
            const languages$ = new Subject<typeof mockLocales>();
            getLanguages.mockReturnValue(languages$);
            switchReloadedInto(RELOADED);
            address = RELOADED;
            open({ params: { filters: 'contentType:news' } });
            languages$.next(mockLocales);
            spectator.flushEffects();

            store.setPath('/blog/');
            spectator.flushEffects();

            expect(savedOf()).toEqual({
                ...DEFAULT_SAVED,
                path: '/blog/',
                filters: withSeeded({ contentType: ['news'] })
            });
        });

        it('should take the handed-over address once', () => {
            switchReloadedInto(RELOADED);
            address = RELOADED;

            open({ params: { filters: 'contentType:news' } });

            expect(dotStorage.take(DOT_STORAGE.auth.switchAddress)).toBeNull();
        });

        it('should save the opening as usual when the Drive opens on another address, such as a link', () => {
            switchReloadedInto('/starter');
            address = RELOADED;

            open({ params: { filters: 'contentType:news' } });

            expect(savedOf()).toEqual({
                ...DEFAULT_SAVED,
                filters: withSeeded({ contentType: ['news'] })
            });
        });

        it('should save the opening as usual when no switch reloaded the page', () => {
            address = RELOADED;

            open({ params: { filters: 'contentType:news' } });

            expect(savedOf()).toEqual({
                ...DEFAULT_SAVED,
                filters: withSeeded({ contentType: ['news'] })
            });
        });
    });

    describe('restored values go through the address checks (FR-020)', () => {
        it('should drop a restored content type that no longer exists, as from an address', () => {
            contentTypeAnswers = { gone: failing(404) };
            saveStates({ [SCREEN]: { ...SAVED, filters: 'contentType:gone;status:ARCHIVED' } });

            open();

            expect(store.filters()).toEqual(withSeeded({ status: ['ARCHIVED'] }));
            expect(savedOf().filters).toEqual(withSeeded({ status: ['ARCHIVED'] }));
        });

        it('should show all of the site when the restored folder is not there, as from an address', () => {
            search.mockReturnValue(failing(404));
            saveStates({ [SCREEN]: SAVED });

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(store.missingFolder()).toEqual({ path: '/products/', count: 1 });
            expect(savedOf()).not.toHaveProperty('path');
        });
    });

    describe('damaged saved state (FR-023)', () => {
        it.each([
            ['text', 'garbage'],
            ['a list', [SAVED]]
        ])('should open on the default view when the screen entry is %s', (_case, entry) => {
            saveStates({ [SCREEN]: entry });

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(store.filters()).toEqual(withSeeded());
            expect(store.sort()).toEqual(DEFAULT_SORT);
        });

        it('should open on the default view when the stored value is not an object', () => {
            storeRaw('garbage');

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(savedOf()).toEqual(DEFAULT_SAVED);
        });

        it('should ignore alone a saved param that is not text', () => {
            saveStates({ [SCREEN]: { ...SAVED, filters: { title: 'pricing' }, sort: 3 } });

            open();

            expect(store.path()).toBe('/products/');
            expect(store.isTreeExpanded()).toBe(false);
            expect(store.filters()).toEqual(withSeeded());
            expect(store.sort()).toEqual(DEFAULT_SORT);
        });

        it('should overwrite the damaged value with the next save', () => {
            saveStates({ [SCREEN]: 'garbage' });

            open();

            expect(savedOf()).toEqual(DEFAULT_SAVED);
        });
    });

    describe('content type offer (FR-027 to FR-030)', () => {
        const handOver = (variable: string) =>
            dotStorage.set(DOT_STORAGE.contentDrive.editorContentType, variable);

        it('should offer the content type handed over by the editor', () => {
            handOver('blog');

            open();

            expect(store.$contentTypeOffer()).toEqual({ variable: 'blog', name: 'blog name' });
        });

        it('should not change the filters on its own (US5 #1)', () => {
            handOver('blog');
            saveStates({ [SCREEN]: SAVED });

            open();

            expect(store.filters()).toEqual(withSeeded(SAVED_FILTERS));
        });

        it('should offer it with an address that has its own filters (Owner Decisions 3)', () => {
            handOver('blog');

            open({ params: { filters: 'contentType:news' } });

            expect(store.$contentTypeOffer()).toEqual({ variable: 'blog', name: 'blog name' });
        });

        it('should ignore a content type left under the old session key (FR-026)', () => {
            sessionStorage.setItem('dotcms.content-drive.lastContentType', 'blog');

            open();

            expect(store.filters()).toEqual(withSeeded());
            expect(store.$contentTypeOffer()).toBeNull();
        });

        it('should read the handoff once', () => {
            handOver('blog');
            open();

            expect(dotStorage.take(DOT_STORAGE.contentDrive.editorContentType)).toBeNull();
        });

        it('should leave the handoff for Content Drive when another screen opens', () => {
            handOver('blog');

            open({ portletId: 'c_blogs' });

            expect(store.$contentTypeOffer()).toBeNull();
            expect(dotStorage.take(DOT_STORAGE.contentDrive.editorContentType)).toBe('blog');
        });

        it('should not offer the type the selection already is, alone (US5 #5)', () => {
            handOver('blog');

            open({ params: { filters: 'contentType:blog' } });

            expect(store.$contentTypeOffer()).toBeNull();
        });

        it('should offer the type when a base type filter is selected with it', () => {
            handOver('blog');

            open({ params: { filters: 'contentType:blog;baseType:4' } });

            expect(store.$contentTypeOffer()).toEqual({ variable: 'blog', name: 'blog name' });
        });

        it.each([
            ['no longer exists', 404],
            ['the user cannot read', 403],
            ['cannot be checked', 500]
        ])('should not offer a type that %s (US5 #8)', (_case, status) => {
            contentTypeAnswers = { blog: failing(status) };
            handOver('blog');

            open();

            expect(store.$contentTypeOffer()).toBeNull();
        });

        it('should reset the Drive to that type alone, keeping the sort, view and tree toggle, when accepted (FR-029)', () => {
            handOver('blog');
            open({
                params: {
                    path: '/products/',
                    filters: `contentType:news;baseType:4;status:ARCHIVED;title:pricing;searchScope:${DOT_CONTENT_DRIVE_SEARCH_SCOPE.TITLE};us.body:hello`,
                    sort: 'title:asc',
                    isTreeExpanded: 'false'
                }
            });
            store.setViewType('card');
            store.setPagination({ limit: 20, page: 2, offset: 20 });
            store.setSelectedItems([MOCK_ITEMS[0]]);

            store.acceptContentTypeOffer();
            spectator.flushEffects();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(store.filters()).toEqual(withSeeded({ contentType: ['blog'] }));
            expect(store.userSearchableActive()).toEqual([]);
            expect(store.sort()).toEqual(TITLE_SORT);
            expect(store.isTreeExpanded()).toBe(false);
            expect(store.viewType()).toBe('card');
            expect(store.selectedItems()).toEqual([]);
            expect(store.pagination()).toEqual({ limit: 20, page: 1, offset: 0 });
            expect(store.$contentTypeOffer()).toBeNull();
            expect(savedOf()).toEqual({
                filters: withSeeded({ contentType: ['blog'] }),
                sort: 'title:asc',
                isTreeExpanded: 'false'
            });
        });

        it('should remove the offer and change nothing else when dismissed (FR-030)', () => {
            handOver('blog');
            open();
            const filters = store.filters();

            store.dismissContentTypeOffer();

            expect(store.$contentTypeOffer()).toBeNull();
            expect(store.filters()).toBe(filters);
        });
    });
});
