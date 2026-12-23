import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { Mock, Mocked, vi } from 'vitest';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService,
    DotPublishingQueueService
} from '@dotcms/data-access';
import {
    BundleAssetView,
    ComponentStatus,
    DotMessageSeverity,
    DotMessageType,
    PublishAuditStatus,
    PublishingJobDetailView,
    PublishingJobsResponse,
    PublishingJobView,
    RetryBundleResultView,
    UnsentBundlesResponse
} from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingQueueStore } from './dot-publishing-queue.store';

import { NEW_BUNDLE_STATUS } from '../dot-publishing-queue.constants';

const buildJob = (overrides: Partial<PublishingJobView> = {}): PublishingJobView => ({
    bundleId: 'bundle-1',
    bundleName: 'Bundle One',
    status: PublishAuditStatus.WAITING_FOR_PUBLISHING,
    filterName: null,
    filterKey: null,
    assetCount: 5,
    assetPreview: [],
    environmentCount: 1,
    createDate: '2026-06-08T10:00:00Z',
    statusUpdated: null,
    numTries: 0,
    pushedBy: null,
    createdBy: null,
    direction: null,
    originHost: null,
    ...overrides
});

const BUNDLES_RESPONSE: PublishingJobsResponse = {
    entity: [
        buildJob({ bundleId: 'bundle-A', status: PublishAuditStatus.BUNDLING }),
        buildJob({ bundleId: 'bundle-B', status: PublishAuditStatus.SUCCESS })
    ],
    pagination: { currentPage: 1, perPage: 10, totalEntries: 2 }
};

/** Shape returned by the legacy `/api/bundle/getunsendbundles` endpoint. Three
 * unsent bundles — note `numRows` is deliberately wrong here (the real BE reports
 * the page size, not the total) to pin that the store reads `items` rather than
 * trusting `numRows`. */
const UNSENT_BUNDLES_RESPONSE: UnsentBundlesResponse = {
    identifier: 'id',
    label: 'name',
    items: [
        { id: 'draft-1', name: 'Draft One' },
        { id: 'draft-2', name: 'Draft Two' },
        { id: 'draft-3', name: 'Draft Three' }
    ],
    numRows: 1
};

const MOCK_ASSETS: BundleAssetView[] = [
    { asset: 'a1', title: 'Asset 1', type: 'contentlet' },
    { asset: 'a2', title: 'Asset 2', type: 'template' }
];

const MOCK_DETAIL: PublishingJobDetailView = {
    bundleId: 'bundle-A',
    bundleName: 'Bundle One',
    status: PublishAuditStatus.SUCCESS,
    filterName: null,
    filterKey: null,
    assetCount: 1,
    environments: [],
    timestamps: {
        bundleStart: null,
        bundleEnd: null,
        publishStart: null,
        publishEnd: null,
        createDate: '2026-06-08T10:00:00Z',
        statusUpdated: null
    },
    numTries: 1,
    scheduledPublishDate: null,
    pushedBy: null,
    createdBy: null,
    direction: null,
    originHost: null
};

describe('DotPublishingQueueStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingQueueStore>>;
    let store: InstanceType<typeof DotPublishingQueueStore>;
    let service: Mocked<DotPublishingQueueService>;
    let currentUserService: Mocked<DotCurrentUserService>;
    let httpErrorManager: Mocked<DotHttpErrorManagerService>;
    let messageDisplay: Mocked<DotMessageDisplayService>;

    const createService = createServiceFactory({
        service: DotPublishingQueueStore,
        providers: [
            mockProvider(DotPublishingQueueService, {
                listPublishingJobs: vi.fn().mockReturnValue(of(BUNDLES_RESPONSE)),
                getBundleAssets: vi.fn().mockReturnValue(of(MOCK_ASSETS)),
                getPublishingJobDetails: vi.fn().mockReturnValue(of(MOCK_DETAIL)),
                probeBundleDownload: vi.fn().mockReturnValue(of(true)),
                probeBundleManifest: vi.fn().mockReturnValue(of(true)),
                removeAssetsFromBundle: vi
                    .fn()
                    .mockReturnValue(of([{ assetId: 'a1', success: true, message: 'ok' }])),
                retryBundles: vi.fn().mockReturnValue(of([])),
                deleteBundle: vi.fn().mockReturnValue(of({ message: 'ok' })),
                deleteBundles: vi.fn().mockReturnValue(of({ entity: 'ok' })),
                purgeBundles: vi.fn().mockReturnValue(of({ entity: { message: 'ok' } })),
                getUnsendBundles: vi.fn().mockReturnValue(of(UNSENT_BUNDLES_RESPONSE))
            }),
            mockProvider(DotCurrentUserService, {
                getCurrentUser: vi.fn().mockReturnValue(of({ userId: 'user-1' })),
                hasAccessToPortlet: vi.fn().mockReturnValue(of(true))
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageDisplayService, {
                push: vi.fn()
            }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'publishing-queue.retry.success.plural': '{0} bundles queued for retry.',
                    'publishing-queue.retry.failed.plural': 'Could not retry {0} bundles: {1}',
                    'publishing-queue.retry.partial':
                        '{0} of {1} bundles queued for retry. Failed: {2}',
                    'publishing-queue.retry.more': 'and {0} more'
                })
            }
        ]
    });

    beforeEach(() => {
        spectator = createService();
        store = spectator.service;
        service = spectator.inject(DotPublishingQueueService) as Mocked<DotPublishingQueueService>;
        currentUserService = spectator.inject(
            DotCurrentUserService
        ) as Mocked<DotCurrentUserService>;
        httpErrorManager = spectator.inject(
            DotHttpErrorManagerService
        ) as Mocked<DotHttpErrorManagerService>;
        messageDisplay = spectator.inject(
            DotMessageDisplayService
        ) as Mocked<DotMessageDisplayService>;
        spectator.flushEffects();
    });

    afterEach(() => {
        store.stopPolling();
    });

    describe('onInit', () => {
        it('loads bundles once on init with no status filter (BE returns all)', () => {
            expect(service.listPublishingJobs).toHaveBeenCalledTimes(1);
            expect(service.listPublishingJobs).toHaveBeenCalledWith(
                expect.objectContaining({ statuses: undefined })
            );
            expect(store.bundlesStatus()).toBe(ComponentStatus.LOADED);
            expect(store.bundlesRows().length).toBe(2);
        });

        // FR-011: the Publishing Environments button follows the Configuration tool access rule.
        it('asks on init whether the user may manage environments, and not again on refresh', () => {
            const hasAccessToPortlet = currentUserService.hasAccessToPortlet as Mock;

            expect(hasAccessToPortlet).toHaveBeenCalledWith('configuration');
            expect(store.canManageEnvironments()).toBe(true);

            hasAccessToPortlet.mockClear();
            store.refresh();
            expect(hasAccessToPortlet).not.toHaveBeenCalled();
        });
    });

    describe('canManageEnvironments', () => {
        afterEach(() => {
            (currentUserService.hasAccessToPortlet as Mock).mockReturnValue(of(true));
        });

        it('is false when the user has no access to the Configuration tool', () => {
            (currentUserService.hasAccessToPortlet as Mock).mockReturnValue(of(false));

            store.loadEnvironmentsAccess();

            expect(store.canManageEnvironments()).toBe(false);
        });

        it('is false when the access check fails, and the failure is logged', () => {
            const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
            const error = new Error('boom');
            (currentUserService.hasAccessToPortlet as Mock).mockReturnValue(
                throwError(() => error)
            );

            store.loadEnvironmentsAccess();

            expect(store.canManageEnvironments()).toBe(false);
            expect(warn).toHaveBeenCalledWith(expect.any(String), error);
            warn.mockRestore();
        });
    });

    describe('setSearch', () => {
        it('resets page and selection, then refetches with the search filter', () => {
            store.setBundlesPage(3);
            store.setBundlesSelection(['x']);
            spectator.flushEffects();
            (service.listPublishingJobs as Mock).mockClear();

            store.setSearch('term');
            spectator.flushEffects();

            expect(store.search()).toBe('term');
            expect(store.bundlesPage()).toBe(1);
            expect(store.bundlesSelectedIds()).toEqual([]);
            expect(service.listPublishingJobs).toHaveBeenCalledWith(
                expect.objectContaining({ filter: 'term' })
            );
        });
    });

    describe('setStatusFilter', () => {
        it('forwards only the chosen statuses on the next list call', () => {
            const filter = [PublishAuditStatus.BUNDLING, PublishAuditStatus.WAITING_FOR_PUBLISHING];
            (service.listPublishingJobs as Mock).mockClear();
            store.setStatusFilter(filter);
            spectator.flushEffects();

            expect(service.listPublishingJobs).toHaveBeenCalledWith(
                expect.objectContaining({ statuses: filter })
            );
            expect(store.bundlesPage()).toBe(1);
            expect(store.bundlesSelectedIds()).toEqual([]);
        });

        // FR-006: with only New selected no sent bundle may show, even from a late answer.
        it('drops a sent-bundles answer still in flight when only New is selected', () => {
            const late = new Subject<typeof BUNDLES_RESPONSE>();
            (service.listPublishingJobs as Mock).mockReturnValueOnce(late);
            store.setStatusFilter([PublishAuditStatus.SUCCESS]);
            spectator.flushEffects();

            store.setStatusFilter([], true);
            spectator.flushEffects();
            late.next(BUNDLES_RESPONSE);
            late.complete();

            expect(store.bundlesRows()).toEqual([]);
            expect(store.tableRows().every((row) => row.isNew)).toBe(true);
        });

        it('omits the statuses param when the filter is empty so BE returns every status', () => {
            store.setStatusFilter([PublishAuditStatus.SUCCESS]);
            spectator.flushEffects();
            (service.listPublishingJobs as Mock).mockClear();

            store.setStatusFilter([]);
            spectator.flushEffects();

            expect(service.listPublishingJobs).toHaveBeenCalledWith(
                expect.objectContaining({ statuses: undefined })
            );
        });
    });

    describe('cycleBundlesSort', () => {
        it('cycles asc → desc → off for the same field', () => {
            store.cycleBundlesSort('bundle_name');
            expect(store.bundlesSort()).toBe('bundle_name');
            expect(store.bundlesSortDirection()).toBe('asc');

            store.cycleBundlesSort('bundle_name');
            expect(store.bundlesSortDirection()).toBe('desc');

            store.cycleBundlesSort('bundle_name');
            expect(store.bundlesSort()).toBeNull();
        });

        it('switching field starts asc again', () => {
            store.cycleBundlesSort('bundle_name');
            store.cycleBundlesSort('status');
            expect(store.bundlesSort()).toBe('status');
            expect(store.bundlesSortDirection()).toBe('asc');
        });
    });

    describe('refresh', () => {
        it('reloads bundles', () => {
            (service.listPublishingJobs as Mock).mockClear();
            store.refresh();
            expect(service.listPublishingJobs).toHaveBeenCalledTimes(1);
        });

        it('keeps the rows on screen while it reloads, marked as refreshing, and swaps them in when they arrive', () => {
            const rowsBefore = store.bundlesRows();
            const response$ = new Subject<typeof BUNDLES_RESPONSE>();
            (service.listPublishingJobs as Mock).mockReturnValueOnce(response$);

            store.refresh();

            expect(store.bundlesStatus()).toBe(ComponentStatus.LOADED);
            expect(store.bundlesRows()).toBe(rowsBefore);
            expect(store.bundlesRefreshing()).toBe(true);

            response$.next({ ...BUNDLES_RESPONSE, entity: [] });

            expect(store.bundlesRows()).toEqual([]);
            expect(store.bundlesRefreshing()).toBe(false);
        });

        it('still reports a refresh that fails, and stops refreshing', () => {
            const error = new Error('down');
            (service.listPublishingJobs as Mock).mockReturnValueOnce(throwError(() => error));

            store.refresh();

            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(store.bundlesStatus()).toBe(ComponentStatus.ERROR);
            expect(store.bundlesRefreshing()).toBe(false);
        });

        it('also reloads the New rows — pushing/deleting moves rows in and out of the unsent set', () => {
            (service.getUnsendBundles as Mock).mockClear();
            store.refresh();
            expect(service.getUnsendBundles).toHaveBeenCalledTimes(1);
        });
    });

    describe('loadNewBundles', () => {
        it('loads every unsent bundle on init, resolving the user and asking for the list unbounded', () => {
            expect(currentUserService.getCurrentUser).toHaveBeenCalled();
            // count = -1 → BundleResource forwards it as an unlimited `maxRows`.
            expect(service.getUnsendBundles).toHaveBeenCalledWith('user-1', '*', 0, -1);
            expect(store.newBundles().map((row) => row.bundleId)).toEqual([
                'draft-1',
                'draft-2',
                'draft-3'
            ]);
        });

        it('carries the item count the server sends', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                of({
                    ...UNSENT_BUNDLES_RESPONSE,
                    items: [
                        { id: 'draft-1', name: 'Two items', assetCount: 2 },
                        { id: 'draft-2', name: 'Empty', assetCount: 0 }
                    ]
                })
            );

            store.loadNewBundles();

            expect(store.newBundles().map((row) => row.assetCount)).toEqual([2, 0]);
        });

        it('carries who created each unsent bundle (FR-044)', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                of({
                    ...UNSENT_BUNDLES_RESPONSE,
                    items: [
                        { id: 'draft-1', name: 'Mine', createdBy: 'Admin User' },
                        { id: 'draft-2', name: 'Unknown creator' }
                    ]
                })
            );

            store.loadNewBundles();

            expect(store.newBundles().map((row) => row.createdBy)).toEqual(['Admin User', null]);
        });

        it('marks the item count unknown when the server leaves it out', () => {
            expect(store.newBundles()[0].assetCount).toBeNull();
        });

        it('maps each unsent bundle to a New row with only its id and name', () => {
            expect(store.newBundles()[0]).toEqual(
                expect.objectContaining({
                    bundleId: 'draft-1',
                    bundleName: 'Draft One',
                    status: null,
                    isNew: true,
                    rowStatus: NEW_BUNDLE_STATUS
                })
            );
        });

        it('dates a New row from its ULID id, and leaves a non-ULID id undated', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                of({
                    ...UNSENT_BUNDLES_RESPONSE,
                    items: [
                        // Minted by dotCMS's ULID class for 2026-06-12T10:00:00Z.
                        { id: '01KTXMCC8095W38EQCB7P14XP5', name: 'Minted' },
                        { id: 'draft-1', name: 'Uploaded' }
                    ]
                })
            );

            store.loadNewBundles();

            expect(store.newBundles()[0].createDate).toBe('2026-06-12T10:00:00.000Z');
            expect(store.newBundles()[1].createDate).toBe('');
        });

        it('reuses the cached user id instead of re-resolving the current user', () => {
            (currentUserService.getCurrentUser as Mock).mockClear();
            store.loadNewBundles();
            expect(currentUserService.getCurrentUser).not.toHaveBeenCalled();
            expect(service.getUnsendBundles).toHaveBeenCalledWith('user-1', '*', 0, -1);
        });

        it('narrows the unsent list by name when the search changes', () => {
            (service.getUnsendBundles as Mock).mockClear();
            store.setSearch('news');
            spectator.flushEffects();
            expect(service.getUnsendBundles).toHaveBeenCalledWith('user-1', '*news*', 0, -1);
        });

        it('drops the answer to an older search that arrives after a newer one', () => {
            const older = new Subject<typeof UNSENT_BUNDLES_RESPONSE>();
            const newer = new Subject<typeof UNSENT_BUNDLES_RESPONSE>();
            (service.getUnsendBundles as Mock)
                .mockReturnValueOnce(older.asObservable())
                .mockReturnValueOnce(newer.asObservable());

            store.loadNewBundles();
            store.loadNewBundles();
            newer.next({ ...UNSENT_BUNDLES_RESPONSE, items: [{ id: 'abc', name: 'Newer' }] });
            newer.complete();
            older.next({ ...UNSENT_BUNDLES_RESPONSE, items: [{ id: 'ab', name: 'Older' }] });
            older.complete();

            expect(store.newBundles().map((row) => row.bundleId)).toEqual(['abc']);
        });

        it('reports a failed load and keeps the current rows', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                throwError(() => new Error('boom'))
            );

            store.loadNewBundles();

            expect(httpErrorManager.handle).toHaveBeenCalled();
            expect(store.newBundles().length).toBe(3);
        });

        it('stays quiet when a silent (tab refocus) load fails', () => {
            (httpErrorManager.handle as Mock).mockClear();
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                throwError(() => new Error('boom'))
            );

            store.loadNewBundles(true);

            expect(httpErrorManager.handle).not.toHaveBeenCalled();
            expect(store.newBundles().length).toBe(3);
        });
    });

    describe('tableRows', () => {
        it('pins the New rows above the audit rows on page 1', () => {
            expect(store.tableRows().map((row) => [row.bundleId, row.isNew])).toEqual([
                ['draft-1', true],
                ['draft-2', true],
                ['draft-3', true],
                ['bundle-A', false],
                ['bundle-B', false]
            ]);
        });

        it('leaves the New rows out of the paginator total', () => {
            expect(store.bundlesTotal()).toBe(2);
        });

        it('drops the New rows on later pages', () => {
            store.setBundlesPage(2);
            spectator.flushEffects();
            expect(store.tableRows().some((row) => row.isNew)).toBe(false);
        });

        it('shows only New rows, without calling the audit endpoint, when "New" is the only filter', () => {
            (service.listPublishingJobs as Mock).mockClear();
            store.setStatusFilter([], true);
            spectator.flushEffects();

            expect(service.listPublishingJobs).not.toHaveBeenCalled();
            expect(store.tableRows().every((row) => row.isNew)).toBe(true);
            expect(store.tableRows().length).toBe(3);
            expect(store.bundlesTotal()).toBe(0);
        });

        it('hides the New rows when only audit statuses are filtered', () => {
            store.setStatusFilter([PublishAuditStatus.SUCCESS]);
            spectator.flushEffects();
            expect(store.tableRows().some((row) => row.isNew)).toBe(false);
        });

        // FR-006: New rows stay pinned above the sent bundles, newest first.
        it('keeps New rows first, newest first, whatever order the server sent them in', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                of({
                    ...UNSENT_BUNDLES_RESPONSE,
                    items: [
                        // ULIDs minted for 2026-06-10, 2026-06-14 and 2026-06-12 (10:00 UTC).
                        { id: '01KTRFJY8095W38EQCB7P14XP5', name: 'Oldest' },
                        { id: '01KV2S5T8095W38EQCB7P14XP5', name: 'Newest' },
                        { id: '01KTXMCC8095W38EQCB7P14XP5', name: 'Middle' },
                        { id: 'draft-1', name: 'Undated' }
                    ]
                })
            );
            store.loadNewBundles();
            spectator.flushEffects();

            expect(
                store
                    .tableRows()
                    .filter((row) => row.isNew)
                    .map((row) => row.bundleName)
            ).toEqual(['Newest', 'Middle', 'Oldest', 'Undated']);
            expect(store.tableRows()[0].isNew).toBe(true);
        });

        it('shows every New row, without a cap', () => {
            (service.getUnsendBundles as Mock).mockReturnValueOnce(
                of({
                    ...UNSENT_BUNDLES_RESPONSE,
                    items: Array.from({ length: 50 }, (_, i) => ({
                        id: `draft-${i}`,
                        name: `Draft ${i}`
                    }))
                })
            );
            store.loadNewBundles();

            expect(store.tableRows().filter((row) => row.isNew).length).toBe(50);
        });

        it('shows both when "New" and audit statuses are filtered together', () => {
            store.setStatusFilter([PublishAuditStatus.SUCCESS], true);
            spectator.flushEffects();
            expect(store.tableRows().filter((row) => row.isNew).length).toBe(3);
            expect(store.tableRows().filter((row) => !row.isNew).length).toBe(2);
        });
    });

    describe('openSetup / closeSetup', () => {
        it('tracks which New bundle has its Set Up dialog open', () => {
            store.openSetup('draft-2');
            expect(store.setupBundleId()).toBe('draft-2');

            store.closeSetup();
            expect(store.setupBundleId()).toBeNull();
        });
    });

    describe('openAssetList / closeAssetList', () => {
        it('opens and loads assets', () => {
            store.openAssetList('B-X');
            expect(store.selectedBundleId()).toBe('B-X');
            expect(service.getBundleAssets).toHaveBeenCalledWith('B-X');
            expect(store.selectedAssets()).toEqual(MOCK_ASSETS);
            expect(store.assetListStatus()).toBe(ComponentStatus.LOADED);
        });

        it('closes clears state', () => {
            store.openAssetList('B-X');
            store.closeAssetList();
            expect(store.selectedBundleId()).toBeNull();
            expect(store.selectedAssets()).toEqual([]);
        });
    });

    describe('removeBundleAsset', () => {
        beforeEach(() => {
            (service.removeAssetsFromBundle as Mock).mockClear();
        });

        it('calls service.removeAssetsFromBundle with [assetId] and refetches assets', () => {
            store.openAssetList('B-X');
            (service.getBundleAssets as Mock).mockClear();
            store.removeBundleAsset('a1');
            expect(service.removeAssetsFromBundle).toHaveBeenCalledWith('B-X', ['a1']);
            expect(service.getBundleAssets).toHaveBeenCalledWith('B-X');
        });

        it('is a no-op when no bundle is currently selected', () => {
            store.removeBundleAsset('a1');
            expect(service.removeAssetsFromBundle).not.toHaveBeenCalled();
        });

        it('error path → httpErrorManager.handle called', () => {
            const error = new Error('boom');
            (service.removeAssetsFromBundle as Mock).mockReturnValueOnce(throwError(() => error));
            store.openAssetList('B-X');
            store.removeBundleAsset('a1');
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
        });
    });

    describe('openDetail / loadDetail / closeDetail', () => {
        it('loads details when opened (assets fetched lazily by view-contents dialog)', () => {
            (service.getBundleAssets as Mock).mockClear();
            store.openDetail('B-Y');
            expect(service.getPublishingJobDetails).toHaveBeenCalledWith('B-Y');
            // Details dialog only renders metadata + endpoints + download links.
            // Asset list lives in the separate View Contents dialog, so openDetail
            // must NOT eagerly fetch assets.
            expect(service.getBundleAssets).not.toHaveBeenCalled();
            expect(store.detail()).toEqual(MOCK_DETAIL);
            expect(store.detailStatus()).toBe(ComponentStatus.LOADED);
        });

        it('closeDetail clears detail state', () => {
            store.openDetail('B-Y');
            store.closeDetail();
            expect(store.detailBundleId()).toBeNull();
            expect(store.detail()).toBeNull();
            expect(store.detailStatus()).toBe(ComponentStatus.INIT);
        });
    });

    describe('retryBundles / deleteBundle / deleteBundlesBulk / purgeBundles', () => {
        const retryResult = (
            overrides: Partial<RetryBundleResultView> = {}
        ): RetryBundleResultView => ({
            bundleId: 'x',
            success: true,
            message: 'ok',
            forcePush: false,
            operation: 'PUBLISH',
            deliveryStrategy: 'ALL_ENDPOINTS',
            assetCount: 1,
            ...overrides
        });

        const expectToast = (severity: DotMessageSeverity, message: string) =>
            expect.objectContaining({
                severity,
                message,
                type: DotMessageType.SIMPLE_MESSAGE
            });

        /** A toast of the given severity, whatever it says. */
        const toastOf = (severity: DotMessageSeverity) => expect.objectContaining({ severity });

        beforeEach(() => {
            // Toast mock accumulates across the retry cases below; reset it so
            // each `not.toHaveBeenCalled` assertion sees a clean slate.
            (messageDisplay.push as Mock).mockClear();
        });

        it('retryBundles calls service and refreshes', () => {
            const onDone = vi.fn();
            store.retryBundles({ bundleIds: ['x'] }, onDone);
            expect(service.retryBundles).toHaveBeenCalledWith({ bundleIds: ['x'] });
            expect(onDone).toHaveBeenCalled();
        });

        it('retryBundles passes the BE success message through verbatim for a single bundle', () => {
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([retryResult({ message: 'Bundle successfully re-queued for publishing' })])
            );
            store.retryBundles({ bundleIds: ['x'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.SUCCESS,
                    'Bundle successfully re-queued for publishing'
                )
            );
            expect(messageDisplay.push).not.toHaveBeenCalledWith(toastOf(DotMessageSeverity.ERROR));
        });

        it('retryBundles summarizes with a count when N bundles all succeed', () => {
            // Individual BE messages are identical canned strings for every bundle
            // in an all-success batch — listing them would just be repetition.
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([
                    retryResult({ bundleId: 'a' }),
                    retryResult({ bundleId: 'b' }),
                    retryResult({ bundleId: 'c' })
                ])
            );
            store.retryBundles({ bundleIds: ['a', 'b', 'c'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(DotMessageSeverity.SUCCESS, '3 bundles queued for retry.')
            );
        });

        it('retryBundles surfaces the BE message verbatim when a single bundle fails', () => {
            // The BE returns HTTP 200 with success:false when a bundle is already
            // queued — the classic "silent failure" this notification prevents.
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([
                    retryResult({
                        success: false,
                        message: 'Bundle already in queue - cannot retry while publishing: x'
                    })
                ])
            );
            store.retryBundles({ bundleIds: ['x'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.ERROR,
                    'Bundle already in queue - cannot retry while publishing: x'
                )
            );
            expect(messageDisplay.push).not.toHaveBeenCalledWith(
                toastOf(DotMessageSeverity.SUCCESS)
            );
        });

        it('retryBundles lists per-bundle names + BE messages when several fail', () => {
            // Bundle names come from the store's already-loaded rows (bundle-A,
            // bundle-B are the seed fixtures from BUNDLES_RESPONSE).
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([
                    retryResult({
                        bundleId: 'bundle-A',
                        success: false,
                        message: 'Bundle already in queue'
                    }),
                    retryResult({
                        bundleId: 'bundle-B',
                        success: false,
                        message: 'Permission denied'
                    })
                ])
            );
            store.retryBundles({ bundleIds: ['bundle-A', 'bundle-B'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.ERROR,
                    "Could not retry 2 bundles: 'Bundle One' — Bundle already in queue; 'Bundle One' — Permission denied"
                )
            );
        });

        it('retryBundles falls back to the bundle id when the row is not in the store', () => {
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([
                    retryResult({ bundleId: 'zzz', success: false, message: 'boom' }),
                    retryResult({ bundleId: 'yyy', success: false, message: 'bang' })
                ])
            );
            store.retryBundles({ bundleIds: ['zzz', 'yyy'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.ERROR,
                    "Could not retry 2 bundles: 'zzz' — boom; 'yyy' — bang"
                )
            );
        });

        it('retryBundles caps the inline failure list at 3 with an "and N more" tail', () => {
            const fails: RetryBundleResultView[] = ['a', 'b', 'c', 'd', 'e'].map((id) =>
                retryResult({ bundleId: id, success: false, message: `msg-${id}` })
            );
            (service.retryBundles as Mock).mockReturnValueOnce(of(fails));
            store.retryBundles({ bundleIds: fails.map((f) => f.bundleId) });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.ERROR,
                    "Could not retry 5 bundles: 'a' — msg-a; 'b' — msg-b; 'c' — msg-c — and 2 more"
                )
            );
        });

        it('retryBundles emits a partial-outcome toast listing only the failures', () => {
            // Success detail is a count; failure detail is a per-item list.
            (service.retryBundles as Mock).mockReturnValueOnce(
                of([
                    retryResult({ bundleId: 'bundle-A' }),
                    retryResult({ bundleId: 'bundle-B' }),
                    retryResult({ bundleId: 'zzz', success: false, message: 'nope' })
                ])
            );
            store.retryBundles({ bundleIds: ['bundle-A', 'bundle-B', 'zzz'] });
            expect(messageDisplay.push).toHaveBeenCalledWith(
                expectToast(
                    DotMessageSeverity.ERROR,
                    "2 of 3 bundles queued for retry. Failed: 'zzz' — nope"
                )
            );
            expect(messageDisplay.push).not.toHaveBeenCalledWith(
                toastOf(DotMessageSeverity.SUCCESS)
            );
        });

        it('retryBundles does NOT emit any toast when the response is empty', () => {
            (service.retryBundles as Mock).mockReturnValueOnce(of([]));
            store.retryBundles({ bundleIds: [] });
            expect(messageDisplay.push).not.toHaveBeenCalled();
        });

        it('deleteBundle calls service', () => {
            store.deleteBundle('x');
            expect(service.deleteBundle).toHaveBeenCalledWith('x');
        });

        it('deleteBundlesBulk hits the bulk service in one call and clears selection', () => {
            store.setBundlesSelection(['a', 'b']);
            store.deleteBundlesBulk(['a', 'b']);
            expect(service.deleteBundles).toHaveBeenCalledTimes(1);
            expect(service.deleteBundles).toHaveBeenCalledWith(['a', 'b']);
            expect(store.bundlesSelectedIds()).toEqual([]);
        });

        it('deleteBundlesBulk is a no-op when given an empty list', () => {
            vi.clearAllMocks();
            const onDone = vi.fn();
            store.deleteBundlesBulk([], onDone);
            expect(service.deleteBundles).not.toHaveBeenCalled();
            expect(onDone).toHaveBeenCalled();
        });

        it('purgeBundles forwards the status list and clears selection', () => {
            store.setBundlesSelection(['a']);
            const statuses = [PublishAuditStatus.SUCCESS, PublishAuditStatus.SUCCESS_WITH_WARNINGS];
            store.purgeBundles(statuses);
            expect(service.purgeBundles).toHaveBeenCalledWith(statuses);
            expect(store.bundlesSelectedIds()).toEqual([]);
        });

        it('purgeBundles calls service without statuses for the "ALL" scope', () => {
            const onDone = vi.fn();
            store.purgeBundles(undefined, onDone);
            expect(service.purgeBundles).toHaveBeenCalledWith(undefined);
            expect(onDone).toHaveBeenCalled();
        });

        // Each destructive op wraps its subscribe in `catchError → handle → EMPTY`.
        // Pin that contract per method so a future refactor can't silently drop
        // the error routing (which would swallow BE 4xx/5xx toasts).
        describe('error paths', () => {
            it('retryBundles routes service errors to httpErrorManager.handle', () => {
                const error = new Error('boom-retry');
                (service.retryBundles as Mock).mockReturnValueOnce(throwError(() => error));
                store.retryBundles({ bundleIds: ['x'] });
                expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            });

            it('deleteBundle routes service errors to httpErrorManager.handle', () => {
                const error = new Error('boom-delete');
                (service.deleteBundle as Mock).mockReturnValueOnce(throwError(() => error));
                store.deleteBundle('x');
                expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            });

            it('deleteBundlesBulk routes service errors to httpErrorManager.handle', () => {
                const error = new Error('boom-bulk');
                (service.deleteBundles as Mock).mockReturnValueOnce(throwError(() => error));
                store.deleteBundlesBulk(['a', 'b']);
                expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            });

            it('purgeBundles routes service errors to httpErrorManager.handle', () => {
                const error = new Error('boom-purge');
                (service.purgeBundles as Mock).mockReturnValueOnce(throwError(() => error));
                store.purgeBundles([PublishAuditStatus.SUCCESS]);
                expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            });
        });
    });

    describe('polling', () => {
        it('startPolling / stopPolling do not throw', () => {
            store.stopPolling();
            store.startPolling();
            store.stopPolling();
        });

        it('fires a silent refresh when the tab becomes visible again', () => {
            // `onInit` already started polling — reset the counter and simulate
            // the tab going hidden then visible.
            (service.listPublishingJobs as Mock).mockClear();
            (service.getUnsendBundles as Mock).mockClear();
            Object.defineProperty(document, 'hidden', {
                configurable: true,
                get: () => false
            });

            document.dispatchEvent(new Event('visibilitychange'));

            expect(service.listPublishingJobs).toHaveBeenCalledTimes(1);
            // Picks up bundles created in another tab while this one was hidden.
            expect(service.getUnsendBundles).toHaveBeenCalledTimes(1);
        });

        it('does NOT fetch on visibilitychange while the tab is still hidden', () => {
            (service.listPublishingJobs as Mock).mockClear();
            Object.defineProperty(document, 'hidden', {
                configurable: true,
                get: () => true
            });

            document.dispatchEvent(new Event('visibilitychange'));

            expect(service.listPublishingJobs).not.toHaveBeenCalled();
        });

        it('unbinds the visibilitychange listener when stopPolling is called', () => {
            (service.listPublishingJobs as Mock).mockClear();
            store.stopPolling();
            Object.defineProperty(document, 'hidden', {
                configurable: true,
                get: () => false
            });

            document.dispatchEvent(new Event('visibilitychange'));

            expect(service.listPublishingJobs).not.toHaveBeenCalled();
        });
    });

    describe('error handling', () => {
        it('loadBundles error → handle + status=error', () => {
            const error = new Error('boom');
            (service.listPublishingJobs as Mock).mockReturnValueOnce(throwError(() => error));
            store.loadBundles();
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(store.bundlesStatus()).toBe(ComponentStatus.ERROR);
        });

        it('loadDetail error → handle + status=error', () => {
            const error = new Error('boom');
            (service.getPublishingJobDetails as Mock).mockReturnValueOnce(throwError(() => error));
            store.openDetail('y');
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(store.detailStatus()).toBe(ComponentStatus.ERROR);
        });
    });
});
