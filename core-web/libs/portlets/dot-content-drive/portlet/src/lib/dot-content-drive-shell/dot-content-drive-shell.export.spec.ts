import {
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal, WritableSignal } from '@angular/core';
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
import { DotEditContentRequest } from '@dotcms/edit-content';
import { GlobalStore } from '@dotcms/store';
import { STATUS_TOAST_KEY } from '@dotcms/ui';
import { DOT_SYSTEM_CONFIG_SERVICE_MOCK, mockLocales } from '@dotcms/utils-testing';

import { DotContentDriveShellComponent } from './dot-content-drive-shell.component';

import { DEFAULT_PAGE, DEFAULT_PAGINATION } from '../shared/constants';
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
import {
    DotContentDriveExportStateService,
    DotContentDriveNavigationService
} from '../shared/services';
import { provideContentDriveFieldFilterHost } from '../store/content-drive-field-filter-host';
import { provideContentDriveFilterFacade } from '../store/content-drive-filter-facade';
import { DotContentDriveStore } from '../store/dot-content-drive.store';

// Backs the navigation service mock's readonly `$editPanelRequest`. Typed (not cast) so tests get
// a compile-checked payload; reset in the shared beforeEach for isolation.
const editPanelRequestSignal: WritableSignal<DotEditContentRequest | null> = signal(null);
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

// Module scope: both store mocks in this file read it, and they live in describes that do not
// share a `beforeEach`. Reset per test rather than re-created, so neither mock captures a stale one.
/** Nothing refused by default; the refusal tests set it. Module-scoped like its siblings,
 * because the deep-link describe mounts its own shell without the main block's beforeEach. */
const folderDeleteRefusalSignal: WritableSignal<DotFolderBulkDeleteRefusalKind | undefined> =
    signal(undefined);
/** Why a folder duplication never became a run, as the store holds it (#37062). */
const folderDuplicateRefusalSignal: WritableSignal<string | undefined> = signal(undefined);
// How many folders one duplicate or delete may carry; `null` is no ceiling advertised.
const folderDuplicateMaxPathsSignal: WritableSignal<number | null> = signal(null);
const folderDeleteMaxPathsSignal: WritableSignal<number | null> = signal(null);
const canAddChildrenSignal: WritableSignal<boolean> = signal(true);
// The site-level answer the drop guard falls back to at the root. Module scope for the same reason
// as the one above: two store mocks in this file read it from describes with no shared `beforeEach`.
const siteCanAddChildrenSignal: WritableSignal<boolean | undefined> = signal(undefined);
const systemHostCanReadSignal = signal(true);
const allSiteContentSelectedSignal = signal(false);
// The listing on show (#37930). Module-level and reset per test, like the signals above.
const viewTypeSignal: WritableSignal<'list' | 'card'> = signal('list');
// The folder on show, so a test can play Back across a folder change.
const pathSignal: WritableSignal<string> = signal('/');

/**
 * How the shell reports a running export (#37900): the status toast, and the guards that keep a
 * reload or a navigation from losing it. In its own file because the main shell spec sits at the
 * test worker's memory ceiling.
 */
describe('DotContentDriveShellComponent — export', () => {
    let messageService: SpyObject<MessageService>;
    let spectator: Spectator<DotContentDriveShellComponent>;
    let filtersSignal: ReturnType<typeof signal>;
    let statusSignal: ReturnType<typeof signal<DotContentDriveStatus>>;
    // Reactive so the shell's syncDialogEffect reacts (mirrors the real SignalStore signal).
    let dialogSignal: WritableSignal<DotContentDriveDialog | undefined>;
    let pageLeaveRequestSubject: Subject<void>;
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
                $forceLegacyEditor: signal(false)
            }),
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
            mockProvider(DotHttpErrorManagerService)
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
        detectChanges: false
    });

    beforeEach(() => {
        canAddChildrenSignal.set(true);
        siteCanAddChildrenSignal.set(undefined);
        systemHostCanReadSignal.set(true);
        allSiteContentSelectedSignal.set(false);
        viewTypeSignal.set('list');
        pathSignal.set('/');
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
                    path: pathSignal,
                    filters: filtersSignal,
                    clearFilters: vi.fn(),
                    status: statusSignal,
                    sort: vi.fn().mockReturnValue({
                        field: 'title',
                        order: DotContentDriveSortOrder.ASC
                    }),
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
                    sourceEditor: signal(null),
                    closeSourceEditor: vi.fn(),
                    patchContextMenu: vi.fn(),
                    resetContextMenu: vi.fn(),
                    setDragItems: vi.fn(),
                    cleanDragItems: vi.fn(),
                    dragItems: vi.fn().mockReturnValue({ folders: [], contentlets: [] }),
                    loadItems: vi.fn(),
                    reloadContentDrive: vi.fn(),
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
                mockProvider(Location, {
                    go: vi.fn(),
                    replaceState: vi.fn(),
                    path: vi.fn().mockReturnValue(''),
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
        messageService = spectator.inject(MessageService);

        // Module-level, so whatever the last test left here is what the next one starts with. The
        // shell raises the status toast off these, which made an unrelated test see a message it
        // never asked for.
        toolbarRunSignal.set(undefined);
        toolbarRunCountSignal.set(0);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('reporting an export in flight (#37900)', () => {
        // An export builds the whole file before anything downloads, which takes a while for a
        // large one, so it is reported in the same status toast as every other run.
        const statusMessages = () =>
            (messageService.add as unknown as { mock: { calls: unknown[][] } }).mock.calls
                .map(([message]) => message as { key?: string; summary?: string })
                .filter((message) => message.key === STATUS_TOAST_KEY);

        afterEach(() => {
            spectator.inject(DotContentDriveExportStateService).end();
        });

        it('should report an export while it runs', () => {
            spectator.detectChanges();

            spectator.inject(DotContentDriveExportStateService).start();
            spectator.detectChanges();
            spectator.flushEffects();

            expect(statusMessages()).toEqual([
                expect.objectContaining({
                    summary: 'content-drive.export.toast.running',
                    sticky: true,
                    closable: false
                })
            ]);
        });

        it('should clear the status once the export answers', () => {
            spectator.detectChanges();
            const exportState = spectator.inject(DotContentDriveExportStateService);

            exportState.start();
            spectator.detectChanges();
            spectator.flushEffects();
            (messageService.clear as unknown as { mockClear: () => void }).mockClear();

            exportState.end();
            spectator.detectChanges();
            spectator.flushEffects();

            expect(messageService.clear).toHaveBeenCalledWith(STATUS_TOAST_KEY);
        });

        // The file comes back in the export's own response, so a reload loses it: nothing runs
        // on the server to come back to. Leaving Drive keeps the request but loses the toasts that
        // report its result, an error included. Both are guarded as an upload's bytes are.
        it('should warn before the page unloads while an export runs', () => {
            spectator.detectChanges();
            spectator.inject(DotContentDriveExportStateService).start();

            const event = new Event('beforeunload', { cancelable: true });
            window.dispatchEvent(event);

            expect(event.defaultPrevented).toBe(true);
        });

        it('should refuse to leave the route while an export runs, and say why', () => {
            spectator.detectChanges();
            spectator.inject(DotContentDriveExportStateService).start();

            expect(spectator.component.canLeaveRoute()).toBe(false);
            expect(messageService.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    summary: 'content-drive.export.button',
                    detail: 'content-drive.export.leave-in-progress'
                })
            );
        });

        it('should let the author leave once the export has answered', () => {
            spectator.detectChanges();
            const exportState = spectator.inject(DotContentDriveExportStateService);
            exportState.start();
            exportState.end();

            const event = new Event('beforeunload', { cancelable: true });
            window.dispatchEvent(event);

            expect(spectator.component.canLeaveRoute()).toBe(true);
            expect(event.defaultPrevented).toBe(false);
        });

        it('should name the run, not the export, when a run is in flight too', () => {
            toolbarRunCountSignal.set(1);
            toolbarRunSignal.set({
                actionName: 'Upload',
                total: 3,
                labelKey: 'content-drive.upload.indicator'
            } as DotContentDriveActionExecution);
            spectator.detectChanges();

            spectator.inject(DotContentDriveExportStateService).start();
            spectator.detectChanges();
            spectator.flushEffects();

            expect(statusMessages().at(-1)).toEqual(
                expect.objectContaining({ summary: 'content-drive.upload.indicator' })
            );
        });
    });
});
