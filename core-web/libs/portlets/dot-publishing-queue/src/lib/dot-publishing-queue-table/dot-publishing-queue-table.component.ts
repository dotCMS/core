import { DatePipe } from '@angular/common';
import { Component, computed, inject, signal, viewChild } from '@angular/core';

import { ConfirmationService, MenuItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { ContextMenu, ContextMenuModule } from 'primeng/contextmenu';
import { Menu, MenuModule } from 'primeng/menu';
import { SkeletonModule } from 'primeng/skeleton';
import { TableLazyLoadEvent, TableModule } from 'primeng/table';
import { TooltipModule } from 'primeng/tooltip';

/* eslint-disable @nx/enforce-module-boundaries */
// `DotDownloadBundleDialogService` lives in apps/dotcms-ui (not yet promoted to a
// shared lib). Tracked alongside the v1 consolidation work (#36048).

import { DotGlobalMessageService, DotMessageService } from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import { ComponentStatus, PublishAuditStatus } from '@dotcms/dotcms-models';
import {
    DotClipboardUtil,
    DotEmptyContainerComponent,
    DotMessagePipe,
    DotRelativeDatePipe,
    PrincipalConfiguration
} from '@dotcms/ui';
import { DotDownloadBundleDialogService } from '@services/dot-download-bundle-dialog/dot-download-bundle-dialog.service';

import { DotPublishingPushedByComponent } from '../components/dot-publishing-pushed-by/dot-publishing-pushed-by.component';
import { DotPublishingStatusChipComponent } from '../components/dot-publishing-status-chip/dot-publishing-status-chip.component';
import { MENU_ITEM_DANGER_CLASS } from '../dot-publishing-queue.constants';
import { PublishingQueueRow } from '../dot-publishing-queue.models';
import { DotPublishingQueueStore } from '../store/dot-publishing-queue.store';
import { isDangerMenuItem } from '../util/menu-item.util';

/** Standard dotCMS bundle ids are 26-char ULIDs. Some are longer (custom
 * import/sync paths). Cap the visible length so the column doesn't stretch;
 * the full id stays accessible via the `title` tooltip + the copy button. */
const BUNDLE_ID_DISPLAY_MAX = 32;

/** Sum of the `<th>` widths in the template other than Name and the actions column: select 3,
 * Bundle ID 10, Filter 8, Pushed by 9, Items 5, Date Entered 12, Last Update 12, Status 9.
 * Change it with them. Kept small enough that at 1280 px, with a New row's actions on screen,
 * Name still gets its minimum and nothing scrolls under the pinned actions column. */
const FIXED_COLUMNS_WIDTH = '68rem';

/** Narrowest the Bundle Name column gets before the table scrolls sideways: about 15 characters,
 * with the whole name in a tooltip. */
const NAME_MIN_WIDTH = '9rem';

const FAILURE_STATUSES = new Set<PublishAuditStatus>([
    PublishAuditStatus.FAILED_TO_SEND_TO_ALL_GROUPS,
    PublishAuditStatus.FAILED_TO_SEND_TO_SOME_GROUPS,
    PublishAuditStatus.FAILED_TO_BUNDLE,
    PublishAuditStatus.FAILED_TO_SENT,
    PublishAuditStatus.FAILED_TO_PUBLISH,
    PublishAuditStatus.FAILED_INTEGRITY_CHECK,
    PublishAuditStatus.INVALID_TOKEN,
    PublishAuditStatus.LICENSE_REQUIRED
]);

const ACTIVE_STATUSES = new Set<PublishAuditStatus>([
    PublishAuditStatus.BUNDLE_REQUESTED,
    PublishAuditStatus.WAITING_FOR_PUBLISHING,
    PublishAuditStatus.BUNDLING,
    PublishAuditStatus.SENDING_TO_ENDPOINTS,
    PublishAuditStatus.PUBLISHING_BUNDLE,
    PublishAuditStatus.RECEIVED_BUNDLE
]);

@Component({
    selector: 'dot-publishing-queue-table',
    imports: [
        DatePipe,
        ButtonModule,
        ConfirmDialogModule,
        ContextMenuModule,
        MenuModule,
        SkeletonModule,
        TableModule,
        TooltipModule,
        DotEmptyContainerComponent,
        DotMessagePipe,
        DotPublishingStatusChipComponent,
        DotPublishingPushedByComponent,
        DotRelativeDatePipe
    ],
    providers: [ConfirmationService, DotClipboardUtil],
    templateUrl: './dot-publishing-queue-table.component.html',
    host: { class: 'flex flex-col h-full min-h-0 flex-1' }
})
export class DotPublishingQueueTableComponent {
    protected readonly store = inject(DotPublishingQueueStore);

    /** The rows are loading and none are on screen yet. */
    protected readonly $bundlesLoading = computed(
        () => this.store.bundlesStatus() === ComponentStatus.LOADING
    );
    readonly #dotMessageService = inject(DotMessageService);
    readonly #confirmationService = inject(ConfirmationService);
    readonly #clipboard = inject(DotClipboardUtil);
    readonly #globalMessage = inject(DotGlobalMessageService);
    readonly #dotPushPublishDialogService = inject(DotPushPublishDialogService);
    readonly #dotDownloadBundleDialogService = inject(DotDownloadBundleDialogService);

    readonly $first = computed(() => (this.store.bundlesPage() - 1) * this.store.rowsPerPage());

    /**
     * What the paginator counts. It pages sent bundles only, so with nothing but New rows listed
     * it would count 0 and show "Page 0" with Rows per page disabled. Counting one then shows
     * Page 1 with no further page, as New rows are never paged (FR-006).
     */
    readonly $totalRecords = computed(() => {
        const total = this.store.bundlesTotal();

        return total === 0 && this.store.tableRows().length > 0 ? 1 : total;
    });

    /** Page-size dropdown options. Mirrors `dot-folder-list-view` (content-drive)
     * for visual consistency across the admin UI. The store seeds at 20 too. */
    readonly rowsPerPageOptions = [20, 40, 60];

    /**
     * Format of Date Entered and Last Update. No seconds: a date cell does not wrap, so its text is
     * the narrowest that column can get, and the seconds made the table wider than the portlet at
     * 1280 px, which put the dates under the actions column pinned to the right (FR-010).
     */
    protected readonly dateFormat = 'MMM d, y, h:mm a';
    protected readonly isDangerMenuItem = isDangerMenuItem;

    /** Pass-through config:
     * - `table-layout: fixed` with `width: 100%`, so each `<th style="width:…">` is honored
     *   exactly and the Bundle Name column, the only one without a width, takes whatever is left.
     *   With `width: auto` the browser treats the widths as preferences and sizes columns by their
     *   content, so long ids and names made the table wider than the portlet and the actions
     *   column pinned to the right covered the dates and the status (FR-010).
     * - A `min-width` of the fixed columns plus `NAME_MIN_WIDTH` and the actions column: on a
     *   narrow portlet the table scrolls sideways instead of squeezing Name to nothing.
     * - When empty/loading: also fill the height, so the empty placeholder/skeleton takes the
     *   full area. */
    readonly $ptConfig = computed(() => ({
        pcPaginator: {
            current: { 'data-testid': 'pq-paginator-current' },
            next: { 'data-testid': 'pq-paginator-next' },
            pcRowPerPageDropdown: { root: { 'data-testid': 'pq-paginator-rows' } }
        },
        table: {
            style: {
                'table-layout': 'fixed' as const,
                width: '100%',
                'min-width': `calc(${FIXED_COLUMNS_WIDTH} + ${NAME_MIN_WIDTH} + ${this.$actionsColumnWidth()})`,
                ...(this.store.tableRows().length === 0 ? { height: '100%' } : {})
            }
        }
    }));

    readonly bundlesEmpty: PrincipalConfiguration = {
        icon: 'inbox',
        iconStyle: 'material-symbols-rounded',
        title: this.#dotMessageService.get('publishing-queue.empty.bundles.title'),
        subtitle: this.#dotMessageService.get('publishing-queue.empty.bundles.subtitle')
    };

    /** Wide enough for the "Set up" button only while a New row is on screen;
     * otherwise just the kebab, so the other columns keep their room. */
    readonly $actionsColumnWidth = computed(() =>
        this.store.tableRows().some((row) => row.isNew) ? '9.5rem' : '3rem'
    );

    /**
     * Minimum width of the actions cell contents while a New row is on screen.
     *
     * The `<th>` width alone doesn't hold: `$ptConfig` gives the table
     * `width: auto`, which makes the browser ignore `table-layout: fixed` and
     * treat column widths as preferences, so a table wider than the portlet
     * squeezes every column to fit. A cell's content min-width is the one thing
     * that squeezing has to respect. The `<th>` width is this plus the cell padding.
     */
    readonly $actionsContentMinWidth = computed(() =>
        this.store.tableRows().some((row) => row.isNew) ? '7.5rem' : null
    );

    readonly $selectedRows = computed(() => {
        const selectedIds = new Set(this.store.bundlesSelectedIds());
        return this.store.tableRows().filter((row) => selectedIds.has(row.bundleId));
    });

    /** Per-row builder. Kept as a pure arrow so the spec can call it directly
     * to verify the items' shape. The template never calls this — it calls
     * `kebabFor(row)` which returns a memoized reference (see below). */
    readonly bundlesKebabFor = (row: PublishingQueueRow): MenuItem[] => {
        // A New bundle has no audit entry, so there are no details to show and
        // nothing to retry; sending it goes through the "Set up" button.
        if (row.isNew) {
            return [
                {
                    label: this.#dotMessageService.get('publishing-queue.kebab.generate-download'),
                    command: () => this.#dotDownloadBundleDialogService.open(row.bundleId)
                },
                { separator: true },
                {
                    label: this.#dotMessageService.get('publishing-queue.history.kebab.delete'),
                    styleClass: MENU_ITEM_DANGER_CLASS,
                    command: () => this.#confirmRemove(row)
                }
            ];
        }

        const items: MenuItem[] = [
            {
                label: this.#dotMessageService.get('publishing-queue.history.kebab.view-details'),
                command: () => this.store.openDetail(row.bundleId)
            },
            {
                label: this.#dotMessageService.get('publishing-queue.history.kebab.view-contents'),
                command: () => this.store.openAssetList(row.bundleId)
            }
        ];

        if (row.status && ACTIVE_STATUSES.has(row.status)) {
            items.push({
                label: this.#dotMessageService.get('publishing-queue.kebab.configure-send'),
                command: () => this.#openPushPublish(row)
            });
        }

        if (row.status && FAILURE_STATUSES.has(row.status)) {
            items.push({
                label: this.#dotMessageService.get('publishing-queue.retry-send'),
                command: () => this.store.retryBundles({ bundleIds: [row.bundleId] })
            });
        }

        items.push({
            label: this.#dotMessageService.get('publishing-queue.kebab.generate-download'),
            command: () => this.#dotDownloadBundleDialogService.open(row.bundleId)
        });

        items.push({ separator: true });
        items.push({
            label: this.#dotMessageService.get('publishing-queue.history.kebab.delete'),
            styleClass: MENU_ITEM_DANGER_CLASS,
            command: () => this.#confirmRemove(row)
        });

        return items;
    };

    /** Memoizes the kebab items per row so `<p-menu [model]="…">` keeps the same
     * array reference across CD cycles. Without this, PrimeNG re-processes the
     * items on every CD and the menu thrashes — the first click only closes the
     * menu instead of firing the item's `command`, forcing the user to click
     * twice. */
    readonly #kebabMenus = computed(() => {
        const map = new Map<string, MenuItem[]>();
        for (const row of this.store.tableRows()) {
            map.set(row.bundleId, this.bundlesKebabFor(row));
        }
        return map;
    });

    kebabFor(row: PublishingQueueRow): MenuItem[] {
        return this.#kebabMenus().get(row.bundleId) ?? [];
    }

    /** Right-click context menu reuses the same kebab items, scoped to whichever
     * row was right-clicked. One shared `<p-contextMenu>` instead of one per row
     * keeps the DOM small even with hundreds of rows. */
    readonly $contextMenu = viewChild<ContextMenu>('rowContextMenu');
    readonly $contextMenuRow = signal<PublishingQueueRow | null>(null);
    readonly $contextMenuItems = computed<MenuItem[]>(() => {
        const row = this.$contextMenuRow();
        return row ? this.kebabFor(row) : [];
    });

    /** The row kebab currently open, if any. Each row owns its own popup `<p-menu>`
     * and the kebab cell stops click propagation (so it doesn't open the row), which
     * also keeps PrimeNG's outside-click listener from closing the previous popup —
     * so the component closes it itself to keep a single row menu on screen. */
    #openKebab: Menu | null = null;

    /**
     * Opens or closes a row's kebab menu, first closing any other row menu or the
     * right-click context menu so only one menu is ever visible.
     *
     * @param menu  the row's popup menu
     * @param event the click that triggered it, used to anchor the popup
     */
    onKebabToggle(menu: Menu, event: Event): void {
        if (this.#openKebab && this.#openKebab !== menu) {
            this.#openKebab.hide();
        }

        this.$contextMenu()?.hide();
        menu.toggle(event);
        this.#openKebab = menu.visible ? menu : null;
    }

    /**
     * Forgets a row's kebab once PrimeNG closes it (outside click, item command, Escape).
     *
     * @param menu the row's popup menu that just closed
     */
    onKebabHide(menu: Menu): void {
        if (this.#openKebab === menu) {
            this.#openKebab = null;
        }
    }

    /**
     * Shows the shared right-click menu for `row`, closing any open row kebab first.
     *
     * @param event the `contextmenu` event, prevented so the browser menu doesn't show
     * @param row   the row that was right-clicked
     */
    onRowContextMenu(event: MouseEvent, row: PublishingQueueRow): void {
        event.preventDefault();
        this.#openKebab?.hide();
        this.#openKebab = null;
        this.$contextMenuRow.set(row);
        this.$contextMenu()?.show(event);
    }

    onLazyLoad(event: TableLazyLoadEvent): void {
        const rows = (event.rows as number) ?? this.store.rowsPerPage();
        const first = (event.first as number) ?? 0;
        const page = Math.floor(first / rows) + 1;

        // Persist a rows-per-page change BEFORE the page change so the next
        // fetch goes out with the new size. The store's effect debounces both
        // patches into a single `loadBundles` call.
        //
        // Sort handling is intentionally NOT translated from this lazy-load
        // event: the sortable header buttons dispatch `cycleBundlesSort` on the
        // store directly (see the template's header cells), which drives the
        // `bundlesSort` / `bundlesSortDirection` state and its refetch effect.
        // The p-table lazy-load event doesn't carry that state, so relying on
        // its `sortField` here would double-fire the load.
        if (rows !== this.store.rowsPerPage()) {
            this.store.setRowsPerPage(rows);
        } else if (page !== this.store.bundlesPage()) {
            this.store.setBundlesPage(page);
        }
    }

    onSelectionChange(rows: PublishingQueueRow[]): void {
        this.store.setBundlesSelection(rows.map((r) => r.bundleId));
    }

    /**
     * Opens a row's items: the Set Up dialog for a New row (it lists and edits
     * the items), the asset list dialog for any other row.
     *
     * @param row the row whose "N items" link was clicked
     */
    onItemsClick(row: PublishingQueueRow): void {
        if (row.isNew) {
            this.store.openSetup(row.bundleId);
            return;
        }

        this.store.openAssetList(row.bundleId);
    }

    /** A New row opens its Set Up dialog; any other row opens the bundle details. */
    onRowClick(row: PublishingQueueRow): void {
        if (row.isNew) {
            this.store.openSetup(row.bundleId);
            return;
        }

        this.store.openDetail(row.bundleId);
    }

    /** Inline copy-to-clipboard for the Bundle Id column. Same approach used in
     * `dot-es-search-page`: a `<p-button>` + `DotClipboardUtil` + global error
     * toast. Lighter than wrapping `<dot-copy-button>` for the row hover-only,
     * compact icon-only style we want here. */
    async copyToClipboard(value: string): Promise<void> {
        const ok = await this.#clipboard.copy(value);
        if (!ok) {
            this.#globalMessage.error();
        }
    }

    /** "1 item" / "20 items" for the Items column link. Reuses the asset-list
     * dialog's count keys so the link and the dialog it opens word the same
     * number identically. */
    itemsLabel(count: number): string {
        return this.#dotMessageService.get(
            count === 1
                ? 'publishing-queue.asset-list.items-count.singular'
                : 'publishing-queue.asset-list.items-count.plural',
            String(count)
        );
    }

    truncateBundleId(bundleId: string): string {
        if (!bundleId || bundleId.length <= BUNDLE_ID_DISPLAY_MAX) {
            return bundleId;
        }
        return `${bundleId.slice(0, BUNDLE_ID_DISPLAY_MAX)}…`;
    }

    /**
     * Opens the project-wide push publish dialog (the same one used by templates,
     * containers, content types, pages, content). Triggered via the global singleton
     * service — the dialog itself is mounted once in `main-legacy.component.html`.
     * `isBundle: true` routes the submit to the bundle endpoint instead of asset.
     */
    #openPushPublish(row: PublishingQueueRow): void {
        this.#dotPushPublishDialogService.open({
            assetIdentifier: row.bundleId,
            title: row.bundleName || row.bundleId,
            isBundle: true
        });
    }

    #confirmRemove(row: PublishingQueueRow): void {
        this.#confirmationService.confirm({
            header: this.#dotMessageService.get('publishing-queue.delete.confirm.header'),
            message: this.#dotMessageService.get(
                'publishing-queue.delete.confirm.message',
                row.bundleName || row.bundleId
            ),
            acceptLabel: this.#dotMessageService.get('publishing-queue.history.kebab.delete'),
            rejectLabel: this.#dotMessageService.get('publishing-queue.cancel'),
            acceptButtonStyleClass: 'p-button-primary',
            rejectButtonStyleClass: 'p-button-text',
            defaultFocus: 'reject',
            closable: true,
            closeOnEscape: true,
            accept: () => this.store.deleteBundle(row.bundleId)
        });
    }
}
