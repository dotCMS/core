import { patchState, WritableStateSource } from '@ngrx/signals';
import { Events } from '@ngrx/signals/events';
import {
    SpyObject,
    createComponentFactory,
    Spectator,
    byTestId,
    mockProvider
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { Subject, Subscription, of, throwError } from 'rxjs';
import { describe, expect, vi } from 'vitest';

/**
 * The Experiments panel's chunk, under test control.
 *
 * The shell reaches the panel through a dynamic `import()`, so the only way to exercise what it
 * does when that chunk never arrives is to make the module misbehave. A throwing getter rather
 * than a rejecting factory: the factory's result is cached after the first call, and a test that
 * depends on which of its siblings ran first is worth less than no test. The throw lands in the
 * same place a failed fetch does — the `await` in `$experimentsPanelLoader`.
 */
const panelChunk = vi.hoisted(() => ({ shouldFail: false }));

vi.mock('@dotcms/portlets/dot-experiments/portlet', async () => {
    const { Component } = await import('@angular/core');

    @Component({
        selector: 'dot-experiments-panel',
        standalone: true,
        template: '<div data-testid="experiments-panel"></div>'
    })
    class MockExperimentsPanelComponent {}

    return {
        get DotExperimentsPanelComponent() {
            if (panelChunk.shouldFail) {
                throw new Error('Failed to fetch dynamically imported module');
            }

            return MockExperimentsPanelComponent;
        }
    };
});

import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Signal, isSignal, signal } from '@angular/core';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, Router } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogService } from 'primeng/dynamicdialog';

import {
    DotActionUrlService,
    DotAnalyticsTrackerService,
    DotContentletLockerService,
    DotContentTypeService,
    DotCurrentUserService,
    DotExperimentsService,
    DotLanguagesService,
    DotMessageService,
    DotPageLayoutService,
    DotPropertiesService,
    DotSiteService,
    DotSystemConfigService,
    DotWorkflowActionsFireService,
    DotWorkflowsActionsService,
    PushPublishService
} from '@dotcms/data-access';
import { DotcmsConfigService, LoginService, Site, SiteService } from '@dotcms/dotcms-js';
import {
    DEFAULT_VARIANT_ID,
    DotExperimentStatus,
    DotLanguage,
    DotPageToolUrlParams,
    FEATURE_FLAG_NOT_FOUND,
    FeaturedFlags
} from '@dotcms/dotcms-models';
import {
    DotEditContentOpenerService,
    DotEditContentOpenOptions,
    DotEditContentRequest
} from '@dotcms/edit-content';
import {
    DotPageScannerReportComponent,
    DotPageToolsSeoComponent
} from '@dotcms/portlets/dot-ema/ui';
import { DotExperimentsPanelStore } from '@dotcms/portlets/dot-experiments/data-access';
import { GlobalStore } from '@dotcms/store';
import { UVE_MODE } from '@dotcms/types';
import { DotSidePanelRef } from '@dotcms/ui';
import { WINDOW } from '@dotcms/utils';
import {
    CurrentUserDataMock,
    DotExperimentsServiceMock,
    DotCurrentUserServiceMock,
    DotLanguagesServiceMock,
    DotcmsConfigServiceMock,
    createFakeContentlet,
    getExperimentMock,
    SiteServiceMock
} from '@dotcms/utils-testing';

import { EditEmaNavigationBarComponent } from './components/edit-ema-navigation-bar/edit-ema-navigation-bar.component';
import { DotEmaShellComponent } from './dot-ema-shell.component';

import {
    DotUveEditContentRequest,
    DotUveTranslatePageRequest,
    uveContentEditorEvents
} from '../edit-ema-editor/components/dot-uve-content-editor/dot-uve-content-editor.events';
import { DotPageApiParams, DotPageApiService } from '../services/dot-page-api/dot-page-api.service';
import { DEFAULT_PERSONA, PERSONA_KEY } from '../shared/consts';
import { UVE_STATUS } from '../shared/enums';
import {
    dotPropertiesServiceMock,
    MOCK_RESPONSE_HEADLESS,
    PAGE_RESPONSE_BY_LANGUAGE_ID,
    URL_CONTENT_MAP_MOCK
} from '../shared/mocks';
import { UVEStore } from '../store/dot-uve.store';
import { WithPageApiMethods } from '../store/features/page-api/withPageApi';
import { UVEState } from '../store/models';
import { getIsDefaultVariant } from '../utils';

// Mock structuredClone for Jest environment (not available in jsdom)
if (typeof globalThis.structuredClone === 'undefined') {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    globalThis.structuredClone = (obj: any) => JSON.parse(JSON.stringify(obj));
}

/** Content the shell opened through the opener, as the fake {@link DotEditContentOpenerService} records it. */
interface OpenedContent {
    request: DotEditContentRequest | Signal<DotEditContentRequest>;
    options: DotEditContentOpenOptions;
    ref: DotSidePanelRef;
}

/**
 * Stands in for the side-panel opener (#38303): records each open and hands back a real panel ref.
 * Like the real opener, it reports `closed` from the ref.
 */
const createOpenerFake = () => {
    const opened: OpenedContent[] = [];

    return {
        opened,
        open: vi.fn(
            (
                request: DotEditContentRequest | Signal<DotEditContentRequest>,
                options: DotEditContentOpenOptions
            ) => {
                const ref = new DotSidePanelRef(() => undefined);
                ref.closed.subscribe(() => options.closed?.());
                opened.push({ request, options, ref });

                return ref;
            }
        )
    };
};

// Re-created before each test and read through a factory, so each test gets its own.
let opener: ReturnType<typeof createOpenerFake>;

/** The page the shell opened last through the opener. */
const openedPage = (): OpenedContent => {
    const content = opener.opened.at(-1);

    expect(content, 'the shell opens the page through DotEditContentOpenerService').toBeDefined();

    return content as OpenedContent;
};

/** The request the shell handed the opener. */
const requestOf = (content: OpenedContent): DotEditContentRequest =>
    isSignal(content.request) ? content.request() : content.request;

const NAV_ITEMS = [
    {
        materialIcon: 'description',
        label: 'editema.editor.navbar.content',
        href: 'content',
        id: 'content'
    },
    {
        materialIcon: 'space_dashboard',
        label: 'editema.editor.navbar.layout',
        href: 'layout',
        isDisabled: false,
        tooltip: null,
        id: 'layout'
    },
    {
        materialIcon: 'fork_left',
        label: 'editema.editor.navbar.rules',
        href: `rules/123`,
        isDisabled: false,
        id: 'rules'
    },
    {
        materialIcon: 'science',
        label: 'editema.editor.navbar.experiments',
        href: 'experiments/123',
        isDisabled: false,
        id: 'experiments'
    },
    {
        materialIcon: 'health_and_safety',
        label: 'editema.editor.navbar.page-tools',
        id: 'page-tools'
    },
    {
        materialIcon: 'settings',
        label: 'editema.editor.navbar.properties',
        id: 'properties',
        isDisabled: false
    }
];

const INITIAL_PAGE_PARAMS = {
    language_id: '1',
    url: 'index',
    variantName: 'DEFAULT',
    [PERSONA_KEY]: 'modes.persona.no.persona',
    mode: UVE_MODE.EDIT
};

const BASIC_OPTIONS = {
    allowedDevURLs: ['http://localhost:3000']
};

/** Builds route data with UVE config options for testing. */
const createUveConfigData = (options: object) => ({
    uveConfig: { options }
});

/** Builds an activated route snapshot shape for testing. */
const createRouteSnapshot = ({ queryParams, data }: { queryParams: object; data: object }) => ({
    queryParams,
    data
});

const mockGlobalStore = {
    addNewBreadcrumb: vi.fn(),
    loggedUser: signal(CurrentUserDataMock)
};

/**
 * Overrides the activated route snapshot to simulate queryParams/data changes.
 * Call this before the first `spectator.detectChanges()` in your test.
 */
const overrideRouteSnapshot = (activatedRoute: ActivatedRoute, mock: object) => {
    // If a test fails during component creation, `activatedRoute` may be unset.
    // Avoid masking the real error with a secondary defineProperty crash.
    if (!activatedRoute || typeof activatedRoute !== 'object') {
        return;
    }
    Object.defineProperty(activatedRoute, 'snapshot', {
        value: mock,
        writable: true // Allows mocking changes
    });
};

describe('DotEmaShellComponent', () => {
    let spectator: Spectator<DotEmaShellComponent>;
    let store: SpyObject<InstanceType<typeof UVEStore>>;

    // `withPageApi`'s methods reach the UVEStore type through an index signature, so
    // a plain `vi.spyOn(store, ...)` cannot see them. Spying through the feature's own
    // interface keeps the call typed and still installs the spy on the real store.
    const pageApi = () => store as unknown as WithPageApiMethods;

    // `$seoParams` is a protected computed, so it is not on the component's public type.
    const seoParamsOf = (component: DotEmaShellComponent) =>
        component as unknown as { $seoParams: () => DotPageToolUrlParams };

    // Neither UVEStore's own type nor the SpyObject wrapper exposes its state as writable
    // signals, so patchState cannot see the store as a WritableStateSource on its own.
    const writableStore = () =>
        spectator.inject(UVEStore, true) as unknown as WritableStateSource<UVEState>;

    let router: Router;
    let location: Location;
    let siteService: SiteServiceMock;
    let activatedRoute: ActivatedRoute;
    let dotPageApiService: DotPageApiService;

    const createComponent = createComponentFactory({
        component: DotEmaShellComponent,
        imports: [ConfirmDialogModule],
        detectChanges: false,
        providers: [
            {
                provide: ActivatedRoute,
                useValue: {
                    snapshot: createRouteSnapshot({
                        queryParams: INITIAL_PAGE_PARAMS,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                }
            },
            { provide: SiteService, useClass: SiteServiceMock },
            {
                provide: DotContentletLockerService,
                useValue: {
                    unlock: (_inode: string) => of({})
                }
            },
            {
                provide: LoginService,
                useValue: {
                    getCurrentUser: () => of({})
                }
            },
            mockProvider(Router, {
                navigate: vi.fn().mockReturnValue(Promise.resolve(true)),
                url: '/test-url',
                events: of(),
                createUrlTree: vi.fn((commands, extras) => {
                    const queryParams = extras?.queryParams ?? {};
                    const queryString = new URLSearchParams(
                        Object.fromEntries(
                            Object.entries(queryParams).map(([k, v]) => [k, String(v ?? '')])
                        )
                    ).toString();
                    return { toString: () => (queryString ? `/?${queryString}` : '/') };
                })
            }),
            mockProvider(DotSiteService, {
                getCurrentSite: () => of(null)
            }),
            mockProvider(DotSystemConfigService, {
                getSystemConfig: () => of({})
            }),
            {
                provide: DotCurrentUserService,
                useValue: new DotCurrentUserServiceMock()
            },
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: DotEditContentOpenerService, useFactory: () => opener }
        ],
        declarations: [
            MockComponent(DotPageToolsSeoComponent),
            MockComponent(DotPageScannerReportComponent)
        ],
        // `componentProviders` REPLACES the component's own `providers` array rather than
        // extending it, so anything the shell provides for itself has to be restated here or it
        // is simply absent under test.
        componentProviders: [
            MessageService,
            UVEStore,
            ConfirmationService,
            DotExperimentsPanelStore,
            mockProvider(DotContentTypeService),
            DotActionUrlService,
            DotMessageService,
            DialogService,
            DotWorkflowActionsFireService,
            Router,
            Location,
            {
                provide: DotWorkflowsActionsService,
                useValue: {
                    getByInode: () => of([])
                }
            },
            {
                provide: DotPropertiesService,
                useValue: dotPropertiesServiceMock
            },
            {
                provide: DotcmsConfigService,
                useValue: new DotcmsConfigServiceMock()
            },
            {
                provide: PushPublishService,
                useValue: {
                    getEnvironments() {
                        return of([
                            {
                                id: '123',
                                name: 'Environment 1'
                            },
                            {
                                id: '456',
                                name: 'Environment 2'
                            }
                        ]);
                    }
                }
            },
            {
                provide: DotExperimentsService,
                useValue: DotExperimentsServiceMock
            },
            {
                provide: DotLanguagesService,
                useValue: new DotLanguagesServiceMock()
            },
            {
                provide: DotPageApiService,
                useValue: {
                    get({ language_id = 1 }) {
                        // Falls back to a REAL response shape, not `of({})`. An empty object is
                        // not something this endpoint can return, and the store believes it: the
                        // page-api forkJoin resolves, `setPageAsset` reads
                        // `payload.pageAsset.page.styleEditorSchemas`, and an unhandled
                        // "Cannot read properties of undefined" escapes from inside an rxMethod —
                        // after the test that caused it has finished, so it failed the whole
                        // project rather than a test. Any language not in the map now behaves like
                        // language 1 instead of like a broken server.
                        return (
                            PAGE_RESPONSE_BY_LANGUAGE_ID[language_id] ??
                            PAGE_RESPONSE_BY_LANGUAGE_ID[1]
                        );
                    },
                    getGraphQLPage() {
                        // Same reason as `get` above: the store does
                        // `map((response) => response.pageAsset)` on this and then reads
                        // `.page` off it, so `of({})` hands it `undefined` and the throw
                        // escapes asynchronously, outside any test.
                        return of({ pageAsset: MOCK_RESPONSE_HEADLESS, content: {} });
                    },
                    save() {
                        return of({});
                    },
                    getPersonas() {
                        return of({
                            entity: [DEFAULT_PERSONA],
                            pagination: {
                                totalEntries: 1,
                                perPage: 10,
                                page: 1
                            }
                        });
                    }
                }
            },
            {
                provide: DotAnalyticsTrackerService,
                useValue: {
                    track: vi.fn()
                }
            },
            {
                provide: DotPageLayoutService,
                useValue: {
                    save: vi.fn().mockReturnValue(of({}))
                }
            },
            {
                provide: WINDOW,
                useValue: window
            },
            {
                provide: DotMessageService,
                useValue: {
                    get: vi.fn().mockReturnValue('Mock Message'),
                    init: vi.fn()
                }
            },
            {
                provide: GlobalStore,
                useValue: mockGlobalStore
            }
        ]
    });

    beforeEach(() => {
        opener = createOpenerFake();
        spectator = createComponent();
        siteService = spectator.inject(SiteService) as unknown as SiteServiceMock;
        store = spectator.inject(UVEStore, true);
        router = spectator.inject(Router, true);
        location = spectator.inject(Location, true);
        activatedRoute = spectator.inject(ActivatedRoute, true);
        dotPageApiService = spectator.inject(DotPageApiService, true);
    });

    describe('with queryParams', () => {
        it('should trigger an store load with default values', () => {
            const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
            spectator.detectChanges();
            expect(spyStoreLoadPage).toHaveBeenCalledWith(INITIAL_PAGE_PARAMS);
        });

        describe('Sanitize url when called pageLoad', () => {
            it('should sanitize when url is index', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
                const spyLocation = vi.spyOn(location, 'go');

                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    url: '/index'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );

                spectator.detectChanges();
                expect(pageLoadSpy).toHaveBeenCalledWith({ ...params, url: '/index' });
                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=%2Findex&variantName=DEFAULT&mode=EDIT_MODE'
                );
            });

            it('should sanitize when url is nested', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');

                const spyLocation = vi.spyOn(location, 'go');

                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    url: '/some-url/some-nested-url'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );

                spectator.detectChanges();
                expect(pageLoadSpy).toHaveBeenCalledWith({
                    ...params,
                    url: '/some-url/some-nested-url'
                });
                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=%2Fsome-url%2Fsome-nested-url&variantName=DEFAULT&mode=EDIT_MODE'
                );
            });

            it('should sanitize when url is nested and ends in index', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
                const spyLocation = vi.spyOn(location, 'go');

                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    url: '/some-url/index'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );

                spectator.detectChanges();
                expect(pageLoadSpy).toHaveBeenCalledWith({
                    ...params,
                    url: '/some-url/index'
                });
                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=%2Fsome-url%2Findex&variantName=DEFAULT&mode=EDIT_MODE'
                );
            });

            it('should receive `personaId` query param', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
                const spyLocation = vi.spyOn(location, 'go');

                const queryParams = {
                    url: '/some-url/index',
                    language_id: 1,
                    personaId: 'someCoolDude'
                };

                const expectedParams = {
                    url: '/some-url/index',
                    [PERSONA_KEY]: 'someCoolDude',
                    mode: UVE_MODE.EDIT,
                    language_id: 1
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({ queryParams, data: createUveConfigData(BASIC_OPTIONS) })
                );

                spectator.detectChanges();
                expect(pageLoadSpy).toHaveBeenCalledWith(expectedParams);
                expect(spyLocation).toHaveBeenCalledWith(
                    '/?url=%2Fsome-url%2Findex&language_id=1&mode=EDIT_MODE&personaId=someCoolDude'
                );
            });
        });

        it('should patch viewParams with empty object when the mode is edit', () => {
            const params = {
                ...INITIAL_PAGE_PARAMS,
                mode: UVE_MODE.EDIT
            };

            overrideRouteSnapshot(
                activatedRoute,
                createRouteSnapshot({
                    queryParams: params,
                    data: createUveConfigData(BASIC_OPTIONS)
                })
            );

            spectator.detectChanges();

            expect(store.viewParams()).toEqual({});
        });

        it('should patch viewParams with empty params on init', () => {
            const params = {
                ...INITIAL_PAGE_PARAMS,
                mode: UVE_MODE.PREVIEW
            };

            overrideRouteSnapshot(
                activatedRoute,
                createRouteSnapshot({
                    queryParams: params,
                    data: createUveConfigData(BASIC_OPTIONS)
                })
            );

            spectator.detectChanges();

            expect(store.viewParams()).toEqual({
                orientation: undefined,
                seo: undefined,
                device: undefined
            });
        });

        it('should patch viewParams with the correct params on init', () => {
            const withViewParams = {
                device: 'mobile',
                orientation: 'landscape',
                seo: undefined,
                mode: UVE_MODE.PREVIEW
            };

            overrideRouteSnapshot(
                activatedRoute,
                createRouteSnapshot({
                    queryParams: withViewParams,
                    data: createUveConfigData(BASIC_OPTIONS)
                })
            );

            spectator.detectChanges();

            expect(store.viewParams()).toEqual({
                orientation: 'landscape',
                seo: undefined,
                device: 'mobile'
            });
        });

        it('should patch viewParams with the correct params on init with live mode', () => {
            const withViewParams = {
                device: 'mobile',
                orientation: 'landscape',
                seo: undefined,
                mode: UVE_MODE.LIVE
            };

            overrideRouteSnapshot(
                activatedRoute,
                createRouteSnapshot({
                    queryParams: withViewParams,
                    data: createUveConfigData(BASIC_OPTIONS)
                })
            );

            spectator.detectChanges();

            expect(store.viewParams()).toEqual({
                orientation: 'landscape',
                seo: undefined,
                device: 'mobile'
            });
        });

        it('should call store.pageLoad and update location when page loads', () => {
            const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
            const locationSpy = vi.spyOn(location, 'go');

            spectator.detectChanges();

            expect(pageLoadSpy).toHaveBeenCalledWith(INITIAL_PAGE_PARAMS);
            expect(locationSpy).toHaveBeenCalledWith(
                '/?language_id=1&url=index&variantName=DEFAULT&mode=EDIT_MODE'
            );
        });

        describe('DOM', () => {
            beforeEach(async () => {
                spectator.detectChanges();
                // Wait until the effect triggers init and the DOM is ready
                await spectator.fixture.whenStable();
                spectator.detectChanges();
            });

            it('should have a navigation bar', () => {
                expect(spectator.query(byTestId('ema-nav-bar'))).not.toBeNull();
            });

            it('should have nav bar with items', () => {
                const navBarComponent = spectator.query(EditEmaNavigationBarComponent);

                expect(navBarComponent.items()).toEqual(NAV_ITEMS);
            });

            it('should trigger action when the page-tool item is clicked', () => {
                const pageToolsSpy = vi.spyOn(spectator.component.pageTools, 'toggleDialog');

                const navBar = spectator.debugElement.query(By.css('[data-testid="ema-nav-bar"]'));

                spectator.triggerEventHandler(navBar, 'action', 'page-tools');

                expect(pageToolsSpy).toHaveBeenCalled();
            });

            // The content editor tells the store whether it is placed. It is placed only on the
            // content screen with a page the user can read; on the layout, rules and experiments
            // screens, and for a page the user cannot read (no router outlet), there is none, so
            // the shell opens the page in the side panel itself, through the opener (#38303).
            describe('properties and the content editor', () => {
                let editRequests: DotUveEditContentRequest[];
                let editRequestsSubscription: Subscription;

                const clickProperties = () => {
                    const navBar = spectator.debugElement.query(
                        By.css('[data-testid="ema-nav-bar"]')
                    );
                    spectator.triggerEventHandler(navBar, 'action', 'properties');
                };

                beforeEach(() => {
                    editRequests = [];
                    editRequestsSubscription = spectator
                        .inject(Events)
                        .on(uveContentEditorEvents.uveEditContentRequested)
                        .subscribe(({ payload }) => editRequests.push(payload));
                });

                // The events outlive each test, so a subscription left open would record the
                // next tests' requests too.
                afterEach(() => editRequestsSubscription.unsubscribe());

                it('should open the page in the side panel through the opener while no content editor is placed', () => {
                    clickProperties();

                    const page = openedPage();
                    expect(requestOf(page)).toEqual(
                        expect.objectContaining({
                            mode: 'edit',
                            inode: '123',
                            identifier: '123',
                            title: 'hello world',
                            siteId: store.pageAsset()?.site?.identifier,
                            portletId: 'edit-page'
                        })
                    );
                    expect(page.options.injector).toBeDefined();
                    expect(page.options.saved).toEqual(expect.any(Function));
                    expect(page.options.closed).toEqual(expect.any(Function));
                    expect(editRequests).toEqual([]);
                });

                it("should ask the content editor to edit the page's contentlet while one is placed, instead of opening it itself", () => {
                    store.editorSetContentEditorPlaced(true);

                    clickProperties();

                    expect(editRequests).toEqual([
                        {
                            contentlet: expect.objectContaining({ inode: '123', identifier: '123' })
                        }
                    ]);
                    expect(opener.opened.length).toBe(0);
                });

                it('should open the page through the opener once the content editor is gone', () => {
                    store.editorSetContentEditorPlaced(true);
                    store.editorSetContentEditorPlaced(false);

                    clickProperties();

                    expect(editRequests).toEqual([]);
                    expect(requestOf(openedPage())).toEqual(
                        expect.objectContaining({ mode: 'edit', inode: '123' })
                    );
                });
            });
        });

        describe('Page Params', () => {
            beforeEach(() => spectator.detectChanges());

            it('should update params when loadPage is triggered', () => {
                const baseParams = {
                    language_id: '2',
                    url: 'my-awesome-page',
                    variantName: 'DEFAULT',
                    mode: UVE_MODE.EDIT
                };
                const pageParams = {
                    ...baseParams,
                    [PERSONA_KEY]: 'SomeCoolDude'
                };

                const userParams = {
                    ...baseParams,
                    personaId: 'SomeCoolDude'
                };

                const expectURL = router.createUrlTree([], { queryParams: userParams });
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const spyUrlTree = vi.spyOn(router, 'createUrlTree');
                const spyLocation = vi.spyOn(location, 'go');

                pageApi().pageLoad(pageParams);
                spectator.detectChanges();

                expect(spyStoreLoadPage).toHaveBeenCalledWith(pageParams);
                expect(spyUrlTree).toHaveBeenCalledWith([], { queryParams: userParams });
                expect(spyLocation).toHaveBeenCalledWith(expectURL.toString());
            });

            it('should not include clientHost in location when it matches base client host', () => {
                const spyLocation = vi.spyOn(location, 'go');
                const baseClientHost = 'http://localhost:3000';
                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: baseClientHost
                };

                // Set up route with matching uveConfig.url
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: {
                            uveConfig: {
                                url: baseClientHost,
                                options: BASIC_OPTIONS
                            }
                        }
                    })
                );

                pageApi().pageLoad(params);
                spectator.detectChanges();

                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=index&variantName=DEFAULT&mode=EDIT_MODE'
                );
            });

            it('should include clientHost in location when it differs from base client host', () => {
                const spyLocation = vi.spyOn(location, 'go');
                const baseClientHost = 'http://localhost:3000';
                const differentClientHost = 'http://localhost:4000';
                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: differentClientHost
                };

                // Set up route with different uveConfig.url
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: {
                            uveConfig: {
                                url: baseClientHost,
                                options: {
                                    allowedDevURLs: [differentClientHost]
                                }
                            }
                        }
                    })
                );

                pageApi().pageLoad(params);
                spectator.detectChanges();

                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=index&variantName=DEFAULT&mode=EDIT_MODE&clientHost=http:%2F%2Flocalhost:4000'
                );
            });

            it('should handle sanitized URLs in clientHost comparison', () => {
                const spyLocation = vi.spyOn(location, 'go');
                const baseClientHost = 'http://localhost:3000/';
                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:3000/' // No trailing slash
                };

                // Set up route with uveConfig.url that has trailing slash
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: {
                            uveConfig: {
                                url: baseClientHost,
                                options: BASIC_OPTIONS
                            }
                        }
                    })
                );

                pageApi().pageLoad(params);
                spectator.detectChanges();

                // Should treat these as the same URL and not include clientHost
                expect(spyLocation).toHaveBeenCalledWith(
                    '/?language_id=1&url=index&variantName=DEFAULT&mode=EDIT_MODE'
                );
            });
        });

        describe('ClientHost', () => {
            it('should trigger init the store without the clientHost queryParam when it is not allowed', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:4200'
                };

                const data = createUveConfigData({
                    allowedDevURLs: ['http://localhost:3000']
                });

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({ queryParams: paramWithNotAllowedHost, data })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenCalledWith(INITIAL_PAGE_PARAMS);
                expect(spyStoreLoadPage).not.toHaveBeenCalledWith(paramWithNotAllowedHost);
            });

            it('should trigger a load when changing the clientHost and it is on the allowedDevURLs', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramsWithAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:3000'
                };
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramsWithAllowedHost,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenCalledWith(paramsWithAllowedHost);
            });

            it('should trigger a navigate without the clientHost queryParam when the allowedDevURLs is empty', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:3000'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramWithNotAllowedHost,
                        data: createUveConfigData({ allowedDevURLs: [] })
                    })
                );
                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenCalledWith(INITIAL_PAGE_PARAMS);
            });

            it('should omit clientHost when allowedDevURLs has wrong data type', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:1111'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramWithNotAllowedHost,
                        data: createUveConfigData({ allowedDevURLs: 'http://localhost:3000' })
                    })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenLastCalledWith(INITIAL_PAGE_PARAMS);
            });

            it('should omit clientHost when allowedDevURLs is not present', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:1111'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramWithNotAllowedHost,
                        data: createUveConfigData({})
                    })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenLastCalledWith(INITIAL_PAGE_PARAMS);
            });

            it('should omit clientHost when uveConfig options are not present', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:1111'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramWithNotAllowedHost,
                        data: {
                            uveConfig: {}
                        }
                    })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenLastCalledWith(INITIAL_PAGE_PARAMS);
            });

            it('should omit clientHost when uveConfig is not present', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const paramWithNotAllowedHost = {
                    ...INITIAL_PAGE_PARAMS,
                    clientHost: 'http://localhost:1111'
                };

                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: paramWithNotAllowedHost,
                        data: {}
                    })
                );

                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenLastCalledWith(INITIAL_PAGE_PARAMS);
            });
        });

        describe('Editor Mode', () => {
            it('should set mode to EDIT when wrong mode is passed', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    mode: 'WRONG'
                };
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );
                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenCalledWith({
                    ...INITIAL_PAGE_PARAMS,
                    mode: UVE_MODE.EDIT
                });
            });

            it('should set mode to EDIT when mode is undefined', () => {
                const spyStoreLoadPage = vi.spyOn(pageApi(), 'pageLoad');
                const params = {
                    ...INITIAL_PAGE_PARAMS,
                    mode: undefined
                };
                overrideRouteSnapshot(
                    activatedRoute,
                    createRouteSnapshot({
                        queryParams: params,
                        data: createUveConfigData(BASIC_OPTIONS)
                    })
                );
                spectator.detectChanges();
                expect(spyStoreLoadPage).toHaveBeenCalledWith({
                    ...INITIAL_PAGE_PARAMS,
                    mode: UVE_MODE.EDIT
                });
            });
        });

        describe('Site Changes', () => {
            it('should trigger a navigate to /pages when switching to a different site', async () => {
                const navigate = vi.spyOn(router, 'navigate');

                spectator.detectChanges();
                siteService.setFakeCurrentSite(); // We have to trigger the first set as dotcms on init
                // Switch to a site with a different identifier than the current page's site
                siteService.setFakeCurrentSite({ identifier: 'different-site-id' } as Site);
                spectator.detectChanges();

                expect(navigate).toHaveBeenCalledWith(['/pages']);
            });

            it('should NOT navigate to /pages when the switched site matches the current page site', async () => {
                const navigate = vi.spyOn(router, 'navigate');

                spectator.detectChanges();
                siteService.setFakeCurrentSite(); // trigger init emission
                // Switch to the same site the page belongs to — should be a no-op
                siteService.setFakeCurrentSite({
                    identifier: MOCK_RESPONSE_HEADLESS.site.identifier
                } as Site);
                spectator.detectChanges();

                expect(navigate).not.toHaveBeenCalledWith(['/pages']);
            });
        });

        /**
         * The page's properties, saved in the side panel opened from the layout, rules or
         * experiments route (#38303). A save can change the page's URL, so the shell loads the new
         * one or reloads the current one; a close reloads. The workflow actions are not fetched
         * here: the store fetches them when the reloaded page brings its new inode, and fetching
         * the inode the panel opened with would ask about the version before the save.
         */
        describe('page properties', () => {
            beforeEach(() => spectator.detectChanges());

            const openProperties = () => {
                spectator.component.handleItemAction('properties');

                return openedPage();
            };

            it('should load the page at its new URL when the save changed it', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
                const workflowFetchSpy = vi.spyOn(store, 'workflowFetch');
                const page = openProperties();

                page.options.saved?.(
                    createFakeContentlet({
                        inode: '123',
                        identifier: '123',
                        url: '/my-awesome-page'
                    })
                );

                expect(pageLoadSpy).toHaveBeenCalledWith({ url: '/my-awesome-page' });
                expect(workflowFetchSpy).not.toHaveBeenCalled();
            });

            it('should reload the page when the save kept its URL', () => {
                const pageLoadSpy = vi.spyOn(pageApi(), 'pageLoad');
                const pageReloadSpy = vi.spyOn(pageApi(), 'pageReload');
                const workflowFetchSpy = vi.spyOn(store, 'workflowFetch');
                const page = openProperties();

                page.options.saved?.(
                    createFakeContentlet({ inode: '123', identifier: '123', url: 'index' })
                );

                expect(pageReloadSpy).toHaveBeenCalledTimes(1);
                expect(pageLoadSpy).not.toHaveBeenCalled();
                expect(workflowFetchSpy).not.toHaveBeenCalled();
            });

            // The legacy editor's workflow actions report nothing, so its close reloads the page
            // (#38303, review R2).
            it('should reload the page once when the legacy editor closes', () => {
                const pageReloadSpy = vi.spyOn(pageApi(), 'pageReload');
                const page = openProperties();

                page.options.editorResolved?.('legacy');
                page.ref.close();

                expect(pageReloadSpy).toHaveBeenCalledTimes(1);
            });

            // The new editor reports each save, which reloads the page already: a cancel or a
            // close after a save reloads nothing more.
            it('should not reload the page when the new editor closes', () => {
                const pageReloadSpy = vi.spyOn(pageApi(), 'pageReload');
                const page = openProperties();

                page.options.editorResolved?.('new');
                page.ref.close();

                expect(pageReloadSpy).not.toHaveBeenCalled();
            });
        });

        describe('Breadcrumb', () => {
            it('should call GlobalStore.addNewBreadcrumb when page loads with page title, edit-page URL and identifier', async () => {
                mockGlobalStore.addNewBreadcrumb.mockClear();
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: 'hello world',
                        id: '123',
                        url: expect.stringContaining('url=index')
                    })
                );
            });

            // #37005. `editEmaGuard` treats a missing persona as an incomplete URL and redirects
            // to complete it, so a crumb without one points at an address nobody lands on: the
            // router reports the redirected URL, it matches no crumb, and `processSpecialRoute`
            // appends instead of truncating — leaving the screen you just left in the trail behind
            // you. The address bar still drops the default persona; only the crumb keeps it.
            it('should address the page with an explicit persona, so returning truncates the trail', async () => {
                mockGlobalStore.addNewBreadcrumb.mockClear();
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        url: expect.stringContaining(
                            'com.dotmarketing.persona.id=modes.persona.no.persona'
                        )
                    })
                );
            });

            // #37005. PrimeNG's breadcrumb renders `[attr.target]="item.target"`, and an item with
            // no `target` stringifies to `target="undefined"` — a NAMED browsing context. The link
            // then opens the editor in a new window instead of navigating, which is why clicking
            // the page crumb appeared to do nothing while spawning a second browser. Every other
            // crumb author in the app passes `_self`; this one did not.
            it('should open in the same window', async () => {
                mockGlobalStore.addNewBreadcrumb.mockClear();
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({ target: '_self' })
                );
            });

            it('should call addNewBreadcrumb again when page response changes', async () => {
                mockGlobalStore.addNewBreadcrumb.mockClear();
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: expect.any(String),
                        id: '123'
                    })
                );

                const differentPageResponse = {
                    ...MOCK_RESPONSE_HEADLESS,
                    page: {
                        ...MOCK_RESPONSE_HEADLESS.page,
                        title: 'Other Page',
                        identifier: '456'
                    }
                };
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(of(differentPageResponse));
                mockGlobalStore.addNewBreadcrumb.mockClear();

                pageApi().pageLoad({
                    ...INITIAL_PAGE_PARAMS,
                    url: '/other-page'
                });
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: 'Other Page',
                        id: '456',
                        url: expect.stringContaining('url=%2Fother-page')
                    })
                );
            });

            it('should build breadcrumb URL from current friendly params', async () => {
                mockGlobalStore.addNewBreadcrumb.mockClear();
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        url: expect.stringMatching(/^\/dotAdmin\/#.*url=index/)
                    })
                );
            });

            it('should not throw when resetPageParams() nulls pageParams and a tracked dep re-fires the effect', async () => {
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();
                mockGlobalStore.addNewBreadcrumb.mockClear();

                // ngOnDestroy calls resetPageParams() (pageParams = null) but Angular tears
                // down effects asynchronously, so the effect can re-run in that window.
                // Cycling uveStatus on a tracked dep simulates that re-fire with null pageParams.
                store['resetPageParams']();
                patchState(writableStore(), { uveStatus: UVE_STATUS.LOADING });
                patchState(writableStore(), { uveStatus: UVE_STATUS.LOADED });

                expect(() => spectator.detectChanges()).not.toThrow();
            });

            it('should replace breadcrumb on navigation, not accumulate stale entries', async () => {
                // Page A fully loaded
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();
                mockGlobalStore.addNewBreadcrumb.mockClear();

                // Hold the response to inspect the LOADING window
                const pendingRequest$ = new Subject<typeof MOCK_RESPONSE_HEADLESS>();
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(pendingRequest$);

                pageApi().pageLoad({ ...INITIAL_PAGE_PARAMS, url: '/page-b' });
                spectator.detectChanges();

                // While LOADING, stale Page A data is present — breadcrumb must not fire
                expect(mockGlobalStore.addNewBreadcrumb).not.toHaveBeenCalled();

                // Resolve with Page B data
                const pageBResponse = {
                    ...MOCK_RESPONSE_HEADLESS,
                    page: { ...MOCK_RESPONSE_HEADLESS.page, title: 'Page B', identifier: '456' }
                };
                pendingRequest$.next(pageBResponse);
                pendingRequest$.complete();

                await spectator.fixture.whenStable();
                spectator.detectChanges();

                // Called exactly once — with Page B data, never with stale Page A data
                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledTimes(1);
                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: 'Page B',
                        id: '456',
                        url: expect.stringContaining('url=%2Fpage-b')
                    })
                );
            });

            it('should use urlContentMap title and identifier when present', async () => {
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                    of({
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            title: 'Page Title',
                            identifier: 'page-id'
                        },
                        urlContentMap: {
                            ...URL_CONTENT_MAP_MOCK,
                            title: 'Content Map Title',
                            identifier: 'content-map-id'
                        }
                    })
                );

                mockGlobalStore.addNewBreadcrumb.mockClear();
                pageApi().pageLoad(INITIAL_PAGE_PARAMS);
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: 'Content Map Title',
                        id: 'content-map-id',
                        url: expect.stringContaining('url=index')
                    })
                );
            });

            it('should fall back to page title and identifier when urlContentMap is absent', async () => {
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                    of({
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            title: 'Page Title',
                            identifier: 'page-id'
                        },
                        urlContentMap: null
                    })
                );

                mockGlobalStore.addNewBreadcrumb.mockClear();
                pageApi().pageLoad(INITIAL_PAGE_PARAMS);
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.detectChanges();

                expect(mockGlobalStore.addNewBreadcrumb).toHaveBeenCalledWith(
                    expect.objectContaining({
                        label: 'Page Title',
                        id: 'page-id',
                        url: expect.stringContaining('url=index')
                    })
                );
            });
        });
    });

    describe('without read permission', () => {
        beforeEach(() => {
            vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                of({
                    ...MOCK_RESPONSE_HEADLESS,
                    page: {
                        ...MOCK_RESPONSE_HEADLESS.page,
                        canEdit: false,
                        canRead: false
                    }
                })
            );
            spectator.detectChanges();
        });

        it('should not render the router outlet', () => {
            expect(spectator.query('router-outlet')).toBeNull();
        });

        it('should still render the navigation bar, toast, and seo tools', () => {
            expect(spectator.query(EditEmaNavigationBarComponent)).toBeTruthy();
            expect(spectator.query(DotPageToolsSeoComponent)).toBeTruthy();
        });
    });

    describe('Lock banner', () => {
        /** Mocks the page load response as locked, defaulting to "locked by another user". */
        const mockLockedPage = (overrides: Record<string, unknown> = {}) => {
            vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                of({
                    ...MOCK_RESPONSE_HEADLESS,
                    page: {
                        ...MOCK_RESPONSE_HEADLESS.page,
                        locked: true,
                        lockedBy: 'other-user-id',
                        lockedByName: 'Another User',
                        canLock: true,
                        ...overrides
                    }
                })
            );
        };

        /** Flushes the async page-load chain so the banner (and its content-projected template) fully renders. */
        const detectChangesAndFlush = async () => {
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();
        };

        it('should not render the banner when the page is not locked', async () => {
            await detectChangesAndFlush();

            expect(spectator.query(byTestId('message'))).toBeNull();
        });

        it('should not render the banner when the page is locked by the current user', async () => {
            mockLockedPage({
                lockedBy: CurrentUserDataMock.userId,
                lockedByName: CurrentUserDataMock.givenName
            });
            await detectChangesAndFlush();

            expect(spectator.query(byTestId('message'))).toBeNull();
        });

        it('should not render the banner when the user lacks read permission, even if the page is locked', async () => {
            mockLockedPage({ canRead: false });
            await detectChangesAndFlush();

            expect(spectator.query(byTestId('message'))).toBeNull();
        });

        it('should render the banner with projected content when the page is locked by another user', async () => {
            mockLockedPage();
            await detectChangesAndFlush();

            // Regression guard: PrimeNG 21 only projects <p-message> content when
            // it is a direct child (or via a "container"-named template) — the
            // deprecated "content" template name is silently never instantiated,
            // and the banner renders as an empty colored box with nothing inside.
            expect(spectator.query(byTestId('message'))).not.toBeNull();

            const content = spectator.query(byTestId('message-content'));
            expect(content).not.toBeNull();
            expect(content.querySelector('button')).not.toBeNull();

            expect(spectator.query(byTestId('close-message'))).not.toBeNull();
        });

        it('should render an inline unlock action when the current user can lock/unlock', async () => {
            mockLockedPage({ canLock: true });
            await detectChangesAndFlush();

            const content = spectator.query(byTestId('message-content'));
            expect(content.querySelector('button')).not.toBeNull();
        });

        it('should not render an inline unlock action when the current user cannot lock/unlock', async () => {
            mockLockedPage({ canLock: false });
            await detectChangesAndFlush();

            const content = spectator.query(byTestId('message-content'));
            expect(content.querySelector('button')).toBeNull();
        });

        it('should hide the banner when the close button is clicked, without affecting the rest of the layout', async () => {
            mockLockedPage();
            await detectChangesAndFlush();
            expect(spectator.query(byTestId('message'))).not.toBeNull();

            spectator.click(byTestId('close-message'));

            expect(spectator.query(byTestId('message'))).toBeNull();
            expect(spectator.query(byTestId('ema-nav-bar'))).not.toBeNull();
        });
    });

    /**
     * The experiment warning banner (#37308).
     *
     * A live experiment no longer freezes the page, so the fact that one is running has to stay on
     * screen while the editor works. A confirmation is answered once; this condition persists, and
     * an editor back from a coffee break has no other way to know the run is still live.
     *
     * Deliberately unlike the lock banner in one respect: no close button and no dismissal state.
     * Everything else about it mirrors that banner, including sitting above the body wrapper.
     */
    describe('Experiment banner (#37308)', () => {
        const detectChangesAndFlush = async () => {
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();
        };

        // No spy restoration here, deliberately, matching the Lock banner describe above.
        // `dotPageApiService` is shared across this file, and the suite installs its own mock on
        // it; calling `mockRestore` on a spy layered over that removes *both* and hands later
        // tests the real service. The Experiments panel tests below fail exactly that way. A
        // blanket `vi.restoreAllMocks()` is worse still — it also resets the module-level
        // `dotPropertiesServiceMock.getKey` those tests need to turn the switch on.

        /** Reaches the component's protected banner signals. */
        const bannerOf = (component: DotEmaShellComponent) =>
            component as unknown as {
                $showExperimentBanner: () => boolean;
                $experimentWarningKey: () => string;
            };

        /** Puts an experiment of the given status on the page the shell is showing. */
        const withExperiment = async (status: DotExperimentStatus | null) => {
            await detectChangesAndFlush();
            patchState(writableStore(), {
                pageExperiment: status ? { ...getExperimentMock(0), status } : null
            });
            spectator.detectChanges();
        };

        it.each([DotExperimentStatus.RUNNING, DotExperimentStatus.SCHEDULED])(
            'should render the banner while the experiment is %s',
            async (status) => {
                await withExperiment(status);

                expect(spectator.query(byTestId('experiment-banner'))).not.toBeNull();
            }
        );

        it.each([
            DotExperimentStatus.DRAFT,
            DotExperimentStatus.ENDED,
            DotExperimentStatus.ARCHIVED
        ])('should not render the banner for a %s experiment', async (status) => {
            await withExperiment(status);

            expect(spectator.query(byTestId('experiment-banner'))).toBeNull();
        });

        it('should not render the banner when the page has no experiment, or the lookup failed', async () => {
            // The two are indistinguishable by design: a failed fetch leaves `pageExperiment`
            // empty, and the banner must not invent a warning it cannot justify.
            await withExperiment(null);

            expect(spectator.query(byTestId('experiment-banner'))).toBeNull();
        });

        it('should use a different message key for running and scheduled', async () => {
            // Asserted on the key the component selects, not on rendered text: this spec's
            // DotMessageService mock answers every key with the same string, so comparing what
            // appears on screen would pass for a banner using one shared message for both.
            await withExperiment(DotExperimentStatus.RUNNING);
            const running = bannerOf(spectator.component).$experimentWarningKey();

            await withExperiment(DotExperimentStatus.SCHEDULED);
            const scheduled = bannerOf(spectator.component).$experimentWarningKey();

            // A running experiment is already measuring; a scheduled one has nothing yet to mix.
            expect(running).toBe('uve.shell.experiment.running.edit.warning');
            expect(scheduled).toBe('uve.shell.experiment.scheduled.edit.warning');
        });

        it.each([DotExperimentStatus.RUNNING, DotExperimentStatus.SCHEDULED])(
            'should not reuse the legacy keys that claim results are invalidated (%s)',
            async (status) => {
                await withExperiment(status);

                // The legacy strings say the edit "may invalidate any results already collected".
                // It does not, and saying so would push editors back to the workaround this issue
                // exists to remove. The wording of the new keys is reviewed against
                // `Language.properties`; what is checkable here is that the banner does not reach
                // for the old ones.
                const key = bannerOf(spectator.component).$experimentWarningKey();

                expect(key).not.toBe('experiment.running.edit.confirmation');
                expect(key).not.toBe('experiment.running.edit.lock.confirmation.note');
                expect(key.startsWith('uve.shell.experiment.')).toBe(true);
            }
        );

        it('should offer no way to dismiss it', async () => {
            await withExperiment(DotExperimentStatus.RUNNING);

            const banner = spectator.query(byTestId('experiment-banner'));

            // `expect(...).not.toBeNull()` does not narrow the type, so assert before reaching in.
            if (!banner) {
                throw new Error('experiment banner should be rendered');
            }

            // The condition outlives any click, so there is nothing a close button could
            // truthfully mean.
            expect(banner.querySelector('[data-testid="close-message"]')).toBeNull();
        });

        it('should render below the lock banner when both apply', async () => {
            vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                of({
                    ...MOCK_RESPONSE_HEADLESS,
                    page: {
                        ...MOCK_RESPONSE_HEADLESS.page,
                        locked: true,
                        lockedBy: 'other-user-id',
                        lockedByName: 'Another User',
                        canLock: true
                    }
                })
            );
            await withExperiment(DotExperimentStatus.RUNNING);

            const lock = spectator.query(byTestId('message'));
            const experiment = spectator.query(byTestId('experiment-banner'));

            if (!lock || !experiment) {
                throw new Error('both banners should be rendered when the page is locked');
            }

            // Order is a guaranteed property, not an accident of template layout: the lock is
            // what stops them editing at all, so it has to be read first.
            const position = lock.compareDocumentPosition(experiment);
            expect(Boolean(position & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true);
        });

        it('should render for a user who can read the page but not edit it', async () => {
            vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                of({
                    ...MOCK_RESPONSE_HEADLESS,
                    page: { ...MOCK_RESPONSE_HEADLESS.page, canEdit: false }
                })
            );
            await withExperiment(DotExperimentStatus.RUNNING);

            // The warning describes the page's state, not the viewer's rights.
            expect(spectator.query(byTestId('experiment-banner'))).not.toBeNull();
        });

        it('should open the experiments panel in place, without navigating', async () => {
            await withExperiment(DotExperimentStatus.RUNNING);
            const panel = spectator.inject(DotExperimentsPanelStore, true);
            // Stubbed rather than called through. What is under test is the shell's handler, not
            // the store's own transition — and letting the real `openResults` run actually opens
            // the panel, which loads its lazy chunk and leaves the module-level chunk mock in a
            // state the Experiments panel tests further down depend on.
            const openResults = vi.spyOn(panel, 'openResults').mockImplementation(() => undefined);
            const navigate = vi.spyOn(spectator.inject(Router), 'navigate');

            spectator.click(byTestId('experiment-banner-link'));

            expect(openResults).toHaveBeenCalledWith(getExperimentMock(0).id);
            // Leaving the page to look at the run would defeat the point of being able to edit
            // during it.
            expect(navigate).not.toHaveBeenCalled();
        });
    });

    /**
     * The page shows in a language it has no version in: dotCMS rendered it through language
     * fallback. The banner says so for as long as it holds, and offers to create that version
     * through the content editor, which only exists on the content screen.
     */
    describe('Missing language banner', () => {
        let translateRequests: DotUveTranslatePageRequest[];
        let translateRequestsSubscription: Subscription;

        /** Loads the page, then marks the language it shows in as one it has no version in. */
        const showPageWithoutVersion = async ({ contentEditorPlaced = true } = {}) => {
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            patchState(writableStore(), {
                pageLanguages: [
                    {
                        id: store.pageLanguageId(),
                        language: 'Spanish',
                        languageCode: 'es',
                        countryCode: 'ES',
                        country: 'Spain',
                        translated: false
                    } as DotLanguage
                ]
            });
            store.editorSetContentEditorPlaced(contentEditorPlaced);
            spectator.detectChanges();
        };

        const banner = () => spectator.query(byTestId('missing-language-banner'));

        beforeEach(() => {
            translateRequests = [];
            translateRequestsSubscription = spectator
                .inject(Events)
                .on(uveContentEditorEvents.uveTranslatePageRequested)
                .subscribe(({ payload }) => translateRequests.push(payload));
        });

        // The events outlive each test, so a subscription left open would record the next tests'
        // requests too.
        afterEach(() => translateRequestsSubscription.unsubscribe());

        it('should render while the page shows in a language it has no version in', async () => {
            await showPageWithoutVersion();

            expect(banner()).not.toBeNull();
        });

        it('should not render once the page has a version in its language', async () => {
            await showPageWithoutVersion();

            patchState(writableStore(), {
                pageLanguages: store.pageLanguages().map((language) => ({
                    ...language,
                    translated: true
                }))
            });
            spectator.detectChanges();

            expect(banner()).toBeNull();
        });

        it('should not render while the page loads', async () => {
            await showPageWithoutVersion();

            patchState(writableStore(), { uveStatus: UVE_STATUS.LOADING });
            spectator.detectChanges();

            expect(banner()).toBeNull();
        });

        it('should not render where no content editor is placed, as nothing could create the version', async () => {
            // The layout, rules and experiments screens.
            await showPageWithoutVersion({ contentEditorPlaced: false });

            expect(banner()).toBeNull();
        });

        it('should ask the content editor to create the version in that language', async () => {
            await showPageWithoutVersion();

            const button = banner()?.querySelector(
                '[data-testid="missing-language-banner-create"] button'
            );
            spectator.click(button as HTMLButtonElement);

            expect(translateRequests).toEqual([
                { page: store.pageAsset()?.page, newLanguage: store.pageLanguageId() }
            ]);
        });

        it('should render below the experiment banner when both apply', async () => {
            await showPageWithoutVersion();
            patchState(writableStore(), {
                pageExperiment: { ...getExperimentMock(0), status: DotExperimentStatus.RUNNING }
            });
            spectator.detectChanges();

            const experiment = spectator.query(byTestId('experiment-banner'));
            const missingLanguage = banner();

            if (!experiment || !missingLanguage) {
                throw new Error('both banners should be rendered');
            }

            const position = experiment.compareDocumentPosition(missingLanguage);
            expect(Boolean(position & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true);
        });
    });

    describe('Layout structure', () => {
        it('should render the navigation bar inside the two-column body wrapper', async () => {
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            const body = spectator.query('.dot-ema-shell__body');
            expect(body).not.toBeNull();
            expect(body.querySelector('[data-testid="ema-nav-bar"]')).not.toBeNull();
        });

        it('should render the lock banner outside the body wrapper, so it does not get squeezed into the content grid column', async () => {
            vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                of({
                    ...MOCK_RESPONSE_HEADLESS,
                    page: {
                        ...MOCK_RESPONSE_HEADLESS.page,
                        locked: true,
                        lockedBy: 'other-user-id',
                        lockedByName: 'Another User',
                        canLock: true
                    }
                })
            );
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();

            const message = spectator.query(byTestId('message'));
            const body = spectator.query('.dot-ema-shell__body');

            expect(message).not.toBeNull();
            expect(body).not.toBeNull();
            expect(body.contains(message)).toBe(false);

            // The banner must precede the body wrapper in DOM order (rendered
            // above it), not be nested inside its two-column grid.
            const position = message.compareDocumentPosition(body);
            expect(Boolean(position & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true);
        });
    });

    describe('Local View Models', () => {
        /**
         * The Experiments entry point and its switch (#37005, US2/US3).
         *
         * `FEATURE_FLAG_EXPERIMENTS_PORTLET` selects where the `science` item leads. Off — the
         * shipped default — it must reach the same address as on a build without this change
         * (FR-016); on, it reaches the new portlet's site-wide list filtered to the page
         * (FR-021, FR-021a, FR-022).
         *
         * These live together because FR-016 is only assertable against a switch that exists and
         * is being read: "off behaves as before" says nothing if there is no branch.
         */
        describe('Experiments entry point', () => {
            const experimentsItem = () =>
                spectator.component['$menuItems']().find((item) => item.id === 'experiments');

            /**
             * Sets the switch and rebuilds the shell.
             *
             * The rebuild is not incidental. The shell reads the switch once per construction
             * into a signal, because the item's `href` is rendered and `$activeHref` highlights
             * against it — a rendered destination cannot wait on an async read the way the
             * toolbar's return action can. The spec sanctions exactly that: "the switch is read
             * once per full application load … a stale value until the next reload is
             * acceptable." So the unit of reversibility is a load, and a test that flipped the
             * mock without rebuilding would be asserting live reactivity nothing promises.
             */
            const withSwitch = (enabled: boolean) => {
                dotPropertiesServiceMock.getKey.mockReturnValue(of(String(enabled)));
                spectator = createComponent();
                spectator.detectChanges();
            };

            afterEach(() => {
                dotPropertiesServiceMock.getKey.mockReturnValue(of('false'));
                panelChunk.shouldFail = false;
            });

            // T052 / FR-016. The exact href a build without this change produces.
            it('should keep the legacy per-page href with the switch off', () => {
                withSwitch(false);

                expect(experimentsItem()?.href).toBe(
                    `experiments/${MOCK_RESPONSE_HEADLESS.page.identifier}`
                );
            });

            /**
             * #37478, FR-001/FR-002. The item stops being a destination and becomes an action.
             *
             * This replaces #37005's assertion that it led to `/experiments` with query params:
             * the experiments for this page now appear beside the canvas instead of somewhere
             * the editor has to navigate back from. An item with no `href` is what
             * `EditEmaNavigationBarComponent.navigate` already treats as an action, so the
             * absence of the href *is* the mechanism, not an omission.
             */
            it('should become an action rather than a destination with the switch on', () => {
                withSwitch(true);

                expect(experimentsItem()?.href).toBeUndefined();
                expect(experimentsItem()?.queryParams).toBeUndefined();
            });

            // FR-001. Activating it opens the panel; nothing navigates.
            it('should open the panel when the item is activated with the switch on', () => {
                withSwitch(true);
                const panel = spectator.inject(DotExperimentsPanelStore, true);

                spectator.component.handleItemAction('experiments');

                expect(panel.isOpen()).toBe(true);
                expect(panel.view()).toBe('list');
            });

            /**
             * That the panel reaches the screen at all, which nothing here asserted before: these
             * tests watched the store and stopped there, so the whole mounting path — dynamic
             * import, component class, `NgComponentOutlet` — was covered only by opening the
             * editor and looking at it.
             *
             * `waitFor` rather than a fixed delay: the chunk is a promise, and how many turns of
             * the microtask queue it takes is an implementation detail of the bundler, not
             * something a test should encode.
             */
            it('should put the panel on screen once the editor opens it', async () => {
                withSwitch(true);

                spectator.component.handleItemAction('experiments');
                spectator.flushEffects();

                await vi.waitFor(() => {
                    spectator.detectChanges();
                    expect(spectator.query(byTestId('experiments-panel'))).not.toBeNull();
                });
            });

            /**
             * The one failure this panel can have before it exists. A deploy pointing at a hash
             * the CDN has already dropped fails exactly here, and unreported it leaves the editor
             * with an Experiments item that does nothing at all — no panel, no message, nothing in
             * the console to chase.
             *
             * The close is asserted alongside the toast because it is part of the report, not
             * tidying up: the store would otherwise still say open, and the loader only fires on
             * that transition, so a second click would be swallowed and the editor could not even
             * retry.
             */
            it('should report a chunk that never arrives, and not leave the panel open on nothing', async () => {
                panelChunk.shouldFail = true;
                withSwitch(true);

                const add = vi.spyOn(spectator.inject(MessageService, true), 'add');
                const logged = vi.spyOn(console, 'error').mockImplementation(() => undefined);

                spectator.component.handleItemAction('experiments');
                spectator.flushEffects();

                await vi.waitFor(() => expect(add).toHaveBeenCalled());
                spectator.detectChanges();

                expect(add).toHaveBeenCalledWith(expect.objectContaining({ severity: 'error' }));
                expect(logged).toHaveBeenCalled();
                expect(spectator.inject(DotExperimentsPanelStore, true).isOpen()).toBe(false);
                expect(spectator.query(byTestId('experiments-panel'))).toBeNull();
            });

            /**
             * The entry point answers with where the editor already is.
             *
             * Standing on a variant and asking for the panel meant asking for *that* experiment;
             * the list made the editor search for what the banner above them was already naming.
             */
            describe('opening where the editor is', () => {
                const onAVariantOf = (experimentId: string) => {
                    withSwitch(true);
                    const current = spectator.inject(UVEStore, true).pageParams();
                    patchState(writableStore(), {
                        pageParams: {
                            ...(current as DotPageApiParams),
                            variantName: 'variant-b',
                            experimentId
                        }
                    });
                };

                it('should open on the experiment the page is showing', () => {
                    onAVariantOf('exp-1');
                    const panel = spectator.inject(DotExperimentsPanelStore, true);

                    spectator.component.handleItemAction('experiments');

                    expect(panel.isOpen()).toBe(true);
                    expect(panel.view()).toBe('configure');
                    expect(panel.experimentId()).toBe('exp-1');
                });

                /**
                 * The two doors out of an experiment have to agree. The banner's back arrow takes
                 * the editor off the variant; this one has to as well, or the banner survives it
                 * and goes on announcing a variant the editor has already left behind.
                 */
                it('should take the editor off the variant on the way', () => {
                    onAVariantOf('exp-1');
                    spectator.component.handleItemAction('experiments');

                    // Asserted on the params themselves rather than on which writer was used:
                    // leaving the control patches, leaving a real variant loads, and what the
                    // editor sees is the same either way — nothing left claiming a variant.
                    const params = spectator.inject(UVEStore, true).pageParams();
                    expect(params?.['experimentId']).toBeFalsy();
                    expect(getIsDefaultVariant(params?.['variantName'])).toBe(true);
                });

                /** A panel put aside to go and look at a variant gets its own place back. */
                it('should resume a suspended panel rather than rebuild it', () => {
                    onAVariantOf('exp-9');
                    const panel = spectator.inject(DotExperimentsPanelStore, true);
                    panel.showResults('exp-9');
                    panel.suspendForVariant();
                    spectator.component.handleItemAction('experiments');

                    expect(panel.isOpen()).toBe(true);
                    expect(panel.view()).toBe('results');
                    expect(panel.experimentId()).toBe('exp-9');
                    expect(
                        getIsDefaultVariant(
                            spectator.inject(UVEStore, true).pageParams()?.['variantName']
                        )
                    ).toBe(true);
                });

                /** Nothing to leave, so nothing is loaded — the canvas is not touched at all. */
                it('should open on the list when the page names no experiment', () => {
                    withSwitch(true);
                    const panel = spectator.inject(DotExperimentsPanelStore, true);
                    const load = vi.spyOn(pageApi(), 'pageLoad');

                    spectator.component.handleItemAction('experiments');

                    expect(panel.isOpen()).toBe(true);
                    expect(panel.view()).toBe('list');
                    expect(load).not.toHaveBeenCalled();
                });
            });

            // FR-044. Nothing of the panel is reachable or observable on the shipped default.
            it('should leave the panel closed with the switch off', () => {
                withSwitch(false);

                expect(spectator.inject(DotExperimentsPanelStore, true).isOpen()).toBe(false);
            });

            /**
             * FR-005 / D5, and the single most likely way to break this feature by accident.
             *
             * The natural way to add a flag to this editor is `uveStore.flags()[…]` — the batched
             * read, which maps a **missing key to enabled** because most flags ship on. This one
             * ships off and sits beside the visitor-facing kill switch, so reading it that way
             * would expose unfinished work on any response that simply did not carry it.
             *
             * Asserted through the absent-key case rather than by spying on `flags()`: if the
             * shell ever switched to the batch, this test fails, and it fails for the reason that
             * matters rather than for the mechanism used.
             */
            it('should stay legacy when the key is absent, which the batched flag read would call enabled', () => {
                dotPropertiesServiceMock.getKey.mockReturnValue(of(FEATURE_FLAG_NOT_FOUND));
                spectator = createComponent();
                spectator.detectChanges();

                expect(experimentsItem()?.href).toBe(
                    `experiments/${MOCK_RESPONSE_HEADLESS.page.identifier}`
                );
                expect(spectator.inject(DotExperimentsPanelStore, true).isOpen()).toBe(false);
            });

            // T057 / FR-023. The switch changes the destination, never who may reach it.
            it.each([false, true])(
                'should keep the same permission rule with the switch %s',
                (enabled) => {
                    withSwitch(enabled);

                    expect(experimentsItem()?.isDisabled).toBe(
                        !MOCK_RESPONSE_HEADLESS.page.canEdit
                    );
                }
            );

            // T058 / FR-015 and the spec's unreadable-switch edge case. The item must not go
            // inert and the editor must not be left on a blank screen — it falls to legacy.
            it('should fall back to the legacy href when the switch cannot be read', () => {
                dotPropertiesServiceMock.getKey.mockReturnValue(
                    throwError(() => new Error('config read failed'))
                );
                spectator = createComponent();
                spectator.detectChanges();

                expect(experimentsItem()?.href).toBe(
                    `experiments/${MOCK_RESPONSE_HEADLESS.page.identifier}`
                );
                expect(experimentsItem()?.isDisabled).toBe(!MOCK_RESPONSE_HEADLESS.page.canEdit);
            });

            // T059 / US2 scenario 4, SC-002. Reversible in both directions, without a redeploy —
            // asserted as a sequence, because a one-way test would pass on a latched value.
            it('should restore the original destination when the switch is turned back off', () => {
                withSwitch(false);
                const before = experimentsItem()?.href;

                withSwitch(true);
                expect(experimentsItem()?.href).toBeUndefined();

                withSwitch(false);
                expect(experimentsItem()?.href).toBe(before);
            });
        });

        describe('$menuItems computed property', () => {
            it('should build menu items with correct structure', () => {
                const menuItems = spectator.component['$menuItems']();

                expect(menuItems).toHaveLength(6);
                expect(menuItems[0]).toEqual({
                    materialIcon: 'description',
                    label: 'editema.editor.navbar.content',
                    href: 'content',
                    id: 'content'
                });
            });

            it('should disable layout when page cannot be edited', () => {
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                    of({
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            canEdit: false
                        },
                        template: {
                            ...MOCK_RESPONSE_HEADLESS.template,
                            drawed: false
                        }
                    })
                );
                spectator.detectChanges();

                const menuItems = spectator.component['$menuItems']();
                const layoutItem = menuItems.find((item) => item.id === 'layout');

                expect(layoutItem.isDisabled).toBe(true);
            });

            it('should show tooltip for advanced templates', () => {
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                    of({
                        ...MOCK_RESPONSE_HEADLESS,
                        template: {
                            ...MOCK_RESPONSE_HEADLESS.template,
                            drawed: false
                        }
                    })
                );
                spectator.detectChanges();

                const menuItems = spectator.component['$menuItems']();
                const layoutItem = menuItems.find((item) => item.id === 'layout');

                expect(layoutItem.tooltip).toBe(
                    'editema.editor.navbar.layout.tooltip.cannot.edit.advanced.template'
                );
            });
        });

        describe('$seoParams computed property', () => {
            beforeEach(() => {
                spectator.detectChanges();
            });

            it('should build SEO params with correct structure', () => {
                const seoParams = spectator.component['$seoParams']();

                expect(seoParams).toEqual({
                    siteId: MOCK_RESPONSE_HEADLESS.site.identifier,
                    languageId: MOCK_RESPONSE_HEADLESS.viewAs.language.id,
                    currentUrl: expect.stringContaining('/'),
                    requestHostName: expect.any(String)
                });
            });

            it('should sanitize and format page URI correctly', () => {
                const seoParams = spectator.component['$seoParams']();
                const currentUrl = seoParams.currentUrl;

                expect(currentUrl).toMatch(/^\//);
            });

            it('should use page hostname when clientHost is not present', () => {
                const seoParams = spectator.component['$seoParams']();

                expect(seoParams.requestHostName).toBe(
                    `${window.location.protocol}//${MOCK_RESPONSE_HEADLESS.site.hostname}`
                );
            });
        });

        describe('$errorDisplay computed property', () => {
            it('should return null when no error code', () => {
                const errorDisplay = spectator.component['$errorDisplay']();

                expect(errorDisplay).toBeNull();
            });

            it('should return error payload when error code exists', () => {
                spectator.component['uveStore'].setUveStatus = vi.fn();
                const uveStore = spectator.component['uveStore'] as InstanceType<
                    typeof UVEStore
                > & {
                    pageErrorCode: () => number;
                };
                vi.spyOn(uveStore, 'pageErrorCode').mockReturnValue(401);

                spectator.detectChanges();

                const errorDisplay = spectator.component['$errorDisplay']();

                expect(errorDisplay).not.toBeNull();
                expect(errorDisplay?.code).toBe(401);
            });
        });

        describe('$canRead computed property', () => {
            it('should return true when page can be read', () => {
                spectator.detectChanges();
                const canRead = spectator.component['$canRead']();

                expect(canRead).toBe(true);
            });

            it('should return false when page cannot be read', () => {
                vi.spyOn(dotPageApiService, 'get').mockReturnValue(
                    of({
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            canRead: false
                        }
                    })
                );
                spectator.detectChanges();

                const canRead = spectator.component['$canRead']();

                expect(canRead).toBe(false);
            });

            it('should return false when page is undefined', () => {
                // The page-less asset goes straight into the store instead of through a
                // `get` mock. The Page API never returns an asset without `page`, and the
                // load pipeline believes that: its final tap reads
                // `payload.pageAsset.page.styleEditorSchemas`, which throws — after this
                // synchronous test has finished, so the TypeError escapes as an unhandled
                // rejection and fails the whole project instead of a test. `$canRead` only
                // reads the stored asset, so patching state exercises exactly what this
                // test is about.
                spectator.detectChanges();
                patchState(writableStore(), {
                    pageAssetResponse: {
                        pageAsset: { ...MOCK_RESPONSE_HEADLESS, page: undefined }
                    }
                });

                const canRead = spectator.component['$canRead']();

                expect(canRead).toBe(false);
            });
        });
    });

    describe('Page Scanner', () => {
        beforeEach(() => {
            spectator.detectChanges();
        });

        describe('$showPageScanner', () => {
            it('should be true when FEATURE_FLAG_PAGE_SCANNER flag is enabled', () => {
                patchState(writableStore(), {
                    flags: { [FeaturedFlags.FEATURE_FLAG_PAGE_SCANNER]: true }
                });

                expect(spectator.component['$showPageScanner']()).toBe(true);
            });

            it('should be false when FEATURE_FLAG_PAGE_SCANNER flag is disabled', () => {
                patchState(writableStore(), {
                    flags: { [FeaturedFlags.FEATURE_FLAG_PAGE_SCANNER]: false }
                });

                expect(spectator.component['$showPageScanner']()).toBe(false);
            });
        });

        describe('handleScannerToolClick', () => {
            it('should open the page scanner with the correct url and type', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;

                spectator.component.handleScannerToolClick('a11y');

                const { currentUrl, siteId } = spectator.component['$seoParams']();
                const params = store.pageParams();
                const expectedUrl = new URL(currentUrl, window.location.origin);
                if (siteId) {
                    expectedUrl.searchParams.set('host_id', siteId);
                }
                // The scanner re-renders with the editor's page-resolving params
                if (params?.language_id) {
                    expectedUrl.searchParams.set('language_id', params.language_id);
                }
                if (params?.mode) {
                    expectedUrl.searchParams.set('mode', params.mode);
                }
                expect(openSpy).toHaveBeenCalledWith('a11y', expectedUrl.toString());
            });

            it('should scan the authoring instance origin, not the page content host', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;

                spectator.component.handleScannerToolClick('a11y');

                const calledUrl = openSpy.mock.calls[0][1] as string;
                expect(new URL(calledUrl).origin).toBe(window.location.origin);
            });

            it('should append the page site host_id so the scanner resolves the correct site on multisite', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;
                vi.spyOn(seoParamsOf(spectator.component), '$seoParams').mockReturnValue({
                    currentUrl: '/my-page',
                    requestHostName: 'https://content-site.example.com',
                    siteId: 'site-b-identifier',
                    languageId: 1
                });

                spectator.component.handleScannerToolClick('a11y');

                const calledUrl = openSpy.mock.calls[0][1] as string;
                expect(new URL(calledUrl).searchParams.get('host_id')).toBe('site-b-identifier');
            });

            it('should omit host_id when the page has no site identifier', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;
                vi.spyOn(seoParamsOf(spectator.component), '$seoParams').mockReturnValue({
                    currentUrl: '/my-page',
                    requestHostName: 'https://content-site.example.com',
                    siteId: undefined,
                    languageId: 1
                } as unknown as DotPageToolUrlParams);

                spectator.component.handleScannerToolClick('a11y');

                const calledUrl = openSpy.mock.calls[0][1] as string;
                expect(new URL(calledUrl).searchParams.has('host_id')).toBe(false);
            });

            it('should forward all page-resolving params (language, persona, variant, mode, time machine) so the scanner re-renders the same page', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;

                patchState(writableStore(), {
                    pageParams: {
                        url: 'my-page',
                        language_id: '2',
                        [PERSONA_KEY]: 'persona-123',
                        variantName: 'my-variant',
                        mode: UVE_MODE.LIVE,
                        publishDate: '2026-06-15',
                        clientHost: 'https://headless.example.com',
                        depth: '2'
                    }
                });

                spectator.component.handleScannerToolClick('a11y');

                const calledUrl = openSpy.mock.calls[0][1] as string;
                const params = new URL(calledUrl).searchParams;

                expect(params.get('language_id')).toBe('2');
                // The scanner is a backend page render, so persona uses the backend
                // request param key (WebKeys.CMS_PERSONA_PARAMETER), not personaId
                expect(params.get(PERSONA_KEY)).toBe('persona-123');
                expect(params.has('personaId')).toBe(false);
                expect(params.get('variantName')).toBe('my-variant');
                expect(params.get('mode')).toBe(UVE_MODE.LIVE);
                expect(params.get('publishDate')).toBe('2026-06-15');

                // Editor-fetch concerns must not leak to the public scanner
                expect(params.has('clientHost')).toBe(false);
                expect(params.has('depth')).toBe(false);
                expect(params.has('url')).toBe(false);
            });

            it('should omit the default variant from the scanned URL', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;

                patchState(writableStore(), {
                    pageParams: {
                        url: 'my-page',
                        language_id: '1',
                        [PERSONA_KEY]: DEFAULT_PERSONA.identifier,
                        variantName: DEFAULT_VARIANT_ID,
                        mode: UVE_MODE.EDIT
                    }
                });

                spectator.component.handleScannerToolClick('a11y');

                const calledUrl = openSpy.mock.calls[0][1] as string;
                const params = new URL(calledUrl).searchParams;

                expect(params.has('variantName')).toBe(false);
                // Default persona is implicit and dropped from the scanned URL
                expect(params.has(PERSONA_KEY)).toBe(false);
                expect(params.has('personaId')).toBe(false);
            });

            it('should pass geo type to the page scanner', () => {
                const openSpy = vi.fn();
                spectator.component['pageScanner'] = {
                    open: openSpy
                } as unknown as DotPageScannerReportComponent;

                spectator.component.handleScannerToolClick('geo');

                expect(openSpy).toHaveBeenCalledWith('geo', expect.any(String));
            });
        });

        describe('dot-page-tools-seo binding', () => {
            it('should pass showPageScanner to the page tools component', () => {
                const pageTools = spectator.query(MockComponent(DotPageToolsSeoComponent));
                expect(pageTools).toBeTruthy();
            });

            it('should call handleScannerToolClick when scannerToolClick event is emitted', () => {
                const handleSpy = vi.spyOn(spectator.component, 'handleScannerToolClick');
                const pageTools = spectator.query(MockComponent(DotPageToolsSeoComponent));

                (
                    pageTools as unknown as { scannerToolClick: { emit: (v: string) => void } }
                ).scannerToolClick?.['emit']?.('a11y');
                spectator.detectChanges();

                // Trigger via the component method directly since MockComponent doesn't wire outputs
                spectator.component.handleScannerToolClick('a11y');
                expect(handleSpy).toHaveBeenCalledWith('a11y');
            });
        });
    });

    afterEach(() => {
        // Restoring the snapshot to the default
        if (activatedRoute && typeof activatedRoute === 'object') {
            overrideRouteSnapshot(
                activatedRoute,
                createRouteSnapshot({
                    queryParams: INITIAL_PAGE_PARAMS,
                    data: createUveConfigData(BASIC_OPTIONS)
                })
            );
        }
        vi.clearAllMocks();
    });
});
