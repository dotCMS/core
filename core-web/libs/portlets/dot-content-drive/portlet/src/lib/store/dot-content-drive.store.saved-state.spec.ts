import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, Subject, throwError } from 'rxjs';
import { Mock, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Location } from '@angular/common';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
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
import {
    DotCMSContentType,
    DotCMSWorkflow,
    DotCurrentUser,
    DotLanguage,
    DotSite
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { mockLocales } from '@dotcms/utils-testing';

import { DotContentDriveStore } from './dot-content-drive.store';

import {
    CONTENT_DRIVE_URL_PARAM,
    DEFAULT_PATH,
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED,
    SHARED_ASSETS_ENABLED_VALUE,
    SHARED_ASSETS_FILTER_KEY
} from '../shared/constants';
import { MOCK_SEARCH_RESPONSE, MOCK_SITES } from '../shared/mocks';
import {
    DOT_CONTENT_DRIVE_DROPPED_KIND,
    DOT_CONTENT_DRIVE_NOTICE_KIND,
    DOT_CONTENT_DRIVE_SEARCH_SCOPE,
    DotContentDriveFilters,
    DotContentDriveSavedState,
    DotContentDriveSortOrder,
    DotContentDriveStatus
} from '../shared/models';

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

/** A saved state with every field away from its default. */
const SAVED: DotContentDriveSavedState = {
    filters: { title: 'pricing', status: ['ARCHIVED'] },
    path: '/products/',
    sort: TITLE_SORT,
    isTreeExpanded: false
};

/** What a store that opens on nothing saves. */
const DEFAULT_SAVED: DotContentDriveSavedState = {
    filters: {},
    sort: DEFAULT_SORT,
    isTreeExpanded: DEFAULT_TREE_EXPANDED
};

const savedStates = () => dotStorage.get(DOT_STORAGE.contentDrive.savedStates);
const saveStates = (states: Record<string, unknown>) =>
    dotStorage.set(DOT_STORAGE.contentDrive.savedStates, states);
const storeRaw = (data: unknown) =>
    localStorage.setItem(STORED_KEY, JSON.stringify({ v: 1, at: Date.now(), d: data }));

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
                subscribe: vi.fn().mockReturnValue({ unsubscribe: vi.fn() })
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

    const notices = () => store.savedStateNotices();
    const droppedNotice = (values: unknown[]) =>
        expect.objectContaining({ kind: DOT_CONTENT_DRIVE_NOTICE_KIND.DROPPED, values });

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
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

            expect(store.filters()).toEqual(withSeeded(SAVED.filters));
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
            expect(store.filters()).toEqual(withSeeded(SAVED.filters));
        });

        it('should restore the saved state when the address filters decode to nothing (US2 #7)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { filters: 'status:BOGUS' } });

            expect(store.path()).toBe('/products/');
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

        it('should seed the current default language into restored filters (FR-011a)', () => {
            saveStates({ [SCREEN]: { ...SAVED, filters: {} } });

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
            expect(savedStates()).toEqual({
                [SCREEN]: { ...DEFAULT_SAVED, path: '/blog/', sort: TITLE_SORT }
            });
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
        it('should save the state the Drive opens on, even the default view (FR-025b)', () => {
            open();

            expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED });
        });

        it('should replace the saved state with an address with state (US2 #2)', () => {
            saveStates({ [SCREEN]: SAVED });

            open({ params: { path: '/blog/', filters: 'contentType:news' } });

            expect(savedStates()).toEqual({
                [SCREEN]: { ...DEFAULT_SAVED, path: '/blog/', filters: { contentType: ['news'] } }
            });
        });

        it.each([
            [
                'the search term',
                (s: typeof store) => s.setGlobalSearch('pricing'),
                { filters: { title: 'pricing' } }
            ],
            [
                'the search scope',
                (s: typeof store) => s.setSearchScope(DOT_CONTENT_DRIVE_SEARCH_SCOPE.ALL_FIELDS),
                { filters: { searchScope: DOT_CONTENT_DRIVE_SEARCH_SCOPE.ALL_FIELDS } }
            ],
            [
                'a filter',
                (s: typeof store) => s.patchFilters({ status: ['ARCHIVED'] }),
                { filters: { status: ['ARCHIVED'] } }
            ],
            ['the folder', (s: typeof store) => s.setPath('/blog/'), { path: '/blog/' }],
            ['the sort', (s: typeof store) => s.setSort(TITLE_SORT), { sort: TITLE_SORT }],
            [
                'the tree toggle',
                (s: typeof store) => s.setIsTreeExpanded(false),
                { isTreeExpanded: false }
            ]
        ])('should save a change to %s', (_case, change, expected) => {
            open();

            change(store);
            spectator.flushEffects();

            expect(savedStates()).toEqual({ [SCREEN]: { ...DEFAULT_SAVED, ...expected } });
        });

        it("should save the user's own tree toggle, not the collapse a side panel forces (US3 #5, FR-008)", () => {
            open();

            store.setTreeForceCollapsed(true);
            spectator.flushEffects();

            expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED });
        });

        it('should save the state Back or Forward shows (US2 #5)', () => {
            open();

            popstate('/c/content-drive?path=/blog/');

            expect(savedStates()).toEqual({ [SCREEN]: { ...DEFAULT_SAVED, path: '/blog/' } });
        });

        it('should save no filters and keep the folder when all filters are cleared (FR-011)', () => {
            saveStates({ [SCREEN]: SAVED });
            open();

            store.clearFilters();
            spectator.flushEffects();

            expect(savedStates()).toEqual({ [SCREEN]: { ...SAVED, filters: {} } });
        });

        it.each([
            [
                'changing the page',
                (s: typeof store) => s.setPagination({ limit: 50, page: 2, offset: 50 })
            ],
            ['selecting items', (s: typeof store) => s.setSelectedItems([])],
            ['closing a dialog', (s: typeof store) => s.closeDialog()]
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

            expect(savedStates()).toEqual({ c_blogs: SAVED, [SCREEN]: DEFAULT_SAVED });
        });

        it("should save the default sort in place of a sort on a content type's own field (FR-025a)", () => {
            open();

            store.setSort({ field: 'releaseDate', order: DotContentDriveSortOrder.ASC });
            spectator.flushEffects();

            expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED });
        });

        it('should save the state a site switch leaves, with no folder (FR-022)', () => {
            saveStates({ [SCREEN]: SAVED });
            open();

            siteDetails.set(MOCK_SITES[1]);
            spectator.flushEffects();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(savedStates()).toEqual({ [SCREEN]: { ...SAVED, path: undefined } });
        });

        describe('before the default language is known (FR-011a)', () => {
            let languages$: Subject<DotLanguage[]>;

            beforeEach(() => {
                languages$ = new Subject<DotLanguage[]>();
                getLanguages.mockReturnValue(languages$);
            });

            it('should save nothing until the default language request answers', () => {
                open();

                store.setPath('/blog/');
                spectator.flushEffects();

                expect(localStorage.getItem(STORED_KEY)).toBeNull();
            });

            it('should save the changes made meanwhile once it answers', () => {
                open();
                store.setPath('/blog/');
                spectator.flushEffects();

                languages$.next(mockLocales);
                spectator.flushEffects();

                expect(savedStates()).toEqual({ [SCREEN]: { ...DEFAULT_SAVED, path: '/blog/' } });
            });

            it('should save the language filter as it is when the request fails', () => {
                open();
                store.patchFilters({ languageId: ['1'] });
                spectator.flushEffects();

                languages$.error(new HttpErrorResponse({ status: 500 }));
                spectator.flushEffects();

                expect(savedStates()).toEqual({
                    [SCREEN]: { ...DEFAULT_SAVED, filters: { languageId: ['1'] } }
                });
            });
        });

        describe('during Login As (FR-015)', () => {
            it("should restore the administrator's saved state", () => {
                saveStates({ [SCREEN]: SAVED });
                setDotStorageContext({ userId: 'u1', loginAs: true });

                open();

                expect(store.path()).toBe('/products/');
            });

            it('should write nothing to the browser', () => {
                saveStates({ [SCREEN]: SAVED });
                const before = localStorage.getItem(STORED_KEY);
                setDotStorageContext({ userId: 'u1', loginAs: true });
                open();

                store.setPath('/blog/');
                spectator.flushEffects();

                expect(localStorage.getItem(STORED_KEY)).toBe(before);
            });

            it('should restore the last state set during it on the next open in this page load (US7 #2)', () => {
                setDotStorageContext({ userId: 'u1', loginAs: true });
                open();
                store.setPath('/blog/');
                spectator.flushEffects();

                const nextVisit = TestBed.runInInjectionContext(() => new DotContentDriveStore());
                TestBed.tick();

                expect(nextVisit.path()).toBe('/blog/');
            });
        });

        describe('when the browser refuses to store (FR-017)', () => {
            let setItem: ReturnType<typeof vi.spyOn>;

            beforeEach(() => {
                setItem = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
                    throw new Error('QuotaExceededError');
                });
            });

            afterEach(() => setItem.mockRestore());

            it('should open and save without failing', () => {
                open();

                expect(() => {
                    store.setPath('/blog/');
                    spectator.flushEffects();
                }).not.toThrow();
            });

            it('should restore what it kept in memory on the next open in this page load', () => {
                open();
                store.setPath('/blog/');
                spectator.flushEffects();

                const nextVisit = TestBed.runInInjectionContext(() => new DotContentDriveStore());
                TestBed.tick();

                expect(nextVisit.path()).toBe('/blog/');
            });
        });
    });

    describe('saved state that no longer applies (FR-023, FR-025, FR-025c)', () => {
        it('should open on the default view and warn when the saved states are not an object of states', () => {
            storeRaw('garbage');

            open();

            expect(store.path()).toBe(DEFAULT_PATH);
            expect(notices()).toEqual([
                expect.objectContaining({ kind: DOT_CONTENT_DRIVE_NOTICE_KIND.UNREADABLE })
            ]);
        });

        it('should replace saved states that are not an object of states', () => {
            storeRaw('garbage');

            open();

            expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED });
        });

        it('should warn and reset only this screen when its state is not an object', () => {
            saveStates({ [SCREEN]: 'broken', c_blogs: SAVED });

            open();

            expect(notices()).toEqual([
                expect.objectContaining({ kind: DOT_CONTENT_DRIVE_NOTICE_KIND.UNREADABLE })
            ]);
            expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED, c_blogs: SAVED });
        });

        it.each([
            ['text that is not JSON', 'not json'],
            ['JSON outside the storage format', JSON.stringify({ [SCREEN]: SAVED })],
            ['another version', JSON.stringify({ v: 99, at: Date.now(), d: { [SCREEN]: SAVED } })]
        ])(
            'should open on the default view, without a warning, when the stored value is %s',
            (_case, raw) => {
                localStorage.setItem(STORED_KEY, raw);

                open();

                expect(store.path()).toBe(DEFAULT_PATH);
                expect(notices()).toEqual([]);
                expect(savedStates()).toEqual({ [SCREEN]: DEFAULT_SAVED });
            }
        );

        it('should drop only the bad fields, report them together, and save the cleaned state', () => {
            saveStates({
                [SCREEN]: { ...SAVED, filters: { title: 42, colour: 'red', status: ['ARCHIVED'] } }
            });

            open();

            expect(store.path()).toBe('/products/');
            expect(store.filters()).toEqual(withSeeded({ status: ['ARCHIVED'] }));
            expect(notices()).toEqual([
                droppedNotice([
                    { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.SEARCH_TERM },
                    { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTER, value: 'colour' }
                ])
            ]);
            expect(savedStates()).toEqual({
                [SCREEN]: { ...SAVED, filters: { status: ['ARCHIVED'] } }
            });
        });

        it('should not report anything when the saved state restores whole', () => {
            saveStates({ [SCREEN]: SAVED });

            open();

            expect(notices()).toEqual([]);
        });

        it('should not judge the saved state when the address has state', () => {
            storeRaw('garbage');

            open({ params: { path: '/blog/' } });

            expect(notices()).toEqual([]);
        });

        it('should drop only a saved content type that no longer exists, and report it', () => {
            contentTypeAnswers = { gone: failing(404) };
            saveStates({ [SCREEN]: { ...SAVED, filters: { contentType: ['blog', 'gone'] } } });

            open();

            expect(store.filters()).toEqual(withSeeded({ contentType: ['blog'] }));
            expect(notices()).toEqual([
                droppedNotice([
                    { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE, value: 'gone' }
                ])
            ]);
        });

        it('should drop a saved content type the user cannot read, and report it (FR-024)', () => {
            contentTypeAnswers = { secret: failing(403) };
            saveStates({ [SCREEN]: { ...SAVED, filters: { contentType: ['blog', 'secret'] } } });

            open();

            expect(store.filters()).toEqual(withSeeded({ contentType: ['blog'] }));
            expect(notices()).toEqual([
                droppedNotice([
                    { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE, value: 'secret' }
                ])
            ]);
        });

        it('should drop an address content type the user cannot read, without a report (FR-024)', () => {
            contentTypeAnswers = { secret: failing(403) };

            open({ params: { filters: 'contentType:blog,secret' } });

            expect(store.filters()).toEqual(withSeeded({ contentType: ['blog'] }));
            expect(notices()).toEqual([]);
        });

        it('should keep a saved content type whose check fails for another reason', () => {
            contentTypeAnswers = { blog: failing(500) };
            saveStates({ [SCREEN]: { ...SAVED, filters: { contentType: ['blog'] } } });

            open();

            expect(store.filters()).toEqual(withSeeded({ contentType: ['blog'] }));
            expect(notices()).toEqual([]);
        });

        it('should drop a saved language that is not offered, and report it', () => {
            saveStates({ [SCREEN]: { ...SAVED, filters: { languageId: ['2', '99'] } } });

            open();

            expect(store.filters()).toEqual(withSeeded({ languageId: ['2'] }));
            expect(notices()).toEqual([
                droppedNotice([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.LANGUAGE, value: '99' }])
            ]);
        });

        it('should report each value whose check needs a request in its own message', () => {
            contentTypeAnswers = { gone: failing(404) };
            saveStates({
                [SCREEN]: { ...SAVED, filters: { contentType: ['gone'], languageId: ['99'] } }
            });

            open();

            expect(notices()).toHaveLength(2);
            expect(notices()).toEqual(
                expect.arrayContaining([
                    droppedNotice([
                        { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE, value: 'gone' }
                    ]),
                    droppedNotice([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.LANGUAGE, value: '99' }])
                ])
            );
        });

        it('should drop a saved workflow value whose scheme is not offered, and report it', () => {
            getAllSchemes.mockReturnValue(of([{ id: 'kept' } as DotCMSWorkflow]));
            saveStates({ [SCREEN]: { ...SAVED, filters: { workflow: ['kept', 'gone:step'] } } });

            open();

            expect(store.filters()).toEqual(withSeeded({ workflow: ['kept'] }));
            expect(notices()).toEqual([
                droppedNotice([
                    { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.WORKFLOW, value: 'gone:step' }
                ])
            ]);
        });

        describe('a restored folder (FR-020)', () => {
            it.each([
                ['does not exist', 404],
                ['the user cannot read', 403]
            ])(
                "should show all of the site's content when the folder %s, and report it",
                (_case, status) => {
                    search.mockReturnValueOnce(failing(status));
                    saveStates({ [SCREEN]: SAVED });

                    open();

                    expect(store.path()).toBe(DEFAULT_PATH);
                    expect(store.filters()).toEqual(withSeeded(SAVED.filters));
                    expect(store.missingFolder()).toBeNull();
                    expect(notices()).toEqual([
                        droppedNotice([
                            { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FOLDER, value: '/products/' }
                        ])
                    ]);
                }
            );

            it('should save no folder when the restored folder is gone', () => {
                search.mockReturnValueOnce(failing(404));
                saveStates({ [SCREEN]: SAVED });

                open();

                expect(savedStates()).toEqual({ [SCREEN]: { ...SAVED, path: undefined } });
            });

            it('should treat the folder like any other after its first search', () => {
                saveStates({ [SCREEN]: SAVED });
                open();

                search.mockReturnValueOnce(failing(404));
                // SAVED already sorts by title, so the next search comes from going back to the default.
                store.setSort(DEFAULT_SORT);
                spectator.flushEffects();

                expect(store.missingFolder()).toEqual({ path: '/products/', count: 1 });
                expect(notices()).toEqual([]);
            });

            it('should keep the warning for a folder the address names (FR-021)', () => {
                search.mockReturnValueOnce(failing(404));

                open({ params: { path: '/gone/' } });

                expect(store.missingFolder()).toEqual({ path: '/gone/', count: 1 });
                expect(notices()).toEqual([]);
            });

            it('should keep the error for a folder the address names that the user cannot read (FR-021)', () => {
                search.mockReturnValueOnce(failing(403));

                open({ params: { path: '/private/' } });

                expect(store.path()).toBe('/private/');
                expect(store.status()).toBe(DotContentDriveStatus.ERROR);
            });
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

            expect(store.filters()).toEqual(withSeeded(SAVED.filters));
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

        it('should filter to that type alone, keeping the other filters, when accepted (FR-029)', () => {
            handOver('blog');
            open({
                params: { filters: 'contentType:news;baseType:4;status:ARCHIVED;title:pricing' }
            });

            store.acceptContentTypeOffer();
            spectator.flushEffects();

            expect(store.filters()).toEqual(
                withSeeded({ contentType: ['blog'], status: ['ARCHIVED'], title: 'pricing' })
            );
            expect(store.$contentTypeOffer()).toBeNull();
            expect(savedStates()).toEqual({
                [SCREEN]: {
                    ...DEFAULT_SAVED,
                    filters: { contentType: ['blog'], status: ['ARCHIVED'], title: 'pricing' }
                }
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
