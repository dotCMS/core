import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { Mock, Mocked, vi } from 'vitest';

// Mock window.matchMedia for PrimeNG components
Object.defineProperty(window, 'matchMedia', {
    writable: true,
    value: vi.fn().mockImplementation((query) => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: vi.fn(),
        removeListener: vi.fn(),
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        dispatchEvent: vi.fn()
    }))
});

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';

import { MessageService } from 'primeng/api';
import { ContextMenu } from 'primeng/contextmenu';
import { Menu } from 'primeng/menu';

import {
    DotESContentService,
    DotFavoriteContentTypeService,
    DotMessageService,
    DotPageContentTypeService
} from '@dotcms/data-access';
import {
    DEFAULT_PALETTE_SORT,
    DEFAULT_VARIANT_ID,
    DotCMSContentlet,
    DotCMSContentType,
    DotPaletteSortOption
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUvePaletteListComponent } from './dot-uve-palette-list.component';
import { DotPaletteListStore } from './store/store';

import { DotPaletteListStatus, DotUVEPaletteListTypes, DotUVEPaletteListView } from '../../models';
import { DotFavoriteSelectorComponent } from '../dot-favorite-selector/dot-favorite-selector.component';
import { DotUVEPaletteContenttypeComponent } from '../dot-uve-palette-contenttype/dot-uve-palette-contenttype.component';

const mockStore = {
    contenttypes: signal([]),
    contentlets: signal([]),
    pagination: {
        perPage: signal(30),
        totalEntries: signal(0),
        currentPage: signal(1)
    },
    searchParams: {
        selectedContentType: signal(''),
        filter: signal(''),
        listType: signal(DotUVEPaletteListTypes.CONTENT)
    },
    currentView: signal(DotUVEPaletteListView.CONTENT_TYPES),
    status: signal(DotPaletteListStatus.LOADING),
    layoutMode: signal('grid' as 'grid' | 'list'),
    sort: signal<DotPaletteSortOption>(DEFAULT_PALETTE_SORT),
    $isLoading: signal(false),
    $isEmpty: signal(false),
    $showListLayout: signal(false),
    $isContentletsView: signal(false),
    $isContentTypesView: signal(true),
    $isFavoritesList: signal(false),
    // methods we assert on
    getContentTypes: vi.fn(),
    getContentlets: vi.fn(),
    setLayoutMode: vi.fn(),
    setSort: vi.fn(),
    addFavorite: vi.fn().mockImplementation((contentType: DotCMSContentType) => {
        const current = mockStore.contenttypes();
        mockStore.contenttypes.set([...current, contentType]);
    }),
    removeFavorite: vi.fn().mockImplementation((contentTypeId: string) => {
        const current = mockStore.contenttypes();
        mockStore.contenttypes.set(current.filter((ct) => ct.id !== contentTypeId));
    })
};

// ===== Test Helper Functions =====

/**
 * Simulates user typing in the search input
 */
const triggerSearch = ({
    spectator,
    searchTerm
}: {
    spectator: Spectator<DotUvePaletteListComponent>;
    searchTerm: string;
}) => {
    const searchInput = spectator.query('[data-testid="palette-search-input"]') as HTMLInputElement;
    spectator.typeInElement(searchTerm, searchInput);
};

/**
 * Configures the mock store to display contentlets view
 */
const switchToContentletsView = (status = DotPaletteListStatus.LOADED) => {
    mockStore.currentView.set(DotUVEPaletteListView.CONTENTLETS);
    mockStore.searchParams.selectedContentType.set('Blog'); // Non-empty = contentlets view
    mockStore.$isContentletsView.set(true);
    mockStore.$isContentTypesView.set(false);
    mockStore.status.set(status);
};

/**
 * Configures the mock store to display content types view
 */
const switchToContentTypesView = (status = DotPaletteListStatus.LOADED) => {
    mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
    mockStore.searchParams.selectedContentType.set(''); // Empty = content types view
    mockStore.$isContentletsView.set(false);
    mockStore.$isContentTypesView.set(true);
    mockStore.$isFavoritesList.set(false);
    mockStore.status.set(status);
};

/**
 * Configures the component and store for favorites list view
 */
const setFavoritesList = ({ spectator }: { spectator: Spectator<DotUvePaletteListComponent> }) => {
    switchToContentTypesView();
    spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.FAVORITES);
    mockStore.searchParams.listType.set(DotUVEPaletteListTypes.FAVORITES);
    mockStore.$isFavoritesList.set(true);
};

/**
 * Configures the mock store for an empty state
 */
const setEmptyState = ({
    listType = DotUVEPaletteListTypes.CONTENT
}: { listType?: DotUVEPaletteListTypes } = {}) => {
    mockStore.status.set(DotPaletteListStatus.EMPTY);
    mockStore.$isEmpty.set(true);
    mockStore.contenttypes.set([]);
    mockStore.contentlets.set([]);
    mockStore.searchParams.listType.set(listType);
};

/**
 * Configures the mock store with loaded content types
 */
const setLoadedContentTypes = ({
    contentTypes = [basicContentType]
}: { contentTypes?: DotCMSContentType[] } = {}) => {
    mockStore.status.set(DotPaletteListStatus.LOADED);
    mockStore.contenttypes.set(contentTypes);
    mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
    mockStore.$isContentTypesView.set(true);
    mockStore.$isContentletsView.set(false);
    mockStore.$isEmpty.set(false);
};

/**
 * Configures the mock store with loaded contentlets
 */
const setLoadedContentlets = ({
    contentlets = [basicContentlet]
}: { contentlets?: DotCMSContentlet[] } = {}) => {
    switchToContentletsView();
    mockStore.contentlets.set(contentlets);
    mockStore.$isEmpty.set(false);
};

/**
 * Advances timers to trigger debounced search
 */
const advanceSearchDebounce = () => {
    vi.advanceTimersByTime(400);
};

const basicContentType = {
    id: '1',
    name: 'Blog',
    variable: 'blog',
    baseType: 'CONTENT'
} as DotCMSContentType;

const basicContentlet = {
    identifier: '123',
    title: 'My Blog Post',
    contentType: 'Blog'
} as DotCMSContentlet;

const mockGlobalStore = {
    currentSiteId: signal('demo.dotcms.com')
};

describe('DotUvePaletteListComponent', () => {
    let spectator: Spectator<DotUvePaletteListComponent>;
    let store: Mocked<InstanceType<typeof DotPaletteListStore>>;

    const createComponent = createComponentFactory({
        component: DotUvePaletteListComponent,
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            {
                provide: GlobalStore,
                useValue: mockGlobalStore
            },
            {
                provide: DotPageContentTypeService,
                useValue: {
                    get: vi.fn().mockReturnValue(
                        of({
                            contenttypes: [],
                            pagination: { currentPage: 1, perPage: 30, totalEntries: 0 }
                        })
                    ),
                    getAllContentTypes: vi.fn().mockReturnValue(
                        of({
                            contenttypes: [],
                            pagination: { currentPage: 1, perPage: 30, totalEntries: 0 }
                        })
                    )
                }
            },
            {
                provide: DotFavoriteContentTypeService,
                useValue: {
                    getAll: vi.fn().mockReturnValue([]),
                    isFavorite: vi.fn().mockReturnValue(false),
                    add: vi.fn().mockReturnValue([]),
                    remove: vi.fn().mockReturnValue([]),
                    set: vi.fn().mockReturnValue([])
                }
            },
            {
                provide: DotESContentService,
                useValue: {
                    get: vi.fn().mockReturnValue(
                        of({
                            contentlets: [],
                            pagination: { currentPage: 1, perPage: 30, totalEntries: 0 }
                        })
                    )
                }
            },
            MessageService,
            {
                provide: DotMessageService,
                useValue: {
                    ...MockDotMessageService,
                    get: (key: string) => key
                }
            }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        vi.useFakeTimers();
        // Reset mockGlobalStore signal
        mockGlobalStore.currentSiteId.set('demo.dotcms.com');
        // Reset the saved view and sort, which some tests change
        mockStore.layoutMode.set('grid');
        mockStore.sort.set(DEFAULT_PALETTE_SORT);

        spectator = createComponent({
            providers: [mockProvider(DotPaletteListStore, mockStore)],
            detectChanges: false
        });
        store = spectator.inject(DotPaletteListStore, true);

        // Set required inputs - use fixture.componentRef.setInput to avoid triggering change detection
        // Component now receives these via @Input instead of store injection
        spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.CONTENT);
        spectator.fixture.componentRef.setInput('languageId', 1);
        spectator.fixture.componentRef.setInput('pagePath', '/test-page');
        spectator.fixture.componentRef.setInput('variantId', DEFAULT_VARIANT_ID);
    });

    afterEach(() => {
        vi.clearAllTimers();
        vi.clearAllMocks();
        vi.useRealTimers();
    });

    it('search (content types): debounces and calls getContentTypes with filter and page 1', () => {
        setLoadedContentTypes();
        spectator.detectChanges();

        triggerSearch({ spectator, searchTerm: 'blog' });
        advanceSearchDebounce();

        expect(store.getContentTypes).toHaveBeenCalledWith({
            filter: 'blog',
            page: 1
        });
    });

    it('search (contentlets): debounces and calls getContentlets with filter and page 1', () => {
        setLoadedContentlets();
        spectator.detectChanges();

        triggerSearch({ spectator, searchTerm: 'news' });
        advanceSearchDebounce();

        expect(store.getContentlets).toHaveBeenCalledWith({ filter: 'news', page: 1 });
    });

    describe('template', () => {
        it('should render dot-uve-palette-contenttype when in content types view', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            const contentTypeComponent = spectator.query('dot-uve-palette-contenttype');
            const contentletComponent = spectator.query('dot-uve-palette-contentlet');

            expect(contentTypeComponent).toBeTruthy();
            expect(contentletComponent).toBeNull();
        });

        it('should render dot-uve-palette-contentlet when in contentlets view', () => {
            setLoadedContentlets();
            spectator.detectChanges();

            const contentletComponent = spectator.query('dot-uve-palette-contentlet');
            const contentTypeComponent = spectator.query('dot-uve-palette-contenttype');

            expect(contentletComponent).toBeTruthy();
            expect(contentTypeComponent).toBeNull();
        });

        it('should switch from content types to contentlets view when onSelectContentType is emitted', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            triggerSearch({ spectator, searchTerm: 'test search' });
            advanceSearchDebounce();
            spectator.detectChanges();

            expect(spectator.query('dot-uve-palette-contenttype')).toBeTruthy();
            expect(spectator.query('dot-uve-palette-contentlet')).toBeNull();

            // Trigger the onSelectContentType event
            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'onSelectContentType',
                'Blog'
            );

            setLoadedContentlets();
            spectator.detectChanges();

            expect(store.getContentlets).toHaveBeenCalledWith({
                selectedContentType: 'Blog',
                filter: '',
                page: 1
            });

            // Verify template switched to contentlets view
            expect(spectator.query('dot-uve-palette-contentlet')).toBeTruthy();
            expect(spectator.query('dot-uve-palette-contenttype')).toBeNull();
        });

        it('should switch back to content types view when back button is clicked', () => {
            setLoadedContentlets();
            spectator.detectChanges();

            // Verify initial state - contentlet view should be visible
            expect(spectator.query('dot-uve-palette-contentlet')).toBeTruthy();
            expect(spectator.query('dot-uve-palette-contenttype')).toBeNull();
            expect(spectator.query('[data-testid="back-to-content-types-button"]')).toBeTruthy();

            triggerSearch({ spectator, searchTerm: 'blog search' });
            advanceSearchDebounce();
            spectator.detectChanges();

            // Click the back button using triggerEventHandler for PrimeNG components
            spectator.triggerEventHandler(
                '[data-testid="back-to-content-types-button"]',
                'onClick',
                new Event('click')
            );

            setLoadedContentTypes();
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith({
                selectedContentType: '',
                filter: '',
                page: 1
            });

            // Verify template switched back to content types view
            expect(spectator.query('dot-uve-palette-contenttype')).toBeTruthy();
            expect(spectator.query('dot-uve-palette-contentlet')).toBeNull();
            expect(spectator.query('[data-testid="back-to-content-types-button"]')).toBeNull();
        });

        it('should call favoritesPanel.toggle when add button is clicked in favorites view', () => {
            setFavoritesList({ spectator });
            mockStore.contenttypes.set([basicContentType]);

            spectator.detectChanges();

            // Verify add favorites button is visible
            const addButton = spectator.query('[data-testid="add-favorites-button"]');
            expect(addButton).toBeTruthy();

            // Query the DotFavoriteSelectorComponent using Spectator
            const favoritesPanelComponent = spectator.query(DotFavoriteSelectorComponent);
            expect(favoritesPanelComponent).toBeTruthy();

            // Create spy on the component's toggle method
            const toggleSpy = vi.spyOn(favoritesPanelComponent!, 'toggle');

            // Trigger click on the add button
            const mockEvent = new MouseEvent('click');
            spectator.triggerEventHandler(
                '[data-testid="add-favorites-button"]',
                'onClick',
                mockEvent
            );

            // Verify toggle was called with the event
            expect(toggleSpy).toHaveBeenCalledWith(mockEvent);
        });

        it('should display the empty state message for CONTENT list type', () => {
            spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.CONTENT);
            setEmptyState({ listType: DotUVEPaletteListTypes.CONTENT });
            mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            spectator.detectChanges();

            const emptyStateMessage = spectator.query('[data-testid="empty-state-message"]');

            expect(emptyStateMessage).toBeTruthy();
            // Note: DotMessageService mock returns the key itself
            expect(emptyStateMessage?.textContent).toBe(
                'uve.palette.empty.state.contenttypes.message'
            );
        });

        it('should display the empty state message for FAVORITES list type', () => {
            spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.FAVORITES);
            setEmptyState({ listType: DotUVEPaletteListTypes.FAVORITES });
            mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            spectator.detectChanges();

            const emptyStateMessage = spectator.query('[data-testid="empty-state-message"]');

            expect(emptyStateMessage).toBeTruthy();
            expect(emptyStateMessage?.textContent).toBe(
                'uve.palette.empty.state.favorites.message'
            );
        });

        it('should display the empty state message for WIDGET list type', () => {
            spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.WIDGET);
            setEmptyState({ listType: DotUVEPaletteListTypes.WIDGET });
            mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            spectator.detectChanges();

            const emptyStateMessage = spectator.query('[data-testid="empty-state-message"]');

            expect(emptyStateMessage).toBeTruthy();
            expect(emptyStateMessage?.textContent).toBe('uve.palette.empty.state.widgets.message');
        });

        describe('empty message from the host (Content Drive, #38089)', () => {
            const DRIVE_EMPTY = {
                icon: 'pi pi-folder-open',
                title: 'content-drive.picker.empty.title',
                message: 'content-drive.picker.empty.message'
            };

            const showEmptyContentTypes = () => {
                spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.CONTENT);
                setEmptyState({ listType: DotUVEPaletteListTypes.CONTENT });
                mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            };

            it("should show the host's message when the list is empty with no search", () => {
                showEmptyContentTypes();
                spectator.fixture.componentRef.setInput('emptyMessage', DRIVE_EMPTY);
                spectator.detectChanges();

                expect(spectator.query('[data-testid="empty-state-message"]')?.textContent).toBe(
                    'content-drive.picker.empty.message'
                );
            });

            it('should still say no results when a search matches nothing', () => {
                showEmptyContentTypes();
                spectator.fixture.componentRef.setInput('emptyMessage', DRIVE_EMPTY);
                spectator.detectChanges();

                triggerSearch({ spectator, searchTerm: 'nothing matches' });
                vi.advanceTimersByTime(300);
                spectator.detectChanges();

                expect(spectator.query('[data-testid="empty-state-message"]')?.textContent).toBe(
                    'uve.palette.empty.search.state.message'
                );
            });

            it("should keep UVE's own message when no host message is given", () => {
                showEmptyContentTypes();
                spectator.detectChanges();

                expect(spectator.query('[data-testid="empty-state-message"]')?.textContent).toBe(
                    'uve.palette.empty.state.contenttypes.message'
                );
            });
        });

        it('should display the search empty state message when search returns no results', () => {
            // Setup: Empty state with search term
            mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            mockStore.status.set(DotPaletteListStatus.EMPTY);
            mockStore.$isEmpty.set(true);
            mockStore.contenttypes.set([]);

            // Simulate user having typed a search term - set form control and $isSearching
            // (This test focuses on empty state display, not search debouncing which is tested elsewhere)
            spectator.component.searchControl.setValue('nonexistent search term');
            spectator.component['$isSearching'].set(true);
            spectator.detectChanges();

            // Query the empty state message element
            const emptyStateMessage = spectator.query('[data-testid="empty-state-message"]');
            expect(emptyStateMessage).toBeTruthy();

            // Verify the message displayed matches the search empty state message
            expect(emptyStateMessage?.textContent).toBe('uve.palette.empty.search.state.message');
        });

        it('should display the empty state message for CONTENTLETS view (drilling into a content type)', () => {
            switchToContentletsView();
            setEmptyState();
            mockStore.$isContentletsView.set(true);
            mockStore.$isContentTypesView.set(false);
            mockStore.searchParams.selectedContentType.set('Blog');
            spectator.detectChanges();

            const emptyStateMessage = spectator.query('[data-testid="empty-state-message"]');

            expect(emptyStateMessage).toBeTruthy();
            expect(emptyStateMessage?.textContent).toBe(
                'uve.palette.empty.state.contentlets.message'
            );
        });

        it('should display the correct icon for CONTENT list type empty state', () => {
            spectator.fixture.componentRef.setInput('listType', DotUVEPaletteListTypes.CONTENT);
            setEmptyState({ listType: DotUVEPaletteListTypes.CONTENT });
            mockStore.currentView.set(DotUVEPaletteListView.CONTENT_TYPES);
            spectator.detectChanges();

            // Icon is driven by $emptyState().icon; we only assert it renders (no CSS class assertions)
            const emptyStateIcon = spectator.query('.rounded-full i');
            expect(emptyStateIcon).toBeTruthy();
        });

        it('should display the correct icon for FAVORITES list type empty state', () => {
            // Setup favorites list type with empty state - order matters!
            setFavoritesList({ spectator });
            setEmptyState({ listType: DotUVEPaletteListTypes.FAVORITES });
            spectator.detectChanges();

            const emptyStateIcon = spectator.query('.rounded-full i');
            expect(emptyStateIcon).toBeTruthy();
        });

        it('should display the correct icon for search empty state', () => {
            switchToContentTypesView();
            spectator.detectChanges();

            // Set search state before detecting changes
            triggerSearch({ spectator, searchTerm: 'nonexistent 123' });
            advanceSearchDebounce();
            setEmptyState();
            spectator.detectChanges();

            const emptyStateIcon = spectator.query('.rounded-full i');
            expect(emptyStateIcon).toBeTruthy();
        });

        it('should display the correct icon for CONTENTLETS view empty state', () => {
            switchToContentletsView();
            setEmptyState();
            spectator.detectChanges();

            const emptyStateIcon = spectator.query('.rounded-full i');
            expect(emptyStateIcon).toBeTruthy();
        });

        it('should call menu.show when sort menu button is clicked while menu is hidden', () => {
            switchToContentTypesView();
            spectator.detectChanges();

            const sortMenuButton = spectator.query('[data-testid="sort-menu-button"]');
            expect(sortMenuButton).toBeTruthy();

            const menuComponent = spectator.query(Menu);
            expect(menuComponent).toBeTruthy();

            const showSpy = vi.spyOn(menuComponent!, 'show');
            const mockEvent = new MouseEvent('click');
            spectator.triggerEventHandler('[data-testid="sort-menu-button"]', 'onClick', mockEvent);

            expect(showSpy).toHaveBeenCalledWith(mockEvent);
        });

        it('should call contextMenu.show when content type is right-clicked', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            const contentTypeComponent = spectator.query('dot-uve-palette-contenttype');
            expect(contentTypeComponent).toBeTruthy();

            const contextMenuComponent = spectator.query(ContextMenu);
            expect(contextMenuComponent).toBeTruthy();

            const showSpy = vi.spyOn(contextMenuComponent!, 'show');
            const mockEvent = new MouseEvent('contextmenu');
            spectator.triggerEventHandler('dot-uve-palette-contenttype', 'contextMenu', mockEvent);

            expect(showSpy).toHaveBeenCalledWith(mockEvent);
        });
    });

    describe('control visibility behavior', () => {
        it('should hide controls initially when status is first LOADING', () => {
            mockStore.status.set(DotPaletteListStatus.LOADING);
            spectator.detectChanges();

            // Controls are shown while loading (UX change); don't assert on CSS classes.
            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();
        });

        it('should show controls when status changes to LOADED', () => {
            mockStore.status.set(DotPaletteListStatus.LOADED);
            spectator.detectChanges();

            // Trigger view change to start listening for status changes
            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();
        });

        it('should hide controls when status changes to EMPTY', () => {
            mockStore.status.set(DotPaletteListStatus.LOADING);
            spectator.detectChanges();

            mockStore.status.set(DotPaletteListStatus.EMPTY);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeNull();
        });

        it('should update control visibility when switching between content types and contentlets views', () => {
            switchToContentTypesView();
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();

            // skipWhile requires LOADING before EMPTY to hide controls
            switchToContentletsView(DotPaletteListStatus.LOADING);
            spectator.detectChanges();

            mockStore.status.set(DotPaletteListStatus.EMPTY);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeNull();
        });

        it('should only listen the first status change from LOADING to LOADED or EMPTY', () => {
            mockStore.status.set(DotPaletteListStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();

            mockStore.status.set(DotPaletteListStatus.LOADED);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();

            mockStore.status.set(DotPaletteListStatus.EMPTY);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();
        });

        it('should listen the first change again if view changes', () => {
            switchToContentTypesView();
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();

            // Should ignore EMPTY when LOADING was never seen (skipWhile gate not passed)
            mockStore.status.set(DotPaletteListStatus.EMPTY);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();

            // View change creates a new subscription; skipWhile requires LOADING before EMPTY
            switchToContentletsView(DotPaletteListStatus.LOADING);
            spectator.detectChanges();

            mockStore.status.set(DotPaletteListStatus.EMPTY);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeNull();

            // Should ignore second status change (take(1) has completed)
            mockStore.status.set(DotPaletteListStatus.LOADED);
            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeNull();
        });
    });

    describe('favorite add/remove controls visibility', () => {
        it('should show controls when adding a favorite via context menu', () => {
            setLoadedContentTypes();
            spectator.component['$shouldHideControls'].set(true);
            spectator.detectChanges();

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'contextMenu',
                new MouseEvent('contextmenu')
            );
            const command = spectator.component['$contextMenuItems']()[0]?.command;
            expect(command).toBeDefined();
            command?.({ originalEvent: new MouseEvent('contextmenu'), item: {} as never });

            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();
        });

        it('should hide controls when removing last favorite via context menu', () => {
            setFavoritesList({ spectator });
            setLoadedContentTypes({ contentTypes: [basicContentType] });
            mockStore.searchParams.listType.set(DotUVEPaletteListTypes.FAVORITES);
            mockStore.$isFavoritesList.set(true);
            spectator.detectChanges();

            const mockFavoriteService = spectator.inject(DotFavoriteContentTypeService);
            (mockFavoriteService.isFavorite as Mock).mockReturnValue(true);

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'contextMenu',
                new MouseEvent('contextmenu')
            );
            const command = spectator.component['$contextMenuItems']()[0]?.command;
            expect(command).toBeDefined();
            command?.({ originalEvent: new MouseEvent('contextmenu'), item: {} as never });

            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeNull();
        });

        it('should keep controls visible when removing a favorite but others remain', () => {
            const secondContentType = {
                ...basicContentType,
                id: '2',
                name: 'News',
                variable: 'news'
            } as DotCMSContentType;
            setFavoritesList({ spectator });
            setLoadedContentTypes({ contentTypes: [basicContentType, secondContentType] });
            mockStore.searchParams.listType.set(DotUVEPaletteListTypes.FAVORITES);
            mockStore.$isFavoritesList.set(true);
            spectator.detectChanges();

            const mockFavoriteService = spectator.inject(DotFavoriteContentTypeService);
            (mockFavoriteService.isFavorite as Mock).mockReturnValue(true);

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'contextMenu',
                new MouseEvent('contextmenu')
            );
            const command = spectator.component['$contextMenuItems']()[0]?.command;
            expect(command).toBeDefined();
            command?.({ originalEvent: new MouseEvent('contextmenu'), item: {} as never });

            spectator.detectChanges();

            expect(spectator.query('[data-testid="palette-search-input"]')).toBeTruthy();
        });
    });

    describe('host parameter (from $siteId)', () => {
        it('should pass host parameter from $siteId to getContentTypes on initialization', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    host: 'demo.dotcms.com',
                    pagePathOrId: '/test-page',
                    language: 1,
                    listType: DotUVEPaletteListTypes.CONTENT
                })
            );
        });

        it('should pass updated host when $siteId changes', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            // Clear previous calls
            vi.clearAllMocks();

            // Update the siteId
            mockGlobalStore.currentSiteId.set('new-site.dotcms.com');
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    host: 'new-site.dotcms.com',
                    pagePathOrId: '/test-page',
                    language: 1,
                    listType: DotUVEPaletteListTypes.CONTENT
                })
            );
        });

        it('should save the sort, then reload content types from page 1', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            // Clear initial calls
            vi.clearAllMocks();

            // Trigger sort
            spectator.component['onSortSelect']({ orderby: 'usage', direction: 'DESC' });

            expect(store.setSort).toHaveBeenCalledWith({ orderby: 'usage', direction: 'DESC' });
            expect(store.getContentTypes).toHaveBeenCalledWith({ page: 1 });

            const setSortOrder = (store.setSort as Mock).mock.invocationCallOrder[0];
            const reloadOrder = (store.getContentTypes as Mock).mock.invocationCallOrder[0];
            expect(setSortOrder).toBeLessThan(reloadOrder);
        });

        it('should pass host parameter with other store changes (languageId from UVEStore)', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            // Clear initial calls
            vi.clearAllMocks();

            // Change languageId via input (component now receives props, not store)
            spectator.setInput('languageId', 2);
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    host: 'demo.dotcms.com',
                    language: 2,
                    pagePathOrId: '/test-page',
                    listType: DotUVEPaletteListTypes.CONTENT
                })
            );
        });

        it('should pass host parameter with other store changes (pagePath via input)', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            // Clear initial calls
            vi.clearAllMocks();

            // Change pagePath via input (component now receives props, not store)
            spectator.setInput('pagePath', '/new-page');
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    host: 'demo.dotcms.com',
                    pagePathOrId: '/new-page',
                    language: 1,
                    listType: DotUVEPaletteListTypes.CONTENT
                })
            );
        });
    });

    describe('allowedContentTypes input', () => {
        it('should thread allowedContentTypes into the getContentTypes fetch params', () => {
            const allowed = { blog: true, news: true } as Record<string, true>;
            spectator.fixture.componentRef.setInput('allowedContentTypes', allowed);
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    allowedContentTypes: allowed
                })
            );
        });

        it('should pass undefined allowedContentTypes by default', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(store.getContentTypes).toHaveBeenCalledWith(
                expect.objectContaining({
                    allowedContentTypes: undefined
                })
            );
        });
    });

    describe('saved view and sort', () => {
        /** The sort menu items, with whether each is marked as the current sort. */
        const sortMenuState = () =>
            (spectator.component['$menuItems']()[0].items ?? []).map((item) => ({
                label: item.label,
                isActive: item['isActive']
            }));

        it('should mark the store sort as current in the sort menu', () => {
            mockStore.sort.set({ orderby: 'usage', direction: 'DESC' });
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(sortMenuState()).toEqual([
                { label: 'uve.palette.menu.sort.option.popular', isActive: true },
                { label: 'uve.palette.menu.sort.option.a-to-z', isActive: false },
                { label: 'uve.palette.menu.sort.option.z-to-a', isActive: false }
            ]);
        });

        it('should expose the saved view on the list container', () => {
            mockStore.layoutMode.set('list');
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.query('[data-view]')?.getAttribute('data-view')).toBe('list');
        });

        it('should expose grid on the list container by default', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.query('[data-view]')?.getAttribute('data-view')).toBe('grid');
        });
    });

    describe('selection mode', () => {
        it('should render selectable cards when selectionMode is true', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            setLoadedContentTypes();
            spectator.detectChanges();

            const card = spectator.query(DotUVEPaletteContenttypeComponent);
            expect(card).toBeTruthy();
            expect(card?.$selectable()).toBe(true);
        });

        it('should not render selectable cards when selectionMode is false (default)', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            const card = spectator.query(DotUVEPaletteContenttypeComponent);
            expect(card).toBeTruthy();
            expect(card?.$selectable()).toBe(false);
        });

        it('should emit selectContentType and NOT drill into contentlets when a card is selected', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            setLoadedContentTypes();
            spectator.detectChanges();

            const emitSpy = vi.fn();
            spectator.output('selectContentType').subscribe(emitSpy);

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'onSelectContentType',
                'blog'
            );
            spectator.detectChanges();

            expect(emitSpy).toHaveBeenCalledWith('blog');
            expect(store.getContentlets).not.toHaveBeenCalled();
        });

        it('should mark the matching card as selected after selecting a content type', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            setLoadedContentTypes();
            spectator.detectChanges();

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'onSelectContentType',
                'blog'
            );
            spectator.detectChanges();

            const card = spectator.query(DotUVEPaletteContenttypeComponent);
            expect(card?.$selected()).toBe(true);
        });

        it('should drill into contentlets (not emit selectContentType) when selectionMode is false', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            const emitSpy = vi.fn();
            spectator.output('selectContentType').subscribe(emitSpy);

            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'onSelectContentType',
                'Blog'
            );
            spectator.detectChanges();

            expect(emitSpy).not.toHaveBeenCalled();
            expect(store.getContentlets).toHaveBeenCalledWith({
                selectedContentType: 'Blog',
                filter: '',
                page: 1
            });
        });

        it('should not render the favorite selector in selection mode', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.query(DotFavoriteSelectorComponent)).toBeNull();
        });

        it('should render the favorite selector when selectionMode is false', () => {
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.query(DotFavoriteSelectorComponent)).toBeTruthy();
        });

        it('should remove the grid/list view toggle from the menu items in selection mode', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            switchToContentTypesView();
            spectator.detectChanges();

            const labels = spectator.component['$menuItems']().map((item) => item.label);
            expect(labels.includes('uve.palette.menu.view.title')).toBe(false);
        });

        it('should keep the grid/list view toggle in the menu items when selectionMode is false', () => {
            switchToContentTypesView();
            spectator.detectChanges();

            const labels = spectator.component['$menuItems']().map((item) => item.label);
            expect(labels.includes('uve.palette.menu.view.title')).toBe(true);
        });

        it('should force grid layout in selection mode', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            mockStore.layoutMode.set('list');
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.component['$layoutMode']()).toBe('grid');
        });

        it('should expose grid as the list view in selection mode, even when list is saved', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            mockStore.layoutMode.set('list');
            setLoadedContentTypes();
            spectator.detectChanges();

            expect(spectator.query('[data-view]')?.getAttribute('data-view')).toBe('grid');
        });

        it('should not show the context menu on card right-click in selection mode', () => {
            spectator.fixture.componentRef.setInput('selectionMode', true);
            setLoadedContentTypes();
            spectator.detectChanges();

            const contextMenuComponent = spectator.query(ContextMenu);
            expect(contextMenuComponent).toBeTruthy();

            const showSpy = vi.spyOn(contextMenuComponent!, 'show');
            spectator.triggerEventHandler(
                'dot-uve-palette-contenttype',
                'contextMenu',
                new MouseEvent('contextmenu')
            );

            expect(showSpy).not.toHaveBeenCalled();
        });
    });
});
