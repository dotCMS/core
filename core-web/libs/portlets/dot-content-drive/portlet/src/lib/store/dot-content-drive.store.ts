import {
    patchState,
    signalMethod,
    signalStore,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { EMPTY, forkJoin, Observable, of, Subject, SubscriptionLike } from 'rxjs';

import { Location } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { computed, DestroyRef, effect, EffectRef, inject, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params } from '@angular/router';

import { catchError, map, shareReplay, switchMap, take, tap } from 'rxjs/operators';

import {
    DotContentDriveService,
    DotContentTypeService,
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotWorkflowSchemesPartialError,
    DotFolderBulkDeleteService,
    DotFolderBulkDuplicateService,
    DotLanguagesService,
    DotRouterService,
    DotUploadFileService,
    DotWorkflowService,
    DotActiveImport,
    DotContentImportService,
    DOT_DRIVE_UNREADABLE_SAVED_STATES,
    DOT_STORAGE,
    dotStorage
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotBulkUploadActiveRun,
    DotCMSContentlet,
    DotCMSContentTypeField,
    DotContentDriveItem,
    DotContentDriveSearchRequest,
    DotFolderDeleteActiveRun,
    DotFolderDuplicateActiveRun,
    DotLanguage,
    DotSite,
    LOAD_MORE_NODE_TYPE,
    PERMISSIONS_TYPE
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { withActionExecution } from './features/action-execution/withActionExecution';
import { withContextMenu } from './features/context-menu/withContextMenu';
import { withDialog } from './features/dialog/withDialog';
import { withDragging } from './features/dragging/withDragging';
import { withFolderDeleteRuns } from './features/folder-delete-runs/with-folder-delete-runs';
import { withPushPublishEnvironments } from './features/push-publish-environments/withPushPublishEnvironments';
import { withSidebar } from './features/sidebar/withSidebar';
import { withSitePermissions } from './features/site-permissions/withSitePermissions';
import { withSourceEditor } from './features/source-editor/withSourceEditor';

import {
    CONTENT_DRIVE_PORTLET_ID,
    CONTENT_DRIVE_VIEW_PARAM,
    DEFAULT_PAGE,
    DEFAULT_PAGINATION,
    DEFAULT_PATH,
    DEFAULT_SEARCH_SCOPE,
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED,
    DEFAULT_VIEW_TYPE,
    MAP_NUMBERS_TO_BASE_TYPES,
    SEARCH_SCOPE_FILTER_KEY,
    SHARED_ASSETS_DISABLED_VALUE,
    SHARED_ASSETS_FILTER_KEY,
    SYSTEM_HOST,
    SYSTEM_HOST_PATH,
    USER_SEARCHABLE_PREFIX
} from '../shared/constants';
import {
    DOT_CONTENT_DRIVE_DROPPED_KIND,
    DOT_CONTENT_DRIVE_NOTICE_KIND,
    DOT_CONTENT_TYPE_CHECK_STATUS,
    DotContentDriveContentTypeOffer,
    DotContentDriveDroppedValue,
    DotContentDriveFilters,
    DotContentDriveInit,
    DotContentDrivePagination,
    DotContentDriveRestoredListCheck,
    DotContentDriveSavedState,
    DotContentDriveSavedStateNotice,
    DotContentDriveSavedStateRead,
    DotContentDriveSearchScope,
    DotContentDriveSort,
    DotContentDriveState,
    DotContentDriveStatus,
    DotContentDriveViewType,
    DotContentTypeCheck
} from '../shared/models';
import {
    buildUserSearchablePayload,
    decodeFilters,
    getUserSearchableActive,
    listsFolders,
    parseWorkflowFilter,
    parseWorkflowToken,
    sortedEncodedFilters,
    toRequestLocation,
    withFilterDefaults
} from '../utils/functions';
import {
    hasAddressState,
    parseSortParam,
    readSavedState,
    sortParamOf,
    toSavedState
} from '../utils/saved-state';
import { resolveViewType, viewTypeScreen } from '../utils/view-type';

/**
 * The notices with one more about values dropped from the saved state (FR-025c). Notices are never
 * removed, so the count gives each a new id.
 */
function withDroppedNotice(
    notices: DotContentDriveSavedStateNotice[],
    values: DotContentDriveDroppedValue[]
): DotContentDriveSavedStateNotice[] {
    return [
        ...notices,
        { id: notices.length + 1, kind: DOT_CONTENT_DRIVE_NOTICE_KIND.DROPPED, values }
    ];
}

/** How a restored value dropped at its first check is named to the user (FR-025c). */
const RESTORED_CHECK_DROPPED_KIND = {
    contentTypes: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE,
    languages: DOT_CONTENT_DRIVE_DROPPED_KIND.LANGUAGE,
    workflow: DOT_CONTENT_DRIVE_DROPPED_KIND.WORKFLOW
} as const;

const initialState: DotContentDriveState = {
    currentSite: undefined, // So we have the actual site selected on start
    path: DEFAULT_PATH,
    filters: {},
    items: [],
    selectedItems: [],
    status: DotContentDriveStatus.LOADING,
    pagination: DEFAULT_PAGINATION,
    sort: DEFAULT_SORT,
    isTreeExpanded: DEFAULT_TREE_EXPANDED,
    isTreeForceCollapsed: false,
    siteSwitchCount: 0,
    missingFolder: null,
    savedStateNotices: [],
    restoredChecks: { contentTypes: [], languages: [], workflow: [], folder: null },
    contentTypeOffer: null,
    contentTypeChecks: {},
    contentTypesChecked: true,
    workflowSchemes: [],
    workflowSchemesStatus: ComponentStatus.INIT,
    workflowSchemesKey: null,
    workflowChecked: true,
    pages: [DEFAULT_PAGE],
    userSearchableFields: [],
    userSearchableActive: [],
    userSearchableFieldsLoaded: false,
    showInListFields: [],
    languages: [],
    defaultLanguageId: undefined,
    defaultLanguageLoaded: false,
    // Pessimistic default: until `getCurrentUser` answers, the user is treated as a non-admin. See
    // `DotContentDriveState.currentUserIsAdmin` for why over-warning is the right way to fail here.
    currentUserIsAdmin: false,
    viewType: DEFAULT_VIEW_TYPE,
    viewTypeScreen: viewTypeScreen('')
};

/**
 * The filters without the languages the environment does not have (#38089, FR-008c). The filter
 * goes whole when none is left, so the default language seeds back in. With no languages known
 * yet, nothing can be checked, so nothing is dropped.
 *
 * @param filters The filters to check.
 * @param languages The environment's languages.
 * @returns The filters with only known languages.
 */
function withoutUnknownLanguages(
    filters: DotContentDriveFilters,
    languages: DotLanguage[]
): DotContentDriveFilters {
    const { languageId, ...rest } = filters;

    if (!languages.length || languageId === undefined) {
        return filters;
    }

    const known = new Set(languages.map((language) => String(language.id)));
    const kept = (Array.isArray(languageId) ? languageId : [languageId]).filter((id) =>
        known.has(String(id))
    );

    return kept.length ? { ...rest, languageId: kept } : rest;
}

/**
 * The values a list filter holds (`contentType`, `workflow`): one value or a list of them.
 *
 * @param value The filter's value.
 * @returns The values, empty when there are none.
 */
function toFilterList(value: unknown): string[] {
    if (Array.isArray(value)) {
        return value.filter((variable): variable is string => typeof variable === 'string');
    }

    return typeof value === 'string' && value ? [value] : [];
}

export const DotContentDriveStore = signalStore(
    withState<DotContentDriveState>(initialState),
    withComputed(
        ({
            path,
            filters,
            currentSite,
            pagination,
            sort,
            pages,
            userSearchableFields,
            isTreeExpanded,
            isTreeForceCollapsed
        }) => {
            return {
                /**
                 * The tree's VISUAL expanded state — the user's real preference (`isTreeExpanded`,
                 * persisted/shareable via the URL) minus any transient collapse the side panel is
                 * forcing on a narrow viewport (`isTreeForceCollapsed`, never persisted). Kept
                 * separate so the panel's temporary collapse can never leak into the shareable
                 * state — see `setTreeForceCollapsed`.
                 */
                isTreeVisuallyExpanded: computed(() => isTreeExpanded() && !isTreeForceCollapsed()),
                $request: computed<DotContentDriveSearchRequest>(
                    () => {
                        const paginationSignal = pagination();
                        const page = untracked(() => pages()[paginationSignal?.page - 1]);
                        const userSearchable = buildUserSearchablePayload(
                            filters(),
                            userSearchableFields()
                        );

                        // One value says where the user is; this is where it becomes the two the
                        // endpoint expects. Mapped rather than interpolated: pasting the location
                        // into the path yields `//demo.dotcms.comSYSTEM_HOST` for a reserved word.
                        const location = toRequestLocation(currentSite()?.hostname, path());

                        return {
                            assetPath: location.assetPath,
                            browseScope: location.browseScope,
                            // Off only when explicitly turned off. The key is seeded on every path
                            // that builds filters (see `withFilterDefaults`), so a missing one means
                            // state that predates the seeding, not a deliberate opt-out.
                            includeSystemHost:
                                filters()?.[SHARED_ASSETS_FILTER_KEY] !==
                                SHARED_ASSETS_DISABLED_VALUE,
                            filters: {
                                text: filters()?.title || '',
                                filterFolders: true,
                                // Sent whenever a term is present, as the effective scope: the
                                // stored one, or the default when none is stored. The default is
                                // Title and the server's is All Fields, so omitting it would search
                                // every field while the box says Title. Never sent without a term:
                                // the server rejects a scope without text as the contract error it
                                // is. The filters and the address still store the scope only when
                                // it differs from the default.
                                ...(filters()?.title
                                    ? {
                                          searchScope:
                                              (filters()?.[
                                                  SEARCH_SCOPE_FILTER_KEY
                                              ] as DotContentDriveSearchScope) ??
                                              DEFAULT_SEARCH_SCOPE
                                      }
                                    : {})
                            },
                            language: filters()?.languageId,
                            contentTypes: filters()?.contentType,
                            baseTypes: filters()?.baseType?.map(
                                (baseType) => MAP_NUMBERS_TO_BASE_TYPES[Number(baseType)]
                            ),
                            workflow: filters()?.workflow?.length
                                ? parseWorkflowFilter(filters()?.workflow)
                                : undefined,
                            userSearchable,
                            // NOTE: `languageId` is deliberately absent from `showFolders` below.
                            // Folders have no language, so a locale filter — which selects a
                            // *version* of content — must not remove the structure being navigated.
                            // It also could not stay there once a default language is always
                            // selected: every folder in the drive would disappear.
                            contentCursor: page.contentCursor ?? 0,
                            folderCursor: page.folderCursor ?? 0,
                            maxResults: paginationSignal?.limit,
                            sortBy: sort()?.field + ':' + sort()?.order,
                            // Sent only when non-empty: an absent key leaves the request
                            // byte-identical to one that never mentioned status, which is what
                            // keeps the unfiltered drive exactly as it was. The `archived: false`
                            // pin that used to sit here is gone — the endpoint already defaults it,
                            // and pinning it would contradict an Archived selection.
                            status: filters()?.status?.length ? filters()?.status : undefined,
                            showFolders:
                                // Folders are not results in a listing that spans the whole site,
                                // and System Host has none -- but a search matches names rather
                                // than browsing a place, so all site content admits them again
                                // once there is a term to match (#37479 FR-011).
                                listsFolders(location.browseScope, !!filters()?.title?.length) &&
                                page.hasMoreFolders &&
                                !filters()?.baseType?.length &&
                                !filters()?.contentType?.length &&
                                !filters()?.workflow?.length &&
                                // Folders carry no status, so any status selection hides them.
                                //
                                // This rule lives HERE, not in the endpoint. `POST /drive/search`
                                // honours whatever `showFolders` it is sent — deliberately, so the
                                // response always matches the request and the folder cursors never
                                // describe a query the caller did not make. Keeping the policy on
                                // the client also means that if we ever add a control for folder
                                // visibility, honouring it is a change to this line and nothing
                                // else: no backend refactor, no API contract change.
                                !filters()?.status?.length &&
                                // A field-based filter narrows to content, so hide folders too —
                                // consistent with the other filters above.
                                !userSearchable
                        };
                    },
                    {
                        // Dedupe structurally-identical requests so the search effect doesn't re-fire on
                        // no-op recomputes — e.g. selecting a content type loads its fields
                        // (setUserSearchableFields), which changes `userSearchableFields` but not the
                        // payload when no `us.*` value is set. A real payload change still differs here.
                        equal: (a, b) => JSON.stringify(a) === JSON.stringify(b)
                    }
                )
            };
        }
    ),
    withMethods((store) => {
        const dotContentDriveService = inject(DotContentDriveService);
        const dotCurrentUserService = inject(DotCurrentUserService);
        const dotLanguagesService = inject(DotLanguagesService);
        const dotContentTypeService = inject(DotContentTypeService);
        const dotWorkflowService = inject(DotWorkflowService);
        const httpErrorManager = inject(DotHttpErrorManagerService);
        const destroyRef = inject(DestroyRef);
        // Counts the listings asked for. Searches are not cancelled, so an answer is applied only
        // while its search is still the latest one: an older one, such as the previous site's or a
        // folder already left, would overwrite what is on screen (#38089).
        let latestListing = 0;

        // One request per content type, shared by everyone who asks (see `checkContentType`).
        const contentTypeRequests = new Map<string, Observable<DotContentTypeCheck>>();
        const checkContentType = (variable: string): Observable<DotContentTypeCheck> => {
            const pending = contentTypeRequests.get(variable);

            if (pending) {
                return pending;
            }

            const request = dotContentTypeService.getContentTypeWithPermissions(variable).pipe(
                map(
                    ({ contentType, permissions }): DotContentTypeCheck => ({
                        status: DOT_CONTENT_TYPE_CHECK_STATUS.FOUND,
                        contentType,
                        permissions
                    })
                ),
                // A type the user can't read is dropped like one that does not exist (#38092,
                // FR-024): the server leaves it out of the search either way.
                catchError((error: unknown) =>
                    of<DotContentTypeCheck>(
                        error instanceof HttpErrorResponse &&
                            (error.status === 404 || error.status === 403)
                            ? { status: DOT_CONTENT_TYPE_CHECK_STATUS.MISSING }
                            : { status: DOT_CONTENT_TYPE_CHECK_STATUS.FAILED }
                    )
                ),
                tap((check) => {
                    if (check.status === DOT_CONTENT_TYPE_CHECK_STATUS.FAILED) {
                        contentTypeRequests.delete(variable);
                    }

                    patchState(store, {
                        contentTypeChecks: { ...store.contentTypeChecks(), [variable]: check }
                    });
                }),
                shareReplay(1)
            );

            contentTypeRequests.set(variable, request);

            return request;
        };

        // The filters without the given content types, back on the first page.
        const withoutContentTypes = (variables: string[]) => {
            const { contentType, ...rest } = store.filters();
            const kept = toFilterList(contentType).filter(
                (variable) => !variables.includes(variable)
            );

            return {
                filters: withFilterDefaults(
                    kept.length ? { ...rest, contentType: kept } : rest,
                    store.defaultLanguageId()
                ),
                pagination: { ...store.pagination(), page: 1, offset: 0 },
                pages: [DEFAULT_PAGE]
            };
        };

        /**
         * Settles the restored values a check has answered for: the ones it dropped are reported in
         * one message, and all of them are like any other value from then on (FR-025c).
         */
        const settleRestored = (
            key: DotContentDriveRestoredListCheck,
            checked: string[],
            dropped: string[]
        ) => {
            const restored = store.restoredChecks()[key];

            if (!restored.length) {
                return;
            }

            const reported = dropped.filter((value) => restored.includes(value));

            patchState(store, {
                restoredChecks: {
                    ...store.restoredChecks(),
                    [key]: restored.filter((value) => !checked.includes(value))
                },
                ...(reported.length
                    ? {
                          savedStateNotices: withDroppedNotice(
                              store.savedStateNotices(),
                              reported.map((value) => ({
                                  kind: RESTORED_CHECK_DROPPED_KIND[key],
                                  value
                              }))
                          )
                      }
                    : {})
            });
        };

        const workflowSchemeLoads = new Subject<string[]>();
        workflowSchemeLoads
            .pipe(
                switchMap((contentTypes) =>
                    (contentTypes.length
                        ? // A list missing the schemes of a type it could not read would drop that
                          // type's schemes from the filter: it errors instead (FR-008c).
                          dotWorkflowService.getSchemesByContentTypes(contentTypes, {
                              failOnPartial: true
                          })
                        : dotWorkflowService.get()
                    ).pipe(
                        take(1),
                        catchError((error) => {
                            // An incomplete list only keeps the filter. An HTTP error goes to the error
                            // manager; any other error is logged.
                            if (error instanceof HttpErrorResponse) {
                                httpErrorManager.handle(error);
                            } else if (!(error instanceof DotWorkflowSchemesPartialError)) {
                                console.error('Workflow schemes could not be loaded:', error);
                            }

                            return of(null);
                        })
                    )
                ),
                takeUntilDestroyed(destroyRef)
            )
            .subscribe((schemes) => {
                const { workflow, ...rest } = store.filters();
                const tokens = toFilterList(workflow);

                if (!schemes) {
                    // Keep the filter: an empty or incomplete answer would drop what it lacks.
                    patchState(store, {
                        workflowSchemesStatus: ComponentStatus.ERROR,
                        workflowChecked: true
                    });
                    settleRestored('workflow', tokens, []);

                    return;
                }

                const known = new Set(schemes.map((scheme) => scheme.id));
                const kept = tokens.filter((token) => known.has(parseWorkflowToken(token).scheme));

                settleRestored(
                    'workflow',
                    tokens,
                    tokens.filter((token) => !kept.includes(token))
                );

                patchState(store, {
                    workflowSchemes: schemes,
                    workflowSchemesStatus: ComponentStatus.LOADED,
                    workflowChecked: true,
                    ...(kept.length === tokens.length
                        ? {}
                        : {
                              filters: kept.length ? { ...rest, workflow: kept } : rest,
                              pagination: { ...store.pagination(), page: 1, offset: 0 },
                              pages: [DEFAULT_PAGE]
                          })
                });
            });

        return {
            /**
             * The server's answer about one content type, asked once and kept in
             * `contentTypeChecks` (#38089, FR-008c). Every caller, the filter check, the toolbar,
             * Export and the field filters, shares the one request. A failed answer is not kept as
             * a request: the next ask, from a change to the content type filter or from the field
             * filters, asks the server again. Nothing retries it on its own.
             *
             * @param variable The content type's variable.
             * @returns The answer, once it arrives.
             */
            checkContentType(variable: string): Observable<DotContentTypeCheck> {
                return checkContentType(variable);
            },
            /**
             * Checks the content types in the filter, drops the ones that do not exist, and then
             * lets the first search run (#38089, FR-008c). A type the server could not check stays.
             * Only the types found missing are dropped, so a filter changed meanwhile is kept, and
             * an answer for a filter changed meanwhile does not let the search run.
             */
            checkFilterContentTypes() {
                const variables = toFilterList(store.filters()['contentType']);

                if (!variables.length) {
                    patchState(store, { contentTypesChecked: true });

                    return;
                }

                forkJoin(variables.map((variable) => checkContentType(variable))).subscribe(
                    (checks) => {
                        const missing = variables.filter(
                            (_, index) =>
                                checks[index].status === DOT_CONTENT_TYPE_CHECK_STATUS.MISSING
                        );
                        // The filter may name other types by now, as after Back or Forward, and
                        // their own check releases the search. A type found missing stays missing,
                        // so it is still dropped.
                        const current = toFilterList(store.filters()['contentType']);
                        const superseded = current.join(',') !== variables.join(',');
                        const dropped = missing.filter((variable) => current.includes(variable));

                        patchState(store, {
                            ...(superseded ? {} : { contentTypesChecked: true }),
                            ...(dropped.length ? withoutContentTypes(dropped) : {})
                        });
                        settleRestored('contentTypes', variables, dropped);
                    }
                );
            },
            /**
             * Loads the workflow schemes of the given content types (of every type when none is
             * given) and drops the schemes in the workflow filter that are not among them (#38089,
             * FR-008c). A newer load replaces one still in flight. A failed load keeps the filter.
             *
             * @param contentTypes The content types whose schemes to load.
             */
            loadWorkflowSchemes(contentTypes: string[]) {
                const hasWorkflowFilter = toFilterList(store.filters()['workflow']).length > 0;

                patchState(store, {
                    workflowSchemesStatus: ComponentStatus.LOADING,
                    workflowSchemesKey: contentTypes.join(','),
                    workflowChecked: hasWorkflowFilter ? false : store.workflowChecked()
                });
                workflowSchemeLoads.next(contentTypes);
            },
            initContentDrive({
                currentSite,
                path,
                filters,
                isTreeExpanded,
                sort
            }: DotContentDriveInit) {
                // Content types already answered are applied now: a missing one is dropped, and
                // when every one has answered the first search need not wait (FR-008c).
                const checks = store.contentTypeChecks();
                const contentTypes = toFilterList(filters['contentType']);
                const keptContentTypes = contentTypes.filter(
                    (variable) => checks[variable]?.status !== DOT_CONTENT_TYPE_CHECK_STATUS.MISSING
                );
                const knownFilters: DotContentDriveFilters = { ...filters };
                if (keptContentTypes.length !== contentTypes.length) {
                    delete knownFilters['contentType'];
                    if (keptContentTypes.length) {
                        knownFilters['contentType'] = keptContentTypes;
                    }
                }
                // The workflow filter is checked against the schemes: right away when the schemes
                // of these content types are already loaded (as when the address is applied again
                // once the site loads), otherwise when they load.
                const schemesLoaded =
                    store.workflowSchemesStatus() === ComponentStatus.LOADED &&
                    store.workflowSchemesKey() === keptContentTypes.join(',');
                const workflowTokens = toFilterList(knownFilters['workflow']);
                if (schemesLoaded && workflowTokens.length) {
                    const known = new Set(store.workflowSchemes().map((scheme) => scheme.id));
                    const keptTokens = workflowTokens.filter((token) =>
                        known.has(parseWorkflowToken(token).scheme)
                    );
                    delete knownFilters['workflow'];
                    if (keptTokens.length) {
                        knownFilters['workflow'] = keptTokens;
                    }
                    settleRestored(
                        'workflow',
                        workflowTokens,
                        workflowTokens.filter((token) => !keptTokens.includes(token))
                    );
                }
                // Languages are checked here once they are known; until then, when they load.
                const languages = toFilterList(knownFilters['languageId']);
                const knownLanguageFilters = withoutUnknownLanguages(
                    knownFilters,
                    store.languages()
                );
                if (store.languages().length) {
                    const keptLanguages = toFilterList(knownLanguageFilters['languageId']);
                    settleRestored(
                        'languages',
                        languages,
                        languages.filter((language) => !keptLanguages.includes(language))
                    );
                }
                const workflowChecked =
                    !workflowTokens.length ||
                    schemesLoaded ||
                    (store.workflowSchemesStatus() === ComponentStatus.ERROR &&
                        store.workflowSchemesKey() === keptContentTypes.join(','));

                patchState(store, {
                    currentSite: currentSite ?? SYSTEM_HOST,
                    path,
                    filters: withFilterDefaults(knownLanguageFilters, store.defaultLanguageId()),
                    contentTypesChecked: keptContentTypes.every((variable) => checks[variable]),
                    workflowChecked,
                    status: DotContentDriveStatus.LOADING,
                    isTreeExpanded,
                    sort: sort ?? store.sort(),
                    pagination: {
                        limit: DEFAULT_PAGINATION.limit,
                        page: 1,
                        offset: 0
                    },
                    pages: [DEFAULT_PAGE],
                    // Which field-filter chips to show — parsed from the `us.*` value keys at the
                    // decode layer (getUserSearchableActive), keeping this method free of that logic.
                    userSearchableActive: getUserSearchableActive(filters),
                    // Field metadata for the restored type isn't loaded yet; loadItems waits on this
                    // so a restored `us.*` filter isn't dropped from the first search request.
                    userSearchableFields: [],
                    userSearchableFieldsLoaded: false
                });
            },
            /**
             * Moves Content Drive to another site, keeping what the user chose in it: filters,
             * search, sort, rows per page, view and tree state. Only what belonged to the old
             * site's content is reset: the location goes to all of the new site's content (even
             * from System Host), back to page 1, with nothing selected (#38089, FR-005, FR-006).
             *
             * @param currentSite The site the user switched to.
             */
            switchSite(currentSite: DotSite) {
                patchState(store, {
                    currentSite,
                    path: DEFAULT_PATH,
                    status: DotContentDriveStatus.LOADING,
                    selectedItems: [],
                    pagination: { ...store.pagination(), page: 1, offset: 0 },
                    pages: [DEFAULT_PAGE],
                    siteSwitchCount: store.siteSwitchCount() + 1
                });
            },
            setItems(items: DotContentDriveItem[]) {
                patchState(store, { items, status: DotContentDriveStatus.LOADED });
            },
            setStatus(status: DotContentDriveStatus) {
                patchState(store, { status });
            },
            /**
             * Sets the search term, or clears it when empty, and returns to the first page of the
             * whole drive. The search scope is kept either way.
             */
            setGlobalSearch(searchValue: string) {
                const filters = { ...store.filters() };
                if (searchValue) {
                    filters.title = searchValue;
                } else {
                    // The scope stays: clearing the box is not choosing another scope, so the
                    // next term is searched the way the author last picked. With no term it is
                    // never sent (see the request above) and does not count as a filter
                    // (`hasNonDefaultFilters`), so it lights no "Clear all" on its own.
                    delete filters.title;
                }

                patchState(store, {
                    filters,
                    pagination: {
                        ...store.pagination(),
                        offset: 0,
                        page: 1
                    },
                    path: DEFAULT_PATH
                });
            },
            /**
             * Records which fields the search term is matched against.
             *
             * Written into the filter state only while it differs from the default, and deleted
             * when it returns to it. That is not cosmetic: `hasNonDefaultFilters` counts every
             * filter key except two, and that signal is what shows the chip bar's "Clear all". A
             * scope written on every selection would offer "Clear all" the moment someone picked
             * the default on a drive with nothing filtered at all.
             *
             * Mirrors how `setGlobalSearch` already deletes its own key when the term goes empty.
             */
            setSearchScope(scope: DotContentDriveSearchScope) {
                if (scope === DEFAULT_SEARCH_SCOPE) {
                    this.removeFilter(SEARCH_SCOPE_FILTER_KEY);

                    return;
                }

                this.patchFilters({ [SEARCH_SCOPE_FILTER_KEY]: scope });
            },
            clearFilters() {
                patchState(store, {
                    // Clearing every filter still leaves the defaults applied: an empty language
                    // filter is not a neutral state, and shared assets stay on (see
                    // `withFilterDefaults`).
                    filters: withFilterDefaults({}, store.defaultLanguageId()),
                    pagination: { ...store.pagination(), offset: 0, page: 1 },
                    pages: [DEFAULT_PAGE]
                });
            },
            patchFilters(filters: DotContentDriveFilters) {
                patchState(store, {
                    filters: { ...store.filters(), ...filters },
                    pagination: {
                        ...store.pagination(),
                        offset: 0,
                        page: 1
                    },
                    pages: [DEFAULT_PAGE]
                });
            },
            removeFilter(filter: string) {
                const { [filter]: removedFilter, ...restFilters } = store.filters();
                if (removedFilter) {
                    patchState(store, {
                        // Re-seeded so dropping a defaulted key — `languageId`, or the shared-assets
                        // toggle — can never leave it unset, whichever caller does it.
                        filters: withFilterDefaults(restFilters, store.defaultLanguageId()),
                        pagination: { ...store.pagination(), page: 1, offset: 0 },
                        pages: [DEFAULT_PAGE]
                    });
                }
            },
            setPath(path: string) {
                patchState(store, {
                    path,
                    pagination: { ...store.pagination(), page: 1, offset: 0 },
                    pages: [DEFAULT_PAGE]
                });
            },
            setPagination(pagination: DotContentDrivePagination) {
                const currentLimit = store.pagination().limit;
                const limit = pagination.limit;
                patchState(store, () => {
                    if (currentLimit == limit) {
                        return {
                            pagination: {
                                ...pagination
                            }
                        };
                    }

                    return {
                        pagination: {
                            ...pagination,
                            page: 1,
                            offset: 0
                        },
                        pages: [DEFAULT_PAGE]
                    };
                });
            },
            setSort(sort: DotContentDriveSort) {
                patchState(store, { sort });
            },
            setIsTreeExpanded(isTreeExpanded: boolean) {
                patchState(store, { isTreeExpanded });
            },
            /**
             * Shows the table or the grid.
             *
             * @param viewType The listing to show.
             * @param options `remember: true` when the user picked it with the view switcher, so the
             * choice is also kept for this screen's next visit. Every other source (the URL, a tool's
             * default) only shows the view and leaves what is remembered alone.
             */
            setViewType(viewType: DotContentDriveViewType, options?: { remember?: boolean }) {
                patchState(store, { viewType });

                if (options?.remember) {
                    // Through DOT_STORAGE, which keeps it per user and never throws: a browser
                    // that refuses to store it still switches the view for this visit (FR-024).
                    dotStorage.set(DOT_STORAGE.contentDrive.viewType, {
                        ...dotStorage.get(DOT_STORAGE.contentDrive.viewType),
                        [store.viewTypeScreen()]: viewType
                    });
                }
            },
            /**
             * Sets the side panel's transient tree-collapse override (see `isTreeVisuallyExpanded`).
             * Never touches `isTreeExpanded` — the real, shareable preference — so a panel-forced
             * collapse can never be persisted to the URL or survive a refresh as if it were the
             * user's own choice.
             */
            setTreeForceCollapsed(isTreeForceCollapsed: boolean) {
                patchState(store, { isTreeForceCollapsed });
            },
            getFilterValue(filter: string): string | string[] | undefined {
                return store.filters()[filter];
            },
            /**
             * Caches the eligible searchable fields of the active single content type. Consumed by
             * the field-filter chips (to render controls) and by `$request` (to reshape values).
             *
             * @param fields The eligible fields.
             * @param fetched Whether the fetch worked. A type can have fields and none eligible, so
             * an empty list alone does not tell a failed fetch apart.
             */
            setUserSearchableFields(fields: DotCMSContentTypeField[], fetched = fields.length > 0) {
                patchState(store, {
                    userSearchableFields: fields,
                    userSearchableFieldsLoaded: true
                });

                // A field filter on a field the type does not have, as from a stale address, is
                // dropped (#38089, FR-008c). A fetch that failed checks nothing, so it drops nothing.
                if (!fetched) {
                    return;
                }

                const known = new Set(fields.map((field) => field.variable));
                const filters = store.filters();
                const unknownKeys = Object.keys(filters).filter(
                    (key) =>
                        key.startsWith(USER_SEARCHABLE_PREFIX) &&
                        !known.has(key.slice(USER_SEARCHABLE_PREFIX.length))
                );

                if (!unknownKeys.length) {
                    return;
                }

                patchState(store, {
                    filters: Object.fromEntries(
                        Object.entries(filters).filter(([key]) => !unknownKeys.includes(key))
                    ),
                    userSearchableActive: store
                        .userSearchableActive()
                        .filter((variable) => known.has(variable))
                });
            },
            /**
             * Sets the "Show In List" fields of the active content type (empty when 0 or >1 are
             * selected). Consumed by the results table to render extra columns after the Type column.
             */
            setShowInListFields(fields: DotCMSContentTypeField[]) {
                patchState(store, { showInListFields: fields });
            },
            /**
             * Shows a field-filter chip by adding it to the active list only — NOT to `filters`.
             * This keeps the search request unchanged (no reload/flicker); a `us.*` entry lands in
             * `filters` only once the chip has a value.
             */
            addUserSearchableField(variable: string) {
                if (store.userSearchableActive().includes(variable)) {
                    return;
                }

                patchState(store, {
                    userSearchableActive: [...store.userSearchableActive(), variable]
                });
            },
            /**
             * Drops every `us.*` field filter, the active chip list, and the cached field metadata.
             * Called when the active content type changes (removed / another added / switched to a
             * different single type). The reactive URL write-back removes these entries from the URL.
             */
            clearUserSearchableFilters() {
                const restFilters = Object.fromEntries(
                    Object.entries(store.filters()).filter(
                        ([key]) => !key.startsWith(USER_SEARCHABLE_PREFIX)
                    )
                );

                patchState(store, {
                    filters: restFilters,
                    userSearchableFields: [],
                    userSearchableActive: [],
                    userSearchableFieldsLoaded: false,
                    showInListFields: [],
                    pagination: { ...store.pagination(), offset: 0, page: 1 },
                    pages: [DEFAULT_PAGE]
                });
            },
            setSelectedItems(items: DotContentDriveItem[]) {
                patchState(store, { selectedItems: items });
            },
            /**
             * Gives the row of that content its new lock, and the selection too, so actions read
             * it. The edit side panel reports a lock change with the content; taking the lock from
             * it costs no list request and leaves the rest of the page as it is (#38379).
             *
             * @param contentlet The content that was locked or unlocked, as the panel reports it.
             */
            updateItemLock(contentlet: DotCMSContentlet) {
                const { inode, locked, lockedBy, lockedByName, lockedOn } = contentlet;
                const withLock = (item: DotContentDriveItem): DotContentDriveItem =>
                    item.inode === inode
                        ? ({
                              ...item,
                              locked,
                              lockedBy,
                              lockedByName,
                              lockedOn
                          } as DotContentDriveItem)
                        : item;

                if (!store.items().some((item) => item.inode === inode)) {
                    return;
                }

                patchState(store, {
                    items: store.items().map(withLock),
                    selectedItems: store.selectedItems().map(withLock)
                });
            },
            /**
             * Resolves the logged-in user's CMS Administrator role, once per portlet load.
             *
             * A failure leaves the flag at its `false` default rather than surfacing an error: the
             * role only softens a warning, so a portlet that cannot answer "is this an admin?" should
             * still work — it just keeps warning, which is what it did before the flag existed.
             */
            loadCurrentUserIsAdmin() {
                dotCurrentUserService
                    .getCurrentUser()
                    .pipe(
                        take(1),
                        catchError(() => EMPTY)
                    )
                    // Read defensively rather than destructured: `catchError` is upstream of the
                    // subscriber, so it covers a failed request but not a successful one with no
                    // body (a 204, a proxy that strips it, a gateway answering without JSON). The
                    // documented default — false — should hold for both.
                    .subscribe((user) => patchState(store, { currentUserIsAdmin: !!user?.admin }));
            },
            /**
             * Resolves the environment's languages, once per portlet load, and seeds the default one
             * into the `languageId` filter when nothing is selected.
             *
             * The default is the language flagged `defaultLanguage` — not id 1, and not the first
             * entry returned, which are different languages on plenty of environments. `/api/v2/languages`
             * is the only source that carries the flag: the app-configuration payload behind
             * `GlobalStore.systemLanguages` omits it.
             *
             * The response may land either side of the init effect, so the filters are re-seeded here
             * as well as in `initContentDrive`. A failure still marks the load settled so the portlet
             * searches unseeded — exactly its behaviour before the seed existed — instead of waiting
             * forever in `LOADING`.
             */
            loadDefaultLanguage() {
                dotLanguagesService
                    .get()
                    .pipe(
                        take(1),
                        catchError(() => {
                            patchState(store, { defaultLanguageLoaded: true });
                            settleRestored('languages', store.restoredChecks().languages, []);
                            return EMPTY;
                        })
                    )
                    .subscribe((response) => {
                        // Coalesce with `??` rather than a default parameter: a default only covers
                        // `undefined`, so a `null` body would reach `.find` and throw HERE, inside the
                        // subscribe body and therefore past the pipe's `catchError`. That would leave
                        // `defaultLanguageLoaded` false forever, and because `loadItems` patches
                        // `LOADING` before its gate, the portlet would sit in LOADING for good.
                        const languages = response ?? [];
                        const defaultLanguageId = languages.find(
                            (language) => language.defaultLanguage
                        )?.id;

                        const selected = toFilterList(store.filters()['languageId']);
                        const knownFilters = withoutUnknownLanguages(store.filters(), languages);
                        const kept = toFilterList(knownFilters['languageId']);

                        patchState(store, {
                            languages,
                            defaultLanguageId,
                            defaultLanguageLoaded: true,
                            filters: withFilterDefaults(knownFilters, defaultLanguageId)
                        });
                        settleRestored(
                            'languages',
                            selected,
                            selected.filter((language) => !kept.includes(language))
                        );
                    });
            },
            /**
             * @param options.quiet Refetch without putting the listing into LOADING.
             *
             * A reload that follows an action is not the same event as a search. The rows are on
             * screen, the author is watching the ones an action just touched, and blanking the whole
             * table to swap them produces a visible jump straight after the per-row marks clear.
             * Quiet keeps the current rows rendered until the new ones arrive.
             *
             * It is still a real refetch, which is what keeps the outcome filter-correct: a row
             * archived or unpublished by the action simply is not in the new result. An optimistic
             * in-place update could never manage that, because the client cannot know whether the
             * new state still matches an active filter.
             */
            loadItems(options?: { quiet?: boolean }) {
                const listing = ++latestListing;
                const superseded = () => listing !== latestListing;
                const request = store.$request();
                const currentSite = store.currentSite();
                // Untracked: settling the restored folder below must not run this search again.
                const restoredFolder = untracked(() => store.restoredChecks().folder);
                patchState(store, {
                    ...(options?.quiet ? {} : { status: DotContentDriveStatus.LOADING }),
                    selectedItems: []
                });

                // Avoid fetching content for SYSTEM_HOST sites
                if (currentSite?.identifier == SYSTEM_HOST.identifier) {
                    return;
                }

                // Hold the first search until the default language has been resolved. Read TRACKED
                // (like `userSearchableFieldsLoaded` below) so the effect re-runs the moment it
                // settles. Without this the portlet searches once with no language — briefly showing
                // every language version of every row — and again with the seeded default.
                if (!store.defaultLanguageLoaded()) {
                    return;
                }

                // Hold the first search until the content types and workflow schemes in the
                // address have been checked, so it never runs with one that does not exist
                // (#38089, FR-008c). Read TRACKED, like the language above, so the search runs the
                // moment both are checked. A failed check counts as checked.
                if (!store.contentTypesChecked() || !store.workflowChecked()) {
                    return;
                }

                // Hold the search while a restored `us.*` filter has no field metadata yet: the
                // payload builder can only shape values it has a field for, so searching now would
                // drop them and briefly show unfiltered results.
                //
                // `userSearchableFieldsLoaded` is read TRACKED, only while a field filter is
                // active, so the effect re-runs the moment field metadata arrives — even when the
                // resulting `$request` is structurally identical and its dedupe guard would
                // otherwise suppress the re-run (e.g. a restored `us.*` key for an
                // ineligible/removed field yields no payload either way, which would otherwise
                // leave the portlet stuck in LOADING). With no field filter the fields change
                // nothing to search for, so their arrival must not search again (#38089, TC-050).
                // `userSearchableActive` stays untracked so adding an empty chip (which changes it
                // but not `loaded`) does not re-fire a search.
                const hasActiveFields = untracked(() => store.userSearchableActive().length > 0);
                if (hasActiveFields && !store.userSearchableFieldsLoaded()) {
                    return;
                }

                dotContentDriveService
                    .search(request)
                    .pipe(
                        take(1),
                        // Deliberate deviation from the portlet convention of routing every HTTP
                        // error through DotHttpErrorManagerService: a transient toast over an
                        // empty grid reads as "found nothing", the exact misread that sent a
                        // #37532 customer looking for a document that was there all along. The
                        // ERROR status renders the shell's persistent banner + Retry instead (see
                        // dot-content-drive-shell.component.html).
                        catchError((error: unknown) => {
                            if (superseded()) {
                                return EMPTY;
                            }

                            const path = store.path();

                            // A restored folder its first search can't show, because it is not on
                            // this site or the user can't read it, gives way to all of the site's
                            // content, and the user is told (#38092, FR-020).
                            if (
                                error instanceof HttpErrorResponse &&
                                (error.status === 404 || error.status === 403) &&
                                path !== undefined &&
                                path === restoredFolder
                            ) {
                                // An updater, so the search effect this may run in tracks nothing.
                                patchState(store, (state) => ({
                                    path: DEFAULT_PATH,
                                    restoredChecks: { ...state.restoredChecks, folder: null },
                                    savedStateNotices: withDroppedNotice(state.savedStateNotices, [
                                        { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FOLDER, value: path }
                                    ])
                                }));

                                return EMPTY;
                            }

                            // The folder being shown does not exist on the site, as from an address
                            // naming one that is not there: a retry cannot help, so show all of
                            // the site's content instead and say which folder was missing
                            // (#38089, FR-008b). Every other failure keeps the banner and Retry.
                            if (
                                error instanceof HttpErrorResponse &&
                                error.status === 404 &&
                                path?.startsWith('/')
                            ) {
                                patchState(store, {
                                    path: DEFAULT_PATH,
                                    missingFolder: {
                                        path,
                                        count: (store.missingFolder()?.count ?? 0) + 1
                                    }
                                });

                                return EMPTY;
                            }

                            patchState(store, { status: DotContentDriveStatus.ERROR });
                            return EMPTY;
                        })
                    )
                    .subscribe((response) => {
                        if (superseded()) {
                            return;
                        }

                        // The restored folder's first search answered: from now on it is like any
                        // other folder (FR-020).
                        // An updater, so the search effect this may run in tracks nothing.
                        if (restoredFolder !== null) {
                            patchState(store, (state) => ({
                                restoredChecks: { ...state.restoredChecks, folder: null }
                            }));
                        }

                        patchState(store, (store) => {
                            const samePage = store.pages.find(
                                (page) =>
                                    page.folderCursor === response.nextFolderCursor &&
                                    page.contentCursor === response.nextContentCursor
                            );

                            if (samePage) {
                                return {
                                    // Refresh the matched page's hasMore flags from this
                                    // response (new array ref so dependent computeds
                                    // recompute). Otherwise an emptied result that lands on
                                    // DEFAULT_PAGE's cursors keeps its optimistic
                                    // hasMoreContent: true and the paginator wrongly offers a
                                    // next page when there are zero items.
                                    pages: store.pages.map((page) =>
                                        page === samePage
                                            ? {
                                                  ...page,
                                                  hasMoreContent: response.hasMoreContent,
                                                  hasMoreFolders: response.hasMoreFolders
                                              }
                                            : page
                                    ),
                                    items: response.list,
                                    status: DotContentDriveStatus.LOADED
                                };
                            }

                            return {
                                items: response.list,
                                status: DotContentDriveStatus.LOADED,
                                pages: [
                                    ...store.pages,
                                    {
                                        hasMoreContent: response.hasMoreContent,
                                        hasMoreFolders: response.hasMoreFolders,
                                        folderCursor: response.nextFolderCursor,
                                        contentCursor: response.nextContentCursor,
                                        offset: store.pagination.offset
                                    }
                                ]
                            };
                        });
                    });
            },
            /**
             * @param options.quiet Refetch without the skeleton. Pass this **only** when rows are
             * already marked busy.
             *
             * The skeleton is not noise by default: it is the only signal an author has that
             * anything is happening. Suppressing it wholesale would leave a folder rename looking
             * like nothing happened until the rows silently changed underneath.
             *
             * It is redundant exactly when the affected rows are already marked, which is the case
             * this exists for: a run marks its rows, settles, and reloading with a full blank would
             * produce a second load right after the first and a visible jump. The caller knows
             * whether it marked anything; the store cannot, since the run registry is composed after
             * these methods and is not reachable from here.
             */
            reloadContentDrive(options?: { quiet?: boolean }) {
                this.loadItems({ quiet: options?.quiet });
            },
            /**
             * Records what the opening restore still has to tell the user (FR-025, FR-025c): an
             * unreadable saved state, the fields dropped while reading it, and the values that wait
             * for their first check.
             *
             * @param read The screen's saved state, as read when the Drive opened.
             */
            trackRestoredState({ state, unreadable, dropped }: DotContentDriveSavedStateRead) {
                const filters = state?.filters ?? {};

                patchState(store, {
                    savedStateNotices: unreadable
                        ? [{ id: 1, kind: DOT_CONTENT_DRIVE_NOTICE_KIND.UNREADABLE }]
                        : store.savedStateNotices(),
                    restoredChecks: {
                        contentTypes: toFilterList(filters['contentType']),
                        languages: toFilterList(filters['languageId']),
                        workflow: toFilterList(filters['workflow']),
                        folder: state?.path ?? null
                    }
                });

                if (dropped.length) {
                    patchState(store, {
                        savedStateNotices: withDroppedNotice(store.savedStateNotices(), dropped)
                    });
                }
            },
            /**
             * Saves what the Drive shows as this screen's saved state, keeping the other screens'
             * (FR-010, FR-014). Saved states that could not be read are replaced (FR-025b).
             *
             * @param shown The search, filters, folder, sort and tree toggle on screen.
             */
            saveState(shown: DotContentDriveSavedState) {
                const stored = dotStorage.get(DOT_STORAGE.contentDrive.savedStates);
                const states = stored === DOT_DRIVE_UNREADABLE_SAVED_STATES ? {} : stored;

                dotStorage.set(DOT_STORAGE.contentDrive.savedStates, {
                    ...states,
                    [store.viewTypeScreen()]: toSavedState(shown, store.defaultLanguageId())
                });
            },
            /**
             * Offers the content type the editor handed over (FR-027), once its check answers
             * found and the type selection is not already exactly that type.
             *
             * @param variable The handed-over content type's variable.
             */
            offerContentType(variable: string) {
                patchState(store, { contentTypeOffer: variable });

                checkContentType(variable).subscribe((check) => {
                    const selection = toFilterList(store.filters()['contentType']);
                    const alreadyShown =
                        selection.length === 1 &&
                        selection[0] === variable &&
                        !toFilterList(store.filters()['baseType']).length;

                    if (check.status !== DOT_CONTENT_TYPE_CHECK_STATUS.FOUND || alreadyShown) {
                        patchState(store, { contentTypeOffer: null });
                    }
                });
            },
            /**
             * Filters to the offered content type alone, as picking it alone in the Content Type
             * filter does, and removes the offer (FR-029).
             */
            acceptContentTypeOffer() {
                const variable = store.contentTypeOffer();

                if (!variable) {
                    return;
                }

                patchState(store, { contentTypeOffer: null });
                this.removeFilter('baseType');
                this.patchFilters({ contentType: [variable] });
            },
            /** Removes the offer and changes nothing else (FR-030). */
            dismissContentTypeOffer() {
                patchState(store, { contentTypeOffer: null });
            }
        };
    }),
    withHooks((store) => {
        const route = inject(ActivatedRoute);
        const globalStore = inject(GlobalStore);
        const location = inject(Location);
        const dotRouterService = inject(DotRouterService);
        let initEffect: EffectRef;
        let saveEffect: EffectRef;
        let contentTypeEffect: EffectRef;
        let workflowEffect: EffectRef;
        let searchEffect: EffectRef;
        let locationSub: SubscriptionLike;

        return {
            onInit() {
                // Fired here, not from an effect: the role is fixed for the session, so one request
                // per portlet load is enough and re-running it on every state change would be pure
                // noise. Nothing waits on it — consumers read the flag's default until it lands.
                store.loadCurrentUserIsAdmin();

                // Same rationale as above: the environment's languages don't change within a
                // session, so one request per portlet load is enough. Unlike the admin role, the
                // first search DOES wait on this — see the gate in `loadItems`.
                store.loadDefaultLanguage();

                // Which listing opens (#37930). Decided once per Drive open, outside the init
                // effect: that one re-runs when the site changes, and switching site must not undo
                // a view the user picked since.
                const openingParams = route.snapshot.queryParams;
                const portletId = dotRouterService.currentPortlet?.id;
                const screen = viewTypeScreen(portletId);
                patchState(store, {
                    viewTypeScreen: screen,
                    viewType: resolveViewType({
                        urlViewType: openingParams[CONTENT_DRIVE_VIEW_PARAM.VIEW_TYPE],
                        storedViewType: dotStorage.get(DOT_STORAGE.contentDrive.viewType)[screen],
                        defaultViewType: openingParams[CONTENT_DRIVE_VIEW_PARAM.DEFAULT_VIEW_TYPE]
                    })
                });

                // The saved state, read once per Drive open and only when the address doesn't say
                // what to show (#38092, FR-001, FR-002, FR-018).
                const savedRead = hasAddressState(openingParams)
                    ? null
                    : readSavedState(dotStorage.get(DOT_STORAGE.contentDrive.savedStates), screen);
                if (savedRead) {
                    store.trackRestoredState(savedRead);
                }
                const savedState = savedRead?.state ?? null;

                // The content type last opened in the Content Types editor, read once and only by
                // Content Drive's own screen; offered once the site is known (FR-027).
                let handedOverType =
                    screen === CONTENT_DRIVE_PORTLET_ID
                        ? dotStorage.take(DOT_STORAGE.contentDrive.editorContentType)
                        : null;

                // The site the opening address was applied to. Until a site has loaded, every run
                // applies the opening address; after that, a different site is a switch, which
                // keeps the user's choices instead of reading the address again (#38089, FR-005).
                // The same identifier reported again (a reload of the site) is not a switch.
                let appliedSiteId: string | undefined;
                // The address Back or Forward restored before a site loaded. The site's arrival
                // applies it instead of the opening one it replaced (#38089, FR-008c).
                let restoredParams: Params | undefined;

                initEffect = effect(() => {
                    const queryParams = restoredParams ?? route.snapshot.queryParams;
                    const currentSite = globalStore.siteDetails();

                    if (appliedSiteId !== undefined) {
                        if (currentSite && currentSite.identifier !== appliedSiteId) {
                            appliedSiteId = currentSite.identifier;
                            untracked(() => store.switchSite(currentSite));
                        }

                        return;
                    }

                    if (currentSite) {
                        appliedSiteId = currentSite.identifier;
                    }
                    // Applied on every run until a site loads, like the address it stands in for.
                    // An address Back or Forward restored meanwhile replaces it.
                    const restored = restoredParams ? null : savedState;
                    const path = restored
                        ? (restored.path ?? DEFAULT_PATH)
                        : queryParams['path'] || DEFAULT_PATH;
                    const filters =
                        restored?.filters ?? decodeFilters(queryParams['filters'] || '');
                    // The address's tree toggle and sort win over the saved ones (FR-005).
                    const queryTreeExpanded =
                        queryParams['isTreeExpanded'] ??
                        String(restored?.isTreeExpanded ?? DEFAULT_TREE_EXPANDED);
                    const sort = parseSortParam(queryParams['sort']) ?? restored?.sort;

                    // Untracked: `initContentDrive` reads `defaultLanguageId`, and tracking it would
                    // re-run the init when the default language lands, re-reading the page's
                    // original URL over any filter changed in between. `loadDefaultLanguage` seeds
                    // the language into the current filters itself, so only the site re-runs this.
                    untracked(() => {
                        store.initContentDrive({
                            currentSite: currentSite ?? SYSTEM_HOST,
                            path,
                            filters,
                            isTreeExpanded: queryTreeExpanded == 'true',
                            sort
                        });
                    });

                    if (currentSite && handedOverType) {
                        const variable = handedOverType;
                        handedOverType = null;
                        untracked(() => store.offerContentType(variable));
                    }
                });

                // Saves what the Drive shows after every change to it, the opening included
                // (FR-010, FR-025b). Held until the default language request settles, so a seeded
                // default is never saved as the user's choice (FR-011a).
                saveEffect = effect(() => {
                    const shown: DotContentDriveSavedState = {
                        filters: store.filters(),
                        path: store.path(),
                        sort: store.sort(),
                        isTreeExpanded: store.isTreeExpanded()
                    };
                    const defaultLanguageSettled = store.defaultLanguageLoaded();

                    if (!defaultLanguageSettled) {
                        return;
                    }

                    untracked(() => store.saveState(shown));
                });

                /**
                 * Browser Back/Forward re-hydration. The browsing params (path/filters/tree) are
                 * written to the URL via `Location.go` (bypassing the router, so no content reload
                 * fires on every filter change), and the init effect above hydrates from a one-time
                 * `route.snapshot` read. Together that means a Back/Forward changes the URL but never
                 * re-hydrates the store, leaving the list stale. `Location.subscribe` fires on
                 * popstate (not on our own `go`/`replaceState`), so re-run the same hydration from
                 * the restored URL — `initContentDrive` resets to LOADING, which the search effect
                 * turns into a fresh load.
                 */
                locationSub = location.subscribe((event) => {
                    // Back and Forward always fire `popstate`. A `hashchange` either follows one,
                    // or comes from a same-page link to the Drive that the router already opened
                    // it on; read, it would undo the saved state the Drive restored (#38092).
                    if (event.type === 'hashchange') {
                        return;
                    }

                    // Another portlet's address means the Drive is being left: the router
                    // destroys it next, and following that address would save an empty view over
                    // the user's (#38092, FR-010). Only the path is mapped, so the query is never
                    // decoded here.
                    const eventPath = event.url?.split('?')[0] ?? '';
                    if (dotRouterService.getPortletId(eventPath) !== portletId) {
                        return;
                    }

                    // `viewType` is not read here: the view is a preference, so Back and Forward
                    // keep the one showing rather than the one the entry was saved with (#37930).
                    const params = new URLSearchParams(event.url?.split('?')[1] ?? '');
                    if (appliedSiteId === undefined) {
                        restoredParams = Object.fromEntries(params);
                    }
                    const path = params.get('path') || DEFAULT_PATH;
                    const filtersRaw = params.get('filters') || '';
                    const isTreeExpanded =
                        (params.get('isTreeExpanded') ?? DEFAULT_TREE_EXPANDED.toString()) ===
                        'true';
                    const sort = parseSortParam(params.get('sort')) ?? DEFAULT_SORT;

                    // Seeded the same way `initContentDrive` would, so a restored URL that carries no
                    // language reads as equal to the state it produced rather than as a change. Without
                    // this the seed becomes a history trap: the write-back pushes the seeded URL, Back
                    // returns to the language-less one, the guard sees a difference, re-hydration
                    // re-seeds, and the same entry is pushed again — the user can never Back out.
                    const restoredFilters = withFilterDefaults(
                        decodeFilters(filtersRaw),
                        store.defaultLanguageId()
                    );

                    // Only re-hydrate when a browsing param actually changed. A popstate that only
                    // flips `editContent` (e.g. closing the side panel via Back) must NOT reset and
                    // reload the list — that param is owned by the shell's own popstate handler.
                    // Compared order-insensitively: `encodeFilters` follows insertion order, and the
                    // seed appends `languageId` last, so an equivalent URL can spell the keys in
                    // another order.
                    if (
                        path === store.path() &&
                        sortedEncodedFilters(restoredFilters) ===
                            sortedEncodedFilters(store.filters()) &&
                        isTreeExpanded === store.isTreeExpanded() &&
                        sortParamOf(sort) === sortParamOf(store.sort())
                    ) {
                        return;
                    }

                    store.initContentDrive({
                        currentSite: globalStore.siteDetails(),
                        path,
                        filters: restoredFilters,
                        isTreeExpanded,
                        sort
                    });
                });

                /**
                 * Effect that triggers a content reload when search parameters change.
                 * loadItems internally uses $searchParams signal, so it will be triggered
                 * whenever query, pagination or sort changes.
                 */
                // The content types the filter names, as one string, so a filter change that keeps
                // the same types is not a change here.
                const $contentTypeKey = computed(() =>
                    toFilterList(store.filters()['contentType']).join(',')
                );

                // Checks every content type the filter names, once at start (an empty filter counts
                // as checked) and again whenever they change (FR-008c).
                const checkFilterContentTypes = signalMethod<string>(() =>
                    store.checkFilterContentTypes()
                );
                contentTypeEffect = checkFilterContentTypes($contentTypeKey);

                // Loads the workflow schemes of the content types once they are checked, so the
                // schemes are asked for the types that exist only, and once (FR-008c). Before the
                // search effect, so a load it starts holds the first search.
                workflowEffect = effect(() => {
                    const key = $contentTypeKey();
                    const contentTypesChecked = store.contentTypesChecked();

                    if (!contentTypesChecked) {
                        return;
                    }

                    untracked(() => {
                        if (key !== store.workflowSchemesKey()) {
                            store.loadWorkflowSchemes(key ? key.split(',') : []);
                        }
                    });
                });

                searchEffect = effect(() => {
                    store.loadItems();
                });
            },
            onDestroy() {
                initEffect?.destroy();
                saveEffect?.destroy();
                contentTypeEffect?.destroy();
                workflowEffect?.destroy();
                searchEffect?.destroy();
                locationSub?.unsubscribe();
            }
        };
    }),
    withContextMenu(),
    withDialog(),
    withSourceEditor(),
    withSidebar(),
    withDragging(),
    withActionExecution(),
    withFolderDeleteRuns(),
    withPushPublishEnvironments(),
    withSitePermissions(),
    // One `withComputed` for all of it, rather than the two or three these concerns would
    // naturally be: `signalStore`'s typings overload to fifteen features, and this store is at
    // that ceiling. Split it again and every `store.x` in the file silently degrades to `object`.
    withComputed(
        ({
            path,
            currentSite,
            selectedNode,
            siteCanAddChildren,
            systemHostCanAddChildren,
            filters,
            contentTypeChecks,
            contentTypeOffer
        }) => {
            const globalStore = inject(GlobalStore);

            // Named locally as well as returned, because the two below read them. A sibling computed
            // is not on the object yet while that object is being built.
            const $allSiteContentSelected = computed(() => !path());
            const $systemHostSelected = computed(() => path() === SYSTEM_HOST_PATH);
            const $singleContentType = computed(() => {
                const contentTypes = toFilterList(filters()['contentType']);

                return contentTypes.length === 1 ? contentTypes[0] : undefined;
            });

            /**
             * Whether the browsed folder accepts new children.
             *
             * A new folder needs CAN_ADD_CHILDREN on the parent (`FolderAPIImpl:673`) and moving a
             * contentlet needs it on the destination (`ESContentletAPIImpl:607`). An **upload does not**:
             * the contentlet checkin path never checks it, so that one is gated here for consistency
             * rather than as a preview of a refusal — otherwise uploading would quietly allow what
             * creating a folder in the same place forbids.
             *
             * Computed here rather than in each consumer because three surfaces gate on it — the New
             * menu, the Upload button and the drop zone — and three copies of the folder-then-site
             * fallback would be three chances to disagree.
             *
             * A node with no permissions is the site root, whose parent is the host rather than a
             * folder; `siteCanAddChildren` answers that case. Both unknowns read as allowed: a lookup
             * in flight, and an instance too old to report the field. Starting disabled would flicker
             * the affordances off and on for the common case, and the server refuses the write anyway.
             */
            const $canAddChildren = computed(() => {
                // System Host is a real destination, so this is a permission answer — but about
                // System Host, not about whichever site the switcher happens to show.
                if ($systemHostSelected()) {
                    return systemHostCanAddChildren() !== false;
                }

                // All site content spans every folder, so it names no single place — but content
                // added here lands on the site root, and that is whose permission decides. Asked
                // before the node below on purpose: selecting all site content clears the tree
                // selection, and a node left over from before it was cleared would be answering
                // about a folder that is not the destination.
                if ($allSiteContentSelected()) {
                    return siteCanAddChildren() !== false;
                }

                // A load-more row carries no rights; only a folder or site node does.
                const data = selectedNode()?.data;
                const permissions =
                    data && data.type !== LOAD_MORE_NODE_TYPE ? data.permissions : undefined;

                if (!permissions?.length) {
                    return siteCanAddChildren() !== false;
                }

                return permissions.includes(PERMISSIONS_TYPE.CAN_ADD_CHILDREN);
            });

            return {
                /**
                 * The one content type the filters name, or `undefined` when they name none or
                 * several. A string, so a filter change that keeps the same single type is not a
                 * change for its readers (#38089).
                 */
                $singleContentType,
                /**
                 * The store's answer about {@link $singleContentType}: whether it exists, with the
                 * user's permissions on it. `undefined` until the answer arrives (#38089, FR-008c).
                 */
                $singleContentTypeCheck: computed(() => {
                    const variable = $singleContentType();

                    return variable ? contentTypeChecks()[variable] : undefined;
                }),
                /**
                 * The bulk-upload ceilings the server advertises, or `null` when it advertises none.
                 *
                 * Read through the store rather than injected into the shell so the component keeps to
                 * rendering: the ceilings are data, and every other piece of server state this portlet
                 * shows arrives the same way. Null covers both a configuration that has not loaded and
                 * an instance older than the field, which callers must treat alike — no readable
                 * ceiling, so the refusing is left to the server.
                 */
                uploadCeilings: computed(() => globalStore.systemBulkUpload()),

                /**
                 * How many folders one duplicate may carry, or `null` when the server advertises no
                 * ceiling (#37062). Read like {@link uploadCeilings}: null means the server does
                 * the refusing.
                 */
                folderDuplicateMaxPaths: computed(
                    () => globalStore.systemFolderBulkDuplicate()?.maxPaths ?? null
                ),

                /** How many folders one delete may carry, or `null`. Same reading as above. */
                folderDeleteMaxPaths: computed(
                    () => globalStore.systemFolderBulkDelete()?.maxPaths ?? null
                ),

                /**
                 * Whether the sidebar's first entry, all site content, is the selected one.
                 *
                 * Derived from the location rather than stored beside it: an absent location *is* what
                 * all site content means, so a second piece of state saying so could only ever
                 * disagree.
                 */
                $allSiteContentSelected,

                /** Whether the sidebar's last entry, System Host, is the selected one. */
                $systemHostSelected,

                /**
                 * The host that would receive new content here.
                 *
                 * Three paths ask this and used to answer it separately: the upload button, a drag and
                 * drop, and the New menu. Each fell back to the current site when no folder was
                 * selected, which is right everywhere except System Host, where the current site is
                 * context rather than the destination. The New menu was worse than wrong — it built
                 * its target by pasting the location onto the hostname, which with a reserved word
                 * yields `demo.dotcms.comSYSTEM_HOST` and resolves to nothing.
                 *
                 * A folder, when one is selected, is still more specific than this and wins.
                 */
                $newContentHostId: computed(() =>
                    $systemHostSelected() ? SYSTEM_HOST.identifier : currentSite()?.identifier
                ),

                $canAddChildren,

                /**
                 * Whether Duplicate may be offered where the author is browsing (#37062).
                 *
                 * The browsed folder's own answer, except in all site content. The listing spans
                 * every folder there, a search included, so each duplicate lands in its own parent
                 * rather than the site root and there is no single folder to gate against
                 * (FR-005b, US6 acceptance scenario 4). The server refuses per folder instead.
                 */
                $canDuplicateHere: computed(() => $allSiteContentSelected() || $canAddChildren()),

                /** The content type offer row's content, once the type is known to exist (FR-028). */
                $contentTypeOffer: computed<DotContentDriveContentTypeOffer | null>(() => {
                    const variable = contentTypeOffer();
                    const check = variable ? contentTypeChecks()[variable] : undefined;

                    if (!variable || check?.status !== DOT_CONTENT_TYPE_CHECK_STATUS.FOUND) {
                        return null;
                    }

                    return { variable, name: check.contentType.name };
                })
            };
        }
    ),
    withHooks((store) => {
        let systemHostGate: EffectRef | undefined;
        const destroyRef = inject(DestroyRef);
        const folderBulkDeleteService = inject(DotFolderBulkDeleteService);
        const folderBulkDuplicateService = inject(DotFolderBulkDuplicateService);
        const uploadFileService = inject(DotUploadFileService);
        const contentImportService = inject(DotContentImportService);
        const currentUserService = inject(DotCurrentUserService);

        return {
            onInit() {
                // Fed the signal rather than called on each site change: `rxMethod` re-runs on every
                // emission and `switchMap` drops the previous site's in-flight answer, so switching
                // sites quickly can never settle the gate with the wrong site's result.
                store.loadSitePermissions(store.currentSite);
                // Once, not per site: System Host belongs to none of them.
                store.loadSystemHostPermissions();
                // Runs still going from before this page loaded, read from each queue and routed to
                // whichever part of the store owns them (#37062, FR-015 as amended).
                //
                // Fire-and-forget on purpose: the listing renders unmarked and marks and statuses
                // appear when this answers. Nothing here is awaited, and a failure leaves the
                // portlet exactly as it is today (FR-022, FR-023).
                //
                // Every read already answers `[]` on failure. Each is still caught here, because
                // a join fails as a whole: one read that throws anyway must cost only its own runs.
                //
                // Only the author's own duplicates and uploads come back. The listings are not
                // scoped to the reader, and only the submitter is sent the completion that ends a
                // run, so anyone else's restored status would never go away. Delete marks every
                // author's runs, as it always has: the folders are in use either way.
                //
                // Delete is applied from its own read, not the join. A folder the delete leaves
                // while a slower read is still out is announced then, and marking it only after
                // every read answered would mark it again, busy until reload.
                //
                // Once every read has answered, a run this author started and remembered that no
                // read returned has finished or lost its event: its status is read once (#38378).
                const activeDeletes$ = folderBulkDeleteService.readActiveRuns().pipe(
                    catchError(() => of([] as DotFolderDeleteActiveRun[])),
                    take(1),
                    shareReplay(1)
                );

                activeDeletes$
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe((deletes) => store.applyInFlightFolders(deletes));

                forkJoin({
                    deletes: activeDeletes$,
                    duplicates: folderBulkDuplicateService
                        .readActiveRuns()
                        .pipe(catchError(() => of([] as DotFolderDuplicateActiveRun[]))),
                    uploads: uploadFileService
                        .readActiveUploads()
                        .pipe(catchError(() => of([] as DotBulkUploadActiveRun[]))),
                    imports: contentImportService
                        .readActiveImports()
                        .pipe(catchError(() => of([] as DotActiveImport[]))),
                    user: currentUserService.getCurrentUser().pipe(catchError(() => of(null)))
                })
                    // `forkJoin` emits once and completes; this only unsubscribes if the store is
                    // destroyed before it answers.
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe(({ deletes, duplicates, uploads, imports, user }) => {
                        // With no author, no run can be told apart as theirs, so none is restored.
                        // The upload restore still runs, with nothing: it is what stops holding
                        // completions for a claim that would otherwise never come.
                        const userId = user?.userId;
                        const isAuthors = (run: { userId?: string }) =>
                            !!userId && run.userId === userId;

                        // Deletes are marked for every author already; only the author's own are
                        // read again after a reconnect.
                        store.trackRestoredDeletes(deletes.filter(isAuthors).map((run) => run.id));
                        store.restoreDuplicateRuns(duplicates.filter(isAuthors));
                        store.restoreUploadRuns(uploads.filter(isAuthors));
                        // CSV imports (#37896) come back the same way: only the author's.
                        store.restoreImportRuns(imports.filter(isAuthors));

                        store.recoverRuns(
                            [...deletes, ...duplicates, ...uploads, ...imports].map((run) => run.id)
                        );
                    });

                /**
                 * Sends a user who cannot read System Host back to all site content.
                 *
                 * The sidebar hides the entry, but hiding a button is not a gate: the location is
                 * carried in the URL, so a link, a reload or a typed address reaches the scope
                 * without ever touching the sidebar.
                 *
                 * Silently, and to all site content rather than an error: the user did nothing
                 * wrong — usually they followed a colleague's link — and the drive has somewhere
                 * sensible to put them. This is an affordance, not a defence; the listing enforces
                 * read permissions on its own, so nothing here is what stops content leaking.
                 *
                 * Lives in the store's own hooks rather than in `withSidebar`, which composes
                 * earlier and cannot see this answer.
                 */
                systemHostGate = effect(() => {
                    const onSystemHost = store.$systemHostSelected();
                    const canRead = store.systemHostCanRead();

                    untracked(() => {
                        if (onSystemHost && !canRead) {
                            store.selectAllSiteContent();
                        }
                    });
                });
            },
            onDestroy() {
                systemHostGate?.destroy();
            }
        };
    })
);
