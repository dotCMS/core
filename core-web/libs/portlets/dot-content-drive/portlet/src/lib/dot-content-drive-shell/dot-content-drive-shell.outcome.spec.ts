import {
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { of, Subject } from 'rxjs';
import { Mock, Mocked, beforeEach, describe, expect, it, vi } from 'vitest';

import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Signal, signal, WritableSignal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

import { MessageService } from 'primeng/api';
import { DialogService } from 'primeng/dynamicdialog';

import {
    AddToBundleService,
    DotAlertConfirmService,
    DotContentSearchService,
    DotContentTypeService,
    DotCurrentUserService,
    DotFolderService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService,
    DotPropertiesService,
    DotRouterService,
    DotSiteService,
    DotFolderBulkDeleteRefusalKind,
    DotSystemConfigService,
    DotUploadFileService,
    DotWorkflowActionsFireService,
    DotWorkflowEventHandlerService,
    DotWorkflowsActionsService,
    PushPublishService,
    DotWorkflowService
} from '@dotcms/data-access';
import { LoggerService, StringUtils } from '@dotcms/dotcms-js';
import { DotCMSContentTypeField, DotContentDriveItem } from '@dotcms/dotcms-models';
import {
    DotEditContentOpenerService,
    DotEditContentOpenOptions,
    DotEditContentRequest,
    DotPanelUrlStateService,
    DotSourceEditorRequest
} from '@dotcms/edit-content';
import { GlobalStore } from '@dotcms/store';
import { DotSidePanelConfig, DotSidePanelRef, DotSidePanelService } from '@dotcms/ui';
import { DOT_SYSTEM_CONFIG_SERVICE_MOCK, mockLocales } from '@dotcms/utils-testing';

import { DotContentDriveShellComponent } from './dot-content-drive-shell.component';

import { DotContentDriveGridCardComponent } from '../components/dot-content-drive-grid-card/dot-content-drive-grid-card.component';
import {
    DEFAULT_PAGE,
    DEFAULT_PAGINATION,
    DIALOG_TYPE,
    SUCCESS_MESSAGE_LIFE,
    WARNING_MESSAGE_LIFE
} from '../shared/constants';
import {
    MOCK_ITEMS,
    MOCK_ROUTE,
    MOCK_SEARCH_RESPONSE,
    MOCK_SITES,
    MOCK_BASE_TYPES
} from '../shared/mocks';
import {
    DotContentDriveDialog,
    DotContentDriveActionExecution,
    DotContentDriveActionExecutionResult,
    DotContentDriveDialogDrillDown,
    DotContentDriveSortOrder,
    DotContentDriveStatus
} from '../shared/models';
import { DotContentDriveNavigationService } from '../shared/services';
import { provideContentDriveFieldFilterHost } from '../store/content-drive-field-filter-host';
import { provideContentDriveFilterFacade } from '../store/content-drive-filter-facade';
import { DotContentDriveStore } from '../store/dot-content-drive.store';

/**
 * The side panels open through a fake `DotSidePanelService`, so their content is never rendered.
 * The real loaders start an `import()` nothing here waits for, which can still be loading when the
 * file ends and then fails the run; these hand over a stand-in instead. Each still returns a
 * promise, which is how `sourcePanel()` tells the lazily loaded panel apart.
 */
vi.mock('@dotcms/edit-content', async () => {
    class SidePanelContentStub {}

    return {
        ...(await vi.importActual<typeof import('@dotcms/edit-content')>('@dotcms/edit-content')),
        loadDotEditContentSidePanel: () => Promise.resolve(SidePanelContentStub),
        loadDotSourceEditorSidePanel: () => Promise.resolve(SidePanelContentStub)
    };
});

// Backs the navigation service mock's readonly `$editPanelRequest`: the one request for either
// editor (#38303). Typed (not cast) so tests get a compile-checked payload; reset in the shared
// beforeEach for isolation.
const editPanelRequestSignal: WritableSignal<DotEditContentRequest | null> = signal(null);
/**
 * The address bar, as the Location double below keeps it: the last URL written, as the browser
 * does. Reset per test.
 */
let currentUrl = '';
// Backs the mock's `$forceLegacyEditor`: "switch to the old editor" forces the legacy editor, and the
// panel reopens in it (#38303).
const forceLegacyEditorSignal = signal(false);
/**
 * The Edit Permissions dialog the shell opens through `DialogService` (#37759, FR-030). `onClose`
 * is a subject so a test can close it the way PrimeNG does.
 */
let permissionsDialogClose$ = new Subject<unknown>();
const permissionsDialogRef = {
    get onClose() {
        return permissionsDialogClose$.asObservable();
    },
    close: vi.fn(() => permissionsDialogClose$.next(undefined))
};
const dialogServiceOpen = vi.fn(() => permissionsDialogRef);

// Backs the mock's `sourceEditor`: the file the Edit Code panel shows.
const sourceEditorSignal: WritableSignal<DotSourceEditorRequest | null> = signal(null);
// Reset per test rather than re-created, so the store mock never captures a stale one.
/** Nothing refused by default; the refusal tests set it. */
const folderDeleteRefusalSignal: WritableSignal<DotFolderBulkDeleteRefusalKind | undefined> =
    signal(undefined);
/** Why a folder duplication never became a run, as the store holds it (#37062). */
const folderDuplicateRefusalSignal: WritableSignal<string | undefined> = signal(undefined);
// How many folders one duplicate or delete may carry; `null` is no ceiling advertised.
const folderDuplicateMaxPathsSignal: WritableSignal<number | null> = signal(null);
const folderDeleteMaxPathsSignal: WritableSignal<number | null> = signal(null);
const canAddChildrenSignal: WritableSignal<boolean> = signal(true);
// The site-level answer the drop guard falls back to at the root.
const siteCanAddChildrenSignal: WritableSignal<boolean | undefined> = signal(undefined);
const systemHostCanReadSignal = signal(true);
const allSiteContentSelectedSignal = signal(false);
// The listing on show (#37930). Module-level and reset per test, like the signals above.
const viewTypeSignal: WritableSignal<'list' | 'card'> = signal('list');

/** A side panel the shell opened, as the fake {@link DotSidePanelService} records it. */
interface OpenedPanel {
    component: unknown;
    config: DotSidePanelConfig;
    ref: { closed: Subject<void>; close: Mock; requestClose: Mock };
}

/** Stands in for the root side-panel outlet: records each panel opened, renders none. */
const createSidePanelsFake = () => {
    const opened: OpenedPanel[] = [];

    return {
        opened,
        // Wide by default: no panel collapses the main navigation or the tree.
        collapsesNavigation: vi.fn().mockReturnValue(false),
        open: vi.fn((component: unknown, config: DotSidePanelConfig) => {
            const closed = new Subject<void>();
            const ref = {
                closed,
                close: vi.fn(() => {
                    closed.next();
                    closed.complete();
                }),
                requestClose: vi.fn()
            };
            opened.push({ component, config, ref });

            return ref;
        })
    };
};

// Re-created before each test and read through a factory, so each test gets its own.
let sidePanels: ReturnType<typeof createSidePanelsFake>;

/** Content the shell opened through the opener, as the fake {@link DotEditContentOpenerService} records it. */
interface OpenedContent {
    request: DotEditContentRequest | Signal<DotEditContentRequest>;
    options: DotEditContentOpenOptions;
    ref: DotSidePanelRef;
}

/**
 * Stands in for the opener: records each open and hands back a real panel ref, so `closed` and
 * `isClosed` behave as the outlet's would. Like the real opener, it reports `closed` from the ref.
 * `requestClose` is a spy that does nothing, as a guard holding the panel open would.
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
                vi.spyOn(ref, 'requestClose').mockImplementation(() => undefined);
                ref.closed.subscribe(() => options.closed?.());
                opened.push({ request, options, ref });

                return ref;
            }
        )
    };
};

// Re-created before each test, like `sidePanels`.
let opener: ReturnType<typeof createOpenerFake>;

/**
 * The shell's outcome reporting: the toasts and reloads that follow a workflow action, an upload,
 * a folder copy or delete, and a CSV import. Moved out of dot-content-drive-shell.component.spec.ts
 * because that file sits at the test worker's memory ceiling (1 GB per vmForks worker) and ran out
 * of heap in CI, as the deep-link tests did before (#37965). The setup is the same as there.
 */
describe('DotContentDriveShellComponent (outcomes)', () => {
    let spectator: Spectator<DotContentDriveShellComponent>;
    let store: Mocked<InstanceType<typeof DotContentDriveStore>>;
    let messageService: SpyObject<MessageService>;
    let filtersSignal: ReturnType<typeof signal>;
    let statusSignal: ReturnType<typeof signal<DotContentDriveStatus>>;
    // Reactive so the shell's syncDialogEffect reacts (mirrors the real SignalStore signal).
    let dialogSignal: WritableSignal<DotContentDriveDialog | undefined>;
    let pageLeaveRequestSubject: Subject<void>;
    let dotMessageService: SpyObject<DotMessageService>;
    let selectedItemsSignal: WritableSignal<DotContentDriveItem[]>;
    // Header override published by a dialog body that has drilled into a sub-screen.
    let dialogDrillDownSignal: WritableSignal<DotContentDriveDialogDrillDown | undefined>;
    // Result of a finished workflow action, which the shell turns into a toast.
    let actionExecutionResultSignal: WritableSignal<
        DotContentDriveActionExecutionResult | undefined
    >;
    // Reactive so the shell's $extraColumns computed recomputes when the fields change.
    let showInListFieldsSignal: WritableSignal<DotCMSContentTypeField[]>;

    // The run the toolbar surface speaks for, driven from here so the shell's status-toast effect
    // can be exercised. Only unmarked runs reach it; the store's own computed does that filtering.
    const toolbarRunSignal = signal<DotContentDriveActionExecution | undefined>(undefined);
    const toolbarRunCountSignal = signal(0);

    const createComponent = createComponentFactory({
        component: DotContentDriveShellComponent,
        providers: [
            GlobalStore,
            mockProvider(DotSiteService, {
                getCurrentSite: vi.fn().mockReturnValue(of(MOCK_SITES[0]))
            }),
            mockProvider(DotContentSearchService, {
                get: vi.fn().mockReturnValue(of(MOCK_SEARCH_RESPONSE))
            }),
            mockProvider(ActivatedRoute, MOCK_ROUTE),
            mockProvider(DotSystemConfigService, DOT_SYSTEM_CONFIG_SERVICE_MOCK),
            // The folder context menu confirms folder deletes through this.
            mockProvider(DotAlertConfirmService, { confirm: vi.fn() }),
            mockProvider(DotContentTypeService, {
                // The toolbar asks which base types the New menu offers as soon as it opens.
                getAvailableBaseTypes: vi
                    .fn()
                    .mockReturnValue(of(['CONTENT', 'WIDGET', 'HTMLPAGE'])),
                getAllContentTypes: vi.fn().mockReturnValue(of(MOCK_BASE_TYPES)),
                getContentTypes: vi.fn().mockImplementation(() => of([]))
            }),
            mockProvider(DotLanguagesService, {
                get: vi.fn().mockReturnValue(of())
            }),
            mockProvider(DotFolderService, {
                getFolders: vi.fn().mockReturnValue(of([]))
            }),
            mockProvider(DotUploadFileService, {
                uploadFileByBaseType: vi.fn().mockReturnValue(of({})),
                uploadFilesByBaseType: vi.fn().mockReturnValue(
                    of({
                        kind: 'accepted',
                        handle: { jobId: 'job-1', statusUrl: '/api/v1/jobs/job-1/status' }
                    })
                )
            }),
            provideHttpClient(),
            // The panel is behind `@defer`; once it resolves, it mounts the real editor chain,
            // which can make HTTP calls no test here mocks explicitly (e.g. languages). Without
            // this, an unmocked call attempts a real network fetch and fails the test.
            provideHttpClientTesting(),
            // The store composes withFlags, which fetches feature flags on init; stub it.
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotMessageService, {
                get: vi.fn().mockImplementation((key: string) => key)
            }),
            mockProvider(DotContentDriveNavigationService, {
                editContent: vi.fn(),
                createContent: vi.fn(),
                closeEditPanel: vi.fn(),
                openEditByIdentifier: vi.fn(),
                $editPanelRequest: editPanelRequestSignal,
                $forceLegacyEditor: forceLegacyEditorSignal
            }),
            // Edit Code registers its panel here; the Edit Content panel does so through the opener.
            mockProvider(DotPanelUrlStateService, { register: vi.fn(), clear: vi.fn() }),
            LoggerService,
            StringUtils,
            mockProvider(PushPublishService, {
                // The store resolves this on init, and both the Action Center's Push Publish row and
                // the folder context menu's Push Publish item gate on the result. An empty answer
                // disables them, which is all the shell's own tests need.
                getEnvironments: vi.fn().mockReturnValue(of([]))
            }),
            mockProvider(AddToBundleService, {
                getBundles: vi.fn().mockReturnValue(of([])),
                addToBundle: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DotHttpErrorManagerService),
            { provide: DotSidePanelService, useFactory: () => sidePanels },
            { provide: DotEditContentOpenerService, useFactory: () => opener }
        ],
        componentProviders: [
            // The shell provides it for the store, which loads the workflow filter's schemes.
            mockProvider(DotWorkflowService, { getSteps: vi.fn(() => of([])) }),
            DotContentDriveStore,
            mockProvider(DialogService, { open: dialogServiceOpen }),
            provideContentDriveFilterFacade(),
            // The toolbar renders for real here, "More" overflow included, so its own seam has to
            // be provided the same way the shell provides it in production.
            provideContentDriveFieldFilterHost()
        ],
        overrideComponents: [
            [
                DotContentDriveShellComponent,
                {
                    // The card has its own spec. Rendering real cards here pushed this file past
                    // Node's heap limit.
                    remove: { imports: [DotContentDriveGridCardComponent] },
                    add: { imports: [MockComponent(DotContentDriveGridCardComponent)] }
                }
            ]
        ],
        detectChanges: false
    });

    beforeEach(() => {
        sidePanels = createSidePanelsFake();
        opener = createOpenerFake();
        canAddChildrenSignal.set(true);
        siteCanAddChildrenSignal.set(undefined);
        systemHostCanReadSignal.set(true);
        allSiteContentSelectedSignal.set(false);
        viewTypeSignal.set('list');
        filtersSignal = signal({});
        statusSignal = signal(DotContentDriveStatus.LOADING);
        dialogSignal = signal<DotContentDriveDialog | undefined>(undefined);
        selectedItemsSignal = signal<DotContentDriveItem[]>([]);
        pageLeaveRequestSubject = new Subject<void>();
        dialogDrillDownSignal = signal<DotContentDriveDialogDrillDown | undefined>(undefined);
        folderDeleteRefusalSignal.set(undefined);
        folderDuplicateRefusalSignal.set(undefined);
        folderDuplicateMaxPathsSignal.set(null);
        folderDeleteMaxPathsSignal.set(null);
        actionExecutionResultSignal = signal<DotContentDriveActionExecutionResult | undefined>(
            undefined
        );
        showInListFieldsSignal = signal<DotCMSContentTypeField[]>([]);
        editPanelRequestSignal.set(null);
        currentUrl = '';
        forceLegacyEditorSignal.set(false);
        sourceEditorSignal.set(null);
        permissionsDialogClose$ = new Subject<unknown>();
        dialogServiceOpen.mockClear();
        permissionsDialogRef.close.mockClear();

        const currentSiteMock = vi.fn().mockReturnValue(MOCK_SITES[0]);
        const systemHostSelectedMock = vi.fn().mockReturnValue(false);

        spectator = createComponent({
            providers: [
                mockProvider(DotContentDriveStore, {
                    initContentDrive: vi.fn(),
                    folderDeleteRefusal: folderDeleteRefusalSignal,
                    clearFolderDeleteRefusal: vi.fn(),
                    folderDuplicateRefusal: folderDuplicateRefusalSignal,
                    folderDuplicateMaxPaths: folderDuplicateMaxPathsSignal,
                    folderDeleteMaxPaths: folderDeleteMaxPathsSignal,
                    clearFolderDuplicateRefusal: vi.fn(),
                    // No advertised ceiling by default, which is the case that leaves the refusing
                    // to the server. The gate's own tests set one.
                    uploadCeilings: vi.fn().mockReturnValue(null),
                    // Read by the toolbar (rendered for real here) and the drop zone: both gate
                    // their creation affordances on it.
                    $canAddChildren: canAddChildrenSignal,
                    // Read by the folder menu the shell renders, to gate Duplicate.
                    $canDuplicateHere: canAddChildrenSignal,
                    siteCanAddChildren: siteCanAddChildrenSignal,
                    // The sidebar this shell renders reads it to decide whether to offer the
                    // System Host entry at all.
                    systemHostCanRead: systemHostCanReadSignal,
                    currentSite: currentSiteMock,
                    // Tree collapsed at start to render the toggle button on toolbar
                    isTreeExpanded: vi.fn().mockReturnValue(false),
                    removeFilter: vi.fn(),
                    getFilterValue: vi.fn(),
                    $request: vi.fn(),
                    items: vi.fn().mockReturnValue(MOCK_ITEMS),
                    pagination: vi.fn().mockReturnValue(DEFAULT_PAGINATION),
                    setIsTreeExpanded: vi.fn(),
                    isTreeVisuallyExpanded: vi.fn().mockReturnValue(false),
                    isTreeForceCollapsed: vi.fn().mockReturnValue(false),
                    setTreeForceCollapsed: vi.fn(),
                    path: vi.fn().mockReturnValue('/test/path'),
                    filters: filtersSignal,
                    clearFilters: vi.fn(),
                    status: statusSignal,
                    sort: vi
                        .fn()
                        .mockReturnValue({ field: 'modDate', order: DotContentDriveSortOrder.ASC }),
                    pages: vi.fn().mockReturnValue([DEFAULT_PAGE]),
                    setItems: vi.fn(),
                    setStatus: vi.fn(),
                    startExternalRun: vi.fn().mockReturnValue('run-1'),
                    trackUploadJob: vi.fn(),
                    activeRunCount: signal(0),
                    toolbarRun: toolbarRunSignal,
                    toolbarRunCount: toolbarRunCountSignal,
                    // The Action Center and the toolbar lock only on runs that are not
                    // backgrounded, and both render inside the shell.
                    blockingRunCount: signal(0),
                    toolbarBlockingRunCount: toolbarRunCountSignal,
                    busyRows: signal<string[]>([]),
                    allBusyRows: signal<string[]>([]),
                    endExternalRun: vi.fn(),
                    setPagination: vi.fn(),
                    setSort: vi.fn(),
                    selectedItems: selectedItemsSignal,
                    setSelectedItems: vi.fn(),
                    // Read by the Action Center, which the shell renders for real inside the dialog.
                    currentUserIsAdmin: vi.fn().mockReturnValue(false),
                    // Resolved on portlet init; `false` disables Push Publish everywhere it
                    // is gated, which is all the shell's own tests need.
                    hasPushPublishEnvironments: vi.fn().mockReturnValue(false),
                    patchFilters: vi.fn(),
                    contextMenu: vi.fn().mockReturnValue(null),
                    dialog: dialogSignal,
                    dialogDrillDown: dialogDrillDownSignal,
                    // Read by the toolbar, which the shell renders for real.
                    actionExecution: signal(undefined),
                    // Read by the Locale chip inside that toolbar: the store resolves the languages
                    // once and seeds the environment default into the `languageId` filter.
                    languages: signal(mockLocales),
                    defaultLanguageId: vi.fn().mockReturnValue(1),
                    actionExecutionResult: actionExecutionResultSignal,
                    clearActionExecutionResult: vi.fn(),
                    setDialog: vi.fn(),
                    setDialogDrillDown: vi.fn(),
                    clearDialogDrillDown: vi.fn(),
                    loadFolders: vi.fn(),
                    loadChildFolders: vi.fn(),
                    updateFolders: vi.fn(),
                    folders: vi.fn(),
                    selectedNode: vi.fn(),
                    setSelectedNode: vi.fn(),
                    // The shell renders the sidebar, which asks the store which entry is selected.
                    $allSiteContentSelected: allSiteContentSelectedSignal,
                    $systemHostSelected: systemHostSelectedMock,
                    // Mirrors the store's own computed rather than hardcoding an answer, so these
                    // tests keep driving the destination through the signals they already control:
                    // System Host when that is selected, the current site otherwise.
                    $newContentHostId: vi.fn(() =>
                        systemHostSelectedMock() ? 'SYSTEM_HOST' : currentSiteMock()?.identifier
                    ),
                    selectAllSiteContent: vi.fn(),
                    selectSystemHost: vi.fn(),
                    sidebarLoading: vi.fn(),
                    closeDialog: vi.fn(),
                    sourceEditor: sourceEditorSignal,
                    closeSourceEditor: vi.fn(),
                    patchContextMenu: vi.fn(),
                    resetContextMenu: vi.fn(),
                    setDragItems: vi.fn(),
                    cleanDragItems: vi.fn(),
                    dragItems: vi.fn().mockReturnValue({ folders: [], contentlets: [] }),
                    loadItems: vi.fn(),
                    reloadContentDrive: vi.fn(),
                    updateItemLock: vi.fn(),
                    setPath: vi.fn(),
                    setShowAddToBundle: vi.fn(),
                    userSearchableFields: vi.fn().mockReturnValue([]),
                    userSearchableActive: vi.fn().mockReturnValue([]),
                    showInListFields: showInListFieldsSignal,
                    setUserSearchableFields: vi.fn(),
                    setShowInListFields: vi.fn(),
                    addUserSearchableField: vi.fn(),
                    clearUserSearchableFilters: vi.fn(),
                    viewType: viewTypeSignal,
                    setViewType: vi.fn(),
                    // Bumped by the store on a site switch; no test here switches site.
                    siteSwitchCount: signal(0),
                    missingFolder: signal(null),
                    // Nothing restored to report and nothing handed over (#38092).
                    savedStateNotices: signal([]),
                    $contentTypeOffer: signal(null),
                    contentTypeChecks: signal({}),
                    workflowSchemes: signal([]),
                    workflowSchemesStatus: signal('loaded')
                }),
                // Keeps the URL the last write left, as the browser does, so a write that keeps
                // params the shell does not own can be told from one that drops them.
                mockProvider(Location, {
                    go: vi.fn((url: string) => (currentUrl = url)),
                    replaceState: vi.fn((url: string) => (currentUrl = url)),
                    path: vi.fn(() => currentUrl),
                    // Return a real subscription so the shell's popstate listener can be captured
                    // and torn down without throwing on destroy.
                    subscribe: vi.fn().mockReturnValue({ unsubscribe: vi.fn() })
                }),
                mockProvider(DotContentTypeService, {
                    // The toolbar asks which base types the New menu offers as soon as it opens.
                    getAvailableBaseTypes: vi
                        .fn()
                        .mockReturnValue(of(['CONTENT', 'WIDGET', 'HTMLPAGE'])),
                    getAllContentTypes: vi.fn().mockReturnValue(of(MOCK_BASE_TYPES)),
                    getContentTypes: vi.fn().mockReturnValue(of(MOCK_BASE_TYPES)),
                    // The Import dialog's content type picker loads its first page on open.
                    getWritableContentTypes: vi.fn().mockReturnValue(
                        of({
                            contentTypes: [],
                            pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                        })
                    ),
                    getContentTypesWithPagination: vi.fn().mockReturnValue(
                        of({
                            contentTypes: MOCK_BASE_TYPES,
                            pagination: {
                                currentPage: MOCK_BASE_TYPES.length,
                                totalEntries: MOCK_BASE_TYPES.length * 2,
                                totalPages: 1
                            }
                        })
                    )
                }),
                // The Action Center child looks up bulk actions on init, which happens as soon as a
                // selection is present in these tests.
                mockProvider(DotWorkflowsActionsService, {
                    getBulkActions: vi.fn().mockReturnValue(of({ schemes: [] }))
                }),
                mockProvider(DotWorkflowActionsFireService, {
                    bulkFire: vi
                        .fn()
                        .mockReturnValue(of({ successCount: 1, skippedCount: 0, fails: [] }))
                }),
                mockProvider(DotWorkflowEventHandlerService),
                mockProvider(MessageService, {
                    messageObserver: of({}),
                    clearObserver: of({})
                }),
                mockProvider(DotRouterService, {
                    goToEditPage: vi.fn(),
                    forbidRouteDeactivation: vi.fn(),
                    allowRouteDeactivation: vi.fn(),
                    pageLeaveRequest$: pageLeaveRequestSubject
                })
            ]
        });
        store = spectator.inject(DotContentDriveStore, true);
        messageService = spectator.inject(MessageService);

        // Module-level, so whatever the last test left here is what the next one starts with. The
        // shell raises the status toast off these, which made an unrelated test see a message it
        // never asked for.
        toolbarRunSignal.set(undefined);
        toolbarRunCountSignal.set(0);
        dotMessageService = spectator.inject(DotMessageService);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('workflow action result', () => {
        // The run outlives the Action Center dialog, so the shell is what reports the outcome — it
        // owns <p-toast> and is never destroyed while the portlet is open.
        const settle = (result: DotContentDriveActionExecutionResult) => {
            actionExecutionResultSignal.set(result);
            spectator.detectChanges();
        };

        /**
         * **FR-041.** The store carries the kind; these tests pin that each one reaches the author
         * as its own sentence. Before this, every refusal went through `DotHttpErrorManagerService`
         * and an author who hit a ceiling, selected nothing, or collided with a colleague's delete
         * all saw the same generic HTTP error.
         */
        describe('folder delete refusals', () => {
            const refuse = (kind: DotFolderBulkDeleteRefusalKind) => {
                folderDeleteRefusalSignal.set(kind);
                spectator.detectChanges();
            };

            it.each([
                ['EMPTY_SELECTION', 'content-drive.delete.refused.empty-selection'],
                ['OVER_MAX_PATHS', 'content-drive.delete.refused.over-max-paths'],
                ['NOT_ENTITLED', 'content-drive.delete.refused.not-entitled'],
                ['OVERLAPPING_RUN', 'content-drive.delete.refused.overlapping-run'],
                ['UNCLASSIFIED', 'content-drive.delete.refused.unclassified']
            ])('should say %s in its own words', (kind, key) => {
                refuse(kind as DotFolderBulkDeleteRefusalKind);

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'error', detail: key })
                );
            });

            it('should consume the refusal so it is said once', () => {
                refuse('OVERLAPPING_RUN');

                expect(store.clearFolderDeleteRefusal).toHaveBeenCalled();
            });

            it('should name the most folders one delete may carry, when the server advertises it', () => {
                folderDeleteMaxPathsSignal.set(25);

                refuse('OVER_MAX_PATHS');

                expect(dotMessageService.get).toHaveBeenCalledWith(
                    'content-drive.delete.refused.over-max-paths-limit',
                    '25'
                );
            });

            it('should say nothing while nothing has been refused', () => {
                spectator.detectChanges();

                expect(messageService.add).not.toHaveBeenCalled();
            });
        });

        /**
         * A duplication refused before any run existed says why in its own words, the way a
         * delete's refusal does (developer decision, 2026-09-28).
         */
        describe('folder duplicate refusals', () => {
            const refuse = (kind: string) => {
                folderDuplicateRefusalSignal.set(kind);
                spectator.detectChanges();
            };

            it.each([
                ['EMPTY_SELECTION', 'content-drive.duplicate.refused.empty-selection'],
                ['OVER_MAX_PATHS', 'content-drive.duplicate.refused.over-max-paths'],
                ['NOT_ENTITLED', 'content-drive.duplicate.refused.not-entitled'],
                ['UNCLASSIFIED', 'content-drive.duplicate.refused.unclassified']
            ])('should say %s in its own words', (kind, key) => {
                refuse(kind);

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        severity: 'error',
                        summary: 'content-drive.duplicate.refused.title',
                        detail: key
                    })
                );
            });

            it('should consume the refusal so it is said once', () => {
                refuse('OVER_MAX_PATHS');

                expect(store.clearFolderDuplicateRefusal).toHaveBeenCalled();
            });

            it('should name the most folders one duplicate may carry, when the server advertises it', () => {
                folderDuplicateMaxPathsSignal.set(25);

                refuse('OVER_MAX_PATHS');

                expect(dotMessageService.get).toHaveBeenCalledWith(
                    'content-drive.duplicate.refused.over-max-paths-limit',
                    '25'
                );
            });
        });

        it('should stay silent on a clean success the listing already shows', () => {
            // The rule the PM asked for: success is not announced when the author can see it. The
            // rows published, moved or unlocked in front of them, so a notification saying so
            // repeats what is already on screen — which is the noise this set out to remove.
            settle({ actionName: 'Publish', successCount: 3, skippedCount: 0, failedCount: 0 });

            expect(messageService.add).not.toHaveBeenCalled();
        });

        it('should still refresh and consume a silent success', () => {
            // Only the notification is dropped. The reload is how the author actually sees it, so
            // suppressing that too would replace a redundant message with no feedback at all.
            settle({ actionName: 'Publish', successCount: 3, skippedCount: 0, failedCount: 0 });

            expect(store.loadItems).toHaveBeenCalled();
            expect(store.clearActionExecutionResult).toHaveBeenCalled();
        });

        it('should announce a clean success that leaves no visible trace', () => {
            // Add to Bundle and Push Publish change nothing in the listing, so silence there is the
            // "non-responding" complaint all over again.
            settle({
                actionName: 'Add to Bundle',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0,
                confirmSuccess: true
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'success' })
            );
        });

        it('should refresh the grid, close the dialog and consume the result', () => {
            settle({
                actionName: 'Publish',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0
            });

            expect(store.loadItems).toHaveBeenCalled();
            expect(store.closeDialog).toHaveBeenCalled();
            expect(store.clearActionExecutionResult).toHaveBeenCalled();
        });

        it('should never close the dialog for a backgrounded outcome', () => {
            // A reindex reports itself by push, so its result can land minutes after it was fired -
            // while the user is mid-way through configuring a different action. Closing the dialog
            // then throws away whatever they had typed.
            dialogSignal.set({ type: DIALOG_TYPE.ACTION_CENTER, header: 'Workflow Center' });
            spectator.detectChanges();

            settle({
                actionName: 'Refresh',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true
            });

            expect(store.closeDialog).not.toHaveBeenCalled();
            // Nor pulled the rows out from under the open form.
            expect(store.loadItems).not.toHaveBeenCalled();
            // Still reported, and still consumed.
            expect(messageService.add).toHaveBeenCalled();
            expect(store.clearActionExecutionResult).toHaveBeenCalled();
        });

        it('should still refresh the grid for a backgrounded outcome when no dialog is open', () => {
            // The common case: the user fired the reindex and carried on browsing. Nothing is at risk,
            // so the grid picks up the reindexed state.
            settle({
                actionName: 'Refresh',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true
            });

            expect(store.loadItems).toHaveBeenCalled();
            expect(store.closeDialog).not.toHaveBeenCalled();
        });

        describe('deferring the reload while the author is mid-task (FR-043)', () => {
            const backgrounded = {
                actionName: 'Refresh',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true
            };

            it('should run the held reload once the dialog closes', () => {
                // Skipping it outright leaves the grid stale for as long as the author stays in the
                // portlet: the run settled, the rows changed, and nothing will fetch them again.
                dialogSignal.set({ type: DIALOG_TYPE.ACTION_CENTER, header: 'Workflow Center' });
                spectator.detectChanges();

                settle(backgrounded);

                expect(store.loadItems).not.toHaveBeenCalled();

                dialogSignal.set(undefined);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should hold the reload while rows are selected, and run it when the selection clears', () => {
                // `loadItems` empties `selectedItems` unconditionally, so reloading here takes the
                // author's selection away mid-task — exactly what FR-026 forbids.
                selectedItemsSignal.set([MOCK_ITEMS[0], MOCK_ITEMS[1]]);
                spectator.detectChanges();

                settle(backgrounded);

                expect(store.loadItems).not.toHaveBeenCalled();

                selectedItemsSignal.set([]);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should hold the reload while the edit panel is open, and run it when it closes', () => {
                editPanelRequestSignal.set({} as DotEditContentRequest);
                spectator.detectChanges();

                settle(backgrounded);

                expect(store.loadItems).not.toHaveBeenCalled();

                editPanelRequestSignal.set(null);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should hold the reload while the Edit Code panel is open, and run it when it closes', () => {
                sourceEditorSignal.set({} as DotSourceEditorRequest);
                spectator.detectChanges();

                settle(backgrounded);

                expect(store.loadItems).not.toHaveBeenCalled();

                sourceEditorSignal.set(null);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should keep a held reload when a later outcome for another folder arrives', () => {
                // Both are held while the author is mid-task. The later one replacing the earlier
                // would leave this folder's reload behind, and its changes would never show.
                selectedItemsSignal.set([MOCK_ITEMS[0]]);
                spectator.detectChanges();

                settle({ ...backgrounded, affectedFolders: ['//demo.com/test/path'] });
                settle({ ...backgrounded, affectedFolders: ['//demo.com/somewhere/else'] });

                selectedItemsSignal.set([]);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should run a held reload once, not on every later change', () => {
                // The flush has to consume what it held. Otherwise every subsequent dialog open and
                // close refetches the grid for a run that settled long ago.
                dialogSignal.set({ type: DIALOG_TYPE.FOLDER, header: 'Folder' });
                spectator.detectChanges();

                settle(backgrounded);

                dialogSignal.set(undefined);
                spectator.detectChanges();
                dialogSignal.set({ type: DIALOG_TYPE.FOLDER, header: 'Folder' });
                spectator.detectChanges();
                dialogSignal.set(undefined);
                spectator.detectChanges();

                expect(store.loadItems).toHaveBeenCalledTimes(1);
            });

            it('should not hold a reload the author is waiting on', () => {
                // Only a backgrounded outcome arrives unprompted. Everything else settles a request
                // the author just made, so holding it would read as the action having done nothing.
                dialogSignal.set({ type: DIALOG_TYPE.ACTION_CENTER, header: 'Workflow Center' });
                spectator.detectChanges();

                settle({ ...backgrounded, backgrounded: false });

                expect(store.loadItems).toHaveBeenCalled();
            });
        });

        describe('scoping the reload to the folders a run changed (FR-044)', () => {
            // The store mock browses `//demo.com/test/path`.
            const moved = (affectedFolders?: string[]) => ({
                actionName: 'Move',
                successCount: 1,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true,
                affectedFolders
            });

            it('should not reload a listing that cannot show what the run changed', () => {
                // Refetching the folder the author wandered off to costs a request and, because
                // `loadItems` empties `selectedItems`, takes their selection — for a listing that
                // looks identical afterwards.
                settle(moved(['//demo.com/somewhere/else']));

                expect(store.loadItems).not.toHaveBeenCalled();
            });

            it('should still announce a run whose folders it did not reload', () => {
                // The notification is then the only evidence the run happened, which is why FR-028
                // has it name the folder.
                settle(moved(['//demo.com/somewhere/else']));

                expect(messageService.add).toHaveBeenCalled();
                expect(store.clearActionExecutionResult).toHaveBeenCalled();
            });

            it('should reload when the author is viewing a folder the run changed', () => {
                settle(moved(['//demo.com/somewhere/else', '//demo.com/test/path']));

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should reload when a run does not say which folders it changed', () => {
                // Unknown means reload: every synchronous caller acts on rows in front of the
                // author, so scoping is opt-in and the default stays today's behaviour.
                settle(moved(undefined));

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });

            it('should ignore case and a trailing slash when comparing folders', () => {
                // dotCMS resolves asset paths through a lower-cased unique index, so two spellings
                // of one folder are one folder.
                settle(moved(['//DEMO.com/Test/Path/']));

                expect(store.loadItems).toHaveBeenCalledWith({ quiet: true });
            });
        });

        it('should report the counts and name nothing when an outcome carries no per-file results', () => {
            // A guard, not a Red gate: `results` is optional on the wire, so a job that reports only
            // counters is a shape the client must survive. What it must not do is fill the gap —
            // there is no honest way to name a file the outcome never named, and inventing one
            // sends the author to look for something that is not there.
            settle({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 2,
                backgrounded: true
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    detail: 'content-drive.action-center.toast.executed-partial'
                })
            );
        });

        it('should report a recognised retry as already uploaded, not as a failure', () => {
            // Every file collided, so by the counts this is a total failure. It is not: the batch
            // had already uploaded, and the author needs to know that rather than be sent to clean
            // up files that are correctly there.
            settle({
                actionName: 'Upload',
                successCount: 0,
                skippedCount: 0,
                failedCount: 3,
                backgrounded: true,
                duplicateSubmission: true,
                failures: [
                    { key: 'a.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'b.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'c.png', status: 'FAILED', reason: 'NAME_COLLISION' }
                ]
            });

            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.upload.toast.already-uploaded',
                '3'
            );
        });

        it('should say a resubmitted dotAsset batch created a second copy', () => {
            // FR-040b, added to the contract after manual testing found it: a dotAsset's asset_name
            // is generated per contentlet, so the unique index the retry guarantee rests on can
            // never contend for one. The batch runs again and every file is created a second time.
            // Telling the author "nothing was duplicated" is then the opposite of the truth, and
            // sends them away from a folder that now holds two of everything.
            settle({
                actionName: 'Upload',
                successCount: 4,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true,
                duplicateSubmission: true,
                baseType: 'DOTASSET'
            });

            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.upload.toast.already-uploaded-again',
                '4'
            );
        });

        it('should keep the collision wording for a resubmitted file batch', () => {
            // FILEASSET is the case the original copy was written for, and there it is exactly
            // right: the index refuses the second writer, so nothing was duplicated.
            settle({
                actionName: 'Upload',
                successCount: 0,
                skippedCount: 0,
                failedCount: 3,
                backgrounded: true,
                duplicateSubmission: true,
                baseType: 'FILEASSET',
                failures: [
                    { key: 'a.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'b.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'c.png', status: 'FAILED', reason: 'NAME_COLLISION' }
                ]
            });

            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.upload.toast.already-uploaded',
                '3'
            );
        });

        it('should not warn about a file batch that was refused a second copy', () => {
            // The contract sets the level by whether there is anything to do, and here there is
            // not: the unique index refused the second writer, so the folder holds exactly what
            // the author wanted. Warning would send them to inspect files that are already right.
            settle({
                actionName: 'Upload',
                successCount: 0,
                skippedCount: 0,
                failedCount: 3,
                backgrounded: true,
                duplicateSubmission: true,
                baseType: 'FILEASSET',
                failures: [
                    { key: 'a.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'b.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'c.png', status: 'FAILED', reason: 'NAME_COLLISION' }
                ]
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'info' })
            );
        });

        it('should warn about a dotAsset batch that now exists twice', () => {
            // The other half of the same rule. Here the index can never contend, so the batch ran
            // again and the folder holds two of everything: there is something to do, and `info`
            // is the level that says there is not.
            settle({
                actionName: 'Upload',
                successCount: 4,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true,
                duplicateSubmission: true,
                baseType: 'DOTASSET'
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'warn' })
            );
        });

        it('should not list the collisions of a recognised retry as failures', () => {
            // Naming them would be telling the author to fix files that are correctly there.
            settle({
                actionName: 'Upload',
                successCount: 0,
                skippedCount: 0,
                failedCount: 2,
                backgrounded: true,
                duplicateSubmission: true,
                failures: [
                    { key: 'a.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'b.png', status: 'FAILED', reason: 'NAME_COLLISION' }
                ]
            });

            expect(dotMessageService.get).not.toHaveBeenCalledWith(
                'content-drive.upload.failure.name-collision',
                expect.anything()
            );
        });

        it('should name the files that failed, and why, in the outcome', () => {
            // A partial outcome that says only "1 failed" leaves the author to guess which file and
            // what to do about it. The names and the reason are the actionable part.
            settle({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 1,
                backgrounded: true,
                failures: [
                    { key: 'a.png', status: 'SUCCESS' },
                    { key: 'huge.mov', status: 'FAILED', reason: 'OVER_SIZE_LIMIT' }
                ]
            });

            // Asserted where the name actually goes: this spec's message mock returns the key and
            // drops the arguments, so the resolved string never contains it. What matters is that
            // the reason's copy is asked for *with* the file name.
            expect(dotMessageService.get).toHaveBeenCalledWith(
                'content-drive.upload.failure.over-size-limit',
                'huge.mov'
            );
        });

        it('should keep a shortfall on screen longer than a clean success', () => {
            // FR-023 asks for two things of a partial outcome, and this is the second: the names and
            // reasons are the part the author has to act on, and a message that leaves at the speed
            // of a success is one they did not finish reading.
            settle({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 1,
                backgrounded: true,
                failures: [{ key: 'huge.mov', status: 'FAILED', reason: 'OVER_SIZE_LIMIT' }]
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    life: WARNING_MESSAGE_LIFE
                })
            );
            expect(WARNING_MESSAGE_LIFE).toBeGreaterThan(SUCCESS_MESSAGE_LIFE);
        });

        it('should raise one message per severity, with the errors first', () => {
            // Developer's call, and the reason it is worth the extra notification: a permission the
            // author does not hold and a name the folder refuses are different kinds of news. One
            // message carrying both leaves them to work out which half they can act on.
            settle({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 2,
                backgrounded: true,
                failures: [
                    { key: 'taken.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'locked.png', status: 'FAILED', reason: 'PERMISSION_DENIED' }
                ]
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'error',
                    summary: 'content-drive.upload.toast.failed'
                })
            );
            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    summary: 'content-drive.upload.toast.incomplete'
                })
            );
        });

        it('should state the counts once, in the message read first', () => {
            // The counts describe the batch, not a severity, so repeating them in both messages
            // would have the author reading the same numbers twice and wondering which set is which.
            settle({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 2,
                backgrounded: true,
                // What the store actually sends for an upload, so the counts line here is the one
                // an author would really read.
                partialDetailKey: 'content-drive.upload.toast.partial',
                failures: [
                    { key: 'taken.png', status: 'FAILED', reason: 'NAME_COLLISION' },
                    { key: 'locked.png', status: 'FAILED', reason: 'PERMISSION_DENIED' }
                ]
            });

            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'error',
                    detail: expect.stringContaining('content-drive.upload.toast.partial')
                })
            );
            expect(messageService.add).not.toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    detail: expect.stringContaining('content-drive.upload.toast.partial')
                })
            );
        });

        it('should stop calling a failed upload an executed action', () => {
            // The shared workflow summary said "Action executed" over a batch that half failed,
            // which is the opposite of what happened.
            settle({
                actionName: 'Upload',
                successCount: 0,
                skippedCount: 0,
                failedCount: 1,
                backgrounded: true,
                failures: [{ key: 'locked.png', status: 'FAILED', reason: 'PERMISSION_DENIED' }]
            });

            expect(messageService.add).not.toHaveBeenCalledWith(
                expect.objectContaining({
                    summary: 'content-drive.action-center.toast.executed'
                })
            );
        });

        it('should not print a failure list for a clean run', () => {
            settle({
                actionName: 'Upload',
                successCount: 2,
                skippedCount: 0,
                failedCount: 0,
                backgrounded: true,
                failures: [
                    { key: 'a.png', status: 'SUCCESS' },
                    { key: 'b.png', status: 'SUCCESS' }
                ]
            });

            expect(dotMessageService.get).not.toHaveBeenCalledWith(
                expect.stringContaining('content-drive.upload.failure.'),
                expect.anything()
            );
        });

        it('should stay silent while no result is published', () => {
            spectator.detectChanges();

            expect(messageService.add).not.toHaveBeenCalled();
        });

        /**
         * A duplication's outcome reads the way a bulk folder delete's does (developer decision,
         * 2026-09-28): the same toast levels and the same layout, in duplication's own words.
         */
        /**
         * #37896: an import runs in the background and reports in the status toast's place with a
         * summary — created, updated and failed — or the server's reason when it failed outright.
         */
        describe('CSV import outcome', () => {
            const imported = (
                overrides: Partial<DotContentDriveActionExecutionResult> = {}
            ): DotContentDriveActionExecutionResult => ({
                actionName: 'blogs.csv',
                outcomeKind: 'import',
                successCount: 4,
                createdCount: 3,
                updatedCount: 1,
                failedCount: 0,
                skippedCount: 0,
                backgrounded: true,
                ...overrides
            });

            const messageGet = () => spectator.inject(DotMessageService).get as unknown as Mock;

            it('should announce the created, updated and failed counts and reload the listing', () => {
                settle(imported());

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'success' })
                );
                expect(messageGet()).toHaveBeenCalledWith(
                    'content-drive.import.toast.summary',
                    'blogs.csv',
                    '3',
                    '1',
                    '0'
                );
                expect(store.loadItems).toHaveBeenCalled();
            });

            it('should warn when some rows failed', () => {
                settle(
                    imported({ successCount: 3, createdCount: 3, updatedCount: 0, failedCount: 2 })
                );

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'warn' })
                );
                expect(messageGet()).toHaveBeenCalledWith(
                    'content-drive.import.toast.summary',
                    'blogs.csv',
                    '3',
                    '0',
                    '2'
                );
            });

            it("should show the server's reason when the import failed outright", () => {
                settle(
                    imported({
                        successCount: 0,
                        createdCount: 0,
                        updatedCount: 0,
                        failedCount: 0,
                        message: 'Content type [Blog] not found'
                    })
                );

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'error' })
                );
                expect(messageGet()).toHaveBeenCalledWith(
                    'content-drive.import.toast.failed',
                    'blogs.csv',
                    'Content type [Blog] not found',
                    '0',
                    '0',
                    '0'
                );
            });

            /**
             * PR #38054 review (spec FR-020, US5 scenario 3): a failed import still says how many
             * rows it created, updated and failed before it stopped.
             */
            it('should keep the counts when the import failed part way', () => {
                settle(
                    imported({
                        successCount: 12,
                        createdCount: 10,
                        updatedCount: 2,
                        failedCount: 1,
                        message: 'Connection reset'
                    })
                );

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'error' })
                );
                expect(messageGet()).toHaveBeenCalledWith(
                    'content-drive.import.toast.failed',
                    'blogs.csv',
                    'Connection reset',
                    '10',
                    '2',
                    '1'
                );
            });
        });

        describe('folder duplication outcome', () => {
            const DIAGNOSTIC = 'java.lang.IllegalStateException: for the log only';

            const duplicated = (
                overrides: Partial<DotContentDriveActionExecutionResult> = {}
            ): DotContentDriveActionExecutionResult => ({
                actionName: 'Duplicate',
                outcomeKind: 'folderDuplicate',
                successCount: 3,
                failedCount: 0,
                skippedCount: 0,
                affectedFolders: ['//demo.dotcms.com/blogs'],
                backgrounded: true,
                failures: [],
                ...overrides
            });

            const refused = {
                key: '//demo.dotcms.com/blogs/beta/',
                status: 'FAILED' as const,
                reason: 'PERMISSION_DENIED' as const,
                message: DIAGNOSTIC
            };

            const covered = {
                key: '//demo.dotcms.com/blogs/alpha/child/',
                status: 'SKIPPED' as const,
                reason: 'COVERED_BY_PARENT' as const
            };

            it('should announce a clean run, since it finished in the background', () => {
                settle(duplicated());

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({ severity: 'success' })
                );
            });

            it('should say a stopped run was cancelled, even when every folder it reached succeeded', () => {
                // Matches the bell, which says the duplicate was cancelled whatever the counts
                // are. A clean-looking green toast would say the author got everything they asked.
                settle(duplicated({ cancelled: true }));

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        severity: 'warn',
                        summary: 'content-drive.duplicate.toast.cancelled',
                        detail: expect.stringContaining(
                            'content-drive.duplicate.toast.cancelled-detail'
                        )
                    })
                );
            });

            it('should count only the folders a cancelled run never reached as not attempted', () => {
                // A folder its selected parent covered was duplicated inside that parent before
                // the stop, so it is not one the run left out (FR-021a).
                settle(
                    duplicated({
                        cancelled: true,
                        successCount: 1,
                        skippedCount: 2,
                        failures: [
                            covered,
                            { key: '//demo.dotcms.com/blogs/gamma/', status: 'SKIPPED' as const }
                        ]
                    })
                );

                expect(dotMessageService.get).toHaveBeenCalledWith(
                    'content-drive.duplicate.toast.cancelled-detail',
                    'Duplicate',
                    '1',
                    '0',
                    '1'
                );
            });

            it('should report a run with a refused folder as an error, naming the folder', () => {
                settle(duplicated({ successCount: 2, failedCount: 1, failures: [refused] }));

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        severity: 'error',
                        summary: 'content-drive.duplicate.toast.failed',
                        detail: expect.stringContaining(
                            'content-drive.duplicate.failure.permission-denied'
                        )
                    })
                );
            });

            it('should read a run as clean when its only skips were covered by a selected parent', () => {
                // The author selected a folder and its child and got the child once, inside the
                // parent's duplicate. Nothing was left out, so nothing may read as skipped.
                settle(duplicated({ successCount: 1, skippedCount: 1, failures: [covered] }));

                expect(messageService.add).toHaveBeenCalledWith(
                    expect.objectContaining({
                        severity: 'success',
                        summary: 'content-drive.action-center.toast.executed'
                    })
                );
            });

            it('should reload the listing and the sidebar tree when a duplicate completes', () => {
                (store.loadItems as unknown as Mock).mockClear();
                (store.loadFolders as unknown as Mock).mockClear();

                // No folders named: the listing reloads whatever folder is on screen.
                settle(duplicated({ affectedFolders: undefined }));

                expect(store.loadItems).toHaveBeenCalled();
                expect(store.loadFolders).toHaveBeenCalled();
            });

            it('should reload the listing in all site content, wherever the duplicate landed', () => {
                // All site content lists what is inside folders, so a duplicate anywhere on the
                // site can add to it.
                allSiteContentSelectedSignal.set(true);
                (store.loadItems as unknown as Mock).mockClear();

                settle(duplicated({ affectedFolders: ['//demo.dotcms.com/blogs'] }));

                expect(store.loadItems).toHaveBeenCalled();
            });

            it('should report it in one toast, however many kinds of shortfall it had', () => {
                settle(
                    duplicated({
                        successCount: 1,
                        failedCount: 1,
                        skippedCount: 1,
                        failures: [refused, covered]
                    })
                );

                expect(messageService.add).toHaveBeenCalledTimes(1);
            });

            it("should never show the server's diagnostic text", () => {
                settle(duplicated({ successCount: 2, failedCount: 1, failures: [refused] }));

                expect(messageService.add).not.toHaveBeenCalledWith(
                    expect.objectContaining({ detail: expect.stringContaining(DIAGNOSTIC) })
                );
            });

            it("should not explain a folder with upload's or delete's copy", () => {
                settle(
                    duplicated({
                        successCount: 1,
                        failedCount: 1,
                        skippedCount: 1,
                        failures: [refused, covered]
                    })
                );

                // Every key asked for, whatever its arguments: a matcher with a fixed argument count
                // would miss the one-argument lookups summaries use.
                const keysAskedFor = (dotMessageService.get as unknown as Mock).mock.calls.map(
                    ([key]) => key
                );

                expect(keysAskedFor).not.toContainEqual(
                    expect.stringMatching(/^content-drive\.(upload|delete)\./)
                );
            });
        });
    });
});
