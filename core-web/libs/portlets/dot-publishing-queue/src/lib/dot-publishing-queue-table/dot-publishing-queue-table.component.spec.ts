import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { Mock, Mocked, vi } from 'vitest';

import { signal } from '@angular/core';

import { ConfirmationService } from 'primeng/api';
import { ContextMenu } from 'primeng/contextmenu';
import { Menu } from 'primeng/menu';
import { Table } from 'primeng/table';
import { Tooltip } from 'primeng/tooltip';

/* eslint-disable @nx/enforce-module-boundaries */

import {
    DotFormatDateService,
    DotGlobalMessageService,
    DotMessageService
} from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import { ComponentStatus, PublishAuditStatus } from '@dotcms/dotcms-models';
import { DotClipboardUtil } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';
import { DotDownloadBundleDialogService } from '@services/dot-download-bundle-dialog/dot-download-bundle-dialog.service';

import { DotPublishingQueueTableComponent } from './dot-publishing-queue-table.component';

import { DotPublishingStatusChipComponent } from '../components/dot-publishing-status-chip/dot-publishing-status-chip.component';
import { NEW_BUNDLE_STATUS } from '../dot-publishing-queue.constants';
import { PublishingQueueRow } from '../dot-publishing-queue.models';
import { DotPublishingQueueStore } from '../store/dot-publishing-queue.store';

const row = (
    bundleId: string,
    status: PublishAuditStatus = PublishAuditStatus.SUCCESS
): PublishingQueueRow => ({
    bundleId,
    bundleName: `Bundle ${bundleId}`,
    status,
    filterName: null,
    filterKey: null,
    assetCount: 1,
    assetPreview: [],
    environmentCount: 1,
    createDate: '2026-06-08T10:00:00Z',
    statusUpdated: null,
    numTries: 1,
    pushedBy: null,
    createdBy: null,
    direction: null,
    originHost: null,
    isNew: false,
    rowStatus: status
});

/** An unsent bundle, as `loadNewBundles` maps it: only its id and name are known. */
const newRow = (bundleId: string): PublishingQueueRow => ({
    bundleId,
    bundleName: `Draft ${bundleId}`,
    status: null,
    filterName: null,
    filterKey: null,
    assetCount: null,
    assetPreview: [],
    environmentCount: 0,
    createDate: '',
    statusUpdated: null,
    numTries: 0,
    pushedBy: null,
    createdBy: null,
    direction: null,
    originHost: null,
    isNew: true,
    rowStatus: NEW_BUNDLE_STATUS
});

describe('DotPublishingQueueTableComponent', () => {
    let spectator: Spectator<DotPublishingQueueTableComponent>;
    let store: ReturnType<typeof makeStoreStub>;

    const tableRows = signal<PublishingQueueRow[]>([]);
    const bundlesStatus = signal<ComponentStatus>(ComponentStatus.LOADED);
    const bundlesTotal = signal(0);
    const bundlesPage = signal(1);
    const bundlesSort = signal<string | null>(null);
    const bundlesSortDirection = signal<'asc' | 'desc'>('desc');
    const bundlesSelectedIds = signal<string[]>([]);
    const rowsPerPage = signal(10);

    function makeStoreStub() {
        return {
            tableRows,
            bundlesStatus,
            bundlesTotal,
            bundlesPage,
            bundlesSort,
            bundlesSortDirection,
            bundlesSelectedIds,
            rowsPerPage,
            setBundlesPage: vi.fn((p: number) => bundlesPage.set(p)),
            setRowsPerPage: vi.fn((r: number) => rowsPerPage.set(r)),
            cycleBundlesSort: vi.fn(),
            setBundlesSelection: vi.fn((ids: string[]) => bundlesSelectedIds.set(ids)),
            clearBundlesSelection: vi.fn(() => bundlesSelectedIds.set([])),
            openDetail: vi.fn(),
            openAssetList: vi.fn(),
            openSetup: vi.fn(),
            deleteBundle: vi.fn(),
            retryBundles: vi.fn()
        };
    }

    let confirmationService: Mocked<ConfirmationService>;
    let clipboard: Mocked<DotClipboardUtil>;
    let globalMessage: Mocked<DotGlobalMessageService>;
    let pushPublishService: Mocked<DotPushPublishDialogService>;
    let downloadService: Mocked<DotDownloadBundleDialogService>;

    const createComponent = createComponentFactory({
        component: DotPublishingQueueTableComponent,
        componentProviders: [
            mockProvider(DotPublishingQueueStore, makeStoreStub()),
            ConfirmationService,
            mockProvider(DotClipboardUtil, {
                copy: vi.fn().mockResolvedValue(true)
            })
        ],
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'publishing-queue.asset-list.items-count.singular': '{0} item',
                    'publishing-queue.asset-list.items-count.plural': '{0} items',
                    'publishing-queue.column.items.view': 'View items',
                    'publishing-queue.row.set-up': 'Set up',
                    'publishing-queue.status.NEW': 'New',
                    'publishing-queue.column.pushed-by': 'Pushed by',
                    'publishing-queue.direction.SENT': 'Sent',
                    'publishing-queue.direction.RECEIVED': 'Received',
                    'publishing-queue.pushed-by.from': 'from {0}'
                })
            },
            mockProvider(DotGlobalMessageService, { error: vi.fn() }),
            mockProvider(DotPushPublishDialogService, { open: vi.fn() }),
            mockProvider(DotDownloadBundleDialogService, { open: vi.fn() }),
            mockProvider(DotFormatDateService)
        ]
    });

    beforeEach(() => {
        tableRows.set([row('b1'), row('b2', PublishAuditStatus.FAILED_TO_PUBLISH)]);
        bundlesStatus.set(ComponentStatus.LOADED);
        bundlesTotal.set(2);
        bundlesPage.set(1);
        bundlesSelectedIds.set([]);
        rowsPerPage.set(10);
        spectator = createComponent();
        store = spectator.inject(DotPublishingQueueStore, true) as unknown as ReturnType<
            typeof makeStoreStub
        >;
        confirmationService = spectator.inject(
            ConfirmationService,
            true
        ) as Mocked<ConfirmationService>;
        clipboard = spectator.inject(DotClipboardUtil, true) as Mocked<DotClipboardUtil>;
        globalMessage = spectator.inject(
            DotGlobalMessageService
        ) as Mocked<DotGlobalMessageService>;
        pushPublishService = spectator.inject(
            DotPushPublishDialogService
        ) as Mocked<DotPushPublishDialogService>;
        downloadService = spectator.inject(
            DotDownloadBundleDialogService
        ) as Mocked<DotDownloadBundleDialogService>;
        vi.spyOn(confirmationService, 'confirm').mockImplementation((cfg) => {
            cfg.accept?.();
            return confirmationService;
        });
        vi.clearAllMocks();
    });

    it('renders the table', () => {
        expect(spectator.query(byTestId('pq-bundles-table'))).toBeTruthy();
    });

    it('renders all seven column headers', () => {
        expect(spectator.query(byTestId('pq-bundles-col-bundle-name'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-bundle-id'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-filter'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-items'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-created'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-modified'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-bundles-col-status'))).toBeTruthy();
    });

    describe('Items column', () => {
        it('renders the count as a "N items" link', () => {
            tableRows.set([{ ...row('b1'), assetCount: 20 }]);
            spectator.detectChanges();

            const link = spectator.query(byTestId('pq-bundles-items-btn'));
            expect(link?.textContent?.trim()).toBe('20 items');
        });

        it('underlines on hover only, so the column stays quiet at rest', () => {
            tableRows.set([{ ...row('b1'), assetCount: 20 }]);
            spectator.detectChanges();

            const link = spectator.query(byTestId('pq-bundles-items-btn'));
            expect(link?.classList).toContain('hover:underline');
            expect(link?.classList).not.toContain('underline');
        });

        it('carries a "View items" tooltip and aria-label so the click target reads as an action', () => {
            tableRows.set([{ ...row('b1'), assetCount: 20 }]);
            spectator.detectChanges();

            expect(
                spectator.query(byTestId('pq-bundles-items-btn'))?.getAttribute('aria-label')
            ).toBe('View items');
        });

        it('opens the asset list without also triggering the row-detail dialog', () => {
            tableRows.set([{ ...row('b1'), assetCount: 20 }]);
            spectator.detectChanges();

            spectator.click(byTestId('pq-bundles-items-btn'));

            expect(store.openAssetList).toHaveBeenCalledWith('b1');
            expect(store.openDetail).not.toHaveBeenCalled();
        });

        it('uses the singular wording for exactly one item', () => {
            tableRows.set([{ ...row('b1'), assetCount: 1 }]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pq-bundles-items-btn'))?.textContent?.trim()).toBe(
                '1 item'
            );
        });

        it('renders an empty bundle as plain text — there is nothing to open', () => {
            tableRows.set([{ ...row('b1'), assetCount: 0 }]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pq-bundles-items-btn'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-bundles-items'))?.textContent?.trim()).toBe(
                '0 items'
            );
        });
    });

    describe('Pushed by column (FR-044, FR-045)', () => {
        const cell = () => spectator.query(byTestId('pq-bundles-pushed-by'));
        const tag = () => spectator.query(byTestId('pq-bundles-direction'));

        it('has a Pushed by header', () => {
            expect(spectator.query(byTestId('pq-bundles-col-pushed-by'))).toContainText(
                'Pushed by'
            );
        });

        it('shows who pushed a sent bundle, tagged Sent', () => {
            tableRows.set([
                { ...row('b1'), pushedBy: 'Jane Pusher', createdBy: 'Joe Maker', direction: 'SENT' }
            ]);
            spectator.detectChanges();

            expect(cell()).toContainText('Jane Pusher');
            expect(cell()).not.toContainText('Joe Maker');
            expect(tag()).toContainText('Sent');
        });

        it('shows the creator when who pushed was not recorded', () => {
            tableRows.set([{ ...row('b1'), createdBy: 'Joe Maker', direction: 'SENT' }]);
            spectator.detectChanges();

            expect(cell()).toContainText('Joe Maker');
            expect(tag()).toContainText('Sent');
        });

        it('shows a bundle received from another server, tagged Received, with its host', () => {
            tableRows.set([
                { ...row('b1'), direction: 'RECEIVED', originHost: 'sender.example.com' }
            ]);
            spectator.detectChanges();

            expect(tag()).toContainText('Received');
            expect(cell()).toContainText('from sender.example.com');
        });

        it('keeps the whole host readable when "from {host}" is clipped (FR-045, US8/AC3)', () => {
            const host = 'a-very-long-sending-server-name.eu-west-1.compute.example.com';
            tableRows.set([{ ...row('b1'), direction: 'RECEIVED', originHost: host }]);
            spectator.detectChanges();

            expect(cell()?.querySelector('[data-testid="pq-pushed-by-text"]')).toHaveAttribute(
                'title',
                `from ${host}`
            );
        });

        it('shows who uploaded a bundle by hand, tagged Received, with no host', () => {
            tableRows.set([{ ...row('b1'), direction: 'RECEIVED', createdBy: 'Ann Uploader' }]);
            spectator.detectChanges();

            expect(cell()).toContainText('Ann Uploader');
            expect(tag()).toContainText('Received');
            expect(cell()).not.toContainText('from');
        });

        it('shows the creator of a New bundle, with no tag', () => {
            tableRows.set([{ ...newRow('d1'), createdBy: 'Joe Maker' }]);
            spectator.detectChanges();

            expect(cell()).toContainText('Joe Maker');
            expect(tag()).toBeFalsy();
        });

        it('shows no tag when the direction is unknown, and — when nobody is known', () => {
            tableRows.set([row('b1')]);
            spectator.detectChanges();

            expect(tag()).toBeFalsy();
            expect(cell()?.textContent?.trim()).toBe('—');
        });
    });

    it('row click opens the detail dialog', () => {
        spectator.component.onRowClick(row('b1'));
        expect(store.openDetail).toHaveBeenCalledWith('b1');
    });

    describe('New rows', () => {
        beforeEach(() => {
            tableRows.set([newRow('n1'), row('b1')]);
            spectator.detectChanges();
        });

        const newRowEl = () => spectator.query('[data-testid="pq-bundles-row"][data-new]');

        it('renders a "New" status tag', () => {
            expect(newRowEl()?.querySelector('[data-testid="pq-status-chip"]')).toHaveText('New');
        });

        it('shows Date Entered and Last Update when the id carried a date', () => {
            const createDate = '2026-06-08T10:00:00Z';
            tableRows.set([
                { ...newRow('n1'), createDate },
                { ...row('b1'), createDate, statusUpdated: null }
            ]);
            spectator.detectChanges();

            const [newEl, auditEl] = spectator.queryAll(byTestId('pq-bundles-row'));
            const cell = (el: Element, testId: string) =>
                el.querySelector(`[data-testid="${testId}"]`)?.textContent?.trim();

            expect(cell(newEl, 'pq-bundles-created')).toContain('2026');
            // Same date, same rendering as an audit row that has no status update yet.
            expect(cell(newEl, 'pq-bundles-created')).toBe(cell(auditEl, 'pq-bundles-created'));
            expect(cell(newEl, 'pq-bundles-modified')).toBe(cell(auditEl, 'pq-bundles-modified'));
        });

        it('shows the item count as a link that opens Set up, not the asset list', () => {
            tableRows.set([{ ...newRow('n1'), assetCount: 3 }]);
            spectator.detectChanges();

            const link = newRowEl()?.querySelector('[data-testid="pq-bundles-items-btn"]');
            expect(link).toHaveText('3 items');

            spectator.click(link as HTMLElement);

            expect(store.openSetup).toHaveBeenCalledWith('n1');
            expect(store.openAssetList).not.toHaveBeenCalled();
            expect(store.openDetail).not.toHaveBeenCalled();
        });

        it('shows "0 items" as plain text for an empty New bundle', () => {
            tableRows.set([{ ...newRow('n1'), assetCount: 0 }]);
            spectator.detectChanges();

            expect(newRowEl()?.querySelector('[data-testid="pq-bundles-items-btn"]')).toBeFalsy();
            expect(newRowEl()?.querySelector('[data-testid="pq-bundles-items"]')).toHaveText(
                '0 items'
            );
        });

        it('shows a dash when the item count is unknown, and for dates when the id carried none', () => {
            const el = newRowEl();
            expect(el?.querySelector('[data-testid="pq-bundles-items-btn"]')).toBeFalsy();
            expect(el?.querySelector('[data-testid="pq-bundles-items"]')).toHaveText('—');
            expect(el?.querySelector('[data-testid="pq-bundles-created"]')).toHaveText('—');
            expect(el?.querySelector('[data-testid="pq-bundles-modified"]')).toHaveText('—');
        });

        it('shows the Set up button next to the kebab, only on New rows', () => {
            const buttons = spectator.queryAll(byTestId('pq-bundles-setup-btn'));
            expect(buttons.length).toBe(1);
            expect(newRowEl()?.contains(buttons[0])).toBe(true);
            expect(buttons[0]).toHaveText('Set up');
            expect(buttons[0].classList).toContain('p-button-outlined');
            expect(newRowEl()?.querySelector('[data-testid="pq-bundles-kebab-btn"]')).toBeTruthy();
        });

        it('Set up opens the Set Up dialog without also opening the bundle details', () => {
            spectator.click(byTestId('pq-bundles-setup-btn'));
            expect(store.openSetup).toHaveBeenCalledWith('n1');
            expect(store.openDetail).not.toHaveBeenCalled();
        });

        it('clicking the row opens the Set Up dialog instead of the bundle details', () => {
            spectator.component.onRowClick(newRow('n1'));
            expect(store.openSetup).toHaveBeenCalledWith('n1');
            expect(store.openDetail).not.toHaveBeenCalled();
        });

        it('kebab offers only Generate/download, a separator and Delete', () => {
            const items = spectator.component.bundlesKebabFor(newRow('n1'));
            expect(items.map((i) => i.label ?? 'separator')).toEqual([
                'publishing-queue.kebab.generate-download',
                'separator',
                'publishing-queue.history.kebab.delete'
            ]);
        });

        it('kebab Generate/download opens the download dialog for the bundle', () => {
            spectator.component.bundlesKebabFor(newRow('n1'))[0].command?.({} as never);
            expect(downloadService.open).toHaveBeenCalledWith('n1');
        });

        it('kebab Delete confirms, then deletes the bundle', () => {
            const items = spectator.component.bundlesKebabFor(newRow('n1'));
            items[items.length - 1].command?.({} as never);
            expect(confirmationService.confirm).toHaveBeenCalled();
            expect(store.deleteBundle).toHaveBeenCalledWith('n1');
        });

        it('widens the actions column only while a New row is on screen', () => {
            expect(spectator.component.$actionsColumnWidth()).toBe('9.5rem');

            tableRows.set([row('b1')]);
            expect(spectator.component.$actionsColumnWidth()).toBe('3rem');
        });

        it('holds the actions cell open with a content min-width on every row', () => {
            // The <th> width alone gets squeezed (the table is `width: auto`), so
            // the cell contents carry the minimum.
            const wrappers = spectator.queryAll<HTMLElement>(byTestId('pq-bundles-actions'));
            expect(wrappers.length).toBe(2);
            wrappers.forEach((el) => expect(el.style.minWidth).toBe('7.5rem'));

            tableRows.set([row('b1')]);
            spectator.detectChanges();
            expect(
                spectator.query<HTMLElement>(byTestId('pq-bundles-actions'))?.style.minWidth
            ).toBe('');
        });

        it('leaves rows with an audit status without a Set up button', () => {
            tableRows.set([row('b1')]);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-bundles-setup-btn'))).toBeFalsy();
        });
    });

    describe('pagination', () => {
        it('persists a rows-per-page change so the next fetch picks it up', () => {
            // PrimeNG fires onLazyLoad with the new `rows` when the page-size
            // dropdown changes. The handler must route that into the store, or
            // the next fetch still goes out with the stale size.
            spectator.component.onLazyLoad({ first: 0, rows: 40 });
            expect(store.setRowsPerPage).toHaveBeenCalledWith(40);
        });

        it('routes a page-only change through setBundlesPage (not setRowsPerPage)', () => {
            spectator.component.onLazyLoad({ first: 10, rows: 10 }); // page 2 with same size
            expect(store.setBundlesPage).toHaveBeenCalledWith(2);
            expect(store.setRowsPerPage).not.toHaveBeenCalled();
        });

        // As in dot-users and Content Drive: the table wraps its paginator in a scroll
        // container, which would clip the Rows per page list when it opens inline.
        it('opens the Rows per page list in the body, so it is not clipped', () => {
            expect((spectator.query(Table) as Table).paginatorDropdownAppendTo).toBe('body');
        });

        describe('with only New rows listed (FR-006)', () => {
            beforeEach(() => {
                tableRows.set([newRow('n1'), newRow('n2')]);
                bundlesTotal.set(0);
                spectator.detectChanges();
            });

            it('reports Page 1, not Page 0', () => {
                expect(spectator.query(byTestId('pq-paginator-current'))).toHaveText('Page 1');
            });

            it('leaves Rows per page usable and no further page to move to', () => {
                expect(spectator.query(byTestId('pq-paginator-rows'))).not.toHaveClass(
                    'p-disabled'
                );
                expect(spectator.query(byTestId('pq-paginator-next'))).toBeDisabled();
            });
        });
    });

    it('renders a dot-publishing-status-chip per row', () => {
        const chips = spectator.queryAll(DotPublishingStatusChipComponent);
        expect(chips.length).toBe(2);
    });

    describe('copyToClipboard', () => {
        it('delegates to DotClipboardUtil.copy', async () => {
            (clipboard.copy as Mock).mockResolvedValue(true);
            await spectator.component.copyToClipboard('bundle-xyz');
            expect(clipboard.copy).toHaveBeenCalledWith('bundle-xyz');
            expect(globalMessage.error).not.toHaveBeenCalled();
        });

        it('surfaces a global error toast when copy fails', async () => {
            (clipboard.copy as Mock).mockResolvedValue(false);
            await spectator.component.copyToClipboard('bundle-xyz');
            expect(globalMessage.error).toHaveBeenCalled();
        });
    });

    describe('row kebab menu', () => {
        it('renders a kebab button per row', () => {
            expect(spectator.queryAll(byTestId('pq-bundles-kebab-btn')).length).toBe(2);
        });

        it('names the icon-only buttons on the button itself, not only on its host', () => {
            const button = (testId: string) =>
                spectator.query(byTestId(testId))?.querySelector('button');

            expect(button('pq-bundles-kebab-btn')).toHaveAttribute(
                'aria-label',
                'publishing-queue.row.actions'
            );
            expect(button('pq-bundles-bundle-id-copy')).toHaveAttribute(
                'aria-label',
                'publishing-queue.copy-bundle-id'
            );
        });

        describe('only one menu open at a time', () => {
            const clickKebab = (index: number) => {
                const button = spectator
                    .queryAll(byTestId('pq-bundles-kebab-btn'))
                    [index].querySelector('button');
                if (button) spectator.click(button);
            };
            const openKebabs = () => spectator.queryAll(Menu).filter((menu) => menu.visible);

            it('closes the previous row menu when another row kebab is opened', () => {
                clickKebab(0);
                expect(openKebabs().length).toBe(1);

                clickKebab(1);

                const open = openKebabs();
                expect(open.length).toBe(1);
                expect(open[0]).toBe(spectator.queryAll(Menu)[1]);
            });

            it('closes the row menu when the same kebab is clicked again', () => {
                clickKebab(0);
                clickKebab(0);
                expect(openKebabs().length).toBe(0);
            });

            it('closes the open row menu when a row is right-clicked', () => {
                clickKebab(0);
                const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true });

                spectator.component.onRowContextMenu(event, row('b2'));

                expect(openKebabs().length).toBe(0);
            });

            it('closes the right-click menu when a row kebab is opened', () => {
                const contextMenu = spectator.query(ContextMenu);
                expect(contextMenu).toBeTruthy();
                if (!contextMenu) return;
                const hideSpy = vi.spyOn(contextMenu, 'hide');

                clickKebab(0);

                expect(hideSpy).toHaveBeenCalled();
                expect(openKebabs().length).toBe(1);
            });
        });

        it('kebabFor returns the SAME array reference across change-detection cycles', () => {
            const r = tableRows()[0];
            const a = spectator.component.kebabFor(r);
            spectator.detectChanges();
            const b = spectator.component.kebabFor(r);
            expect(b).toBe(a);
        });

        it('SUCCESS row → View details, View Contents, Generate/download, separator, Delete', () => {
            const items = spectator.component.bundlesKebabFor(
                row('b1', PublishAuditStatus.SUCCESS)
            );
            // 2 (view) + 1 (download) + 1 (separator) + 1 (delete) = 5
            expect(items.length).toBe(5);
            expect(items[items.length - 1].styleClass).toBe('p-menuitem-danger');
        });

        it('FAILED row → adds a Retry item', () => {
            const items = spectator.component.bundlesKebabFor(
                row('b1', PublishAuditStatus.FAILED_TO_PUBLISH)
            );
            const labels = items.map((i) => i.label);
            expect(labels.some((l) => l && l.toLowerCase().includes('retry'))).toBe(true);
        });

        it('WAITING_FOR_PUBLISHING row → adds a Configure & send item', () => {
            const items = spectator.component.bundlesKebabFor(
                row('b1', PublishAuditStatus.WAITING_FOR_PUBLISHING)
            );
            const labels = items.map((i) => i.label);
            expect(labels.some((l) => l && l.toLowerCase().includes('configure'))).toBe(true);
        });

        it('View details → store.openDetail', () => {
            const items = spectator.component.bundlesKebabFor(row('b1'));
            items[0].command?.({} as never);
            expect(store.openDetail).toHaveBeenCalledWith('b1');
        });

        it('View Contents → store.openAssetList', () => {
            const items = spectator.component.bundlesKebabFor(row('b1'));
            items[1].command?.({} as never);
            expect(store.openAssetList).toHaveBeenCalledWith('b1');
        });

        it('Retry → store.retryBundles with [bundleId]', () => {
            const items = spectator.component.bundlesKebabFor(
                row('b1', PublishAuditStatus.FAILED_TO_PUBLISH)
            );
            const retry = items.find((i) => i.label?.toLowerCase().includes('retry'));
            retry?.command?.({} as never);
            expect(store.retryBundles).toHaveBeenCalledWith({ bundleIds: ['b1'] });
        });

        it('Configure & send → push publish dialog with isBundle: true', () => {
            const items = spectator.component.bundlesKebabFor(
                row('b1', PublishAuditStatus.WAITING_FOR_PUBLISHING)
            );
            const configure = items.find((i) => i.label?.toLowerCase().includes('configure'));
            configure?.command?.({} as never);
            // The payload's `isBundle: true` routes the submit through the
            // bundle endpoint (vs asset). Regressing this quietly ships publishes
            // to the wrong endpoint, so pin the exact shape.
            expect(pushPublishService.open).toHaveBeenCalledWith(
                expect.objectContaining({ isBundle: true, assetIdentifier: 'b1' })
            );
        });

        it('Generate/download → download dialog', () => {
            const items = spectator.component.bundlesKebabFor(row('b1'));
            const download = items.find((i) => i.label?.toLowerCase().includes('download'));
            download?.command?.({} as never);
            expect(downloadService.open).toHaveBeenCalledWith('b1');
        });

        it('Delete → confirmation, then store.deleteBundle on accept', () => {
            const items = spectator.component.bundlesKebabFor(row('b1'));
            const del = items[items.length - 1];
            del.command?.({} as never);
            expect(confirmationService.confirm).toHaveBeenCalled();
            expect(store.deleteBundle).toHaveBeenCalledWith('b1');
        });
    });

    describe('onSelectionChange', () => {
        // p-table emits the checked *rows* (full objects). The store's
        // `bundlesSelectedIds` only cares about ids, so the handler must map
        // one to the other — otherwise the toolbar's bulk-action guard reads
        // "no selection" even after the user checks boxes.
        it('maps rows to bundle ids and pushes into the store', () => {
            spectator.component.onSelectionChange([row('b1'), row('b2')]);
            expect(store.setBundlesSelection).toHaveBeenCalledWith(['b1', 'b2']);
        });

        it('clears the store selection when no rows are checked', () => {
            spectator.component.onSelectionChange([]);
            expect(store.setBundlesSelection).toHaveBeenCalledWith([]);
        });
    });

    describe('truncateBundleId', () => {
        it('returns the id unchanged when it fits under the display cap', () => {
            const short = 'a'.repeat(20);
            expect(spectator.component.truncateBundleId(short)).toBe(short);
        });

        it('truncates and appends an ellipsis when the id exceeds the cap', () => {
            const long = 'a'.repeat(50);
            const truncated = spectator.component.truncateBundleId(long);
            expect(truncated.endsWith('…')).toBe(true);
            expect(truncated.length).toBeLessThan(long.length);
        });

        it('returns the input as-is for empty strings', () => {
            expect(spectator.component.truncateBundleId('')).toBe('');
        });
    });

    describe('right-click context menu', () => {
        it('onRowContextMenu preventDefaults the browser menu and pins the row', () => {
            const event = {
                preventDefault: vi.fn(),
                stopPropagation: vi.fn()
            } as unknown as MouseEvent;
            spectator.component.onRowContextMenu(event, row('b1'));
            expect(event.preventDefault).toHaveBeenCalled();
            expect(spectator.component.$contextMenuRow()).toEqual(row('b1'));
        });

        it('$contextMenuItems mirrors the same kebab items for the pinned row', () => {
            const event = {
                preventDefault: vi.fn(),
                stopPropagation: vi.fn()
            } as unknown as MouseEvent;
            spectator.component.onRowContextMenu(
                event,
                row('b2', PublishAuditStatus.FAILED_TO_PUBLISH)
            );
            const items = spectator.component.$contextMenuItems();
            expect(items.length).toBeGreaterThan(0);
            // Same-status row should carry the retry action just like the kebab.
            expect(items.some((i) => i.label?.toLowerCase().includes('retry'))).toBe(true);
        });

        it('$contextMenuItems is empty until a row has been right-clicked', () => {
            expect(spectator.component.$contextMenuItems()).toEqual([]);
        });
    });

    describe('name cell', () => {
        // A long name is cut with an ellipsis, so the whole name has to be reachable.
        it('shows the whole name in a tooltip', () => {
            tableRows.set([{ ...row('b1'), bundleName: 'Spring campaign refresh for every site' }]);
            spectator.detectChanges();

            const name = spectator.query('[data-testid="pq-bundles-bundle-name-text"]', {
                read: Tooltip
            });
            expect(name?.content).toBe('Spring campaign refresh for every site');
            // Only when it is cut: a name that fits needs no tooltip.
            expect(name?.showOnEllipsis).toBe(true);
        });
    });

    describe('bundle id cell', () => {
        it('gives the id 10rem, and keeps the fixed columns narrow enough for 1280 px', () => {
            const width = (testId: string) =>
                spectator.query<HTMLElement>(byTestId(testId))?.style.width;

            expect(width('pq-bundles-col-bundle-id')).toBe('10rem');
            expect(width('pq-bundles-col-filter')).toBe('8rem');
            expect(width('pq-bundles-col-pushed-by')).toBe('9rem');
            expect(width('pq-bundles-col-items')).toBe('5rem');
        });

        it('shows the id with its copy button in the same cell', () => {
            tableRows.set([row('b1')]);
            spectator.detectChanges();
            const cell = spectator.query<HTMLElement>(byTestId('pq-bundles-bundle-id'));

            expect(cell).toContainText('b1');
            expect(cell?.contains(spectator.query(byTestId('pq-bundles-bundle-id-copy')))).toBe(
                true
            );
        });
    });

    describe('$ptConfig', () => {
        // Fixed layout at the container's width, so the column widths hold and the table never
        // grows past the portlet, where the pinned actions column would cover the dates (FR-010).
        it('keeps a fixed layout at the container width when rows are present', () => {
            tableRows.set([row('b1')]);
            spectator.detectChanges();
            const style = spectator.component.$ptConfig().table.style as Record<string, string>;
            expect(style['table-layout']).toBe('fixed');
            expect(style['width']).toBe('100%');
            expect(style['height']).toBeUndefined();
        });

        // At 1280 px Name showed about 4 characters; Bundle ID gave it 4rem, so the total holds.
        it('keeps Name at least 9rem wide: below that width the table scrolls sideways instead', () => {
            tableRows.set([row('b1')]);
            spectator.detectChanges();
            const style = spectator.component.$ptConfig().table.style as Record<string, string>;
            // 68rem of fixed columns, 9rem for Name, and the actions column (just the kebab).
            expect(style['min-width']).toBe('calc(68rem + 9rem + 3rem)');

            tableRows.set([{ ...row('n1'), isNew: true, rowStatus: NEW_BUNDLE_STATUS }]);
            spectator.detectChanges();
            const withNew = spectator.component.$ptConfig().table.style as Record<string, string>;
            expect(withNew['min-width']).toBe('calc(68rem + 9rem + 9.5rem)');
        });

        it('fills the container when the rows list is empty', () => {
            tableRows.set([]);
            spectator.detectChanges();
            const style = spectator.component.$ptConfig().table.style as Record<string, string>;
            expect(style.width).toBe('100%');
            expect(style.height).toBe('100%');
        });
    });
});
