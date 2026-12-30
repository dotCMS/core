import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import {
    Mock,
    MockInstance,
    Mocked,
    afterEach,
    beforeEach,
    describe,
    expect,
    it,
    vi
} from 'vitest';

vi.mock('../../../utils', async () => {
    // vi.importActual is typed as unknown, cast so we can spread and reference exports
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const actual = (await vi.importActual('../../../utils')) as any;
    return {
        ...actual,
        buildPaletteFavorite: vi.fn(actual.buildPaletteFavorite)
    };
});

import {
    DOT_STORAGE,
    DotESContentService,
    DotFavoriteContentTypeService,
    DotPageContentTypeService,
    dotStorage,
    setDotStorageContext
} from '@dotcms/data-access';
import {
    DEFAULT_PALETTE_SORT,
    DEFAULT_VARIANT_ID,
    DotCMSContentlet,
    DotCMSContentType
} from '@dotcms/dotcms-models';

import { DotPaletteListStore } from './store';

import {
    BASE_TYPES_FOR_CONTENT_DRIVE,
    DotCMSPaletteContentType,
    DotPaletteListStatus,
    DotUVEPaletteListTypes,
    DotUVEPaletteListView,
    LIST_TYPE_BASE_TYPES
} from '../../../models';
import { buildPaletteFavorite, EMPTY_PAGINATION } from '../../../utils';

// ===== Mock Data =====

const mockContentTypes: DotCMSContentType[] = [
    {
        id: '1',
        name: 'Blog',
        variable: 'blog',
        baseType: 'CONTENT'
    } as DotCMSContentType,
    {
        id: '2',
        name: 'News',
        variable: 'news',
        baseType: 'CONTENT'
    } as DotCMSContentType
];

const mockContentlets: DotCMSContentlet[] = [
    {
        identifier: '1',
        title: 'Article 1',
        baseType: 'CONTENT'
    } as DotCMSContentlet,
    {
        identifier: '2',
        title: 'Article 2',
        baseType: 'CONTENT'
    } as DotCMSContentlet
];

const mockESResponse = {
    contentTook: 10,
    queryTook: 5,
    jsonObjectView: {
        contentlets: mockContentlets
    },
    resultsSize: 2
};

describe('DotPaletteListStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPaletteListStore>>;
    let store: InstanceType<typeof DotPaletteListStore>;
    let pageContentTypeService: Mocked<DotPageContentTypeService>;
    let dotESContentService: Mocked<DotESContentService>;
    let dotFavoriteContentTypeService: Mocked<DotFavoriteContentTypeService>;

    // ===== Test Helper Functions =====

    /**
     * Creates a mock pagination response
     */
    const createMockPagination = (currentPage = 1, perPage = 30, totalEntries = 0) => ({
        currentPage,
        perPage,
        totalEntries
    });

    /**
     * Creates a mock content types response
     */
    const createMockContentTypesResponse = (
        contenttypes: DotCMSContentType[] = mockContentTypes,
        pagination = createMockPagination(1, 30, contenttypes.length)
    ) => ({ contenttypes, pagination });

    /**
     * Creates a mock ES response
     */
    const createMockESResponse = (
        contentlets: DotCMSContentlet[] = mockContentlets,
        resultsSize = contentlets.length
    ) => ({
        contentTook: 10,
        queryTook: 5,
        jsonObjectView: { contentlets },
        resultsSize
    });

    /**
     * Verifies store state matches content types view
     */
    const expectContentTypesView = () => {
        expect(store.currentView()).toBe(DotUVEPaletteListView.CONTENT_TYPES);
        expect(store.$isContentTypesView()).toBe(true);
        expect(store.$isContentletsView()).toBe(false);
    };

    /**
     * Verifies store state matches contentlets view
     */
    const expectContentletsView = () => {
        expect(store.currentView()).toBe(DotUVEPaletteListView.CONTENTLETS);
        expect(store.$isContentTypesView()).toBe(false);
        expect(store.$isContentletsView()).toBe(true);
    };

    /**
     * Verifies store is in loaded state with data
     */
    const expectLoadedState = () => {
        expect(store.status()).toBe(DotPaletteListStatus.LOADED);
        expect(store.$isLoading()).toBe(false);
        expect(store.$isEmpty()).toBe(false);
    };

    /**
     * Verifies store is in empty state
     */
    const expectEmptyState = () => {
        expect(store.status()).toBe(DotPaletteListStatus.EMPTY);
        expect(store.$isLoading()).toBe(false);
        expect(store.$isEmpty()).toBe(true);
    };

    const createService = createServiceFactory({
        service: DotPaletteListStore,
        providers: [DotPaletteListStore],
        mocks: [DotPageContentTypeService, DotESContentService, DotFavoriteContentTypeService]
    });

    beforeEach(() => {
        // Start as a page load does, with no user, so no test inherits a user switch.
        setDotStorageContext({ userId: null, loginAs: false });
        // Real browser storage for a known user, empty, so the store starts from its defaults.
        localStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });

        spectator = createService();
        spectator.flushEffects();
        store = spectator.service;

        pageContentTypeService = spectator.inject(DotPageContentTypeService);
        dotESContentService = spectator.inject(DotESContentService);
        dotFavoriteContentTypeService = spectator.inject(DotFavoriteContentTypeService);

        // Setup default mock return values
        pageContentTypeService.get.mockReturnValue(
            of(createMockContentTypesResponse(mockContentTypes, createMockPagination(1, 30, 2)))
        );

        pageContentTypeService.getAllContentTypes.mockReturnValue(
            of(createMockContentTypesResponse(mockContentTypes, createMockPagination(1, 30, 2)))
        );

        dotESContentService.get.mockReturnValue(of(mockESResponse));

        dotFavoriteContentTypeService.getAll.mockReturnValue(mockContentTypes);
        dotFavoriteContentTypeService.add.mockReturnValue(mockContentTypes);
        dotFavoriteContentTypeService.remove.mockReturnValue(mockContentTypes);
    });

    describe('Initial State', () => {
        it('should initialize with DEFAULT_STATE', () => {
            expect(store.contenttypes()).toEqual([]);
            expect(store.contentlets()).toEqual([]);
            expect(store.pagination()).toEqual({
                currentPage: 1,
                perPage: 30,
                totalEntries: 0
            });
            expect(store.currentView()).toBe(DotUVEPaletteListView.CONTENT_TYPES);
            expect(store.status()).toBe(DotPaletteListStatus.LOADING);
            expect(store.layoutMode()).toBe('grid');
            expect(store.sort()).toEqual(DEFAULT_PALETTE_SORT);
            expect(store.favorites()).toEqual([]);
        });

        it('should initialize search params with correct defaults', () => {
            const searchParams = store.searchParams();

            expect(searchParams.host).toBe('');
            expect(searchParams.pagePathOrId).toBe('');
            expect(searchParams.language).toBe(1);
            expect(searchParams.variantId).toBe(DEFAULT_VARIANT_ID);
            expect(searchParams.listType).toBe(DotUVEPaletteListTypes.CONTENT);
            expect(searchParams.selectedContentType).toBe('');
            expect(searchParams.page).toBe(1);
            expect(searchParams.filter).toBe('');
        });

        it('should keep the sort out of the search params', () => {
            const searchParams = store.searchParams();

            expect(searchParams).not.toHaveProperty('orderby');
            expect(searchParams).not.toHaveProperty('direction');
        });
    });

    describe('Computed Properties', () => {
        describe('$isLoading', () => {
            it('should return true when status is LOADING', () => {
                expect(store.$isLoading()).toBe(true);
            });

            it('should return false when status is LOADED', () => {
                store.getContentTypes();

                expect(store.$isLoading()).toBe(false);
            });

            it('should return false when status is EMPTY', () => {
                pageContentTypeService.get.mockReturnValueOnce(
                    of(createMockContentTypesResponse([]))
                );

                store.getContentTypes();

                expect(store.$isLoading()).toBe(false);
            });
        });

        describe('$isEmpty', () => {
            it('should return false when status is LOADING', () => {
                expect(store.$isEmpty()).toBe(false);
            });

            it('should return false when status is LOADED', () => {
                store.getContentTypes();

                expect(store.$isEmpty()).toBe(false);
            });

            it('should return true when status is EMPTY', () => {
                pageContentTypeService.get.mockReturnValueOnce(
                    of(createMockContentTypesResponse([]))
                );

                store.getContentTypes();

                expect(store.$isEmpty()).toBe(true);
            });
        });

        describe('$showListLayout', () => {
            it('should return false when layoutMode is grid and in content types view', () => {
                store.setLayoutMode('grid');

                expect(store.$showListLayout()).toBe(false);
            });

            it('should return true when layoutMode is list and in content types view', () => {
                store.setLayoutMode('list');

                expect(store.$showListLayout()).toBe(true);
            });

            it('should return true when in contentlets view regardless of layout mode', () => {
                store.setLayoutMode('grid');
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.$showListLayout()).toBe(true);
            });

            it('should return false when back to content types view with grid layout', () => {
                store.setLayoutMode('grid');
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.$showListLayout()).toBe(true);

                store.getContentTypes();

                expect(store.$showListLayout()).toBe(false);
            });
        });

        describe('$isContentTypesView', () => {
            it('should return true when in CONTENT_TYPES view', () => {
                expect(store.$isContentTypesView()).toBe(true);
            });

            it('should return false when in CONTENTLETS view', () => {
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.$isContentTypesView()).toBe(false);
            });
        });

        describe('$isContentletsView', () => {
            it('should return false when in CONTENT_TYPES view', () => {
                expect(store.$isContentletsView()).toBe(false);
            });

            it('should return true when in CONTENTLETS view', () => {
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.$isContentletsView()).toBe(true);
            });
        });

        describe('sort', () => {
            it('is read through sort() only, with no $currentSort alias', () => {
                expect(store.sort()).toEqual({ orderby: 'name', direction: 'ASC' });
                expect('$currentSort' in store).toBe(false);
            });
        });
    });

    describe('Methods', () => {
        describe('setStatus', () => {
            it('should update status to LOADING', () => {
                expect(store.status()).toBe(DotPaletteListStatus.LOADING);

                store.setStatus(DotPaletteListStatus.LOADED);
                expect(store.status()).toBe(DotPaletteListStatus.LOADED);

                store.setStatus(DotPaletteListStatus.LOADING);
                expect(store.status()).toBe(DotPaletteListStatus.LOADING);
            });

            it('should update status to EMPTY', () => {
                store.setStatus(DotPaletteListStatus.EMPTY);

                expect(store.status()).toBe(DotPaletteListStatus.EMPTY);
            });

            it('should affect computed signals $isLoading and $isEmpty', () => {
                store.setStatus(DotPaletteListStatus.LOADING);
                expect(store.$isLoading()).toBe(true);
                expect(store.$isEmpty()).toBe(false);

                store.setStatus(DotPaletteListStatus.EMPTY);
                expect(store.$isLoading()).toBe(false);
                expect(store.$isEmpty()).toBe(true);

                store.setStatus(DotPaletteListStatus.LOADED);
                expect(store.$isLoading()).toBe(false);
                expect(store.$isEmpty()).toBe(false);
            });
        });

        describe('setLayoutMode', () => {
            it('should update layoutMode to list', () => {
                expect(store.layoutMode()).toBe('grid');

                store.setLayoutMode('list');

                expect(store.layoutMode()).toBe('list');
            });

            it('should update layoutMode to grid', () => {
                store.setLayoutMode('list');

                expect(store.layoutMode()).toBe('list');

                store.setLayoutMode('grid');

                expect(store.layoutMode()).toBe('grid');
            });

            it('should affect $showListLayout computed', () => {
                expect(store.$showListLayout()).toBe(false);

                store.setLayoutMode('list');

                expect(store.$showListLayout()).toBe(true);

                store.setLayoutMode('grid');

                expect(store.$showListLayout()).toBe(false);
            });
        });

        describe('setContentTypesFromFavorite', () => {
            it('should update store with filtered and paginated content types', () => {
                store.setContentTypesFromFavorite(mockContentTypes);

                expect(store.contenttypes()).toHaveLength(2);
                expect(store.pagination().totalEntries).toBe(2);
                expect(store.status()).toBe(DotPaletteListStatus.LOADED);
            });

            it('should apply current filter when setting favorites', () => {
                store.getContentTypes({ filter: 'Blog' });

                store.setContentTypesFromFavorite(mockContentTypes);

                expect(store.contenttypes()).toHaveLength(1);
                expect(store.contenttypes()[0].name).toBe('Blog');
            });

            it('should set status to EMPTY when no content types match filter', () => {
                store.getContentTypes({ filter: 'NonExistent' });

                store.setContentTypesFromFavorite(mockContentTypes);

                expect(store.contenttypes()).toHaveLength(0);
                expect(store.status()).toBe(DotPaletteListStatus.EMPTY);
            });

            it('should apply current page when setting favorites', () => {
                const manyContentTypes = Array.from({ length: 50 }, (_, i) => ({
                    id: String(i),
                    name: `Content ${i}`,
                    variable: `content${i}`,
                    baseType: 'CONTENT'
                })) as DotCMSContentType[];

                store.getContentTypes({ page: 2 });

                store.setContentTypesFromFavorite(manyContentTypes);

                expect(store.contenttypes()).toHaveLength(20); // 50 - 30 = 20 on page 2
                expect(store.pagination().currentPage).toBe(2);
            });
        });

        describe('favorites actions', () => {
            const extraFavorite = {
                id: '3',
                name: 'Events',
                variable: 'events',
                baseType: 'CONTENT'
            } as DotCMSContentType;

            it('should refresh store when adding favorites in favorites view', () => {
                store.getContentTypes({ listType: DotUVEPaletteListTypes.FAVORITES });
                const updatedFavorites = [...mockContentTypes, extraFavorite];
                dotFavoriteContentTypeService.add.mockReturnValueOnce(updatedFavorites);

                store.addFavorite(mockContentTypes[0]);

                expect(dotFavoriteContentTypeService.add).toHaveBeenCalledWith(mockContentTypes[0]);
                // Favorites are sorted alphabetically by name: Blog, Events, News
                const expectedOrder = [
                    { ...mockContentTypes[0], disabled: true }, // Blog
                    { ...extraFavorite, disabled: true }, // Events
                    { ...mockContentTypes[1], disabled: true } // News
                ] as DotCMSPaletteContentType[];
                expect(store.contenttypes()).toEqual(expectedOrder);
            });

            it('should not refresh store when adding favorites outside favorites view', () => {
                const spy = vi.spyOn(store, 'setContentTypesFromFavorite');

                store.addFavorite(mockContentTypes[0]);

                expect(dotFavoriteContentTypeService.add).toHaveBeenCalledWith(mockContentTypes[0]);
                expect(spy).not.toHaveBeenCalled();
            });

            it('should refresh store when removing favorites in favorites view', () => {
                store.getContentTypes({ listType: DotUVEPaletteListTypes.FAVORITES });
                const remainingFavorites = mockContentTypes.slice(1);
                dotFavoriteContentTypeService.remove.mockReturnValueOnce(remainingFavorites);

                store.removeFavorite(mockContentTypes[0].id);

                expect(dotFavoriteContentTypeService.remove).toHaveBeenCalledWith(
                    mockContentTypes[0].id
                );
                expect(store.contenttypes()).toEqual([
                    { ...remainingFavorites[0], disabled: true }
                ] as DotCMSPaletteContentType[]);
            });

            it('should pass allowedContentTypes to buildPaletteFavorite when refreshing favorites state', () => {
                store.getContentTypes({
                    listType: DotUVEPaletteListTypes.FAVORITES,
                    allowedContentTypes: { blog: true, banner: true }
                });

                (buildPaletteFavorite as unknown as Mock).mockClear();

                store.setContentTypesFromFavorite(mockContentTypes);

                expect(buildPaletteFavorite).toHaveBeenCalledWith(
                    expect.objectContaining({
                        allowedContentTypes: { blog: true, banner: true }
                    })
                );
            });

            it('should not refresh store when removing favorites outside favorites view', () => {
                const spy = vi.spyOn(store, 'setContentTypesFromFavorite');

                store.removeFavorite(mockContentTypes[0].id);

                expect(dotFavoriteContentTypeService.remove).toHaveBeenCalledWith(
                    mockContentTypes[0].id
                );
                expect(spy).not.toHaveBeenCalled();
            });
        });

        describe('getContentTypes', () => {
            it('should fetch content types for CONTENT list type', () => {
                store.getContentTypes();

                expect(pageContentTypeService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        types: ['CONTENT', 'FILEASSET', 'DOTASSET'],
                        per_page: 30
                    })
                );
                expect(store.contenttypes()).toEqual(mockContentTypes);
                expectContentTypesView();
                expectLoadedState();
            });

            it('should fetch content types for WIDGET list type', () => {
                store.getContentTypes({ listType: DotUVEPaletteListTypes.WIDGET });

                expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                    expect.objectContaining({
                        types: ['WIDGET'],
                        per_page: 30
                    })
                );
            });

            it('should NOT change system-type behaviour for the UVE WIDGET list type', () => {
                // Excluding system types was asked for in the Content Drive picker only; UVE's own
                // palette tab must keep the behaviour it has today.
                store.getContentTypes({ listType: DotUVEPaletteListTypes.WIDGET });

                expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                    expect.not.objectContaining({ system: expect.anything() })
                );
            });

            it('should build the FAVORITES list from the stored favorites', () => {
                dotStorage.set(DOT_STORAGE.uve.palette.favorites, mockContentTypes);
                spectator.flushEffects();

                store.getContentTypes({ listType: DotUVEPaletteListTypes.FAVORITES });

                expect(store.favorites()).toEqual(mockContentTypes);
                expect(dotFavoriteContentTypeService.getAll).not.toHaveBeenCalled();
                expect(store.contenttypes()).toEqual(
                    mockContentTypes.map(
                        (ct) => ({ ...ct, disabled: true }) as DotCMSPaletteContentType
                    )
                );
            });

            it('should update search params with provided values', () => {
                store.getContentTypes({
                    filter: 'test',
                    page: 2
                });

                const searchParams = store.searchParams();

                expect(searchParams.filter).toBe('test');
                expect(searchParams.page).toBe(2);
            });

            it('should send the sort from store.sort() with page-scoped requests', () => {
                store.setSort({ orderby: 'usage', direction: 'DESC' });

                store.getContentTypes();

                expect(pageContentTypeService.get).toHaveBeenCalledWith(
                    expect.objectContaining({ orderby: 'usage', direction: 'DESC' })
                );
            });

            it('should send the sort from store.sort() with global requests', () => {
                store.setSort({ orderby: 'usage', direction: 'DESC' });

                store.getContentTypes({ listType: DotUVEPaletteListTypes.WIDGET });

                expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                    expect.objectContaining({ orderby: 'usage', direction: 'DESC' })
                );
            });

            it('should send the default sort when none was chosen', () => {
                store.getContentTypes({ listType: DotUVEPaletteListTypes.ALL_CONTENT_TYPES });

                expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                    expect.objectContaining({ orderby: 'name', direction: 'ASC' })
                );
            });

            it('should always reset selectedContentType to empty string', () => {
                // First set a selected content type
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.searchParams().selectedContentType).toBe('Blog');

                // Then get content types
                store.getContentTypes();

                expect(store.searchParams().selectedContentType).toBe('');
            });

            it('should set status to LOADING before fetching', () => {
                store.getContentTypes();

                // During the call, status would have been set to LOADING
                // After the observable completes, it's LOADED
                expect(store.status()).toBe(DotPaletteListStatus.LOADED);
            });

            it('should set status to EMPTY when no content types returned', () => {
                pageContentTypeService.get.mockReturnValueOnce(
                    of(createMockContentTypesResponse([]))
                );

                store.getContentTypes();

                expectEmptyState();
            });

            it('should update pagination from response', () => {
                const expectedPagination = createMockPagination(2, 30, 50);
                pageContentTypeService.get.mockReturnValueOnce(
                    of(createMockContentTypesResponse(mockContentTypes, expectedPagination))
                );

                store.getContentTypes({ page: 2 });

                expect(store.pagination()).toEqual(expectedPagination);
            });

            it('should pass host parameter to service for CONTENT list type', () => {
                store.getContentTypes({
                    host: 'demo.dotcms.com',
                    pagePathOrId: '/test-page'
                });

                expect(pageContentTypeService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        host: 'demo.dotcms.com',
                        pagePathOrId: '/test-page',
                        types: ['CONTENT', 'FILEASSET', 'DOTASSET'],
                        per_page: 30
                    })
                );
            });

            it('should pass host parameter to service for WIDGET list type', () => {
                store.getContentTypes({
                    host: 'demo.dotcms.com',
                    listType: DotUVEPaletteListTypes.WIDGET
                });

                expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                    expect.objectContaining({
                        host: 'demo.dotcms.com',
                        types: ['WIDGET'],
                        per_page: 30
                    })
                );
            });

            it('should update searchParams with host when provided', () => {
                store.getContentTypes({
                    host: 'demo.dotcms.com',
                    pagePathOrId: '/test-page'
                });

                const searchParams = store.searchParams();

                expect(searchParams.host).toBe('demo.dotcms.com');
                expect(searchParams.pagePathOrId).toBe('/test-page');
            });

            it('should not include host in service call when not provided', () => {
                store.getContentTypes({ pagePathOrId: '/test-page' });

                expect(pageContentTypeService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        host: '',
                        pagePathOrId: '/test-page',
                        types: ['CONTENT', 'FILEASSET', 'DOTASSET'],
                        per_page: 30
                    })
                );
            });

            describe('page-agnostic list types', () => {
                // Every page-agnostic list type routes to the global endpoint
                // (getAllContentTypes) with its mapped base-type filter, NOT the
                // page-scoped get() endpoint.
                const pageAgnosticCases: Array<{
                    listType: DotUVEPaletteListTypes;
                    types: string[];
                }> = [
                    {
                        listType: DotUVEPaletteListTypes.ALL_CONTENT_TYPES,
                        types: BASE_TYPES_FOR_CONTENT_DRIVE
                    },
                    { listType: DotUVEPaletteListTypes.ALL_CONTENT, types: ['CONTENT'] },
                    { listType: DotUVEPaletteListTypes.ALL_WIDGET, types: ['WIDGET'] },
                    { listType: DotUVEPaletteListTypes.ALL_FILEASSET, types: ['FILEASSET'] },
                    { listType: DotUVEPaletteListTypes.ALL_DOTASSET, types: ['DOTASSET'] },
                    { listType: DotUVEPaletteListTypes.ALL_PERSONA, types: ['PERSONA'] },
                    { listType: DotUVEPaletteListTypes.ALL_VANITY_URL, types: ['VANITY_URL'] },
                    { listType: DotUVEPaletteListTypes.ALL_KEY_VALUE, types: ['KEY_VALUE'] },
                    { listType: DotUVEPaletteListTypes.ALL_HTMLPAGE, types: ['HTMLPAGE'] }
                ];

                it.each(pageAgnosticCases)(
                    'should fetch via getAllContentTypes with mapped base types for $listType',
                    ({ listType, types }) => {
                        store.getContentTypes({ listType });

                        expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                            expect.objectContaining({
                                types,
                                per_page: 30
                            })
                        );
                    }
                );

                it.each(pageAgnosticCases)(
                    'should exclude system content types for $listType',
                    ({ listType }) => {
                        // System types (Host, Forms, Favorite Page) are not things a user creates
                        // from these pickers. The backend defaults to including them, so the flag
                        // has to be sent explicitly.
                        store.getContentTypes({ listType });

                        expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                            expect.objectContaining({ system: false })
                        );
                    }
                );

                it.each(pageAgnosticCases)(
                    'should use LIST_TYPE_BASE_TYPES mapping for $listType',
                    ({ listType }) => {
                        store.getContentTypes({ listType });

                        expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                            expect.objectContaining({
                                types: LIST_TYPE_BASE_TYPES[listType]
                            })
                        );
                    }
                );

                it.each(pageAgnosticCases)(
                    'should NOT call the page endpoint get() for $listType',
                    ({ listType }) => {
                        store.getContentTypes({ listType });

                        expect(pageContentTypeService.get).not.toHaveBeenCalled();
                    }
                );

                it.each(pageAgnosticCases)(
                    'should update store with content types for $listType',
                    ({ listType }) => {
                        store.getContentTypes({ listType });

                        expect(store.contenttypes()).toEqual(mockContentTypes);
                        expectContentTypesView();
                        expectLoadedState();
                    }
                );

                it('should pass ALL base types except FORM for ALL_CONTENT_TYPES', () => {
                    store.getContentTypes({
                        listType: DotUVEPaletteListTypes.ALL_CONTENT_TYPES
                    });

                    expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                        expect.objectContaining({
                            types: [
                                'CONTENT',
                                'WIDGET',
                                'FILEASSET',
                                'DOTASSET',
                                'PERSONA',
                                'VANITY_URL',
                                'KEY_VALUE',
                                'HTMLPAGE'
                            ]
                        })
                    );
                    expect(pageContentTypeService.getAllContentTypes).not.toHaveBeenCalledWith(
                        expect.objectContaining({
                            types: expect.arrayContaining(['FORM'])
                        })
                    );
                });

                it('should pass host parameter through to getAllContentTypes for page-agnostic types', () => {
                    store.getContentTypes({
                        host: 'demo.dotcms.com',
                        listType: DotUVEPaletteListTypes.ALL_HTMLPAGE
                    });

                    expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalledWith(
                        expect.objectContaining({
                            host: 'demo.dotcms.com',
                            types: ['HTMLPAGE'],
                            per_page: 30
                        })
                    );
                    expect(pageContentTypeService.get).not.toHaveBeenCalled();
                });
            });

            it('should pass allowedContentTypes to buildPaletteFavorite for FAVORITES list type', () => {
                (buildPaletteFavorite as unknown as Mock).mockClear();

                store.getContentTypes({
                    listType: DotUVEPaletteListTypes.FAVORITES,
                    allowedContentTypes: { blog: true, banner: true }
                });

                expect(buildPaletteFavorite).toHaveBeenCalledWith(
                    expect.objectContaining({
                        allowedContentTypes: { blog: true, banner: true }
                    })
                );
                expect(pageContentTypeService.get).not.toHaveBeenCalled();
                expect(pageContentTypeService.getAllContentTypes).not.toHaveBeenCalled();
            });
        });

        describe('getContentlets', () => {
            it('should fetch contentlets with correct ES params', () => {
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(dotESContentService.get).toHaveBeenCalledWith({
                    query: `+contentType:Blog +deleted:false +variant:(${DEFAULT_VARIANT_ID} OR ${DEFAULT_VARIANT_ID})`,
                    offset: '0',
                    itemsPerPage: 30,
                    lang: '1',
                    filter: '',
                    sortField: 'modDate',
                    sortOrder: 'DESC'
                });
            });

            it('should update store with contentlets response', () => {
                store.getContentlets({ selectedContentType: 'Blog' });

                expect(store.contentlets()).toEqual(mockContentlets);
                expectContentletsView();
                expectLoadedState();
            });

            it('should calculate correct offset for page 2', () => {
                store.getContentlets({ selectedContentType: 'Blog', page: 2 });

                expect(dotESContentService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        offset: '30'
                    })
                );
            });

            it('should include filter in ES params', () => {
                store.getContentlets({ selectedContentType: 'Blog', filter: 'test' });

                expect(dotESContentService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        filter: 'test'
                    })
                );
            });

            it('should use variantId in query when provided', () => {
                store.getContentlets({
                    selectedContentType: 'Blog',
                    variantId: 'christmas-variant'
                });

                expect(dotESContentService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        query: `+contentType:Blog +deleted:false +variant:(${DEFAULT_VARIANT_ID} OR christmas-variant)`
                    })
                );
            });

            it('should update language parameter', () => {
                store.getContentlets({ selectedContentType: 'Blog', language: 2 });

                expect(dotESContentService.get).toHaveBeenCalledWith(
                    expect.objectContaining({
                        lang: '2'
                    })
                );
            });

            it('should set status to EMPTY when no contentlets returned', () => {
                dotESContentService.get.mockReturnValueOnce(of(createMockESResponse([], 0)));

                store.getContentlets({ selectedContentType: 'Blog' });

                expectEmptyState();
            });

            it('should update pagination from ES response', () => {
                dotESContentService.get.mockReturnValueOnce(
                    of(createMockESResponse(mockContentlets, 100))
                );

                store.getContentlets({ selectedContentType: 'Blog', page: 2 });

                expect(store.pagination().currentPage).toBe(2);
                expect(store.pagination().totalEntries).toBe(100);
            });

            it('should preserve existing search params when not overridden', () => {
                store.getContentTypes({
                    host: 'demo.dotcms.com',
                    pagePathOrId: 'test-page',
                    language: 2
                });

                store.getContentlets({ selectedContentType: 'Blog' });

                const searchParams = store.searchParams();

                expect(searchParams.host).toBe('demo.dotcms.com');
                expect(searchParams.pagePathOrId).toBe('test-page');
                expect(searchParams.language).toBe(2);
                expect(searchParams.selectedContentType).toBe('Blog');
            });
        });
    });

    describe('Integration Tests', () => {
        it('should handle full workflow: content types -> contentlets -> back to content types', () => {
            // Start with content types
            store.getContentTypes();
            expectContentTypesView();

            // Navigate to contentlets
            store.getContentlets({ selectedContentType: 'Blog' });
            expectContentletsView();

            // Back to content types
            store.getContentTypes();
            expectContentTypesView();
        });

        it('should handle switching between list types', () => {
            store.getContentTypes({ listType: DotUVEPaletteListTypes.CONTENT });
            expect(pageContentTypeService.get).toHaveBeenCalled();

            store.getContentTypes({ listType: DotUVEPaletteListTypes.WIDGET });
            expect(pageContentTypeService.getAllContentTypes).toHaveBeenCalled();

            store.getContentTypes({ listType: DotUVEPaletteListTypes.FAVORITES });
            expect(store.$isFavoritesList()).toBe(true);
            expect(dotFavoriteContentTypeService.getAll).not.toHaveBeenCalled();
        });

        it('should handle pagination across multiple pages', () => {
            store.getContentTypes({ page: 1 });
            expect(store.pagination().currentPage).toBe(1);

            pageContentTypeService.get.mockReturnValue(
                of(
                    createMockContentTypesResponse(
                        mockContentTypes,
                        createMockPagination(2, 30, 100)
                    )
                )
            );

            store.getContentTypes({ page: 2 });
            expect(store.pagination().currentPage).toBe(2);

            pageContentTypeService.get.mockReturnValue(
                of(
                    createMockContentTypesResponse(
                        mockContentTypes,
                        createMockPagination(3, 30, 100)
                    )
                )
            );

            store.getContentTypes({ page: 3 });
            expect(store.pagination().currentPage).toBe(3);
        });

        it('should handle filter changes correctly', () => {
            store.getContentTypes({ filter: '' });
            expect(store.contenttypes()).toHaveLength(2);

            store.getContentTypes({ filter: 'Blog' });
            expect(store.searchParams().filter).toBe('Blog');
        });
    });

    describe('Error Handling', () => {
        let consoleErrorSpy: MockInstance<typeof console.error>;

        beforeEach(() => {
            consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(vi.fn());
        });

        afterEach(() => {
            consoleErrorSpy.mockRestore();
        });

        it('should set empty state and log error when fetching contenttypes fails', () => {
            const mockError = new Error('Failed to fetch content types');
            pageContentTypeService.get.mockReturnValue(throwError(() => mockError));

            store.getContentTypes();

            expect(store.contenttypes()).toEqual([]);
            expect(store.pagination()).toEqual(EMPTY_PAGINATION);
            expect(store.status()).toBe(DotPaletteListStatus.EMPTY);
            expect(consoleErrorSpy).toHaveBeenCalled();
            expect(consoleErrorSpy).toHaveBeenCalledWith(
                expect.stringContaining('[DotUVEPalette Store]: Error data fetching contenttypes')
            );
        });

        it('should set empty state and log error when fetching contentlets fails', () => {
            const mockError = new Error('Failed to fetch contentlets');
            dotESContentService.get.mockReturnValue(throwError(() => mockError));

            store.getContentlets({ selectedContentType: 'Blog' });

            expect(store.contentlets()).toEqual([]);
            expect(store.pagination()).toEqual(EMPTY_PAGINATION);
            expect(store.status()).toBe(DotPaletteListStatus.EMPTY);
            expect(consoleErrorSpy).toHaveBeenCalled();
            expect(consoleErrorSpy).toHaveBeenCalledWith(
                expect.stringContaining('[DotUVEPalette Store]: Error data fetching contentlets')
            );
        });
    });

    describe('Layout and sort state', () => {
        describe('setSort', () => {
            it('should update the sort', () => {
                expect(store.sort()).toEqual(DEFAULT_PALETTE_SORT);

                store.setSort({ orderby: 'usage', direction: 'DESC' });

                expect(store.sort()).toEqual({ orderby: 'usage', direction: 'DESC' });
            });

            it('should not fetch by itself', () => {
                store.setSort({ orderby: 'usage', direction: 'DESC' });

                expect(pageContentTypeService.get).not.toHaveBeenCalled();
                expect(pageContentTypeService.getAllContentTypes).not.toHaveBeenCalled();
            });
        });

        describe('setLayoutMode Method', () => {
            it('should update layoutMode state correctly', () => {
                store.setLayoutMode('list');
                expect(store.layoutMode()).toBe('list');

                store.setLayoutMode('grid');
                expect(store.layoutMode()).toBe('grid');
            });

            it('should affect computed $showListLayout', () => {
                store.setLayoutMode('grid');
                expect(store.$showListLayout()).toBe(false);

                store.setLayoutMode('list');
                expect(store.$showListLayout()).toBe(true);
            });
        });
    });
});

// Separate suite (own TestBed) so storage can be seeded before the store is created: the store
// reads its saved values when it is created.
describe('DotPaletteListStore — saved view, sort and favorites (DOT_STORAGE.uve.palette)', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPaletteListStore>>;

    const { layout, sort, favorites } = DOT_STORAGE.uve.palette;
    const savedFavorites = [mockContentTypes[0]];

    const createService = createServiceFactory({
        service: DotPaletteListStore,
        providers: [DotPaletteListStore],
        mocks: [DotPageContentTypeService, DotESContentService, DotFavoriteContentTypeService]
    });

    /** Creates the store and lets its storage effects run. */
    const createStore = () => {
        spectator = createService();
        spectator.flushEffects();

        return spectator.service;
    };

    beforeEach(() => {
        setDotStorageContext({ userId: null, loginAs: false });
        localStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
    });

    afterEach(() => {
        localStorage.clear();
    });

    it('should start from the saved view, sort and favorites', () => {
        dotStorage.set(layout, 'list');
        dotStorage.set(sort, { orderby: 'usage', direction: 'DESC' });
        dotStorage.set(favorites, savedFavorites);

        const store = createStore();

        expect(store.layoutMode()).toBe('list');
        expect(store.sort()).toEqual({ orderby: 'usage', direction: 'DESC' });
        expect(store.favorites()).toEqual(savedFavorites);
    });

    it('should save the view when it changes', () => {
        const store = createStore();

        store.setLayoutMode('list');
        spectator.flushEffects();

        expect(dotStorage.get(layout)).toBe('list');
        expect(localStorage.getItem('dotcms:u=u1:uve.palette.layout')).not.toBeNull();
    });

    it('should save the sort when it changes', () => {
        const store = createStore();

        store.setSort({ orderby: 'usage', direction: 'DESC' });
        spectator.flushEffects();

        expect(dotStorage.get(sort)).toEqual({ orderby: 'usage', direction: 'DESC' });
        expect(localStorage.getItem('dotcms:u=u1:uve.palette.sort')).not.toBeNull();
    });

    it('should follow favorites saved elsewhere, such as by the favorites service', () => {
        const store = createStore();

        dotStorage.set(favorites, savedFavorites);
        spectator.flushEffects();

        expect(store.favorites()).toEqual(savedFavorites);
    });

    it('should neither read nor write the old pre-change storage keys', () => {
        localStorage.setItem('dot-uve-palette-layout-mode', JSON.stringify('list'));
        localStorage.setItem(
            'dot-uve-palette-sort-options',
            JSON.stringify({ orderby: 'usage', direction: 'DESC' })
        );

        const store = createStore();

        expect(store.layoutMode()).toBe('grid');
        expect(store.sort()).toEqual(DEFAULT_PALETTE_SORT);

        store.setLayoutMode('grid');
        store.setSort({ orderby: 'name', direction: 'DESC' });
        spectator.flushEffects();

        expect(localStorage.getItem('dot-uve-palette-layout-mode')).toBe(JSON.stringify('list'));
        expect(localStorage.getItem('dot-uve-palette-sort-options')).toBe(
            JSON.stringify({ orderby: 'usage', direction: 'DESC' })
        );
    });
});

/**
 * Login As, end to end through the palette store and the real favorites service (spec User
 * Story 3, FR-008, SC-002): while an admin acts as someone else, every change is on screen only,
 * and the admin's saved palette is byte for byte what it was.
 */
describe('DotPaletteListStore — Login As leaves the admin saved palette untouched', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPaletteListStore>>;

    /** The admin's saved palette, as stored before Login As starts. */
    const ADMIN_KEYS = {
        'dotcms:u=admin:uve.palette.layout': JSON.stringify({ v: 1, at: 1, d: 'list' }),
        'dotcms:u=admin:uve.palette.sort': JSON.stringify({
            v: 1,
            at: 1,
            d: { orderby: 'usage', direction: 'DESC' }
        }),
        'dotcms:u=admin:uve.palette.favorites': JSON.stringify({
            v: 1,
            at: 1,
            d: [mockContentTypes[0]]
        })
    };

    const createService = createServiceFactory({
        service: DotPaletteListStore,
        providers: [DotPaletteListStore],
        mocks: [DotPageContentTypeService, DotESContentService]
    });

    beforeEach(() => {
        setDotStorageContext({ userId: null, loginAs: false });
        localStorage.clear();

        for (const [key, value] of Object.entries(ADMIN_KEYS)) {
            localStorage.setItem(key, value);
        }

        setDotStorageContext({ userId: 'admin', loginAs: true });
        spectator = createService();
        spectator.flushEffects();
    });

    afterEach(() => {
        localStorage.clear();
    });

    /** Every stored key and its exact text. */
    const storedKeys = (): Record<string, string | null> =>
        Object.fromEntries(
            Array.from({ length: localStorage.length }, (_, index) => localStorage.key(index))
                .filter((key): key is string => key !== null)
                .map((key) => [key, localStorage.getItem(key)])
        );

    it('shows the admin saved palette when Login As starts', () => {
        const store = spectator.service;

        expect(store.layoutMode()).toBe('list');
        expect(store.sort()).toEqual({ orderby: 'usage', direction: 'DESC' });
        expect(store.favorites()).toEqual([mockContentTypes[0]]);
    });

    it('changes favorites, sort and view on screen only, and stores nothing', () => {
        const store = spectator.service;
        const favoritesService = spectator.inject(DotFavoriteContentTypeService);

        store.addFavorite(mockContentTypes[1]);
        store.removeFavorite(mockContentTypes[0].id);
        favoritesService.add(mockContentTypes[0]);
        store.setSort({ orderby: 'name', direction: 'ASC' });
        store.setLayoutMode('grid');
        spectator.flushEffects();

        expect(store.favorites()).toEqual([mockContentTypes[1], mockContentTypes[0]]);
        expect(store.sort()).toEqual({ orderby: 'name', direction: 'ASC' });
        expect(store.layoutMode()).toBe('grid');
        expect(storedKeys()).toEqual(ADMIN_KEYS);
    });

    it('shows the admin saved palette again when Login As ends', () => {
        const store = spectator.service;

        store.addFavorite(mockContentTypes[1]);
        store.setSort({ orderby: 'name', direction: 'ASC' });
        store.setLayoutMode('grid');
        spectator.flushEffects();

        setDotStorageContext({ userId: 'admin', loginAs: false });
        spectator.flushEffects();

        expect(store.layoutMode()).toBe('list');
        expect(store.sort()).toEqual({ orderby: 'usage', direction: 'DESC' });
        expect(store.favorites()).toEqual([mockContentTypes[0]]);
        expect(storedKeys()).toEqual(ADMIN_KEYS);
    });
});
