import { patchState } from '@ngrx/signals';
import { unprotected } from '@ngrx/signals/testing';
import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { Subject, of } from 'rxjs';
import { Mock, vi } from 'vitest';

import { Clipboard } from '@angular/cdk/clipboard';
import { fakeAsync, tick } from '@angular/core/testing';
import { By } from '@angular/platform-browser';

import { Popover } from 'primeng/popover';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus, TreeNodeItem, DotPagination } from '@dotcms/dotcms-models';
import { DotBrowsingService } from '@dotcms/ui';

import { DotHostFolderFieldComponent } from './host-folder-field.component';

import { TREE_SELECT_MOCK, TREE_SELECT_SITES_MOCK } from '../../../../utils/mocks';
import {
    HostFolderFiledStore,
    SITE_PAGE_LIMIT,
    SITE_SEARCH_THRESHOLD
} from '../../store/host-folder-field.store';
import { MessageServiceMock } from '../../utils/mocks';

describe('DotHostFolderFieldComponent', () => {
    let spectator: Spectator<DotHostFolderFieldComponent>;
    let service: SpyObject<DotBrowsingService>;
    let clipboard: SpyObject<Clipboard>;
    let store: InstanceType<typeof HostFolderFiledStore>;

    const createSitesPageResponse = (sites: TreeNodeItem[], totalEntries?: number) => ({
        sites,
        pagination: {
            currentPage: 1,
            perPage: SITE_PAGE_LIMIT,
            totalEntries: totalEntries ?? sites.length
        }
    });

    const mockSitesPage = (sites: TreeNodeItem[], totalEntries?: number) => {
        service.getSitesPage.mockReturnValue(of(createSitesPageResponse(sites, totalEntries)));
    };

    const createComponent = createComponentFactory({
        component: DotHostFolderFieldComponent,
        providers: [
            HostFolderFiledStore,
            mockProvider(DotHttpErrorManagerService, {
                handle: vi.fn()
            }),
            mockProvider(DotBrowsingService, {
                getSitesPage: vi.fn(() => of(createSitesPageResponse(TREE_SELECT_SITES_MOCK))),
                resolveSiteByHostname: vi.fn((hostname: string) => {
                    const site =
                        TREE_SELECT_SITES_MOCK.find((item) => item.label === hostname) ??
                        TREE_SELECT_MOCK.find((item) => item.label === hostname);

                    return of(site ?? null);
                }),
                getCurrentSiteAsTreeNodeItem: vi.fn(),
                buildTreeByPaths: vi.fn(),
                searchFolders: vi.fn(() =>
                    of({
                        folders: [],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                    })
                )
            }),
            mockProvider(Clipboard, {
                copy: vi.fn().mockReturnValue(true)
            }),
            { provide: DotMessageService, useValue: MessageServiceMock }
        ]
    });

    let overlayMock: { toggle: Mock; hide: Mock; container?: HTMLElement };

    const createToggleEvent = (offsetWidth = 320): Event => {
        const trigger = document.createElement('button');
        Object.defineProperty(trigger, 'offsetWidth', { value: offsetWidth });
        const event = new Event('click');
        Object.defineProperty(event, 'currentTarget', { value: trigger });

        return event;
    };

    beforeEach(() => {
        spectator = createComponent({ detectChanges: false });
        spectator.fixture.componentRef.setInput('hasError', false);
        spectator.fixture.componentRef.setInput('isRequired', false);
        spectator.detectChanges();
        service = spectator.inject(DotBrowsingService);
        clipboard = spectator.inject(Clipboard);
        store = spectator.component.store;

        // p-popover isn't rendered/attached in this unit test; stub it with a stable
        // reference so trigger interactions can be verified without a real overlay.
        overlayMock = { toggle: vi.fn(), hide: vi.fn() };
        Object.defineProperty(spectator.component, '$overlay', {
            value: () => overlayMock,
            writable: true
        });
    });

    it('should create the component', () => {
        expect(spectator.component).toBeTruthy();
        expect(store).toBeTruthy();
    });

    it('should load sites on writeValue', () => {
        service.getSitesPage.mockClear();

        spectator.component.writeValue('//demo.dotcms.com/system/');
        spectator.detectChanges();

        expect(service.getSitesPage).toHaveBeenCalled();
    });

    /**
     * #38302 — the relationship dialog's "Clear all" puts its scope back to the site root by
     * writing that root into this field. Picking a folder here moves the confirmed node but not the
     * value the form last wrote, so writing that same value again used to change nothing: the tree
     * stayed on the old folder and choosing it again emitted nothing.
     */
    describe('writeValue after the editor browsed to another node', () => {
        const ROOT = 'demo.dotcms.com:/';
        const level1Folder = TREE_SELECT_MOCK[0].children![0];

        beforeEach(() => {
            service.buildTreeByPaths.mockReturnValue(
                of({ node: null, tree: { path: '', folders: [] }, pagination: undefined })
            );
            spectator.component.writeValue(ROOT);
            spectator.detectChanges();
        });

        it('moves the browser back to the written value', () => {
            patchState(unprotected(store), { confirmedNode: level1Folder });
            expect(store.pathToSave()).toBe('demo.dotcms.com:/level1/');

            spectator.component.writeValue(ROOT);
            spectator.detectChanges();

            expect(store.pathToSave()).toBe(ROOT);
        });

        it('does not reload when the browser already shows the written value', () => {
            expect(store.pathToSave()).toBe(ROOT);
            service.getSitesPage.mockClear();

            spectator.component.writeValue(ROOT);
            spectator.detectChanges();

            expect(service.getSitesPage).not.toHaveBeenCalled();
        });
    });

    it('should not toggle the overlay when disabled', () => {
        spectator.component.setDisabledState(true);

        spectator.component.toggleOverlay(createToggleEvent());

        expect(overlayMock.toggle).not.toHaveBeenCalled();
    });

    it('should toggle the overlay when not disabled and set the overlay width to the trigger width', () => {
        const event = createToggleEvent(320);

        spectator.component.toggleOverlay(event);

        expect(overlayMock.toggle).toHaveBeenCalledWith(event, event.currentTarget);
        expect(spectator.component.$overlayWidth()).toBe('320px');
    });

    it('should select a site through the store', () => {
        vi.spyOn(store, 'selectSite');
        const site = TREE_SELECT_SITES_MOCK[0];

        spectator.component.onSiteSelect(site);

        expect(store.selectSite).toHaveBeenCalledWith(site);
    });

    it('should stage a folder selection through the store', () => {
        vi.spyOn(store, 'setPendingNode');
        const node = TREE_SELECT_MOCK[0].children[0];
        const event = { originalEvent: new Event('click'), node };

        spectator.component.onFolderSelect(event);

        expect(store.setPendingNode).toHaveBeenCalledWith(node);
    });

    it('should lazily expand a folder through the store', () => {
        vi.spyOn(store, 'expandNode');
        const node = TREE_SELECT_MOCK[0].children[0];
        const event = { originalEvent: new Event('click'), node };

        spectator.component.onFolderExpand(event);

        expect(store.expandNode).toHaveBeenCalledWith(event);
    });

    it('should forward the search input value to the store', () => {
        vi.spyOn(store, 'search');
        const input = document.createElement('input');
        input.value = 'foo';
        const event = { target: input } as unknown as Event;

        spectator.component.onSearchInput(event);

        expect(store.search).toHaveBeenCalledWith('foo');
    });

    it('should forward the sites search input value to the store', () => {
        vi.spyOn(store, 'filterSites');
        const input = document.createElement('input');
        input.value = 'demo';
        const event = { target: input } as unknown as Event;

        spectator.component.onSiteSearchInput(event);

        expect(store.filterSites).toHaveBeenCalledWith('demo');
    });

    it('should forward sites lazy-load events to the store when near the end of the list', () => {
        vi.spyOn(store, 'loadMoreSites');
        const sites = Array.from({ length: SITE_PAGE_LIMIT }, (_, index) => ({
            ...TREE_SELECT_SITES_MOCK[0],
            key: `site-${index}`,
            label: `site-${index}.dotcms.com`
        }));
        vi.spyOn(store, 'sites').mockReturnValue(sites);
        vi.spyOn(store, 'sitesPagination').mockReturnValue({
            page: 1,
            hasMore: true,
            loading: false,
            totalEntries: 100
        });

        spectator.component.onSitesLazyLoad({ first: 0, last: SITE_PAGE_LIMIT });

        expect(store.loadMoreSites).toHaveBeenCalled();
    });

    it('should not load more sites while pagination is loading', () => {
        vi.spyOn(store, 'loadMoreSites');
        vi.spyOn(store, 'sites').mockReturnValue(TREE_SELECT_SITES_MOCK);
        vi.spyOn(store, 'sitesPagination').mockReturnValue({
            page: 1,
            hasMore: true,
            loading: true,
            totalEntries: 100
        });

        spectator.component.onSitesLazyLoad({ first: 0, last: 2 });

        expect(store.loadMoreSites).not.toHaveBeenCalled();
    });

    it('should not load more sites when the viewport is not near the end', () => {
        vi.spyOn(store, 'loadMoreSites');
        vi.spyOn(store, 'sites').mockReturnValue(TREE_SELECT_SITES_MOCK);
        vi.spyOn(store, 'sitesPagination').mockReturnValue({
            page: 1,
            hasMore: true,
            loading: false,
            totalEntries: 100
        });

        spectator.component.onSitesLazyLoad({ first: 0, last: 0 });

        expect(store.loadMoreSites).not.toHaveBeenCalled();
    });

    describe('sites panel header', () => {
        beforeEach(fakeAsync(() => {
            tick();
        }));

        const createSite = (label: string): TreeNodeItem => ({
            key: label,
            label,
            data: {
                id: label,
                hostname: label,
                path: '',
                type: 'site'
            },
            icon: 'pi pi-globe'
        });

        const queryInOverlay = (testId: string): Element | null =>
            spectator.query(byTestId(testId)) ??
            document.querySelector(`[data-testid="${testId}"]`);

        const showSitesPanel = () => {
            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();
        };

        it('should show the Sites label when there are five or fewer sites', fakeAsync(() => {
            const sites = [createSite('site-1'), createSite('site-2'), createSite('site-3')];
            mockSitesPage(sites, 3);
            store.loadSites({ path: null, isRequired: false });
            tick();
            spectator.detectChanges();
            showSitesPanel();

            expect(queryInOverlay('host-folder-sites-search-input')).toBeNull();
            expect(spectator.query('[data-testid="host-folder-sites"]')).toHaveText('Sites');
        }));

        it('should show the Sites label when site count equals SITE_SEARCH_THRESHOLD', fakeAsync(() => {
            const sites = Array.from({ length: SITE_SEARCH_THRESHOLD }, (_, i) =>
                createSite(`site-${i + 1}`)
            );
            mockSitesPage(sites, SITE_SEARCH_THRESHOLD);
            store.loadSites({ path: null, isRequired: false });
            tick();
            spectator.detectChanges();
            showSitesPanel();

            expect(queryInOverlay('host-folder-sites-search-input')).toBeNull();
            expect(spectator.query('[data-testid="host-folder-sites"]')).toHaveText('Sites');
        }));

        it('should show the sites search input when there are more than five sites', fakeAsync(() => {
            const sites = Array.from({ length: SITE_SEARCH_THRESHOLD + 1 }, (_, i) =>
                createSite(`site-${i + 1}`)
            );
            mockSitesPage(sites, SITE_SEARCH_THRESHOLD + 1);
            store.loadSites({ path: null, isRequired: false });
            tick();
            expect(store.sites()).toHaveLength(SITE_SEARCH_THRESHOLD + 1);
            spectator.detectChanges();
            showSitesPanel();

            expect(queryInOverlay('host-folder-sites-search-input')).toBeTruthy();
            expect(spectator.query('[data-testid="host-folder-sites"]')).not.toHaveText('SITES');
        }));

        it('should show the empty state when the sites search has no matches', fakeAsync(() => {
            const sites = Array.from({ length: SITE_SEARCH_THRESHOLD + 1 }, (_, i) =>
                createSite(`site-${i + 1}`)
            );
            mockSitesPage(sites, SITE_SEARCH_THRESHOLD + 1);
            store.loadSites({ path: null, isRequired: false });
            tick();
            spectator.detectChanges();
            showSitesPanel();
            mockSitesPage([], 0);
            store.filterSites('no-match-zzzz');
            tick(300);
            spectator.detectChanges();

            expect(queryInOverlay('host-folder-sites-empty')).toBeTruthy();
            expect(queryInOverlay('host-folder-sites-search-input')).toBeTruthy();
        }));

        it('should keep the trigger label visible while filtering sites', fakeAsync(() => {
            mockSitesPage(TREE_SELECT_SITES_MOCK);
            store.loadSites({ path: 'demo.dotcms.com', isRequired: false });
            tick();
            spectator.detectChanges();

            mockSitesPage([TREE_SELECT_SITES_MOCK[0]], 1);
            store.filterSites('demo');
            tick();
            spectator.detectChanges();

            expect(spectator.query(byTestId('host-folder-trigger-skeleton'))).toBeNull();
            expect(spectator.query(byTestId('host-folder-trigger-label'))).toHaveText(
                'demo.dotcms.com'
            );
        }));
    });

    describe('folders panel empty states', () => {
        const queryInOverlay = (testId: string): Element | null =>
            spectator.query(byTestId(testId)) ??
            document.querySelector(`[data-testid="${testId}"]`);

        const showFoldersPanel = () => {
            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();
        };

        it('should hide the folder search and show the site empty state when the site has no folders', fakeAsync(() => {
            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockReturnValue(
                of({
                    folders: [],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                })
            );
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            expect(queryInOverlay('host-folder-search-input')).toBeNull();
            expect(queryInOverlay('host-folder-folders-empty')).toHaveText(
                'No folders in this site'
            );
        }));

        it('should show the folder search and search empty state when search has no matches', fakeAsync(() => {
            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) => {
                if (params.recursive) {
                    return of({
                        folders: [],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                    });
                }

                return of({
                    folders: [TREE_SELECT_MOCK[0].children[0]],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                });
            });
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            store.search('no-match');
            tick(300);
            spectator.detectChanges();
            showFoldersPanel();

            expect(queryInOverlay('host-folder-search-input')).toBeTruthy();
            expect(queryInOverlay('host-folder-folders-empty')).toHaveText('No folders found');
        }));

        it('should render search results from the shared list, not from the folder tree', fakeAsync(() => {
            // #37208 extracts this row into `@dotcms/ui` so the AssetPicker renders the identical
            // thing. What the editor sees must not change; what renders it does.
            const searchResult: TreeNodeItem = {
                key: 'ai',
                label: 'demo.dotcms.com/application/apivtl/ai/',
                data: {
                    id: 'ai',
                    hostname: 'demo.dotcms.com',
                    path: '/application/apivtl/ai/',
                    type: 'folder'
                },
                leaf: true
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) => {
                if (params.recursive) {
                    return of({
                        folders: [searchResult],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                    });
                }

                // Browsing returns a folder, so "the tree renders" is a real assertion rather than
                // one that trips over the empty state.
                return of({
                    folders: [TREE_SELECT_MOCK[0].children[0]],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                });
            });
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            // Browsing: the tree, and no result list.
            expect(document.querySelector('dot-folder-tree')).toBeTruthy();
            expect(document.querySelector('dot-folder-search-results')).toBeNull();

            store.search('ai');
            tick(300);
            spectator.detectChanges();

            // Searching: the list replaces it.
            expect(document.querySelector('dot-folder-search-results')).toBeTruthy();
            expect(document.querySelector('dot-folder-tree')).toBeNull();

            // The row still reads the same, from the shared testids.
            expect(queryInOverlay('folder-search-result-name')).toHaveText('ai');
            expect(queryInOverlay('folder-search-result-path')).toHaveText(
                'demo.dotcms.com / application / apivtl / ai'
            );
        }));

        it('should keep offering "load more" in search mode, which the picker does not', fakeAsync(() => {
            // FR-028: the shared list carries presentation, never paging policy. This field pages
            // its results and must keep doing so; the AssetPicker caps at one page.
            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) =>
                of({
                    folders: params.recursive
                        ? Array.from({ length: 40 }, (_, index) => ({
                              key: `f${index}`,
                              label: `demo.dotcms.com/f${index}/`,
                              data: {
                                  id: `f${index}`,
                                  hostname: 'demo.dotcms.com',
                                  path: `/f${index}/`,
                                  type: 'folder' as const
                              },
                              leaf: true
                          }))
                        : [],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 100 }
                })
            );
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();
            store.search('f');
            tick(300);
            spectator.detectChanges();

            expect(queryInOverlay('host-folder-load-more')).toBeTruthy();
        }));

        it('should show search result path on a second gray line as breadcrumb', fakeAsync(() => {
            const searchResult: TreeNodeItem = {
                key: 'ai',
                label: 'demo.dotcms.com/application/apivtl/ai/',
                data: {
                    id: 'ai',
                    hostname: 'demo.dotcms.com',
                    path: '/application/apivtl/ai/',
                    type: 'folder'
                },
                leaf: true
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) => {
                if (params.recursive) {
                    return of({
                        folders: [searchResult],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                    });
                }

                return of({
                    folders: [],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                });
            });
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();
            store.search('ai');
            tick(300);
            spectator.detectChanges();

            // Same row, rendered by the shared list now — hence the shared test ids. The text and
            // the muted second line are the part that must not change.
            const pathEl = queryInOverlay('folder-search-result-path');
            expect(pathEl).toBeTruthy();
            expect(pathEl).toHaveText('demo.dotcms.com / application / apivtl / ai');
            expect(pathEl?.textContent).not.toMatch(/\(/);
            expect(pathEl).toHaveClass('text-surface-500');

            // The icon sits on the name's line rather than centred across both.
            expect(queryInOverlay('host-folder-search-result')?.className).toContain('items-start');
        }));

        it('should not show expand chevrons in search mode because results are flat leaves', fakeAsync(() => {
            const searchResult: TreeNodeItem = {
                key: 'containers',
                label: 'demo.dotcms.com/application/containers/',
                data: {
                    id: 'containers',
                    hostname: 'demo.dotcms.com',
                    path: '/application/containers/',
                    type: 'folder'
                },
                leaf: true
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) => {
                if (params.recursive) {
                    return of({
                        folders: [searchResult],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                    });
                }

                return of({
                    folders: [],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                });
            });
            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();
            store.search('containers');
            tick(300);
            spectator.detectChanges();

            // Stronger than the old assertion, which checked that tree nodes were marked as leaves
            // so `p-tree` would not draw a chevron. There is no tree in search mode now, so there
            // is nothing that could draw one.
            expect(document.querySelector('.p-tree-node-toggle-button')).toBeNull();
            expect(document.querySelector('dot-folder-tree')).toBeNull();
            expect(store.searchResults()[0]?.leaf).toBe(true);
        }));
    });

    // `formatSearchNodePath` moved to `formatFolderSearchPath` in `@dotcms/ui` when the row was
    // extracted (#37208). Its cases live in `folder-search-path.utils.spec.ts` — the same two that
    // were here, plus stray-slash, missing-hostname and no-leading-`//` variants.

    describe('onLoadMoreNode', () => {
        it('should load more root folders when the sentinel has no parent', () => {
            vi.spyOn(store, 'loadMore');
            const node = { key: 'load-more:root', type: 'load-more' as const };
            const event = new Event('click');
            vi.spyOn(event, 'stopPropagation');

            spectator.component.onLoadMoreNode(node, event);

            expect(event.stopPropagation).toHaveBeenCalled();
            expect(store.loadMore).toHaveBeenCalledWith(null);
        });

        it('should load more folders for the sentinel parent level', () => {
            vi.spyOn(store, 'loadMore');
            const parent = TREE_SELECT_MOCK[0];
            const node = { key: 'load-more:folder-1', type: 'load-more' as const, parent };
            const event = new Event('click');
            vi.spyOn(event, 'stopPropagation');

            spectator.component.onLoadMoreNode(node, event);

            expect(event.stopPropagation).toHaveBeenCalled();
            expect(store.loadMore).toHaveBeenCalledWith(parent);
        });

        it('should load more search results instead of folders when a search is active', () => {
            vi.spyOn(store, 'loadMoreSearchResults');
            vi.spyOn(store, 'loadMore');
            vi.spyOn(store, 'isSearching').mockReturnValue(true);
            const node = { key: 'load-more:search', type: 'load-more' as const };
            const event = new Event('click');
            vi.spyOn(event, 'stopPropagation');

            spectator.component.onLoadMoreNode(node, event);

            expect(event.stopPropagation).toHaveBeenCalled();
            expect(store.loadMoreSearchResults).toHaveBeenCalled();
            expect(store.loadMore).not.toHaveBeenCalled();
        });
    });

    it('should commit the pending selection and hide the overlay on Select', () => {
        vi.spyOn(store, 'commit');

        spectator.component.onSelect();

        expect(store.commit).toHaveBeenCalled();
        expect(overlayMock.hide).toHaveBeenCalled();
    });

    describe('onOverlayShow', () => {
        const stubFolderTree = (root: HTMLElement | undefined) => {
            Object.defineProperty(spectator.component, '$folderTree', {
                value: () =>
                    root
                        ? {
                              tree: () => ({ el: { nativeElement: root } }),
                              elementRef: { nativeElement: root }
                          }
                        : undefined,
                writable: true
            });
        };

        it('should open the overlay through the store', () => {
            vi.spyOn(store, 'openOverlay');

            spectator.component.onOverlayShow();

            expect(store.openOverlay).toHaveBeenCalled();
        });

        it('should left-align the popover to the trigger after show', async () => {
            const trigger = document.createElement('button');
            Object.defineProperty(trigger, 'offsetWidth', { value: 300 });
            vi.spyOn(trigger, 'getBoundingClientRect').mockReturnValue({
                left: 80,
                top: 0,
                right: 380,
                bottom: 40,
                width: 300,
                height: 40,
                x: 80,
                y: 0,
                toJSON: () => ({})
            });

            const container = document.createElement('div');
            Object.defineProperty(container, 'offsetWidth', { value: 640 });
            overlayMock.container = container;

            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            spectator.component.toggleOverlay(event);
            spectator.component.onOverlayShow();
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(container.style.left).toBe('80px');
        });

        it('should schedule a scroll to the selected folder once the overlay renders', async () => {
            const node = TREE_SELECT_MOCK[0].children[0];
            store.setPendingNode(node);
            vi.spyOn(store, 'treeSelection').mockReturnValue(node);
            vi.spyOn(store, 'overlayOpen').mockReturnValue(true);

            const selectedElement = document.createElement('div');
            selectedElement.classList.add('p-tree-node-content', 'p-tree-node-selected');
            const scrollIntoViewSpy = vi.fn();
            selectedElement.scrollIntoView = scrollIntoViewSpy;

            const treeRoot = document.createElement('div');
            treeRoot.appendChild(selectedElement);
            stubFolderTree(treeRoot);

            spectator.component.onOverlayShow();
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(scrollIntoViewSpy).toHaveBeenCalledWith({ block: 'nearest' });
        });

        it('should not scroll when the overlay is not open', async () => {
            const node = TREE_SELECT_MOCK[0].children[0];
            store.setPendingNode(node);
            vi.spyOn(store, 'treeSelection').mockReturnValue(node);
            vi.spyOn(store, 'overlayOpen').mockReturnValue(false);
            const scrollIntoViewSpy = vi.spyOn(HTMLElement.prototype, 'scrollIntoView');

            spectator.component.onOverlayShow();
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(scrollIntoViewSpy).not.toHaveBeenCalled();
        });

        it('should not scroll when there is no selected folder', async () => {
            vi.spyOn(store, 'overlayOpen').mockReturnValue(true);
            vi.spyOn(store, 'treeSelection').mockReturnValue(null);
            const scrollIntoViewSpy = vi.spyOn(HTMLElement.prototype, 'scrollIntoView');

            spectator.component.onOverlayShow();
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(scrollIntoViewSpy).not.toHaveBeenCalled();
        });

        it('should retry on the next animation frame while folders are still loading', async () => {
            const node = TREE_SELECT_MOCK[0].children[0];
            store.setPendingNode(node);
            vi.spyOn(store, 'treeSelection').mockReturnValue(node);
            vi.spyOn(store, 'overlayOpen').mockReturnValue(true);
            vi.spyOn(store, 'foldersLoading').mockReturnValue(true);
            const rafSpy = vi.spyOn(window, 'requestAnimationFrame').mockImplementation(() => 0);

            spectator.component.onOverlayShow();
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(rafSpy).toHaveBeenCalled();
        });
    });

    describe('tree node expand loading', () => {
        const queryInOverlay = (testId: string): Element | null =>
            spectator.query(byTestId(testId)) ??
            document.querySelector(`[data-testid="${testId}"]`);

        const showFoldersPanel = () => {
            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();
        };

        it('should take its folder icons from the shared tree (#37362)', fakeAsync(() => {
            // The icon used to be carried per-node by `dot-browsing.service`. It now comes from
            // the shared component, so this picker has to opt in. This also covers US2: the icon
            // is a function of the row's state, so a collapse cannot leave it stuck open.
            const folder: TreeNodeItem = {
                key: 'folder-parent',
                label: 'demo.dotcms.com/parent/',
                data: {
                    id: 'folder-parent',
                    hostname: 'demo.dotcms.com',
                    path: '/parent/',
                    type: 'folder'
                },
                leaf: false
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockReturnValue(
                of({
                    folders: [folder],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                })
            );

            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            const tree = queryInOverlay('host-folder-tree');
            const icon = tree?.querySelector('[data-testid="tree-node-folder-icon"]');

            expect(icon).toBeTruthy();
            expect(icon?.getAttribute('data-expanded')).toBe('false');
        }));

        it('should render its projected folder label inside the shared clipping element', fakeAsync(() => {
            // #37363: the overlay used to cut long names off with its own CSS. The shared tree
            // owns the clipping now, so the consumer's label must sit inside its wrapper.
            const longFolder: TreeNodeItem = {
                key: 'folder-long',
                label: 'demo.dotcms.com/a-very-long-folder-name-that-will-not-fit-in-the-overlay/',
                data: {
                    id: 'folder-long',
                    hostname: 'demo.dotcms.com',
                    path: '/a-very-long-folder-name-that-will-not-fit-in-the-overlay/',
                    type: 'folder'
                },
                leaf: true
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockReturnValue(
                of({
                    folders: [longFolder],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                })
            );

            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            const clip = queryInOverlay('tree-node-label-clip');

            expect(clip).toBeTruthy();
            expect(clip?.textContent?.trim()).toBe(
                'a-very-long-folder-name-that-will-not-fit-in-the-overlay'
            );
        }));

        it('should reveal a clipped folder name on hover, which the overlay had lost', fakeAsync(() => {
            // The regression named in #37363: this overlay truncated with its own CSS and showed
            // no tooltip at all, so a long name was simply unreadable.
            const longFolder: TreeNodeItem = {
                key: 'folder-long',
                label: 'demo.dotcms.com/a-very-long-folder-name-that-will-not-fit-in-the-overlay/',
                data: {
                    id: 'folder-long',
                    hostname: 'demo.dotcms.com',
                    path: '/a-very-long-folder-name-that-will-not-fit-in-the-overlay/',
                    type: 'folder'
                },
                leaf: true
            };

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockReturnValue(
                of({
                    folders: [longFolder],
                    pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                })
            );

            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            const clip = queryInOverlay('tree-node-label-clip') as HTMLElement;
            // `showOnEllipsis` compares offsetWidth against scrollWidth, and both are 0 in jsdom.
            Object.defineProperty(clip, 'offsetWidth', { value: 100, configurable: true });
            Object.defineProperty(clip, 'scrollWidth', { value: 400, configurable: true });

            clip.dispatchEvent(new MouseEvent('mouseenter'));
            spectator.detectChanges();
            tick(1000);

            expect(document.querySelector('.p-tooltip-text')?.textContent?.trim()).toBe(
                'a-very-long-folder-name-that-will-not-fit-in-the-overlay'
            );

            clip.dispatchEvent(new MouseEvent('mouseleave'));
            tick(1000);
            document.querySelectorAll('.p-tooltip').forEach((node) => node.remove());
        }));

        it('should show a spinner on the toggler while a folder expand request is pending', fakeAsync(() => {
            const parentFolder: TreeNodeItem = {
                key: 'folder-parent',
                label: 'demo.dotcms.com/parent/',
                data: {
                    id: 'folder-parent',
                    hostname: 'demo.dotcms.com',
                    path: '/parent/',
                    type: 'folder'
                },
                leaf: false
            };
            const pending$ = new Subject<{
                folders: TreeNodeItem[];
                pagination: { currentPage: number; perPage: number; totalEntries: number };
            }>();

            mockSitesPage(TREE_SELECT_SITES_MOCK);
            service.searchFolders.mockImplementation((params) => {
                if (params.path === '/') {
                    return of({
                        folders: [parentFolder],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
                    });
                }

                return pending$.asObservable();
            });

            store.loadSites({ path: null, isRequired: false });
            tick();
            store.selectSite(TREE_SELECT_SITES_MOCK[0]);
            tick();
            spectator.detectChanges();
            showFoldersPanel();

            const folderNode = store.folders()[0];
            spectator.component.onFolderExpand({
                originalEvent: new Event('click'),
                node: folderNode
            });
            spectator.detectChanges();

            const tree = queryInOverlay('host-folder-tree');
            expect(tree?.querySelector('.pi-spinner')).toBeTruthy();
            expect(store.folders().find((item) => item.key === folderNode.key)?.loading).toBe(true);

            pending$.next({
                folders: [],
                pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
            });
            pending$.complete();
            spectator.detectChanges();

            expect(store.folders().find((item) => item.key === folderNode.key)?.loading).toBe(
                false
            );
            expect(tree?.querySelector('.pi-spinner')).toBeNull();
        }));
    });

    describe('loading states', () => {
        afterEach(() => {
            vi.restoreAllMocks();
            mockSitesPage(TREE_SELECT_SITES_MOCK);
        });

        it('should show a skeleton and spinner icon in the trigger while sites are loading', fakeAsync(() => {
            const sites$ = new Subject<{ sites: TreeNodeItem[]; pagination: DotPagination }>();
            service.getSitesPage.mockReturnValue(sites$.asObservable());

            patchState(unprotected(store), {
                confirmedNode: null,
                pendingNode: null,
                selectedSite: null,
                sitesStatus: ComponentStatus.INIT
            });

            store.loadSites({ path: 'demo.dotcms.com', isRequired: false });
            spectator.detectChanges();

            expect(store.showTriggerLoading()).toBe(true);
            expect(spectator.query(byTestId('host-folder-trigger-skeleton'))).toBeTruthy();
            expect(spectator.query(byTestId('host-folder-trigger-icon'))).toHaveClass('pi-spinner');
            expect(spectator.query(byTestId('host-folder-trigger-icon'))).toHaveClass('pi-spin');
            expect(spectator.query(byTestId('host-folder-trigger-label'))).not.toHaveText(
                'Select Host/Folder'
            );

            sites$.next(createSitesPageResponse(TREE_SELECT_SITES_MOCK));
            sites$.complete();
            tick();
            spectator.detectChanges();

            expect(spectator.query(byTestId('host-folder-trigger-skeleton'))).toBeNull();
        }));

        it('should show the sites loading state in the overlay', fakeAsync(() => {
            const queryInOverlay = (testId: string): Element | null =>
                spectator.query(byTestId(testId)) ??
                document.querySelector(`[data-testid="${testId}"]`);

            vi.spyOn(store, 'showSitesPanelLoading').mockReturnValue(true);
            vi.spyOn(store, 'filteredSites').mockReturnValue([]);
            spectator.detectChanges();

            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();

            expect(queryInOverlay('host-folder-sites-loading')).toBeTruthy();
            expect(queryInOverlay('host-folder-sites-loading')).toHaveText('Loading sites...');
        }));

        it('should show the folders loading state in the overlay', fakeAsync(() => {
            const queryInOverlay = (testId: string): Element | null =>
                spectator.query(byTestId(testId)) ??
                document.querySelector(`[data-testid="${testId}"]`);

            vi.spyOn(store, 'sitesLoading').mockReturnValue(false);
            vi.spyOn(store, 'showFoldersPanelLoading').mockReturnValue(true);
            vi.spyOn(store, 'showFolderSearch').mockReturnValue(false);
            vi.spyOn(store, 'displayedFolders').mockReturnValue([]);
            spectator.detectChanges();

            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();

            expect(queryInOverlay('host-folder-folders-loading')).toBeTruthy();
            expect(queryInOverlay('host-folder-folders-loading')).toHaveText('Loading folders...');
            expect(queryInOverlay('host-folder-search-input')).toBeNull();
        }));

        it('should keep the folders search input visible while search is loading', fakeAsync(() => {
            const queryInOverlay = (testId: string): Element | null =>
                spectator.query(byTestId(testId)) ??
                document.querySelector(`[data-testid="${testId}"]`);

            vi.spyOn(store, 'sitesLoading').mockReturnValue(false);
            vi.spyOn(store, 'showFoldersPanelLoading').mockReturnValue(true);
            vi.spyOn(store, 'showFolderSearch').mockReturnValue(true);
            vi.spyOn(store, 'searchLoading').mockReturnValue(true);
            vi.spyOn(store, 'searchTerm').mockReturnValue('ab');
            vi.spyOn(store, 'displayedFolders').mockReturnValue([]);
            spectator.detectChanges();

            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();

            expect(queryInOverlay('host-folder-search-input')).toBeTruthy();
            expect(queryInOverlay('host-folder-search-loading')).toBeTruthy();
            expect(queryInOverlay('host-folder-search-clear')).toBeNull();
        }));
    });

    describe('search clear controls', () => {
        const openOverlay = () => {
            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const trigger = document.createElement('button');
            const event = new Event('click');
            Object.defineProperty(event, 'currentTarget', { value: trigger });
            popover.show(event, trigger);
            spectator.detectChanges();
        };

        const queryInOverlay = (testId: string): Element | null =>
            spectator.query(byTestId(testId)) ??
            document.querySelector(`[data-testid="${testId}"]`);

        it('should show the sites search clear control when the term is not empty and not loading', () => {
            vi.spyOn(store, 'showSitesSearch').mockReturnValue(true);
            vi.spyOn(store, 'siteSearchTerm').mockReturnValue('demo');
            vi.spyOn(store, 'sitesSearchLoading').mockReturnValue(false);
            spectator.detectChanges();
            openOverlay();

            expect(queryInOverlay('host-folder-sites-search-clear')).toBeTruthy();
            expect(queryInOverlay('host-folder-sites-search-loading')).toBeNull();
        });

        it('should show the sites search loading spinner instead of the clear control', () => {
            vi.spyOn(store, 'showSitesSearch').mockReturnValue(true);
            vi.spyOn(store, 'siteSearchTerm').mockReturnValue('demo');
            vi.spyOn(store, 'sitesSearchLoading').mockReturnValue(true);
            spectator.detectChanges();
            openOverlay();

            expect(queryInOverlay('host-folder-sites-search-loading')).toBeTruthy();
            expect(queryInOverlay('host-folder-sites-search-clear')).toBeNull();
        });

        it('should clear the sites search and restore focus', async () => {
            vi.spyOn(store, 'showSitesSearch').mockReturnValue(true);
            vi.spyOn(store, 'siteSearchTerm').mockReturnValue('demo');
            vi.spyOn(store, 'sitesSearchLoading').mockReturnValue(false);
            vi.spyOn(store, 'filterSites');
            spectator.detectChanges();
            openOverlay();

            const input = queryInOverlay('host-folder-sites-search-input') as HTMLInputElement;
            input.focus();
            spectator.click(byTestId('host-folder-sites-search-clear'));
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(store.filterSites).toHaveBeenCalledWith('');
            expect(document.activeElement).toBe(input);
        });

        it('should show the folders search clear control when the term is not empty and not loading', () => {
            vi.spyOn(store, 'showFolderSearch').mockReturnValue(true);
            vi.spyOn(store, 'searchTerm').mockReturnValue('ab');
            vi.spyOn(store, 'searchLoading').mockReturnValue(false);
            spectator.detectChanges();
            openOverlay();

            expect(queryInOverlay('host-folder-search-clear')).toBeTruthy();
            expect(queryInOverlay('host-folder-search-loading')).toBeNull();
        });

        it('should clear the folders search and restore focus', async () => {
            vi.spyOn(store, 'showFolderSearch').mockReturnValue(true);
            vi.spyOn(store, 'searchTerm').mockReturnValue('ab');
            vi.spyOn(store, 'searchLoading').mockReturnValue(false);
            vi.spyOn(store, 'search');
            spectator.detectChanges();
            openOverlay();

            const input = queryInOverlay('host-folder-search-input') as HTMLInputElement;
            input.focus();
            spectator.click(byTestId('host-folder-search-clear'));
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(store.search).toHaveBeenCalledWith('');
            expect(document.activeElement).toBe(input);
        });
    });

    it('should propagate the committed value through the form control accessor', () => {
        const onChange = vi.fn();
        const onTouched = vi.fn();
        spectator.component.registerOnChange(onChange);
        spectator.component.registerOnTouched(onTouched);

        const site = TREE_SELECT_SITES_MOCK[0];
        store.setPendingNode(site);
        store.commit();
        spectator.detectChanges();

        expect(onChange).toHaveBeenCalledWith('demo.dotcms.com:/');
        expect(onTouched).toHaveBeenCalled();
    });

    it('should show the full display path in the trigger label', () => {
        const node = TREE_SELECT_MOCK[0].children[0].children[0];
        store.setPendingNode(node);
        store.commit();
        spectator.detectChanges();

        expect(spectator.query(byTestId('host-folder-trigger-label'))).toHaveText(
            'demo.dotcms.com / level1 / child1'
        );
    });

    describe('copy button inside the field (#38724)', () => {
        it('should join the trigger and the copy button in a PrimeNG input group', () => {
            // One control, the PrimeNG way: the trigger is the group's input and the copy
            // button is its addon, so the field reads as a single box.
            const group = spectator.query('p-inputgroup');

            expect(group).toBeTruthy();
            expect(group?.querySelector('[data-testid="host-folder-trigger"]')).toBeTruthy();
            expect(
                group?.querySelector('p-inputgroup-addon [data-testid="host-folder-copy"]')
            ).toBeTruthy();
        });
    });

    describe('copyPath', () => {
        beforeEach(() => {
            clipboard.copy.mockClear();
        });

        it('should copy the confirmed path to the clipboard', () => {
            const site = TREE_SELECT_SITES_MOCK[0];
            store.setPendingNode(site);
            store.commit();
            spectator.detectChanges();

            spectator.component.copyPath();

            expect(clipboard.copy).toHaveBeenCalledWith('//demo.dotcms.com/');
        });

        it('should do nothing when there is no confirmed selection', () => {
            vi.spyOn(store, 'copyPath').mockReturnValue('');

            spectator.component.copyPath();

            expect(clipboard.copy).not.toHaveBeenCalled();
        });

        it('should show a check icon after copying and revert after a delay', () => {
            vi.useFakeTimers();
            const site = TREE_SELECT_SITES_MOCK[0];
            store.setPendingNode(site);
            store.commit();
            spectator.detectChanges();

            spectator.component.copyPath();
            spectator.detectChanges();

            expect(spectator.query(byTestId('host-folder-copy-icon'))).toHaveText('check');

            vi.advanceTimersByTime(1500);
            spectator.detectChanges();

            expect(spectator.query(byTestId('host-folder-copy-icon'))).toHaveText('content_copy');
            vi.useRealTimers();
        });
    });

    /**
     * The copy action is a small icon-only button with a glyph sized to match, so the InputGroup
     * keeps the height of the other inputs and the glyph no longer looks too big for its button
     * (#37958, #38724).
     */
    describe('copy button size', () => {
        beforeEach(() => {
            const site = TREE_SELECT_SITES_MOCK[0];
            store.setPendingNode(site);
            store.commit();
            spectator.detectChanges();
        });

        it('should render a small button with a glyph sized to it', () => {
            const button = spectator.query(byTestId('host-folder-copy'))?.querySelector('button');

            expect(button).toHaveClass('p-button-sm');
            expect(spectator.query(byTestId('host-folder-copy-icon'))).toHaveClass('text-base!');
        });

        it('should not size the copy glyph per instance', () => {
            expect(spectator.query(byTestId('host-folder-copy-icon'))).not.toHaveClass('text-lg');
        });

        it('should not size the check glyph per instance after copying', () => {
            vi.useFakeTimers();
            spectator.component.copyPath();
            spectator.detectChanges();

            const icon = spectator.query(byTestId('host-folder-copy-icon'));

            expect(icon).toHaveText('check');
            expect(icon).not.toHaveClass('text-lg');
            vi.useRealTimers();
        });

        /**
         * The copy button is an input-group add-on attached to the field, so the field and its
         * action read as one control and line up with the other fields' width (#37958).
         */
        it('should attach the copy button to the trigger as an input-group add-on', () => {
            const group = spectator.query(byTestId('host-folder-trigger'))?.parentElement;
            const addon = spectator.query(byTestId('host-folder-copy'))?.parentElement;

            expect(group?.tagName).toBe('P-INPUTGROUP');
            expect(addon?.tagName).toBe('P-INPUTGROUP-ADDON');
            expect(addon?.parentElement).toBe(group);
        });
    });
});
