import {
    patchState,
    signalMethod,
    signalStore,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { EMPTY, of, Subscription } from 'rxjs';

import { DestroyRef, computed, effect, inject, untracked } from '@angular/core';

import { catchError, map, switchMap, take, tap } from 'rxjs/operators';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService,
    DotPublishingQueueService,
    PublishingSortDirection,
    PublishingSortField,
    RetryBundlesPayload
} from '@dotcms/data-access';
import {
    BundleAssetView,
    ComponentStatus,
    DotMessageSeverity,
    DotMessageType,
    PublishAuditStatus,
    PublishingJobDetailView,
    PublishingJobView,
    RetryBundleResultView,
    UnsentBundleItem
} from '@dotcms/dotcms-models';

import { DotBundlesLoadMode, NEW_BUNDLE_STATUS } from '../dot-publishing-queue.constants';
import { PublishingQueueRow } from '../dot-publishing-queue.models';
import { ulidTimestamp } from '../util/ulid.util';

/** Statuses targeted by the dialog's "SUCCESS" scope — matches legacy
 * `BundleResource#deleteAllSuccess`. */
export const PURGE_SUCCESS_STATUSES: readonly PublishAuditStatus[] = [
    PublishAuditStatus.SUCCESS,
    PublishAuditStatus.SUCCESS_WITH_WARNINGS
];

/** Statuses targeted by the dialog's "FAILED" scope — exact 5 statuses from
 * legacy `BundleResource#deleteAllFail` (does NOT include the newer
 * FAILED_INTEGRITY_CHECK / INVALID_TOKEN / LICENSE_REQUIRED to match the JSP). */
export const PURGE_FAILED_STATUSES: readonly PublishAuditStatus[] = [
    PublishAuditStatus.FAILED_TO_SEND_TO_ALL_GROUPS,
    PublishAuditStatus.FAILED_TO_SEND_TO_SOME_GROUPS,
    PublishAuditStatus.FAILED_TO_BUNDLE,
    PublishAuditStatus.FAILED_TO_SENT,
    PublishAuditStatus.FAILED_TO_PUBLISH
];

const POLL_INTERVAL_MS = 15000;

/** `count` sent to `/api/bundle/getunsendbundles` to get every unsent bundle.
 * `BundleResource` forwards it as the factory's `limit`, and `DotConnect` treats
 * any `maxRows <= 0` as "no limit" — see `loadNewBundles`. */
const NEW_BUNDLES_UNBOUNDED = -1;

interface DotPublishingQueueState {
    bundlesRows: PublishingJobView[];
    bundlesPage: number;
    bundlesTotal: number;
    bundlesStatus: ComponentStatus;
    /** A Refresh is running while the current rows stay on screen. */
    bundlesRefreshing: boolean;
    bundlesSort: PublishingSortField | null;
    bundlesSortDirection: PublishingSortDirection;
    bundlesSelectedIds: string[];

    /** Unsent bundles of the current user (every user's, for a CMS Administrator),
     * rendered as "New" rows pinned above page 1 of the table. They do not count
     * toward `bundlesTotal`. */
    newBundles: PublishingQueueRow[];

    rowsPerPage: number;
    search: string;
    /** Status chips checked in the toolbar filter. Empty = no filter (all statuses). */
    statusFilter: PublishAuditStatus[];
    /** Whether the filter's "New" option is checked. New bundles have no audit
     * status, so the option can't be expressed as a `statusFilter` code. */
    newFilter: boolean;

    /** Unsent bundle whose Set Up dialog is open, or `null` when it is closed. */
    setupBundleId: string | null;

    /** Whether the current user may manage push-publishing environments: a CMS Admin or a user
     * with the Configuration tool (FR-011). Decides whether the toolbar offers the dialog. */
    canManageEnvironments: boolean;

    selectedBundleId: string | null;
    selectedAssets: BundleAssetView[];
    assetListStatus: ComponentStatus;

    detailBundleId: string | null;
    detail: PublishingJobDetailView | null;
    detailStatus: ComponentStatus;

    /** File-on-disk probes for the detail dialog's two download buttons.
     *
     * `null` = unknown (probe in flight or not yet started — buttons stay hidden).
     * `true`/`false` = HEAD probe completed; the button shows when `true`.
     *
     * We need these as state instead of computing from `detail` because the
     * existence of the `.tar.gz` (and a manifest entry inside it) is not
     * exposed on the detail response — see
     * `DotPublishingQueueService.probeBundleDownload` /
     * `probeBundleManifest` for the full rationale. */
    canDownloadBundle: boolean | null;
    canDownloadManifest: boolean | null;
}

const initialState: DotPublishingQueueState = {
    bundlesRows: [],
    bundlesPage: 1,
    bundlesTotal: 0,
    bundlesStatus: ComponentStatus.INIT,
    bundlesRefreshing: false,
    bundlesSort: null,
    bundlesSortDirection: PublishingSortDirection.DESC,
    bundlesSelectedIds: [],
    newBundles: [],

    rowsPerPage: 20,
    search: '',
    statusFilter: [],
    newFilter: false,

    setupBundleId: null,
    canManageEnvironments: false,

    selectedBundleId: null,
    selectedAssets: [],
    assetListStatus: ComponentStatus.INIT,

    detailBundleId: null,
    detail: null,
    detailStatus: ComponentStatus.INIT,
    canDownloadBundle: null,
    canDownloadManifest: null
};

export const DotPublishingQueueStore = signalStore(
    withState<DotPublishingQueueState>(initialState),
    withComputed((store) => {
        /** New rows show when the filter is empty or includes "New". */
        const showNewRows = computed(() => store.newFilter() || store.statusFilter().length === 0);
        /** Audit rows are skipped only when "New" is the sole filter option. */
        const showAuditRows = computed(
            () => !(store.newFilter() && store.statusFilter().length === 0)
        );

        return {
            showNewRows,
            showAuditRows,

            /** What the table renders: New rows pinned above page 1, then the
             * current page of `/api/v1/publishing`. */
            tableRows: computed<PublishingQueueRow[]>(() => {
                const pinned = store.bundlesPage() === 1 && showNewRows() ? store.newBundles() : [];
                const audit = store
                    .bundlesRows()
                    .map((row) => ({ ...row, isNew: false, rowStatus: row.status }));

                return pinned.length > 0 ? [...pinned, ...audit] : audit;
            })
        };
    }),
    withMethods((store) => {
        const service = inject(DotPublishingQueueService);
        const currentUserService = inject(DotCurrentUserService);
        const httpErrorManager = inject(DotHttpErrorManagerService);
        const messageDisplay = inject(DotMessageDisplayService);
        const dotMessageService = inject(DotMessageService);
        const destroyRef = inject(DestroyRef);

        let pollHandle: ReturnType<typeof setInterval> | null = null;

        /** Cached so loading New bundles doesn't re-fetch the current user on
         * every refresh. The portlet can't outlive a session change. */
        let currentUserId: string | null = null;
        /** The unsent-bundles load still running, cancelled when a newer one starts. */
        let newBundlesLoad: Subscription | undefined;
        /** The sent-bundles load still running, cancelled when a newer one starts. */
        let bundlesLoad: Subscription | undefined;

        /**
         * Fetches the bundles list.
         *
         * `mode` controls what the user sees while it loads:
         * - **'visible'** (default) — flips `bundlesStatus` to LOADING so the
         *   table renders skeleton rows. Used for the first fetch and for search,
         *   filter, sort and page changes, where the rows on screen no longer
         *   answer what the user asked for.
         * - **'refresh'** — Refresh and the reload after an action: the rows stay
         *   on screen, `bundlesRefreshing` marks the wait, and the new rows swap in
         *   when they arrive. Errors are still reported. Falls back to 'visible'
         *   when no rows have loaded yet.
         * - **'silent'** — background poll: like 'refresh', but without marking
         *   the wait and swallowing errors, so a tick never flashes or warns.
         */
        function loadBundles(mode: DotBundlesLoadMode = DotBundlesLoadMode.VISIBLE) {
            // An older answer must never replace what the current filter asks for (FR-006).
            bundlesLoad?.unsubscribe();
            if (!store.showAuditRows()) {
                patchState(store, {
                    bundlesRows: [],
                    bundlesTotal: 0,
                    bundlesStatus: ComponentStatus.LOADED
                });
                return;
            }

            const keepRows =
                mode !== DotBundlesLoadMode.VISIBLE &&
                store.bundlesStatus() === ComponentStatus.LOADED;
            const silent = mode === DotBundlesLoadMode.SILENT;

            if (!keepRows && !silent) {
                patchState(store, { bundlesStatus: ComponentStatus.LOADING });
            } else if (mode === DotBundlesLoadMode.REFRESH) {
                patchState(store, { bundlesRefreshing: true });
            }

            const filter = store.statusFilter();

            bundlesLoad = service
                .listPublishingJobs({
                    // Omit `statuses` entirely when nothing is selected so the BE returns
                    // every status. Forward-compatible with new server-side statuses (e.g.
                    // SCHEDULED, see #36267) without an FE update.
                    statuses: filter.length > 0 ? filter : undefined,
                    page: store.bundlesPage(),
                    perPage: store.rowsPerPage(),
                    filter: store.search() || undefined,
                    sort: store.bundlesSort() ?? undefined,
                    sortDirection: store.bundlesSortDirection()
                })
                .pipe(
                    take(1),
                    catchError((error) => {
                        // Silent polls swallow transient errors: keep showing the
                        // existing rows, let the next tick retry. Surfacing an
                        // error toast / red-state on a background blink would be
                        // worse UX than nothing.
                        if (!silent) {
                            httpErrorManager.handle(error);
                            patchState(store, {
                                bundlesStatus: ComponentStatus.ERROR,
                                bundlesRefreshing: false
                            });
                        }

                        return EMPTY;
                    })
                )
                .subscribe((response) => {
                    patchState(store, {
                        bundlesRows: response.entity,
                        bundlesTotal: response.pagination?.totalEntries ?? 0,
                        bundlesStatus: ComponentStatus.LOADED,
                        bundlesRefreshing: false
                    });
                });
        }

        /**
         * Loads the unsent bundles shown as "New" rows above page 1.
         *
         * `/api/v1/publishing` reads `publish_audit`, which does not contain unsent
         * bundles at all (they live only in `publishing_bundle`). The one endpoint
         * that surfaces them — `GET /api/bundle/getunsendbundles/userid/{id}` —
         * pages by `start`/`count` but returns `numRows` of the page it was asked
         * for, not a total (`BundleResource#getUnsendBundles`), so it is asked for
         * the whole list. That is cheaper than it looks: `SELECT_UNSEND_BUNDLES{,_ADMIN}`
         * carry no SQL `LIMIT` and `DotConnect` trims rows in Java afterwards, and
         * each row is just `{id, name}`.
         *
         * The list is user-scoped by the backend: a regular user sees only their
         * own unsent bundles, a CMS Administrator sees everyone's.
         *
         * `silent` (tab regaining focus) swallows errors and keeps the current
         * rows; a user-initiated load reports them.
         *
         * A new load cancels the one still running, so the answer to an older
         * search can never replace the newer one's.
         */
        function loadNewBundles(silent = false) {
            newBundlesLoad?.unsubscribe();
            const userId$ = currentUserId
                ? of(currentUserId)
                : currentUserService.getCurrentUser().pipe(
                      map((user) => user.userId),
                      tap((userId) => (currentUserId = userId))
                  );
            const search = store.search().trim();

            newBundlesLoad = userId$
                .pipe(
                    switchMap((userId) =>
                        service.getUnsendBundles(
                            userId,
                            search ? `*${search}*` : '*',
                            0,
                            NEW_BUNDLES_UNBOUNDED
                        )
                    ),
                    take(1),
                    catchError((error) => {
                        if (!silent) {
                            httpErrorManager.handle(error);
                        }

                        return EMPTY;
                    })
                )
                .subscribe((response) => {
                    patchState(store, {
                        newBundles: newestFirst(
                            (response.items ?? []).map((item) => toNewRow(item))
                        )
                    });
                });
        }

        function loadAssets() {
            const bundleId = store.selectedBundleId();
            if (!bundleId) {
                return;
            }

            patchState(store, { assetListStatus: ComponentStatus.LOADING, selectedAssets: [] });
            service
                .getBundleAssets(bundleId)
                .pipe(
                    take(1),
                    catchError((error) => {
                        httpErrorManager.handle(error);
                        patchState(store, { assetListStatus: ComponentStatus.ERROR });

                        return EMPTY;
                    })
                )
                .subscribe((assets) => {
                    patchState(store, {
                        selectedAssets: assets,
                        assetListStatus: ComponentStatus.LOADED
                    });
                });
        }

        function loadDetail() {
            const bundleId = store.detailBundleId();
            if (!bundleId) {
                return;
            }

            patchState(store, { detailStatus: ComponentStatus.LOADING, detail: null });
            service
                .getPublishingJobDetails(bundleId)
                .pipe(
                    take(1),
                    catchError((error) => {
                        httpErrorManager.handle(error);
                        patchState(store, { detailStatus: ComponentStatus.ERROR });

                        return EMPTY;
                    })
                )
                .subscribe((detail) => {
                    patchState(store, { detail, detailStatus: ComponentStatus.LOADED });
                });
        }

        /**
         * Fires two parallel HEAD probes so the detail dialog knows whether to
         * render each of its download buttons. We have to do this client-side
         * because `GET /api/v1/publishing/{bundleId}` does not expose either:
         *   - whether the `.tar.gz` is still on disk (it may have been purged
         *     via `DELETE /api/bundle/olderthan/{N}`), or
         *   - whether the archive contains a manifest entry (older bundles
         *     pre-dating the manifest feature don't).
         *
         * Two extra requests per dialog open is the price of mirroring the
         * legacy JSP's file-existence gates without a backend change. When the
         * detail response grows `hasBundle` / `hasManifest` flags, delete this
         * function and read directly from `detail`.
         */
        function probeDownloads() {
            const bundleId = store.detailBundleId();
            if (!bundleId) {
                return;
            }

            service
                .probeBundleDownload(bundleId)
                .pipe(take(1))
                .subscribe({
                    next: (canDownload) => patchState(store, { canDownloadBundle: canDownload }),
                    error: () => patchState(store, { canDownloadBundle: false })
                });

            service
                .probeBundleManifest(bundleId)
                .pipe(take(1))
                .subscribe({
                    next: (canDownload) => patchState(store, { canDownloadManifest: canDownload }),
                    error: () => patchState(store, { canDownloadManifest: false })
                });
        }

        /** User-visible "give me the latest" entry point — the toolbar's Refresh
         * button and the post-action reload every mutation triggers. Reloads the
         * New rows too, since pushing / deleting / purging bundles all move rows
         * in and out of the unsent set.
         *
         * Keeps the current rows on screen while it reloads (`bundlesRefreshing`)
         * instead of flashing the skeleton.
         *
         * Deliberately NOT what the 15 s poll calls (it calls `loadBundles('silent')`
         * directly) so background ticks don't add a second request. */
        function refresh() {
            loadBundles(DotBundlesLoadMode.REFRESH);
            loadNewBundles();
        }

        // Fires a silent refresh as soon as the tab comes back into focus so
        // the user doesn't stare at stale rows waiting for the next interval.
        // Assigned in startPolling / cleared in stopPolling so the listener
        // matches the interval's lifetime exactly.
        let onVisibilityChange: (() => void) | null = null;

        function startPolling() {
            stopPolling();
            pollHandle = setInterval(() => {
                if (document.hidden) {
                    return;
                }
                // Silent: keep existing rows on screen, only swap when the
                // response arrives. No skeleton flash every 15 s.
                loadBundles(DotBundlesLoadMode.SILENT);
            }, POLL_INTERVAL_MS);

            // Also picks up bundles the user created in another tab (e.g. via
            // "Add to bundle" on a content) while this one was in the background.
            onVisibilityChange = () => {
                if (!document.hidden) {
                    loadBundles(DotBundlesLoadMode.SILENT);
                    loadNewBundles(true);
                }
            };
            document.addEventListener('visibilitychange', onVisibilityChange);
        }

        function stopPolling() {
            if (pollHandle !== null) {
                clearInterval(pollHandle);
                pollHandle = null;
            }
            if (onVisibilityChange !== null) {
                document.removeEventListener('visibilitychange', onVisibilityChange);
                onVisibilityChange = null;
            }
        }

        destroyRef.onDestroy(() => stopPolling());

        /**
         * Finds out whether the user may manage push-publishing environments: a CMS Admin or a user
         * with the Configuration tool (FR-011). A failed check counts as no access.
         */
        function loadEnvironmentsAccess() {
            currentUserService
                .hasAccessToPortlet('configuration')
                .pipe(
                    take(1),
                    catchError((error: unknown) => {
                        console.warn('Could not check access to Publishing Environments', error);

                        return of(false);
                    })
                )
                .subscribe((canManageEnvironments) => patchState(store, { canManageEnvironments }));
        }

        return {
            loadBundles,
            loadNewBundles,
            loadEnvironmentsAccess,
            loadAssets,
            loadDetail,
            refresh,
            startPolling,
            stopPolling,

            setSearch(search: string) {
                patchState(store, {
                    search,
                    bundlesPage: 1,
                    bundlesSelectedIds: []
                });
            },

            /**
             * Applies the toolbar's status filter.
             *
             * @param statuses  audit statuses to list; empty means every status
             * @param newFilter whether the "New" option is checked
             */
            setStatusFilter(statuses: PublishAuditStatus[], newFilter = false) {
                patchState(store, {
                    statusFilter: statuses,
                    newFilter,
                    bundlesPage: 1,
                    bundlesSelectedIds: []
                });
            },

            setBundlesPage(page: number) {
                patchState(store, { bundlesPage: page });
            },

            /** Updates the rows-per-page size and snaps back to page 1 so the
             * user doesn't land on an out-of-range page when shrinking the
             * window. The `withHooks` effect tracks `rowsPerPage` and refetches
             * automatically. */
            setRowsPerPage(rows: number) {
                if (rows === store.rowsPerPage()) {
                    return;
                }
                patchState(store, { rowsPerPage: rows, bundlesPage: 1 });
            },

            cycleBundlesSort(field: PublishingSortField) {
                const current = store.bundlesSort();
                const dir = store.bundlesSortDirection();
                if (current !== field) {
                    patchState(store, {
                        bundlesSort: field,
                        bundlesSortDirection: PublishingSortDirection.ASC,
                        bundlesPage: 1
                    });
                    return;
                }
                if (dir === PublishingSortDirection.ASC) {
                    patchState(store, {
                        bundlesSortDirection: PublishingSortDirection.DESC,
                        bundlesPage: 1
                    });
                    return;
                }
                patchState(store, {
                    bundlesSort: null,
                    bundlesSortDirection: PublishingSortDirection.DESC,
                    bundlesPage: 1
                });
            },

            setBundlesSelection(ids: string[]) {
                patchState(store, { bundlesSelectedIds: ids });
            },

            clearBundlesSelection() {
                patchState(store, { bundlesSelectedIds: [] });
            },

            openAssetList(bundleId: string) {
                patchState(store, {
                    selectedBundleId: bundleId,
                    selectedAssets: [],
                    assetListStatus: ComponentStatus.INIT
                });
                loadAssets();
            },

            closeAssetList() {
                patchState(store, {
                    selectedBundleId: null,
                    selectedAssets: [],
                    assetListStatus: ComponentStatus.INIT
                });
            },

            /**
             * Removes a single asset from the currently-open bundle and refetches
             * the asset list so the row disappears. Backend returns 409 if the
             * bundle is already in progress — surfaced via httpErrorManager toast.
             */
            removeBundleAsset(assetId: string, onDone?: () => void) {
                const bundleId = store.selectedBundleId();
                if (!bundleId) {
                    return;
                }
                service
                    .removeAssetsFromBundle(bundleId, [assetId])
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => {
                        loadAssets();
                        refresh();
                        onDone?.();
                    });
            },

            /** Opens the Set Up dialog for an unsent bundle. */
            openSetup(bundleId: string) {
                patchState(store, { setupBundleId: bundleId });
            },

            closeSetup() {
                patchState(store, { setupBundleId: null });
            },

            openDetail(bundleId: string) {
                patchState(store, {
                    detailBundleId: bundleId,
                    detail: null,
                    detailStatus: ComponentStatus.INIT,
                    canDownloadBundle: null,
                    canDownloadManifest: null
                });
                loadDetail();
                probeDownloads();
            },

            closeDetail() {
                patchState(store, {
                    detailBundleId: null,
                    detail: null,
                    detailStatus: ComponentStatus.INIT,
                    canDownloadBundle: null,
                    canDownloadManifest: null
                });
            },

            /**
             * Retries one or more bundles.
             *
             * The BE always responds with HTTP 200; per-bundle success/failure is
             * carried in `entity[].success`. HTTP-level failures (auth, network)
             * are handled by httpErrorManager as usual. Business outcomes are
             * surfaced via `DotMessageDisplayService` toasts so the user always
             * knows what happened — a common failure is "Bundle already in queue"
             * which returns 200 + success:false and would otherwise be silent.
             */
            retryBundles(payload: RetryBundlesPayload, onDone?: () => void) {
                service
                    .retryBundles(payload)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe((results) => {
                        const resolveName = (bundleId: string): string => {
                            const row = store.bundlesRows().find((r) => r.bundleId === bundleId);
                            return row?.bundleName ?? bundleId;
                        };
                        notifyRetryOutcome(results, resolveName, messageDisplay, dotMessageService);
                        refresh();
                        onDone?.();
                    });
            },

            deleteBundle(bundleId: string, onDone?: () => void) {
                service
                    .deleteBundle(bundleId)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => {
                        refresh();
                        onDone?.();
                    });
            },

            /**
             * Fire-and-forget bulk delete. The BE acks immediately and runs the
             * delete on a background thread (WebSocket-notified on completion), so
             * `refresh()` here only reflects the immediate state — the user may need
             * to refresh again after the system message arrives.
             */
            deleteBundlesBulk(bundleIds: string[], onDone?: () => void) {
                if (bundleIds.length === 0) {
                    onDone?.();
                    return;
                }
                service
                    .deleteBundles(bundleIds)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => {
                        patchState(store, { bundlesSelectedIds: [] });
                        refresh();
                        onDone?.();
                    });
            },

            /**
             * Fire-and-forget bulk purge by status. Omit `statuses` to use the BE's
             * safe defaults (all terminal/queued — equivalent of the JSP "ALL" button).
             */
            purgeBundles(statuses?: readonly PublishAuditStatus[], onDone?: () => void) {
                service
                    .purgeBundles(statuses)
                    .pipe(
                        take(1),
                        catchError((error) => {
                            httpErrorManager.handle(error);
                            return EMPTY;
                        })
                    )
                    .subscribe(() => {
                        patchState(store, { bundlesSelectedIds: [] });
                        refresh();
                        onDone?.();
                    });
            }
        };
    }),
    withHooks((store) => {
        return {
            onInit() {
                effect(() => {
                    store.search();
                    store.statusFilter();
                    store.newFilter();
                    store.bundlesPage();
                    store.bundlesSort();
                    store.bundlesSortDirection();
                    store.rowsPerPage();
                    untracked(() => store.loadBundles());
                });

                // Only the search narrows the unsent list; the status filter and
                // the page decide whether it is shown, not what it contains.
                signalMethod<string>(() => store.loadNewBundles())(store.search);

                store.loadEnvironmentsAccess();
                store.startPolling();
            }
        };
    })
);

/**
 * Builds a "New" row for an unsent bundle. The endpoint returns its id, name and
 * item count. The creation date is decoded from the id (a ULID) and doubles as
 * the last update, since nothing records changes to an unsent bundle — the same
 * fallback audit rows use when they have no `statusUpdated`.
 *
 * @param item the unsent bundle: its id, name, number of queued assets (when the server sent it)
 *             and the full name of who created it (when the server knows)
 */
function toNewRow({
    id: bundleId,
    name: bundleName,
    assetCount,
    createdBy
}: UnsentBundleItem): PublishingQueueRow {
    return {
        bundleId,
        bundleName,
        status: null,
        filterName: null,
        filterKey: null,
        assetCount: assetCount ?? null,
        assetPreview: [],
        environmentCount: 0,
        createDate: ulidTimestamp(bundleId) ?? '',
        statusUpdated: null,
        numTries: 0,
        pushedBy: null,
        createdBy: createdBy ?? null,
        // An unsent bundle has been neither sent nor received.
        direction: null,
        originHost: null,
        isNew: true,
        rowStatus: NEW_BUNDLE_STATUS
    };
}

/**
 * Orders New rows newest first by the date their id carries, whatever order the server sent them
 * in, so they always show above the sent bundles in the same order (FR-006).
 * Undated rows keep their relative order, after the dated ones.
 */
function newestFirst(rows: PublishingQueueRow[]): PublishingQueueRow[] {
    return [...rows].sort((a, b) => {
        if (!a.createDate || !b.createDate) {
            return Number(!a.createDate) - Number(!b.createDate);
        }

        return b.createDate.localeCompare(a.createDate);
    });
}

/** Max number of per-bundle failure details listed inline in a retry toast
 * before it collapses to "and N more". Keeps the toast readable for large
 * batches while still surfacing enough context for the common 1–3 case. */
const RETRY_FAILURE_INLINE_CAP = 3;

/** How long the retry toast stays on screen. Matches the app-wide default for
 * the PrimeNG p-toast hosted by `<dot-message-display>`. */
const RETRY_TOAST_LIFE_MS = 3000;

/**
 * Picks the right toast for the outcome of a retry batch. The BE always
 * responds HTTP 200; per-bundle success/failure lives in the entity array and
 * the BE `message` field is authoritative for what actually happened. This
 * helper is exported so the store spec can hit it in isolation.
 *
 * Rules for what to surface:
 *  - Single success or single failure → BE `message` verbatim. The BE is the
 *    source of truth and its wording is what the user needs to see (e.g.
 *    "Bundle already in queue — cannot retry while publishing").
 *  - Multi all-success → summarized count. Individual BE messages are the
 *    same canned string per bundle, so listing them would be pure noise.
 *  - Multi all-failed → count header plus per-bundle "'{name}' — {message}"
 *    details, capped at `RETRY_FAILURE_INLINE_CAP` with an "and N more" tail.
 *  - Mixed → success count in the header, then the failure detail list under
 *    the same cap. Users see what succeeded AND what failed in one toast.
 *
 * Toasts are pushed via `DotMessageDisplayService` (rendered app-wide by
 * `<dot-message-display>` in the main shell). `DotGlobalMessageService` is NOT
 * used because it only shows when a portlet explicitly hosts
 * `<dot-global-message>` in its own template — the publishing queue portlet
 * does not, which is why retry outcomes were previously silent.
 *
 * `resolveName` maps a bundle id to its human-readable name (falling back to
 * the id when unresolved) so the toast never leaks raw ULIDs.
 */
export function notifyRetryOutcome(
    results: readonly RetryBundleResultView[],
    resolveName: (bundleId: string) => string,
    messageDisplay: DotMessageDisplayService,
    dotMessageService: DotMessageService
): void {
    if (results.length === 0) {
        return;
    }

    const successes = results.filter((r) => r.success);
    const failures = results.filter((r) => !r.success);

    const push = (severity: DotMessageSeverity, message: string): void => {
        messageDisplay.push({
            life: RETRY_TOAST_LIFE_MS,
            message,
            severity,
            type: DotMessageType.SIMPLE_MESSAGE
        });
    };

    if (failures.length === 0) {
        // BE returns a canned success message per bundle; for a single bundle
        // pass it through, for many we summarize with the count.
        const msg =
            successes.length === 1
                ? successes[0].message
                : dotMessageService.get(
                      'publishing-queue.retry.success.plural',
                      String(successes.length)
                  );
        push(DotMessageSeverity.SUCCESS, msg);
        return;
    }

    // Single bundle — pass the BE message through unchanged (it's the whole
    // point of the toast). Skips name-prefixing because there's no ambiguity
    // about which bundle failed when only one was attempted.
    if (failures.length === 1 && successes.length === 0) {
        push(DotMessageSeverity.ERROR, failures[0].message);
        return;
    }

    const details = buildFailureDetailList(failures, resolveName, dotMessageService);

    if (successes.length === 0) {
        push(
            DotMessageSeverity.ERROR,
            dotMessageService.get(
                'publishing-queue.retry.failed.plural',
                String(failures.length),
                details
            )
        );
        return;
    }

    push(
        DotMessageSeverity.ERROR,
        dotMessageService.get(
            'publishing-queue.retry.partial',
            String(successes.length),
            String(results.length),
            details
        )
    );
}

/** Assembles the "'Bundle A' — msg; 'Bundle B' — msg; ... and N more" detail
 * string used inside the multi-failure and mixed toasts. Capped by
 * `RETRY_FAILURE_INLINE_CAP` so the toast doesn't grow unbounded. */
function buildFailureDetailList(
    failures: readonly RetryBundleResultView[],
    resolveName: (bundleId: string) => string,
    dotMessageService: DotMessageService
): string {
    const shown = failures
        .slice(0, RETRY_FAILURE_INLINE_CAP)
        .map((f) => `'${resolveName(f.bundleId)}' — ${f.message}`)
        .join('; ');
    const remaining = failures.length - RETRY_FAILURE_INLINE_CAP;
    if (remaining <= 0) {
        return shown;
    }
    const overflow = dotMessageService.get('publishing-queue.retry.more', String(remaining));
    return `${shown} — ${overflow}`;
}
