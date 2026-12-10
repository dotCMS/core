import { patchState, signalState } from '@ngrx/signals';

import { DatePipe, NgTemplateOutlet } from '@angular/common';
import {
    afterEveryRender,
    afterNextRender,
    AfterViewInit,
    ChangeDetectionStrategy,
    Component,
    computed,
    contentChild,
    effect,
    ElementRef,
    inject,
    Injector,
    input,
    linkedSignal,
    NgZone,
    OnDestroy,
    OnInit,
    output,
    Renderer2,
    signal,
    TemplateRef,
    untracked,
    viewChild
} from '@angular/core';

import { LazyLoadEvent, SortEvent } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { Paginator, PaginatorModule, PaginatorState } from 'primeng/paginator';
import { SkeletonModule } from 'primeng/skeleton';
import { Table, TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TooltipModule } from 'primeng/tooltip';

import { take } from 'rxjs/operators';

import { DotLanguagesService } from '@dotcms/data-access';
import {
    ContextMenuData,
    DotContentDriveBrowseItem,
    DotContentDriveItem,
    DotContentDrivePaginateEvent,
    DotLanguage,
    isActionableBrowseItem
} from '@dotcms/dotcms-models';

import {
    DOT_DRAG_ITEM,
    DotFolderListViewFixedColumn,
    HEADER_COLUMNS,
    rescaleToWidthBudget
} from './constants';
import { columnCountFromTops, GRID_MOVE_KEYS, nextGridIndex } from './grid-navigation';
import {
    DOT_FOLDER_LIST_VIEW_COLUMN_TYPE,
    DOT_FOLDER_LIST_VIEW_LAYOUT,
    DotFolderListViewCardContext,
    DotFolderListViewColumn,
    DotFolderListViewColumnField,
    DotFolderListViewLayout,
    DotFolderListViewSelectionMode
} from './models';

import { DotMessagePipe } from '../../dot-message/dot-message.pipe';
import {
    DotLocaleTagFormat,
    DotLocaleTagPipe
} from '../../pipes/dot-locale-tag/dot-locale-tag.pipe';
import { DotRelativeDatePipe } from '../../pipes/dot-relative-date/dot-relative-date.pipe';
import { DotContentThumbnailComponent } from '../dot-content-thumbnail/dot-content-thumbnail.component';
import { DotContentletStatusBadgeComponent } from '../dot-contentlet-status-badge/dot-contentlet-status-badge.component';
import { SYSTEM_HOST_ID } from '../dot-folder-tree/constants';

/**
 * Canonical position of the "type" column. Extra columns follow it, in the header and in the body
 * alike — read from the constant rather than hardcoded so the two cannot drift.
 */
/**
 * Marks a row the table considers selectable. Set by PrimeNG's selectable-row directive, and the only
 * reliable way to enumerate rendered rows in the order the keyboard walks them.
 *
 * ⚠️ PrimeNG sets this **statically** (`'attr.data-p-selectable-row': 'true'`), with no reference to
 * `pSelectableRowDisabled`, so it matches disabled rows as well as enabled ones. Harmless while
 * disabling is all-or-nothing, because the roving tab-stop write has its own `interactive` check. The
 * day per-row unselectable state arrives, this selector will hand a disabled row a `tabIndex` of 0
 * and include it in the arrow walk, and `interactive` cannot help because it is a whole-listing flag.
 * Filtering on a `:not(...)` selector will not work either — PrimeNG emits no disabled attribute — so
 * whoever adds per-row disabling has to reflect it themselves.
 */
const SELECTABLE_ROW_SELECTOR = '[data-p-selectable-row="true"]';

/**
 * Why focus landed on a row, which decides what the focus handler does with the selection anchor.
 *
 * - `anchor`   — ordinary movement or a plain click: the anchor follows focus.
 * - `range`    — a Shift-modified arrow: the anchor stays put and the range is built here, because
 *                the table owns the arrow handler and this component has nowhere else to hook it.
 * - `preserve` — a Shift-click: the anchor stays put but the range is left to the click handler,
 *                which has the clicked row's index directly.
 */
type DotRowFocusIntent = 'anchor' | 'range' | 'preserve';

/**
 * Keys that only modify another keystroke. A browser sends a keydown for these on their own, before
 * the key they modify, and that press must not be mistaken for the start of a new gesture.
 */
const MODIFIER_KEYS = new Set(['Shift', 'Control', 'Meta', 'Alt']);

const TYPE_COLUMN_ORDER =
    HEADER_COLUMNS.find((column) => column.field === 'contentType')?.order ?? Infinity;

/** The smallest page, and the page size when the caller does not set one. */
const MIN_ROWS_PER_PAGE = 20;

/** The grid layout's cards, in reading order. */
const CARD_SELECTOR = '[data-testid="grid-card"]';

/** Gives each listing's cards ids no other listing on the page can share. */
let nextListingId = 0;

@Component({
    selector: 'dot-folder-list-view',
    imports: [
        ButtonModule,
        TagModule,
        DotContentletStatusBadgeComponent,
        DotContentThumbnailComponent,
        DotMessagePipe,
        DotRelativeDatePipe,
        PaginatorModule,
        SkeletonModule,
        TableModule,
        TooltipModule,
        DotLocaleTagPipe,
        NgTemplateOutlet,
        DatePipe
    ],
    templateUrl: './dot-folder-list-view.component.html',
    styleUrls: ['./dot-folder-list-view.component.scss'],
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'w-full h-full min-h-0 block' }
})
export class DotFolderListViewComponent implements OnInit, AfterViewInit, OnDestroy {
    private readonly renderer = inject(Renderer2);
    // Typed at the injection point rather than cast at each use. `inject(ElementRef)` alone infers
    // `ElementRef<any>`, which is what forced a cast on the host element below. PrimeNG's `Table.el`
    // still needs one — that type is not ours to fix.
    readonly #hostElement = inject<ElementRef<HTMLElement>>(ElementRef);
    readonly #zone = inject(NgZone);
    readonly #injector = inject(Injector);
    private readonly dotLanguagesService = inject(DotLanguagesService);

    dataTable = viewChild<Table>('dataTable');

    /**
     * Rows per page. Unbound, the listing pages by {@link MIN_ROWS_PER_PAGE} as it always has.
     *
     * Content Drive binds its stored page size here: switching layout rebuilds the table (#37930),
     * and the rebuilt table must show the page size the user picked, not the default. Changing it
     * in the paginator still reports through `paginate`, as before.
     *
     * @alias rows
     */
    $rows = input<number>(MIN_ROWS_PER_PAGE, { alias: 'rows' });

    /**
     * How the listing is drawn: `table` (the default, rows and columns) or `grid` (one card per
     * item, drawn by the caller's `<ng-template #card>`; see {@link DotFolderListViewCardContext}).
     *
     * Both layouts share one selection, one anchor and tab stop, one page lock, one drag and drop,
     * so switching keeps the user's place. The grid is opt-in: only Content Drive sets it (#37930).
     *
     * @alias layout
     */
    $layout = input<DotFolderListViewLayout>(DOT_FOLDER_LIST_VIEW_LAYOUT.TABLE, {
        alias: 'layout'
    });

    /**
     * The column the results are sorted by, as the caller holds it. Shown by the table's sort
     * indicator; seeded only for a lazy table, where the server sorts.
     *
     * Bound so a table rebuilt by a layout switch shows the caller's sort rather than the default.
     *
     * @alias sortField
     */
    $sortField = input<string>('modDate', { alias: 'sortField' });

    /**
     * The sort direction: `1` ascending, `-1` descending.
     *
     * @alias sortOrder
     */
    $sortOrder = input<number>(-1, { alias: 'sortOrder' });

    /** The caller's card, for the grid layout. */
    protected readonly $cardTemplate =
        contentChild<TemplateRef<DotFolderListViewCardContext>>('card');

    /**
     * A signal that takes an array of DotContentDriveItem objects.
     *
     * @alias items
     */
    /**
     * Rows to render.
     *
     * Wider than {@link DotContentDriveItem} because the asset picker's browse mode can list menu
     * links. Everything the list *acts on* — the context menu, drag, drop — stays narrow: a link
     * has no workflow actions, so it is displayed and selectable but never actionable.
     */
    $items = input<DotContentDriveBrowseItem[]>([], { alias: 'items' });

    /**
     * A signal that takes the total number of items.
     *
     * @alias totalItems
     */
    $totalItems = input<number>(0, { alias: 'totalItems' });

    /**
     * A signal that takes the loading state.
     *
     * @alias loading
     */
    $loading = input<boolean>(false, { alias: 'loading' });

    /**
     * No table, only the empty state: loaded, nothing on the page, and nothing to page to. An empty
     * table's header alone can be wider than the screen (Content Drive's extra columns), and the
     * message scrolled away with it (#38379). While the server counts results anywhere, the table
     * and its paginator stay: paging is the way out of a page a delete emptied, and to matches a
     * search found beyond its scan budget.
     */
    protected readonly $showEmptyStateOnly = computed(
        () => !this.$loading() && !this.$items().length && this.$recordCount() === 0
    );

    /**
     * A signal that takes the offset.
     *
     * @alias offset
     */
    $offset = input<number>(0, { alias: 'offset' });

    /**
     * Extra, caller-provided columns appended after the fixed "type" column. Agnostic of how they
     * are sourced (Content Drive derives them from the selected content type's "Show In List" fields).
     *
     * @alias extraColumns
     */
    $extraColumns = input<DotFolderListViewColumn[]>([], { alias: 'extraColumns' });

    /**
     * How the Locale column labels each row's language. Defaults to `code` (`en-us`) so Content
     * Drive and the Asset Picker are unchanged. The Add Relationships dialog passes `nameAndCode`
     * (`English (en-us)`) so its rows read like the relationship field's own table.
     *
     * @alias localeFormat
     */
    $localeFormat = input<DotLocaleTagFormat>('code', { alias: 'localeFormat' });

    /**
     * Table selection mode. Defaults to `multiple` so Content Drive behavior is unchanged.
     * AssetPicker passes `single`.
     *
     * @alias selectionMode
     */
    $selectionMode = input<DotFolderListViewSelectionMode>('multiple', { alias: 'selectionMode' });

    /**
     * Whether rows offer per-row actions: the kebab column and the right-click menu.
     *
     * Defaults to `true` so Content Drive — where a row is something you manage (publish, move,
     * delete) — is unchanged. The AssetPicker turns it off: there a row is something you *pick*, and
     * the actions would either do nothing (nothing is listening) or take the editor out of the flow.
     * It also gates `onContextMenu`, so right-click keeps the browser's own menu instead of being
     * swallowed for a menu that never opens.
     *
     * @alias showActions
     */
    $showActions = input(true, { alias: 'showActions' });

    /**
     * Whether clicking a row's title or thumbnail **opens** the item rather than selecting the row.
     *
     * Defaults to `true` for Content Drive, where the title is a distinct affordance: it navigates
     * to the editor, so it swallows the click to keep the row from being selected underneath.
     *
     * The AssetPicker turns it off. There is nothing to open there — a row exists to be picked — so
     * swallowing the click left the row selectable only through its padding, with the radio out of
     * step with what the store had already recorded. With this off the click bubbles to
     * `pSelectableRow` and the whole row selects. Travels with {@link $showActions}: together they
     * are what separates a picker from a manager.
     *
     * @alias titleOpensItem
     */
    $titleOpensItem = input(true, { alias: 'titleOpensItem' });

    /**
     * Whether a long name or "Edited By" value wraps to a second line before it is clipped, instead
     * of being clipped at one.
     *
     * Off by default: Content Drive sizes its columns for the portlet's width, where one line holds.
     * The AssetPicker turns it on — its table sits in one panel of a dialog, so the same percentages
     * left only a few characters of a name ("demo-dra…"). Two lines stay inside the height the
     * thumbnail already gives the row, so wrapping does not make rows taller.
     *
     * @alias wrapLabels
     */
    $wrapLabels = input(false, { alias: 'wrapLabels' });

    /**
     * An output that emits the selected items.
     *
     * @alias selectionChange
     */
    selectionChange = output<DotContentDriveBrowseItem[]>();

    /**
     * An output that emits the pagination event.
     *
     * @alias paginate
     */
    paginate = output<DotContentDrivePaginateEvent>();

    /**
     * An output that emits the sort event.
     *
     * @alias sort
     */
    sort = output<SortEvent>();

    /**
     * An output that emits the right click event.
     *
     * @alias rightClick
     */
    rightClick = output<ContextMenuData>();

    /**
     * An output that emits the double click event.
     *
     * @alias doubleClick
     */
    doubleClick = output<DotContentDriveBrowseItem>();

    /**
     * An output that emits the drag start event.
     *
     * @alias dragStart
     */
    dragStart = output<DotContentDriveItem[]>();

    /**
     * An output that emits the drag end event.
     *
     * @alias dragEnd
     */
    dragEnd = output<void>();

    /**
     * An output that emits the drop event, carrying the target value.
     *
     * @alias drop
     */
    drop = output<DotContentDriveItem>();

    /**
     * An output that emits the scroll event.
     *
     * @alias scroll
     */
    scroll = output<Event>();

    /**
     * Field that identifies a row. Language variants of one contentlet share an `identifier` and
     * differ only by `inode`, so a caller listing variants separately must key on `inode`.
     *
     * @type {InputSignal<string>}
     * @alias dataKey
     */
    $dataKey = input<string>('identifier', { alias: 'dataKey' });

    /**
     * Where the rows come from. `true` (default) pages server-side: the table holds one page and
     * emits `paginate` for the next. `false` pages a list the caller already holds in full.
     *
     * @type {InputSignal<boolean>}
     * @alias lazy
     */
    $lazy = input<boolean>(true, { alias: 'lazy' });

    /**
     * Which of the fixed columns to render, by field. Empty (the default) renders them all.
     *
     * The full set assumes the portlet's width; in a dialog it overflows and squeezes the title to
     * an ellipsis. Caller-provided `extraColumns` are unaffected — those were asked for explicitly.
     *
     * @type {InputSignal<string[]>}
     * @alias visibleColumns
     */
    $visibleColumns = input<DotFolderListViewColumnField[]>([], { alias: 'visibleColumns' });

    /**
     * Freezes the selection while the caller is acting on it. Distinct from `loading`, which is
     * about rows arriving: this stops the picked set changing mid-flight and desyncing from what
     * was submitted.
     *
     * @type {InputSignal<boolean>}
     * @alias disabled
     */
    $disabled = input<boolean>(false, { alias: 'disabled' });

    /**
     * Inodes whose lock is held by somebody other than the current user, marked so a bulk action
     * that may be refused on them is visible before firing. The caller decides — the judgement needs
     * the user's admin role, which this table has no business knowing.
     *
     * @type {InputSignal<string[]>}
     * @alias lockedByOthers
     */
    $lockedByOthers = input<string[]>([], { alias: 'lockedByOthers' });

    /**
     * Strips the row affordances that assume a browsing grid — drag, context menu, open-on-click and
     * the kebab. Checkboxes stay. Used when the table is a confirmation list inside a dialog.
     *
     * @type {InputSignal<boolean>}
     * @alias readOnly
     */
    $readOnly = input<boolean>(false, { alias: 'readOnly' });

    /** Flagged inodes as a set — one lookup per row instead of a scan. */
    protected readonly $lockedByOthersSet = computed(() => new Set(this.$lockedByOthers()));

    /**
     * Rows the caller will not accept, by `dataKey`. Rendered greyed out with their control
     * disabled, exactly as `disabled` renders the whole table.
     *
     * The row is still **listed**: it exists, and hiding it would leave the user hunting for
     * content they can see elsewhere. What it must not do is look pickable. Without this the
     * control still toggles on click while the caller silently drops the pick — the user sees a
     * selected row, confirms, and gets nothing back, with nothing on screen explaining why.
     *
     * Why the caller decides: the reason a row is refused is never the table's to know. For the
     * relationship picker it is a child already claimed by another parent through a one-to-one or
     * one-to-many relationship, which takes a query over every parent of the type to determine.
     *
     * @type {InputSignal<string[]>}
     * @alias unselectable
     */
    $unselectable = input<string[]>([], { alias: 'unselectable' });

    /**
     * Why each refused row is refused, keyed like `unselectable`. Optional: a refused row with no
     * entry shows no reason.
     *
     * Shown as the row's tooltip and read out with the row. A greyed-out row with nothing saying
     * why reads as a fault, and only the caller knows the reason — for the relationship picker,
     * which other item already holds the child.
     *
     * @type {InputSignal<Record<string, string>>}
     * @alias unselectableReasons
     */
    $unselectableReasons = input<Record<string, string>>({}, { alias: 'unselectableReasons' });

    /** Refused keys as a set — one lookup per row instead of a scan. */
    protected readonly $unselectableSet = computed(() => new Set(this.$unselectable()));

    /**
     * Inodes an operation is currently running on.
     *
     * The listing's own `loading` state means "the whole listing is being fetched"; this is the
     * narrower statement, that *these rows* are busy. Keyed by **inode**, not identifier, because a
     * multi-language view legitimately shows one identifier on several rows and marking by
     * identifier would mark siblings nothing is happening to.
     *
     * @type {InputSignal<string[]>}
     * @alias busyRows
     */
    readonly $busyRows = input<string[]>([], { alias: 'busyRows' });

    /** Busy inodes as a set — one lookup per row instead of a scan. */
    protected readonly $busyRowsSet = computed(() => new Set(this.$busyRows()));

    /**
     * Caller-owned checked set — makes the table **controlled**: it renders this and only reports
     * changes through `selectionChange`, never applying them itself. Omit for the uncontrolled
     * table, which keeps its own set and clears it whenever `items` changes.
     *
     * @type {InputSignal<DotContentDriveItem | DotContentDriveItem[] | null | undefined>}
     * @alias selection
     */
    $selection = input<DotContentDriveBrowseItem | DotContentDriveBrowseItem[] | null | undefined>(
        undefined,
        {
            alias: 'selection'
        }
    );

    /** Checked set while uncontrolled. Ignored as long as `selection` is provided. */
    readonly #internalSelection = signal<DotContentDriveBrowseItem[]>([]);

    /**
     * Bumped on every selection change the table reports. Exists so the sync effect below re-runs
     * after a click whose outcome the parent declines — where the effective selection is unchanged
     * and a value-based dependency alone would never fire.
     */
    readonly #selectionRevision = signal(0);

    /**
     * The effective selection — the caller's set when one is provided, otherwise our own.
     *
     * PrimeNG binds an array in `multiple` mode and a single row (or `null`) in `single` mode.
     * The controlled input is normalized to an array internally and projected back into whichever
     * shape the current mode expects.
     *
     * @alias selectedItems
     */
    get selectedItems(): DotContentDriveBrowseItem | DotContentDriveBrowseItem[] | null {
        const items =
            this.$selection() !== undefined
                ? this.#asSelectedArray(this.$selection())
                : this.#internalSelection();

        return this.$selectionMode() === 'multiple' ? items : (items[0] ?? null);
    }

    set selectedItems(selection: DotContentDriveBrowseItem | DotContentDriveBrowseItem[] | null) {
        this.#internalSelection.set(this.#asSelectedArray(selection));
    }

    readonly MIN_ROWS_PER_PAGE = MIN_ROWS_PER_PAGE;
    protected readonly rowsPerPageOptions = [MIN_ROWS_PER_PAGE, 40, 60];

    /**
     * Extra columns after de-duplication by `field` key: drops any that collide with a fixed column
     * (e.g. a "title" field) or repeat another extra. Header, body and colspan all consume this so
     * they never drift. De-dupe is by field key, not label.
     */
    protected readonly $safeExtraColumns = computed<DotFolderListViewColumn[]>(() => {
        // Widened to `string` deliberately: the fixed fields are a closed union, but the extras
        // this de-dupes against are caller-provided and can carry any field name.
        const seen = new Set<string>(HEADER_COLUMNS.map((column) => column.field));

        return this.$extraColumns().filter((column) => {
            if (seen.has(column.field)) {
                return false;
            }
            seen.add(column.field);

            return true;
        });
    });

    /** Character-count clamps for content-based (text/number) column widths, in `ch`. */
    private readonly EXTRA_COL_MIN_CH = 8;
    private readonly EXTRA_COL_MAX_CH = 32;

    private readonly EXTRA_COL_PAD_CH = 3;
    /**
     * Room a header needs for its sort indicator, on top of its label.
     *
     * Measured in the rendered portlet: the icon plus the space before it is ~23px against a `1ch` of
     * 8.67px in the header font, so 3 covers it. Without it, the estimate for a header like "Bool
     * Radio" landed at 112.7px against a 113px need, short by a hair, which is all it takes to spill
     * into the next header since nothing clips it.
     *
     * Reserved only when the icon is actually drawn. The template gates it on
     * `sortable && !readOnly`, so keying this off `sortable` alone reserved width nothing rendered
     * into whenever a read-only table carried extra columns.
     */
    private readonly EXTRA_COL_SORT_ICON_CH = 3;
    /** Column types exposed to the template's `@switch`, so cases aren't magic strings. */
    protected readonly COLUMN_TYPE = DOT_FOLDER_LIST_VIEW_COLUMN_TYPE;

    /**
     * Whether the row is an asset shared across every site, i.e. one living on SYSTEM_HOST.
     *
     * The "Show Shared Assets" filter is seeded on, so shared assets are mixed into every folder
     * listing by default and are otherwise indistinguishable from the site's own content.
     *
     * `'host' in item` is the narrowing check, not a stylistic choice: a row is a contentlet or a
     * folder, and only the contentlet carries `host` (a folder has `hostId`), so the guard both
     * satisfies the union and excludes folders in one step.
     *
     * @param item The row to test.
     * @return {*} {boolean} `true` when the row lives on SYSTEM_HOST.
     */
    protected isSharedAsset(item: DotContentDriveBrowseItem): boolean {
        return 'host' in item && item.host === SYSTEM_HOST_ID;
    }

    /**
     * Fixed floor per non-text column type (predictable, so no measuring needed), counted in `ch`:
     * the same unit the header estimate below uses, so the two can be compared exactly.
     *
     * They were authored in `rem` and are converted here, which is the fix for the reported bug. A
     * `rem` floor and a `ch` estimate cannot be compared without knowing both the root font size and
     * the header font's advance width, and the conversion that did it (2 `ch` per `rem`) assumed a
     * 16px root while dotCMS sets 14px. That scored a 7rem boolean column as 14ch when it is really
     * 11.3ch, so the floor kept beating headers that did not fit inside it. One unit removes the
     * conversion, and with it that whole class of error.
     *
     * The counts hold the widths the `rem` values rendered at (14px root, `1ch` of 8.67px in the
     * header font) to within a few px: 19ch for 12rem, 26ch for 16rem, 15ch for 9rem, 11ch for 7rem.
     */
    private readonly EXTRA_COL_TYPE_CH: Partial<Record<DotFolderListViewColumn['type'], number>> = {
        [DOT_FOLDER_LIST_VIEW_COLUMN_TYPE.DATE]: 19,
        [DOT_FOLDER_LIST_VIEW_COLUMN_TYPE.DATETIME]: 26,
        [DOT_FOLDER_LIST_VIEW_COLUMN_TYPE.TIME]: 15,
        [DOT_FOLDER_LIST_VIEW_COLUMN_TYPE.BOOLEAN]: 11,
        // Fixed thumbnail column, wider than the 4.5rem thumbnail box and never measured from
        // content. A sortable header gets its own room from the estimate below.
        [DOT_FOLDER_LIST_VIEW_COLUMN_TYPE.IMAGE]: 15
    };

    /**
     * De-duplicated extra columns with a resolved width. The table sizes them itself so consumers
     * only pass field/header/type: an explicit `width` wins; otherwise text/number columns size to
     * their content (from the current rows), and other types use a fixed per-type width.
     */
    protected readonly $sizedExtraColumns = computed<DotFolderListViewColumn[]>(() => {
        const items = this.$items();
        // Read unconditionally so this stays a dependency even when no extra column is sortable, and
        // resolved here rather than inside the resolver so the width is derived from what the header
        // actually renders: the template draws a sort icon only for `sortable && !readOnly`.
        const readOnly = this.$readOnly();

        return this.$safeExtraColumns().map((column) => ({
            ...column,
            width: this.#resolveExtraColumnWidth(column, items, !!column.sortable && !readOnly)
        }));
    });

    /**
     * Full column set the header/skeleton render: the fixed columns with the (de-duplicated, sized)
     * extra columns spliced in right after the "type" column. The body keeps its hardcoded cells and
     * renders only the extra cells generically in the same position.
     */
    /**
     * The fixed columns being rendered. Filtered off `HEADER_COLUMNS` rather than off the caller's
     * list, so display order stays the table's.
     *
     * Whatever is rendered has its percentages rescaled to the budget the full set carries; see
     * {@link rescaleToWidthBudget} for why the leftover cannot just be left unclaimed. The full set
     * with actions passes through untouched, since its percentages already add up to that total.
     */
    protected readonly $fixedColumns = computed<DotFolderListViewFixedColumn[]>(() => {
        const requested = this.$visibleColumns();
        const shown = (
            requested.length
                ? HEADER_COLUMNS.filter((column) => requested.includes(column.field))
                : HEADER_COLUMNS
        ).filter((column) => this.$showActions() || column.field !== 'actions');

        // Keyed off what is actually rendered rather than off whether a subset was requested: the
        // full set with the actions column hidden totals 91%, not the budget, and would hand the
        // leftover to the checkbox column just like a subset does. `rescaleToWidthBudget` is a
        // no-op when the total already matches, so the full set with actions passes through.
        return rescaleToWidthBudget(shown);
    });

    protected readonly $columns = computed<DotFolderListViewColumn[]>(() => {
        const fixed = this.$fixedColumns();
        const extras = this.$sizedExtraColumns();

        if (!extras.length) {
            return fixed;
        }

        const columns: DotFolderListViewColumn[] = [...fixed];
        // Anchored to where the "type" column *sits in the canonical order*, not to whether it is
        // rendered — the body's extra-column loop occupies that slot either way. Keying off the
        // rendered index instead appended the extras when Type was hidden, putting every extra cell
        // one heading early.
        const afterType = columns.findIndex((column) => column.order > TYPE_COLUMN_ORDER);
        const insertAt = afterType === -1 ? columns.length : afterType;
        columns.splice(insertAt, 0, ...extras);

        return columns;
    });

    /**
     * Fields actually being rendered. The body checks against this so its cells can never disagree
     * with the header — a mismatch shifts every cell out from under its heading.
     */
    protected readonly $visibleColumnSet = computed<Set<DotFolderListViewColumnField>>(
        () => new Set(this.$fixedColumns().map((column) => column.field))
    );

    /** Total column count including the leading checkbox/radio column — drives colspan/skeleton span. */
    protected readonly $columnSpan = computed(() => this.$columns().length + 1);

    /**
     * Whether to render the paginator. Always while lazy — the table cannot know whether the server
     * has more. Non-lazy it holds the whole list, so below a page the paginator is dead weight.
     *
     * Replaces a `$showPagination` that was declared but never bound.
     */
    protected readonly $paginator = computed(
        () => this.$lazy() || this.$items().length > this.MIN_ROWS_PER_PAGE
    );

    /**
     * Row count the paginator divides into pages. `totalItems` is the server's count and is
     * meaningless to a caller holding every row, so a non-lazy table counts what it was given.
     */
    protected readonly $recordCount = computed(() =>
        this.$lazy() ? this.$totalItems() : this.$items().length
    );

    /**
     * What "Page N" shows for N. PrimeNG reports page 0 whenever it has no records to divide into
     * pages, which is every first load of a lazy table: the count arrives with the rows. Until there
     * is a count, report the page being fetched — the one `offset` points at — instead.
     */
    protected readonly $currentPageToken = computed(() =>
        this.$recordCount() > 0
            ? '{currentPage}'
            : String(Math.floor(this.$offset() / (this.dataTable()?.rows ?? this.$rows())) + 1)
    );

    /** One placeholder per result the coming page will hold. */
    readonly $loadingRows = linkedSignal<number[]>(() => Array.from({ length: this.$rows() }));

    /**
     * The paginator's lock and its Previous/Next state, shared by the table's paginator and the
     * grid's. One lock for both layouts, so neither can drift from the other (#37930).
     */
    protected readonly $paginatorPt = computed(() => {
        // Take the paginator out of play while a search is in flight, so the controls cannot be
        // clicked into queueing more searches.
        //
        // Reacts to `#pageChangeAccepted`, not just `$loading()`: that flag closes the same
        // microtask gap `onPage` guards against (see its doc comment) -- without it here too, the
        // lockout only starts once `$loading()` catches up, leaving that same gap open at the DOM
        // level. A second real mouse click landing in that window reaches PrimeNG's own paginator
        // button, which mutates its internal current-page state (`_first`) synchronously on click
        // regardless of what `onPage` does with the event. `onPage`'s guard blocks the resulting
        // duplicate request, but PrimeNG's internal page pointer is left desynced from `$offset()`
        // -- `onFirstChange` cannot correct it in that case because it resets `first` back to a
        // value Angular already considers unchanged, so the correction never reaches the child
        // paginator (found in review, issue #37212 QA follow-up #1: Previous/Next disabled state
        // stops matching which page is actually displayed after a fast click on the other control).
        const locked = this.$loading() || this.#pageChangeAccepted();

        // Mirrors PrimeNG Paginator's own isFirstPage()/isLastPage()/empty() (primeng-paginator.mjs)
        // exactly, off this component's own reactive state, so `prev`/`next` below can supply a
        // `disabled` value on *every* render -- locked or not -- rather than omitting the key when
        // unlocked and leaving PrimeNG's own `[disabled]="isFirstPage() || empty()"` binding to
        // cover that case.
        //
        // That omission was itself a bug (found in review, issue #37212 QA follow-up #4): PrimeNG's
        // template binding only re-writes the DOM property when its OWN evaluated boolean differs
        // from the value Angular last recorded for it. `pBind`'s effect (see the `prev`/`next`
        // comment below) writes `disabled` imperatively, outside that bookkeeping -- so once it had
        // forced `disabled = true` while locked, unlocking at a page where `isFirstPage()` was
        // already `false` before AND after (any page that is not page 1, i.e. most navigation)
        // left Angular's evaluated value unchanged across the whole transition. Angular therefore
        // never re-wrote the property, and Previous/Next stayed stuck disabled after loading
        // finished on every page but the first. Reading `$offset()`/`$recordCount()`/the current
        // `rows` here and computing the boundary ourselves means `prev`/`next` always carry a
        // concrete boolean, so `pBind` is the only thing ever writing `disabled` -- no second,
        // independently-dirty-checked writer left to fall out of sync with it.
        //
        // `$recordCount()`, not `$totalItems()` directly: a non-lazy caller has no reason to bind
        // `totalItems` (it holds every row already), which would otherwise read as 0 here and mark
        // the paginator permanently `empty()`. `$recordCount()` already carries the right fallback
        // to `$items().length` for that case -- see its own doc comment.
        //
        // The table's own `rows` first: a caller that leaves `rows` unbound still pages by whatever
        // the table's rows-per-page picker last set.
        const rows = this.dataTable()?.rows ?? this.$rows();
        const totalItems = this.$recordCount();
        const pageCount = Math.ceil(totalItems / rows);
        const isEmpty = pageCount === 0;
        const page = Math.floor(this.$offset() / rows);
        const isFirstPage = page === 0;
        const isLastPage = page === pageCount - 1;

        // `root` (not a bare top-level `class`) targets the paginator's own host element -- every
        // PrimeNG v21 component's pt object is itself a map of named sections, and `root` is the
        // section for the component's own top-level node. `pointer-events-none` there still
        // protects the rows-per-page dropdown (a plain CSS lockout is good enough for it, and it is
        // a more complex nested component to risk a `disabled` pass-through into).
        //
        // `prev`/`next` set a real `disabled` on the actual buttons, unconditionally (see the
        // boundary computation above for why this is now always supplied rather than only while
        // locked). A real `disabled` is stronger than a CSS-only lockout for two reasons
        // `pointer-events-none` cannot cover on its own: keyboard activation (Enter/Space still
        // reaches a `pointer-events: none` button) and assistive tech (a screen reader still
        // announces it as enabled). Verified against the installed PrimeNG 21.1.3: `Paginator`'s
        // `prev`/`next` buttons bind `[pBind]="ptm('prev'/'next')"` alongside their own
        // `[disabled]="isFirstPage() || empty()"` -- `pBind`'s effect (from the shared `Bind`
        // directive) writes the DOM property after the template's own binding runs, so it wins.
        return {
            root: { class: locked ? 'pointer-events-none opacity-60' : '' },
            prev: { disabled: locked || isFirstPage || isEmpty },
            next: { disabled: locked || isLastPage || isEmpty }
        };
    });

    /**
     * Computed pass-through configuration for empty table.
     */
    readonly $ptConfig = computed(() => {
        const extras = this.$sizedExtraColumns();

        return {
            // `p-table`'s own pt section for its paginator sub-component is `pcPaginator`, not
            // `paginator` -- an unrecognized section key is silently ignored, so an earlier version
            // of this lockout (`paginator: { class: ... }`) never reached the DOM at all: the
            // computed object looked right in isolation, but the rendered `.p-paginator` carried
            // neither the class nor a disabled button (issue #37212 QA follow-up #2, confirmed
            // against `primeng/fesm2022/primeng-table.mjs`'s own `[pt]="ptm('pcPaginator')"`).
            pcPaginator: this.$paginatorPt(),
            table: {
                style: {
                    'table-layout': 'fixed',
                    // Grow the table past the container by the sum of the extra columns' widths, so
                    // each keeps its readable width and the results scroll horizontally instead of
                    // squeezing every column.
                    ...(extras.length > 0 && {
                        'min-width': `calc(100% + ${extras.map((column) => column.width).join(' + ')})`
                    }),
                    ...(this.$items().length === 0 && { height: '100%', width: '100%' })
                }
                // No `aria-multiselectable` here, deliberately, and no `role="grid"` either. See
                // `aria-selected` on the row in the template for the whole of the reasoning; the
                // short version is that `aria-multiselectable` is not a supported property of
                // `role="table"`, so setting it is wiring that only looks connected.
            }
        };
    });

    /**
     * State of the component.
     */
    readonly state = signalState({
        isDragging: false,
        languagesMap: new Map<number, DotLanguage>(),
        dragOverRowId: null as string | null
    });

    /**
     * Pushes the effective selection into the table, which one-way binding alone does not.
     *
     * PrimeNG's table is built for `[(selection)]`: toggling a checkbox sets
     * `preventSelectionSetterPropagation`, on the assumption that the value coming back is the one
     * it just emitted and so needs no re-keying. With a one-way binding that assumption breaks —
     * a parent that declines a change sends no new value at all, and one that normalises sends a
     * different array whose first arrival is swallowed by that flag. Either way the checkbox ends up
     * showing something other than the set that would be fired.
     *
     * Re-asserting here makes the rendered boxes follow this component's model unconditionally,
     * which is what "controlled" has to mean. Idempotent in the uncontrolled case, where the value
     * being re-asserted is the one PrimeNG just produced.
     */
    protected readonly $syncTableSelection = effect(() => {
        const selection = this.selectedItems;
        // Read so a click re-runs this even when the effective selection did not change — the
        // decline case, where the parent sends nothing back but PrimeNG has already moved.
        this.#selectionRevision();

        const table = this.dataTable();

        if (!table) {
            return;
        }

        table.selection = selection;
        // Both are needed: the first rebuilds the row-key lookup `isSelected` reads, the second
        // tells the already-rendered checkboxes to re-read it.
        table.updateSelectionKeys();
        table.tableService.onSelectionChange();
    });

    /**
     * Effect that cleans the selected items when the items change.
     *
     * Only ever touches the uncontrolled set — the `selectedItems` getter prefers the caller's
     * `selection` input when one is present, so this can no longer discard a selection the parent
     * owns (in the action preview the rows and the selection are the same data, and clearing here
     * would empty the payload about to be fired).
     */
    protected readonly $cleanSelectedItems = effect(() => {
        this.$items();
        this.selectedItems = this.$selectionMode() === 'multiple' ? [] : null;
    });

    /**
     * Roving tab stop for keyboard navigation (issue #32591).
     *
     * PrimeNG decides which rows are tabbable by comparing the table's own selection anchor against
     * each row's index, so *pointing the anchor at a row is what makes that row the single tab stop*.
     * This drives that input rather than overriding `setRowTabIndex`, so a PrimeNG upgrade cannot
     * silently revert us the way an override on the same attribute could.
     *
     * Without it the listing is not reliably reachable at all: with no row index bound the comparison
     * was `undefined === undefined`, making every row a tab stop (a full-page tab trap), and after a
     * sort it became `null === undefined`, making *no* row reachable. Both were measured.
     *
     * The anchor is cleared by the table on sort and on the value/pagination reset, so re-seeding is
     * keyed off the rendered rows rather than done once.
     *
     * A listing that cannot be interacted with gets no tab stop at all: `null` matches no row index,
     * which is exactly the state the table itself uses to mean "nothing anchored".
     */
    #seedRovingTabStop(): void {
        effect(() => {
            // Every dependency is read up front: a guard placed before a read would drop that signal as
            // a dependency and the tab stop would stop being re-seeded when it changed.
            this.$items();
            this.$disabled();
            this.$readOnly();
            this.$offset();

            // The active row goes back to the top with the anchor. These two must not drift: the write
            // below looks for `index === activeIndex` among the *new* rows, so an active index left
            // pointing past the end of a shorter list matches nothing and leaves every row at -1, which
            // is the listing being keyboard-unreachable all over again. Reachable by focusing a row far
            // down and then filtering or searching so fewer results come back.
            //
            // Untracked: the seed also reads the table, and a layout switch that rebuilds the table
            // must keep the user's place, not send it back to the top (#37930). The effect below
            // seeds a table that appears.
            untracked(() => {
                this.$activeRowIndex.set(0);
                this.#gridAnchor = null;
                this.#seedTabStop();
            });
        });

        // A table that appears (on load, or when the layout switches back to it) gets an anchor
        // before anything is clicked. `#keepPlaceAcrossLayouts` then moves it to where the user was.
        effect(() => {
            if (this.dataTable()) {
                untracked(() => this.#seedTabStop());
            }
        });
    }

    /**
     * Keys of the currently selected rows, for the row's `aria-selected`.
     *
     * A set rather than an `includes` scan so the template does not run an O(n) lookup per row on
     * every change detection pass. Keyed the same way the table is (`dataKey`), so a listing keyed on
     * `inode` distinguishes language versions of one identifier exactly as its checkboxes do.
     */
    protected readonly $selectedKeys = computed(() => {
        const key = this.$dataKey();

        return new Set(
            this.#asSelectedArray(this.selectedItems).map((item) => item[key as keyof typeof item])
        );
    });

    /**
     * Index of the row that is currently the keyboard tab stop, relative to the rendered page.
     * Kept in step with the table's anchor so a range extends from where focus actually is.
     */
    protected readonly $activeRowIndex = signal(0);

    /**
     * Applies the roving tab stop to the rendered rows.
     *
     * Written directly to the DOM after every render rather than bound in the template, because the
     * table declares its own `tabindex` host binding on the same row and a template binding loses to
     * it. That was measured: adding `[attr.tabindex]` to the row changed nothing at all.
     *
     * Driving the table's anchor instead — the original plan — gets most of the way but cannot reach
     * two states, both measured:
     *   - a single-selection listing has an empty selection permanently, and the table short-circuits
     *     to "every row is tabbable" whenever the selection is empty, before it ever consults the
     *     anchor;
     *   - the table clears its anchor at the *end* of a sort, after the sort event this component
     *     listens to has already fired, so re-seeding from `onSort` is immediately overwritten.
     *
     * A post-render write is not the same thing as a competing binding: it is the last write in the
     * frame, so there is nothing to lose a race against. The anchor is still driven alongside it,
     * because that is what ranges extend from.
     *
     * **`afterEveryRender`, not `afterRenderEffect`, and that is deliberate.** The reactive form only
     * re-runs when the signals it reads change, and the case this exists for changes none of them: a
     * column sort leaves `$activeRowIndex`, `$disabled` and `$readOnly` untouched while the table
     * nulls its own anchor and rewrites every row to `-1`. The write has to reassert unconditionally
     * or the listing goes back to being keyboard-unreachable after a sort. Tried and measured: the
     * swap turns that test red on its own.
     */
    #applyRovingTabStop(): void {
        afterEveryRender({
            write: () => {
                const table = this.dataTable();

                if (!table) {
                    return;
                }

                const interactive = !this.$disabled() && !this.$readOnly();
                const activeIndex = this.$activeRowIndex();
                // `el` is typed `ElementRef<any>`, so the host element is narrowed here rather than
                // passing a type argument to a call on `any`, which the compiler rejects.
                const host = table.el.nativeElement as HTMLElement;
                const rows = Array.from(
                    host.querySelectorAll<HTMLElement>(SELECTABLE_ROW_SELECTOR)
                );

                // Clamped as a second guarantee: even if the active index and the rendered rows were to
                // drift, the listing keeps exactly one tab stop rather than losing all of them.
                const safeIndex = Math.min(activeIndex, Math.max(rows.length - 1, 0));

                rows.forEach((row, index) => {
                    const tabIndex = interactive && index === safeIndex ? 0 : -1;

                    // Guarded so a render that changed nothing does not dirty the DOM.
                    if (row.tabIndex !== tabIndex) {
                        row.tabIndex = tabIndex;
                    }
                });
            }
        });
    }

    /**
     * Points the table's anchor at the first row. Distinct from the tab stop above: the anchor is
     * what a range extends *from*, and keeping the two in step is what makes shift-extension start
     * where the user's focus actually is.
     */
    #seedTabStop(): void {
        const table = this.dataTable();

        if (!table) {
            return;
        }

        const interactive = !this.$disabled() && !this.$readOnly();

        table.anchorRowIndex = interactive && this.$items().length ? this.$offset() : null;
    }

    /**
     * Keeps the tab stop on whichever row the user actually moved to.
     *
     * Bound once on the table rather than per row: `focusin` bubbles, and this resolves the row from
     * the event target anyway, so one listener does the work of twenty.
     *
     * PrimeNG's arrow handlers move DOM focus but never touch the anchor, so without this the tab
     * stop would stay pinned to the first row while focus walked away from it, and tabbing out and
     * back would jump the user to the top of the listing.
     *
     * Moving the anchor with plain focus is also the correct selection semantic: a range extends from
     * the last row the user arrived at deliberately. Shift-modified movement must *not* land here,
     * which is why this reads the row from the event rather than being called by the arrow handler.
     */
    protected onRowFocus(event: FocusEvent): void {
        // Consumed here so it only ever applies to the one focus move that set it.
        const intent = this.#focusIntent;
        this.#focusIntent = 'anchor';

        const table = this.dataTable();
        const row = (event.target as HTMLElement | null)?.closest<HTMLElement>(
            SELECTABLE_ROW_SELECTOR
        );

        if (!table || !row) {
            return;
        }

        const index = this.#rowElements().indexOf(row);

        if (index === -1) {
            return;
        }

        this.$activeRowIndex.set(index);

        // Both non-default intents leave the anchor alone — that is the whole difference between
        // extending a range and moving through the listing. They differ only in who emits: an arrow
        // has no handler of its own, so the range is built here; a Shift-click has one, and building
        // it here too would emit the same range twice.
        if (intent === 'range') {
            this.#extendSelectionTo(index);

            return;
        }

        if (intent === 'preserve') {
            return;
        }

        table.anchorRowIndex = this.$offset() + index;
    }

    /**
     * Whether the focus move now in flight came from a Shift-modified arrow.
     *
     * Recorded on keydown and read on the focus that follows, because the arrow handler that
     * actually moves focus belongs to the table, not to this component, and a `FocusEvent` carries
     * no modifier state of its own.
     *
     * Set from a **capture-phase** listener on this component's host, not a template binding on the
     * row. Measured: the table's own row keydown handler runs before a template binding on the same
     * row, so by the time a bubble-phase handler saw the key the focus had already moved and the
     * anchor had already been reset. Capture is the only phase that reliably runs first.
     */
    #focusIntent: DotRowFocusIntent = 'anchor';

    #trackFocusIntent(): void {
        // Attached straight away rather than in `afterNextRender`: the host element exists before the
        // instance does, so deferring a render cycle bought nothing but indirection.
        //
        // Outside the Angular zone deliberately. This app is still zone-based, so a listener
        // registered from inside it is patched and every keydown and mousedown in the listing would
        // schedule a change detection pass. Both handlers write plain, non-reactive class fields
        // (`#focusIntent`, `#rangeBase`), so not one of those passes would be needed — and each would
        // re-run the roving tab-stop write below it. The `(focusin)` template binding stays in the
        // zone, which is correct: that one does write a signal.
        const host = this.#hostElement.nativeElement;

        this.#zone.runOutsideAngular(() => {
            host.addEventListener('keydown', this.#onKeydownCapture, true);
            host.addEventListener('mousedown', this.#onMousedownCapture, true);
        });

        // Removed in `ngOnDestroy` alongside the scroll listener, so this class keeps a single
        // teardown path rather than splitting cleanup across two mechanisms.
        this.#captureHost = host;
    }

    /** Host the capture listeners are bound to, held so `ngOnDestroy` can detach them. */
    #captureHost?: HTMLElement;

    constructor() {
        // Both register render-phase work whose only purpose is the side effect, so they are called
        // rather than assigned: a private field nothing reads is exactly what the lint rule is for.
        this.#seedRovingTabStop();
        this.#keepPlaceAcrossLayouts();
        this.#applyRovingTabStop();
        this.#trackFocusIntent();

        // The table is rebuilt whenever it comes back after an empty page (#38379), so its scroll
        // listener follows the instance rather than being bound once. Adding the same listener to
        // a body that already has it is a no-op.
        effect(() => {
            if (this.dataTable()) {
                untracked(() => this.#listenToTableScroll());
            }
        });

        // Hands the local page-change guard back to `$loading()` the moment the store's own status
        // catches up with the click that set it (found in review, issue #37212).
        effect(() => {
            if (this.$loading()) {
                this.#pageChangeAccepted.set(false);
            }
        });
    }

    readonly #onKeydownCapture = (event: KeyboardEvent): void => {
        // Pressing a modifier is not a gesture, it is the *start* of one, and the browser sends a
        // keydown for it before the arrow. Treating it as an ordinary key reset the range base, so
        // the next arrow re-captured a base that already contained the range and shrinking the range
        // could never unselect anything. Reported from the browser; the tests could not see it until
        // they sent the Shift keydown too.
        // The grid layout tracks its own gestures, in `onGridKeydown` and `onCardCheckboxClick`.
        if (MODIFIER_KEYS.has(event.key) || this.#isGrid()) {
            return;
        }

        const isArrow = event.code === 'ArrowDown' || event.code === 'ArrowUp';
        const extending = isArrow && event.shiftKey;

        this.#focusIntent = extending ? 'range' : 'anchor';
        this.#trackRangeBase(extending);
    };

    /**
     * The selection as it stood before the current Shift gesture began.
     *
     * A range *extends* the selection, it does not become it: rows picked before the gesture started
     * have to survive it. Recomputing every step as `base ∪ range` rather than accumulating is what
     * lets the range shrink back toward the anchor without stranding the rows it passed over.
     *
     * `null` means no gesture is in progress; the next Shift keystroke or click captures it.
     */
    #rangeBase: DotContentDriveBrowseItem[] | null = null;

    #trackRangeBase(extending: boolean): void {
        if (!extending) {
            this.#rangeBase = null;

            return;
        }

        this.#rangeBase ??= this.#asSelectedArray(this.selectedItems);
    }

    /**
     * A Shift-click focuses the row before its click handler runs, and that focus would otherwise
     * re-anchor onto the very row the range is meant to extend *to* — collapsing every Shift-click
     * range to a single row. Recorded on mousedown, which precedes focus, so the focus handler knows
     * to leave the anchor alone and let the click handler do the extending.
     */
    readonly #onMousedownCapture = (event: MouseEvent): void => {
        if (this.#isGrid()) {
            return;
        }

        this.#focusIntent = event.shiftKey ? 'preserve' : 'anchor';
        this.#trackRangeBase(event.shiftKey);
    };

    /**
     * Shift-click on a row's checkbox extends the range, exactly as Shift+Arrow does.
     *
     * Bound on the checkbox rather than the row because the checkbox cell stops propagation, so the
     * table's own range path is unreachable from here. A plain click is left entirely alone: the
     * checkbox toggles as it always has, and the row it lands on becomes the new anchor.
     */
    protected onCheckboxClick(event: MouseEvent, rowIndex: number): void {
        // This cell has always swallowed its clicks so the row underneath does not select as well.
        // That behaviour is unchanged and must stay ahead of the shift check.
        event.stopPropagation();

        const pageIndex = rowIndex - this.$offset();

        // With nothing selected there is no range to extend from. The anchor at this point is only
        // the seeded tab stop, which is a keyboard-focus concern and not somewhere the user chose,
        // so extending from it would select rows they never pointed at. Treated as a plain click:
        // this row is selected and becomes the anchor for the next Shift-click.
        const hasSelection = this.#asSelectedArray(this.selectedItems).length > 0;

        if (!event.shiftKey || !hasSelection) {
            // A plain click re-anchors, the same way a plain arrow does, so the next Shift-click
            // extends from the row the user last chose deliberately rather than from wherever the
            // anchor happened to be seeded.
            this.$activeRowIndex.set(pageIndex);

            const table = this.dataTable();

            if (table) {
                table.anchorRowIndex = rowIndex;
            }

            return;
        }

        // Stops the checkbox from also toggling: the range decides what is selected, and letting the
        // toggle run afterwards would flip the clicked row straight back off.
        event.preventDefault();

        this.$activeRowIndex.set(pageIndex);
        this.#extendSelectionTo(pageIndex);
    }

    /** Rendered rows, in the order the keyboard walks them. */
    #rowElements(): HTMLElement[] {
        const host = this.dataTable()?.el.nativeElement as HTMLElement | undefined;

        return host ? Array.from(host.querySelectorAll<HTMLElement>(SELECTABLE_ROW_SELECTOR)) : [];
    }

    /**
     * Selects everything between the anchor and `index` inclusive.
     *
     * Emitted through `onSelectionChange` like every other selection change rather than written onto
     * the table directly — the controlled-selection effect re-asserts the parent's value over
     * anything written behind its back, so a direct write would be silently reverted.
     */
    #extendSelectionTo(index: number): void {
        // Ranges are a multiple-selection idea, and an inert listing has no selection to extend.
        if (this.$disabled() || this.$readOnly() || this.$selectionMode() !== 'multiple') {
            return;
        }

        const anchor = this.#anchorIndex() ?? index;
        const start = Math.min(anchor, index);
        const end = Math.max(anchor, index);
        // A busy item cannot be selected, so a range passes over it.
        const range = this.$items()
            .slice(start, end + 1)
            .filter((item) => !this.isBusy(item));

        // Rows picked before this gesture began are kept, minus any the range now covers, so a row
        // cannot appear twice and shrinking the range cannot strand what it passed over.
        const key = this.$dataKey();
        const inRange = new Set(range.map((item) => item[key as keyof typeof item]));
        const kept = (this.#rangeBase ?? []).filter(
            (item) => !inRange.has(item[key as keyof typeof item])
        );

        this.onSelectionChange([...kept, ...range]);
    }

    /**
     * Bound scroll handler to ensure the same reference is used for add/remove event listener
     */
    private readonly boundScrollHandler = this.scrollHandler.bind(this);

    /**
     * Normalizes PrimeNG selection (array in multiple mode, object/null in single) to an array.
     */
    #asSelectedArray(
        selection: DotContentDriveBrowseItem | DotContentDriveBrowseItem[] | null | undefined
    ): DotContentDriveBrowseItem[] {
        if (!selection) {
            return [];
        }

        return Array.isArray(selection) ? selection : [selection];
    }

    /**
     * Resolves an extra column's width. Explicit width wins; otherwise text/number columns size to
     * their content — the average value length across the current rows (never narrower than the
     * header), padded and clamped, in `ch` so it scales with the cell font. Other types keep their
     * per-type width as a floor, widening to the header when the header needs more. Average (not max)
     * keeps one long outlier from blowing the column out; overflow truncates in the cells and the
     * table scrolls horizontally.
     *
     * `showsSortIcon` says whether this header will draw a sort indicator, so the room for one is
     * reserved only when it will be used.
     */
    #resolveExtraColumnWidth(
        column: DotFolderListViewColumn,
        items: DotContentDriveBrowseItem[],
        showsSortIcon: boolean
    ): string {
        if (column.width) {
            return column.width;
        }

        const lengths = items
            .map((item) => (item as Record<string, unknown>)?.[column.field])
            .filter((value) => value !== null && value !== undefined && value !== '')
            .map((value) => String(value).length);

        const averageLength = lengths.length
            ? Math.round(lengths.reduce((sum, length) => sum + length, 0) / lengths.length)
            : 0;

        const typeFloor = column.type ? this.EXTRA_COL_TYPE_CH[column.type] : undefined;
        const hasTypeFloor = typeFloor !== undefined;

        // A floored column renders formatted text (a date, an icon, a thumbnail) whose width does not
        // depend on the raw value, so it must not be measured from content, only from its header,
        // which is the one part that can outgrow the floor.
        const contentLength = hasTypeFloor ? 0 : averageLength;

        // `1ch` is the width of "0", wider than the average character in a proportional font, so a
        // per-character count reserves a little more than the label strictly needs. That slack is
        // load-bearing: together with the pad it is the only room the cell padding and the sort
        // indicator get. `min-width: max-content` on the header cell reads like the real guarantee,
        // but it is inert under `table-layout: fixed`: measured in the rendered portlet, a 7rem header
        // cell whose label and sort icon needed 113px was laid out at 98px, min-width and all, and the
        // surplus drew straight over the next heading.
        //
        // The floor takes part in the same clamp, so the wider of the two always wins and nothing has
        // to be converted between units.
        return `${Math.min(
            Math.max(
                Math.max(column.header?.length ?? 0, contentLength) +
                    this.EXTRA_COL_PAD_CH +
                    (showsSortIcon ? this.EXTRA_COL_SORT_ICON_CH : 0),
                hasTypeFloor ? typeFloor : this.EXTRA_COL_MIN_CH
            ),
            this.EXTRA_COL_MAX_CH
        )}ch`;
    }

    ngOnInit(): void {
        // Only the locale column reads the map, so a caller that hides it — the action preview,
        // which is a fresh instance of this grid on every drill-in — should not pay for the request.
        if (!this.$visibleColumnSet().has('languageId')) {
            return;
        }

        // We should be getting this from the Global Store
        // But it gets out of scope for the ticket.
        this.dotLanguagesService
            .get()
            .pipe(take(1))
            .subscribe((languages) => {
                const languagesMap = new Map<number, DotLanguage>();
                languages.forEach((language) => {
                    languagesMap.set(language.id, language);
                });

                patchState(this.state, { languagesMap });
            });
    }

    /**
     * Initializes the component after the view has been initialized
     */
    ngAfterViewInit(): void {
        this.#listenToTableScroll();
    }

    /** Reports the table body's scrolling. Run again whenever a layout switch rebuilds the table. */
    #listenToTableScroll(): void {
        const tableBody = this.getTableBody();

        if (tableBody) {
            tableBody.addEventListener('scroll', this.boundScrollHandler);
        }
    }

    /**
     * Destroys the component
     */
    ngOnDestroy(): void {
        const tableBody = this.getTableBody();
        if (tableBody) {
            tableBody.removeEventListener('scroll', this.boundScrollHandler);
        }

        // The two capture listeners from `#trackFocusIntent`. Both are attached outside the Angular
        // zone and neither is bound through the template, so nothing detaches them for us.
        this.#captureHost?.removeEventListener('keydown', this.#onKeydownCapture, true);
        this.#captureHost?.removeEventListener('mousedown', this.#onMousedownCapture, true);
    }

    /**
     * Gets the table body element
     * @returns The table body element
     */
    private getTableBody(): HTMLElement | null {
        return this.dataTable()?.el.nativeElement.querySelector('.p-datatable-table-container');
    }

    /**
     * Handles scroll events from the table body
     * @param event The scroll event
     */
    private scrollHandler(event: Event) {
        this.scroll.emit(event);
    }

    /**
     * Handles right click on a content item to show context menu
     * @param event The mouse event
     * @param contentlet The content item that was right clicked
     */
    onContextMenu(event: Event, contentlet: DotContentDriveBrowseItem) {
        if (!this.$showActions() || this.$readOnly()) {
            return;
        }

        // A menu link carries no workflow state, so every action the menu offers is meaningless for
        // one. Content Drive never lists links, so this only ever fires in the asset picker.
        if (!isActionableBrowseItem(contentlet)) {
            return;
        }

        event.preventDefault();
        this.rightClick.emit({ event, contentlet });
    }

    /**
     * True from the moment a page-change click is accepted until `$loading()` first reflects it.
     *
     * `$loading()` mirrors the caller's request lifecycle one round trip away: this component emits
     * `paginate`, the caller patches its store, and only once that store's own reactive pipeline
     * reacts does `loading` flip to `true` and propagate back down here as an input. That round
     * trip is at least one microtask, and during it `$loading()` still reads `false` — so a second
     * click in that gap (a fast double click, or two rapid keyboard activations) would sail past the
     * `$loading()` guard below and queue a second request the first click already started (found in
     * review, issue #37212). This flag closes exactly that gap; once `$loading()` catches up (see the
     * constructor's effect), that guard alone is sufficient for the rest of the request's lifetime.
     *
     * A signal, not a plain field, so `$ptConfig` can also gate the paginator's CSS lockout on it
     * (issue #37212 QA follow-up) -- the JS guard below stopping a duplicate *request* was never the
     * whole story; the DOM buttons themselves must be unclickable for that same window; otherwise a
     * fast second click reaches PrimeNG's own paginator before `$loading()` catches up and mutates
     * its internal current-page state, which nothing then corrects (see `$ptConfig`'s comment).
     */
    #pageChangeAccepted = signal(false);

    /**
     * Handles pagination events from the PrimeNG Table
     * @param event The lazy load event containing pagination info
     */
    onPage(event: LazyLoadEvent) {
        // Lazy only. `paginate` means "fetch me this page" — nothing a caller holding every row can
        // act on, and the skeleton rows it primes would never be shown. The table pages itself.
        if (!this.$lazy()) {
            return;
        }

        // A search is already in flight, or one was just accepted and the caller's `loading` has not
        // caught up yet (see `#pageChangeAccepted`). The paginator stays mounted while the rows are
        // replaced by skeletons, so without this every further click fires another search for a page
        // the user cannot see yet, and the last response to arrive wins regardless of which page was
        // asked for last. The controls are also visually disabled via `$ptConfig`, but this is the
        // part that has to hold: a keyboard activation or a fast double click does not wait for CSS.
        if (this.$loading() || this.#pageChangeAccepted()) {
            return;
        }

        this.#pageChangeAccepted.set(true);

        const page = event.first && event.rows ? Math.floor(event.first / event.rows) + 1 : 1;
        this.paginate.emit({ ...event, page });
        this.$loadingRows.set([...Array(event.rows)]);
    }

    /**
     * Handles selection changes in the table and emits selected items.
     *
     * Records the set for the uncontrolled case and always reports it. A controlled table renders
     * the caller's set until the caller echoes this back, so the parent can decline a change.
     *
     * @param selection The table's new selection
     */
    onSelectionChange(selection: DotContentDriveBrowseItem | DotContentDriveBrowseItem[] | null) {
        this.selectedItems = selection;
        this.selectionChange.emit(this.#asSelectedArray(selection));
        // Runs after PrimeNG has finished mutating its own state — it drops the row's selection key
        // *after* emitting, so anything restored from inside this handler would be undone.
        this.#selectionRevision.update((revision) => revision + 1);
    }

    /**
     * Handles sort events from the PrimeNG Table
     * @param event The sort event containing sort field and order
     */
    onSort(event: SortEvent) {
        // The table clears its anchor on every sort, which takes the single tab stop with it and
        // leaves the listing unreachable by keyboard until something is clicked. Re-seeding here
        // rather than in `$seedRovingTabStop` because a client-side sort reorders the rendered rows
        // without changing the `items` input, so the effect never re-runs.
        this.#seedTabStop();
        this.sort.emit(event);
    }

    /**
     * Handles double click on a content item
     * @param contentlet The content item that was double clicked
     */
    onDoubleClick(contentlet: DotContentDriveBrowseItem, event?: MouseEvent) {
        // Guarded here rather than per template binding: the row's dblclick, the title and the
        // thumbnail all land on this, and opening an item from a dialog would navigate away from it.
        if (this.$readOnly()) {
            return;
        }

        // Shift belongs to the selection, so nothing carrying it opens anything. Without this a
        // second click inside a Shift range, or a stray double, opened the item and took the
        // author out of the listing — losing the selection they were partway through building.
        // The event is optional because callers that have no gesture to judge (the context menu's
        // own open action) legitimately pass none.
        if (event?.shiftKey) {
            return;
        }

        this.doubleClick.emit(contentlet);
    }

    /**
     * Handles a click on the row's title or thumbnail.
     *
     * When the title opens the item it has to swallow the click, or the row would be selected on
     * the way out too. When it does not, the click is left alone so it reaches `pSelectableRow` and
     * the whole row — content included, not just its padding — selects.
     *
     * @param event The click event
     * @param contentlet The content item whose title was clicked
     */
    onTitleClick(event: Event, contentlet: DotContentDriveBrowseItem) {
        if (!this.$titleOpensItem()) {
            return;
        }

        // Shift never opens, so by the rule above there is nothing to swallow the click for, and
        // it has to reach the row that does the selecting. Ahead of the swallow rather than inside
        // `onDoubleClick`: that one only decides whether to open, and returning from it while the
        // `stopPropagation()` below still ran left the title a dead spot where the gesture neither
        // opened the item nor extended the selection it belongs to.
        if ((event as MouseEvent).shiftKey) {
            return;
        }

        this.onDoubleClick(contentlet, event as MouseEvent);
        event.stopPropagation();
    }

    /**
     * Handles drag start on a content item
     * @param event The drag start event
     * @param contentlet The content item that was dragged
     */
    onDragStart(event: DragEvent, contentlet: DotContentDriveBrowseItem) {
        // The `draggable` attribute already keeps the row still, but it only covers user-initiated
        // drags: a programmatic `dragstart` would still reach this and emit a move nothing can drop.
        if (this.$readOnly()) {
            return;
        }

        if (!event.dataTransfer || this.isBusy(contentlet)) return;

        event.stopPropagation();

        // Set dragging state to true
        patchState(this.state, { isDragging: true });

        // Check if the dragged item is in the current selection. By `dataKey`, so dragging one
        // language version never carries a selected sibling's selection along.
        const selected = this.#asSelectedArray(this.selectedItems);
        const isDraggingSelectedItem = this.$selectedKeys().has(this.keyOf(contentlet));

        // Determine which items are being dragged. Menu links are filtered out: they have no
        // permissions and nowhere to be moved to, so they are never part of a drag payload.
        const itemsToDrag = (
            isDraggingSelectedItem && selected.length > 0 ? selected : [contentlet]
        ).filter(isActionableBrowseItem);

        if (!itemsToDrag.length) {
            return;
        }

        event.dataTransfer.effectAllowed = 'move';
        event.dataTransfer.setData(DOT_DRAG_ITEM, '');

        // Create drag image from actual rendered content (img/icon)
        const dragImage = this.createDragImage(itemsToDrag.slice(0, 3), itemsToDrag.length);
        if (dragImage) {
            event.dataTransfer.setDragImage(dragImage, 40, 40);
        }

        // Emit the drag start event with the items being dragged
        this.dragStart.emit(itemsToDrag);
    }

    /**
     * Handles drag over a content item to show hover effect
     * @param event The drag over event
     * @param targetItem The content item being dragged over
     */
    onDragOver(event: DragEvent, targetItem: DotContentDriveBrowseItem) {
        // Only internal drags (item to item), and only over a folder: that is the one place a drop
        // does anything. Accepting it anywhere else showed a "move" cursor and a highlight for a
        // drop that was then silently ignored.
        const isInternalDrag = event.dataTransfer?.types.includes(DOT_DRAG_ITEM);

        if (!isInternalDrag || !this.#isFolder(targetItem)) {
            return;
        }

        event.preventDefault();
        patchState(this.state, { dragOverRowId: this.keyOf(targetItem) });
    }

    /**
     * Clears the drop highlight when a drag leaves the item. A move onto one of the item's own
     * children also fires `dragleave`, and is ignored.
     *
     * @param event The drag leave.
     * @param targetItem The item the drag left.
     */
    onDragLeave(event: DragEvent, targetItem: DotContentDriveBrowseItem) {
        const from = event.currentTarget as Node | null;
        const to = event.relatedTarget as Node | null;

        if ((to && from?.contains(to)) || this.state.dragOverRowId() !== this.keyOf(targetItem)) {
            return;
        }

        patchState(this.state, { dragOverRowId: null });
    }

    /**
     * Handles drop on a content item
     * Only handles internal drags (item to item). External file drops are allowed to bubble up to the dropzone.
     * @param event The drop event
     * @param targetItem The content item that was dropped
     */
    onDrop(event: DragEvent, targetItem: DotContentDriveBrowseItem) {
        // If this is an external file drop, let it bubble up to the dropzone
        const hasFiles = event.dataTransfer?.files && event.dataTransfer.files.length > 0;
        const isInternalDrag = event.dataTransfer?.types.includes(DOT_DRAG_ITEM);

        // Only handle internal drags (item to item), not file drops
        if (hasFiles || !isInternalDrag) {
            return; // Let the event bubble up to the dropzone
        }

        event.preventDefault();
        event.stopPropagation();
        patchState(this.state, { dragOverRowId: null });

        if (!isActionableBrowseItem(targetItem)) {
            return;
        }

        this.drop.emit(targetItem);
    }

    /**
     * Handles drag end on a content item
     */
    onDragEnd() {
        // Reset dragging state to false and clear drag over
        patchState(this.state, { isDragging: false, dragOverRowId: null });
        this.dragEnd.emit();
    }

    /**
     * Creates drag image from actual rendered thumbnails (img/icon elements)
     * @param items The items to create the drag image from
     * @param totalCount The total number of items
     * @returns The drag image element
     */
    private createDragImage(
        items: DotContentDriveBrowseItem[],
        totalCount: number
    ): HTMLElement | null {
        const container = this.renderer.createElement('div');
        this.renderer.addClass(container, 'drag-image-container');

        items.forEach((item, idx) => {
            const key = this.keyOf(item);

            if (!key) {
                return;
            }

            // Find the thumbnail element: the row's thumbnail, or the card's `data-drag-preview`.
            // Looked up by `dataKey` within this listing, so a language version finds its own
            // picture and not a sibling's that shares its identifier.
            // Note: Using querySelector here as Renderer2 doesn't provide query methods
            // This is acceptable since drag operations are client-side only
            const marked = this.#hostElement.nativeElement.querySelector<HTMLElement>(
                `[data-drag-key="${key}"]`
            );
            const thumbnail = marked?.querySelector<HTMLElement>('[data-drag-preview]') ?? marked;

            if (!thumbnail) {
                return;
            }

            const wrapper = this.renderer.createElement('div');
            this.renderer.addClass(wrapper, 'drag-image-item');
            this.renderer.addClass(wrapper, `drag-image-item-${idx}`);

            // Check if the thumbnail is an icon or an image - if so, copy its HTML
            const firstChild = thumbnail.tagName === 'I' ? thumbnail : thumbnail.firstElementChild;

            if (!firstChild) {
                return;
            }

            const childIsImage = firstChild.tagName.toLowerCase() === 'img';
            const hasShadowRoot = firstChild.shadowRoot;

            if (!childIsImage && !hasShadowRoot) {
                const clone = firstChild.cloneNode(true) as HTMLElement;
                this.renderer.appendChild(wrapper, clone);
            } else {
                this.renderer.setProperty(
                    wrapper,
                    'innerHTML',
                    childIsImage ? firstChild.outerHTML : firstChild.shadowRoot?.innerHTML || ''
                );
            }

            this.renderer.appendChild(container, wrapper);
        });

        // Add badge if multiple items
        if (totalCount > 1) {
            const badge = this.renderer.createElement('div');
            this.renderer.addClass(badge, 'drag-image-badge');
            this.renderer.setProperty(badge, 'textContent', totalCount.toString());
            this.renderer.appendChild(container, badge);
        }

        this.renderer.appendChild(document.body, container);
        // This will remove the container from the dom after the drag captures the images
        setTimeout(() => this.renderer.removeChild(document.body, container), 0);

        return container;
    }

    /** Prefix for the ids the grid's cards are labelled and described by. */
    readonly #listingId = `dot-folder-list-view-${nextListingId++}`;

    /** Whether the grid layout is showing. Without a card template there is nothing to draw it with. */
    protected readonly $isGrid = computed(
        () => this.$layout() === DOT_FOLDER_LIST_VIEW_LAYOUT.GRID && !!this.$cardTemplate()
    );

    #isGrid(): boolean {
        return this.$isGrid();
    }

    /**
     * Where a grid range extends from, by position on the page. The table keeps its own anchor on
     * PrimeNG's table (`anchorRowIndex`); this is the grid's, handed across on a layout switch.
     */
    #gridAnchor: number | null = null;

    /** The card that holds the grid's tab stop: none in an inert listing, never past the last card. */
    protected readonly $gridTabStop = computed(() =>
        this.$disabled() || this.$readOnly()
            ? -1
            : Math.min(this.$activeRowIndex(), this.$items().length - 1)
    );

    /** What each card template is handed. Rebuilt when the page, the selection or a state changes. */
    protected readonly $cardContexts = computed<DotFolderListViewCardContext[]>(() => {
        const selectedKeys = this.$selectedKeys();
        const dragOverKey = this.state.dragOverRowId();
        const languagesMap = this.state.languagesMap();
        const readOnly = this.$readOnly() || !this.$showActions();

        return this.$items().map((item, index) => ({
            $implicit: item,
            id: `${this.#listingId}-${index}`,
            selected: selectedKeys.has(this.keyOf(item)),
            busy: this.isBusy(item),
            dragOver: dragOverKey === this.keyOf(item),
            readOnly,
            languagesMap,
            toggle: (event: MouseEvent) => this.onCardCheckboxClick(event, index),
            open: (event: MouseEvent) => this.onCardOpen(item, event),
            menu: (event: MouseEvent) => this.onContextMenu(event, item)
        }));
    });

    /** The grid's paginator, put back in step when it moved on a page change that was refused. */
    protected readonly gridPaginator = viewChild(Paginator);

    /**
     * The item's key, by `dataKey`.
     *
     * @param item A listed item.
     */
    protected keyOf(item: DotContentDriveBrowseItem): string {
        return item[this.$dataKey() as keyof DotContentDriveBrowseItem] as string;
    }

    /**
     * Whether an operation is running on the item. Either key, as the row's busy marker reads it.
     *
     * @param item A listed item.
     */
    protected isBusy(item: DotContentDriveBrowseItem): boolean {
        const busy = this.$busyRowsSet();

        return busy.has(item.inode) || busy.has(item.identifier);
    }

    #isFolder(item: DotContentDriveBrowseItem): boolean {
        return (item as { type?: string }).type === 'folder';
    }

    /** The table's anchor or the grid's, by position on the page; `null` when there is none. */
    #anchorIndex(): number | null {
        if (this.#isGrid()) {
            return this.#gridAnchor;
        }

        const table = this.dataTable();

        if (!table) {
            return null;
        }

        const offset = this.$offset();

        return (table.anchorRowIndex ?? offset) - offset;
    }

    /**
     * Carries the user's place from one layout to the other (#37930, US7 #12): the item with the
     * tab stop and the range anchor stay where they were, and the item is scrolled into view. The
     * tab stop is one index both layouts read, so only the anchor has to be handed across.
     */
    #keepPlaceAcrossLayouts(): void {
        let wasGrid: boolean | undefined;

        effect(() => {
            const isGrid = this.$isGrid();

            untracked(() => {
                if (wasGrid === undefined || wasGrid === isGrid) {
                    wasGrid = isGrid;

                    return;
                }

                wasGrid = isGrid;
                this.#rangeBase = null;

                if (isGrid) {
                    // Read off the table before the switch takes it away.
                    const table = this.dataTable();
                    this.#gridAnchor =
                        table?.anchorRowIndex != null
                            ? table.anchorRowIndex - this.$offset()
                            : this.$activeRowIndex();
                }

                const gridAnchor = this.#gridAnchor;

                afterNextRender(
                    () => {
                        const table = this.dataTable();

                        if (!isGrid && table) {
                            const interactive = !this.$disabled() && !this.$readOnly();
                            table.anchorRowIndex = interactive
                                ? this.$offset() + (gridAnchor ?? this.$activeRowIndex())
                                : null;
                            this.#listenToTableScroll();
                        }

                        this.#activeElement()?.scrollIntoView({ block: 'nearest' });
                    },
                    { injector: this.#injector }
                );
            });
        });
    }

    /** The row or card holding the tab stop. */
    #activeElement(): HTMLElement | undefined {
        return this.#isGrid()
            ? this.#cards()[this.$gridTabStop()]
            : this.#rowElements()[this.$activeRowIndex()];
    }

    /** The rendered cards, in reading order. */
    #cards(): HTMLElement[] {
        return Array.from(
            this.#hostElement.nativeElement.querySelectorAll<HTMLElement>(CARD_SELECTOR)
        );
    }

    /**
     * How many cards fit in a row right now, measured from the rendered cards. Public so tests,
     * which have no layout engine, can stand in for it.
     */
    measureColumnCount(): number {
        return columnCountFromTops(this.#cards().map((card) => card.offsetTop));
    }

    /**
     * Keeps the grid's tab stop on the card that took focus, by mouse or keyboard.
     *
     * @param index The card's position on the page.
     */
    protected onCardFocus(index: number): void {
        this.$activeRowIndex.set(index);
    }

    /**
     * Opens a card's item, as a double-click opens a row's. Never a busy one.
     *
     * @param item The card's item.
     * @param event The click.
     */
    protected onCardOpen(item: DotContentDriveBrowseItem, event: MouseEvent): void {
        if (this.isBusy(item)) {
            return;
        }

        this.onDoubleClick(item, event);
    }

    /**
     * A click on a card's checkbox: a plain one adds or removes the item, a Shift one selects the
     * range from the anchor. With nothing selected there is no range to extend, so Shift acts as a
     * plain click, as it does on a row's checkbox.
     *
     * @param event The click.
     * @param index The card's position on the page.
     */
    protected onCardCheckboxClick(event: MouseEvent, index: number): void {
        const item = this.$items()[index];

        if (!item || !this.#canSelect(item)) {
            return;
        }

        this.$activeRowIndex.set(index);
        const selected = this.#asSelectedArray(this.selectedItems);

        if (event.shiftKey && selected.length) {
            this.#rangeBase ??= selected;
            this.#extendSelectionTo(index);

            return;
        }

        this.#rangeBase = null;
        this.#gridAnchor = index;
        this.#toggle(item);
    }

    /**
     * The grid's keyboard (US7): Left and Right move one card in reading order, Up and Down a row,
     * Home and End to the ends; with Shift they extend the selection from the anchor. Enter and
     * Space toggle the focused card, and Shift+F10 or the ContextMenu key opens its actions. Busy
     * cards are passed over.
     *
     * @param event A keydown inside the grid.
     */
    protected onGridKeydown(event: KeyboardEvent): void {
        if (this.$disabled() || this.$readOnly() || MODIFIER_KEYS.has(event.key)) {
            return;
        }

        const card = (event.target as HTMLElement | null)?.closest<HTMLElement>(CARD_SELECTOR);
        const index = card ? this.#cards().indexOf(card) : -1;

        if (index === -1) {
            return;
        }

        const items = this.$items();

        if (GRID_MOVE_KEYS.has(event.key)) {
            // The arrows would otherwise scroll the listing (FR-032).
            event.preventDefault();

            if (event.shiftKey) {
                this.#rangeBase ??= this.#asSelectedArray(this.selectedItems);
                this.#gridAnchor ??= index;
            } else {
                this.#rangeBase = null;
            }

            const next = nextGridIndex({
                index,
                key: event.key,
                columns: this.measureColumnCount(),
                count: items.length,
                isSkipped: (candidate) => !this.#canSelect(items[candidate])
            });

            if (next === index) {
                return;
            }

            this.#cards()[next]?.focus();
            this.$activeRowIndex.set(next);

            if (event.shiftKey) {
                this.#extendSelectionTo(next);
            } else {
                this.#gridAnchor = next;
            }

            return;
        }

        if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();

            if (!this.#canSelect(items[index])) {
                return;
            }

            this.#rangeBase = null;
            this.#gridAnchor = index;
            this.#toggle(items[index]);

            return;
        }

        if (event.key === 'ContextMenu' || (event.key === 'F10' && event.shiftKey)) {
            event.preventDefault();
            this.#openMenuFromKeyboard(index);
        }
    }

    /**
     * A page change from the grid's paginator, reported like the table's. A refused one (a page is
     * already loading) puts the paginator back on the page showing.
     *
     * @param state The paginator's new state.
     */
    protected onGridPageChange(state: PaginatorState): void {
        if (this.$loading() || this.#pageChangeAccepted()) {
            this.#resetGridPaginator();

            return;
        }

        this.onPage({ first: state.first ?? 0, rows: state.rows ?? this.$rows() });
    }

    #resetGridPaginator(): void {
        const paginator = this.gridPaginator();

        if (!paginator) {
            return;
        }

        paginator.first = this.$offset();
        paginator.updatePageLinks();
        paginator.updatePaginatorState();
    }

    #canSelect(item: DotContentDriveBrowseItem | undefined): boolean {
        return (
            !!item &&
            !this.$disabled() &&
            !this.isBusy(item) &&
            !this.$unselectableSet().has(this.keyOf(item))
        );
    }

    /** Adds the item to the selection, or takes it out if it is there. */
    #toggle(item: DotContentDriveBrowseItem): void {
        const key = this.keyOf(item);
        const isSelected = this.$selectedKeys().has(key);

        if (this.$selectionMode() !== 'multiple') {
            this.onSelectionChange(isSelected ? null : item);

            return;
        }

        const selected = this.#asSelectedArray(this.selectedItems);

        this.onSelectionChange(
            isSelected ? selected.filter((entry) => this.keyOf(entry) !== key) : [...selected, item]
        );
    }

    /**
     * Opens the actions menu for the focused card. The menu places itself at a pointer position, so
     * one is made up at the card's top-left corner, where the keyboard user's attention already is.
     */
    #openMenuFromKeyboard(index: number): void {
        const card = this.#cards()[index];
        const item = this.$items()[index];

        if (!card || !item) {
            return;
        }

        const rect = card.getBoundingClientRect();
        const event = new MouseEvent('contextmenu', {
            clientX: rect.left + 16,
            clientY: rect.top + 16,
            bubbles: true,
            cancelable: true
        });

        this.onContextMenu(event, item);
    }

    /**
     * Handles first change event from the PrimeNG Table
     * Basically primeNG Table handles the change of the first on every OnChange
     * Making it lose the reference if you do a sort and do not handle this manually
     *
     * Check this issue to know if we are able to remove this function
     * since its a legacy issue that they are basically ignoring.
     * https://github.com/primefaces/primeng/issues/11898#issuecomment-1831076132
     */
    protected onFirstChange() {
        // Lazy only. `$offset` is the parent's cursor into a server-paged list; a non-lazy caller
        // holds every row, has no cursor and never binds it — so re-pinning `first` to a permanent
        // `0` snapped the table back to page one on every page change, leaving everything past the
        // first page unreachable.
        if (!this.$lazy()) {
            return;
        }

        const dataTable = this.dataTable();

        if (dataTable) {
            dataTable.first = this.$offset();
        }
    }
}
