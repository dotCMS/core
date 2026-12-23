import {
    Spectator,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';

import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';

import {
    DotContentDriveService,
    DotHttpErrorManagerService,
    DotLanguagesService,
    DotMessageService
} from '@dotcms/data-access';
import { LoggerService, SiteService, StringUtils } from '@dotcms/dotcms-js';
import { DotContentDriveSearchResponse } from '@dotcms/dotcms-models';
import {
    DotFilterBarComponent,
    DotFolderListViewComponent,
    DotLanguageFilterChipComponent
} from '@dotcms/ui';
import { createFakeContentlet, MockDotMessageService } from '@dotcms/utils-testing';

import { AddRelationshipsComponent } from './add-relationships.component';
import { AddRelationshipsSiteChipComponent } from './components/site-chip/add-relationships-site-chip.component';
import { AddRelationshipsInput } from './models/add-relationships.models';
import { ConstrainedIdentifiersService } from './store/constrained-identifiers.service';

/**
 * US1 — the dialog presents the shared search-and-filter surface.
 *
 * Scope note: these cases are about the *shell* — which pieces are on screen and which are
 * deliberately not. Selection behaviour is US2's, and the search request shape is US3's.
 */
describe('AddRelationshipsComponent — shared surface (US1)', () => {
    let spectator: Spectator<AddRelationshipsComponent>;

    const messageServiceMock = new MockDotMessageService({
        'dot.relationship.add.dialog.title': 'Select {0}',
        'dot.asset.picker.header.browse': 'Select Content',
        'dot.relationship.add.dialog.search.placeholder': 'Search by name...',
        'dot.relationship.add.dialog.confirm': 'Select',
        'dot.common.dialog.reject': 'Cancel',
        'dot.relationship.add.dialog.empty': 'No content found',
        'dot.file.relationship.dialog.content.already.related':
            'This content is already related to another item',
        'dot.file.relationship.dialog.content.already.related.to': 'Already related to {0}'
    });

    /**
     * Mutable for the same reason `searchMock` is: the TestBed is already instantiated by the time
     * a test body runs, so re-providing `DynamicDialogConfig` per test throws.
     */
    let input: AddRelationshipsInput;

    /**
     * `DotContentDriveService.search` already unwraps `entity` and returns the response itself,
     * whose page of rows is `list` — not `contentlets`. Getting this wrong makes every assertion
     * below pass or fail for reasons unrelated to what it is testing.
     */
    const emptyResponse: DotContentDriveSearchResponse = {
        list: [],
        contentCount: 0,
        folderCount: 0,
        hasMoreContent: false,
        hasMoreFolders: false,
        nextContentCursor: 0,
        nextFolderCursor: 0
    };

    /**
     * One mutable mock rather than a per-test provider override: the TestBed is already
     * instantiated by the time a test body runs, so `createComponent({ providers })` throws
     * "Cannot override provider when the test module has already been instantiated".
     */
    const searchMock = vi.fn();

    /**
     * Mutable for the same reason `searchMock` is. Returns "nothing is claimed" by default so the
     * tests that are not about cardinality are unaffected.
     */
    const constrainedMock = vi.fn();

    const createComponent = createComponentFactory({
        component: AddRelationshipsComponent,
        providers: [
            { provide: DotMessageService, useValue: messageServiceMock },
            {
                provide: DynamicDialogConfig,
                useValue: {
                    get data() {
                        return input;
                    }
                }
            },
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            mockProvider(DotContentDriveService, { search: searchMock }),
            mockProvider(ConstrainedIdentifiersService, { get: constrainedMock }),
            // The store enriches rows with their language; without this the load never resolves
            // and every assertion below sees an empty table.
            mockProvider(DotLanguagesService, { get: vi.fn().mockReturnValue(of([])) }),
            // Without a current site there is no browsable scope, and the store correctly declines
            // to search at all — every assertion here would then see an empty table.
            mockProvider(SiteService, { currentSite: { hostname: 'demo.dotcms.com' } }),
            // `dot-folder-list-view` renders dates, which pulls in
            // DotFormatDateService -> DotcmsConfigService -> LoggerService. Provided here rather
            // than stubbing the list, because "the shared list view is what renders" is the
            // assertion — a stub would make it vacuous.
            provideHttpClient(),
            provideHttpClientTesting(),
            LoggerService,
            StringUtils,
            // The site chip composes the shared site/folder browser, whose store reports failures
            // through this. Provided rather than stubbed away, because "the chip is the shared
            // browser" is one of the things this spec asserts.
            mockProvider(DotHttpErrorManagerService)
        ],
        detectChanges: false
    });

    /** Re-mounts the dialog against a given search response. */
    const mountWith = (response: DotContentDriveSearchResponse) => {
        searchMock.mockReturnValue(of(response));
        spectator = createComponent();
        // Twice: the first pass runs `ngOnInit`, which is what issues the search. The rows only
        // exist for the template on the pass after that.
        spectator.detectChanges();
        spectator.detectChanges();

        return spectator;
    };

    const withResults: DotContentDriveSearchResponse = {
        ...emptyResponse,
        list: [createFakeContentlet({ title: 'Content 1', inode: '1', identifier: 'id-1' })],
        contentCount: 1
    };

    beforeEach(() => {
        input = {
            contentTypeId: 'target-type-id',
            contentTypeName: 'Activity',
            selected: [],
            selectionMode: 'multiple'
        };
        searchMock.mockReset().mockReturnValue(of(emptyResponse));
        constrainedMock.mockReset().mockReturnValue(of(new Map<string, string>()));
        spectator = createComponent();
        spectator.detectChanges();
    });

    describe('the shared surface is what renders', () => {
        it('renders the shared filter bar rather than a relationship-specific filter popover', () => {
            expect(spectator.query(DotFilterBarComponent)).toBeTruthy();
        });

        it('renders a full-width search input', () => {
            expect(spectator.query(byTestId('add-relationships-search'))).toBeTruthy();
        });

        it('renders the shared list view for results, rather than a table of its own', () => {
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)).toBeTruthy();
        });

        /**
         * The design has no folder tree: content of an arbitrary content type is not folder-scoped,
         * so the folder scope is a chip. A sidebar here means the AssetPicker shell was reused
         * wholesale instead of the pieces.
         */
        it('renders NO folder-tree sidebar', () => {
            expect(spectator.query(byTestId('add-relationships-sidebar'))).toBeNull();
            expect(spectator.query('p-splitter')).toBeNull();
        });
    });

    describe('dialog chrome', () => {
        it('is titled "Select" plus the target content type', () => {
            expect(spectator.query(byTestId('dialog-title'))?.textContent?.trim()).toBe(
                'Select Activity'
            );
        });

        /** The Content Drive filter chip opens the dialog without knowing the target type. */
        it('falls back to "Select Content" when no content type name is given', () => {
            input = { ...input, contentTypeName: undefined };
            spectator = createComponent();
            spectator.detectChanges();

            expect(spectator.query(byTestId('dialog-title'))?.textContent?.trim()).toBe(
                'Select Content'
            );
        });

        /**
         * `dialog-close-btn` is the shared header's own testid, not one of ours. Asserting it is
         * what proves this dialog wears the shared chrome instead of hand-rolling a header.
         */
        it('offers a full-screen toggle and the shared close control in the header', () => {
            expect(spectator.query(byTestId('add-relationships-fullscreen'))).toBeTruthy();
            expect(spectator.query(byTestId('dialog-close-btn'))).toBeTruthy();
        });

        /** Dialog header controls are gray (secondary), never the primary blue. */
        it('draws the full-screen toggle gray (secondary)', () => {
            expect(
                spectator.query(byTestId('add-relationships-fullscreen'))?.querySelector('button')
            ).toHaveClass('p-button-secondary');
        });

        it('offers Cancel and Select in the footer', () => {
            expect(spectator.query(byTestId('add-relationships-cancel'))).toBeTruthy();
            expect(
                spectator.query(byTestId('add-relationships-confirm'))?.textContent?.trim()
            ).toBe('Select');
        });
    });

    describe('the chip row', () => {
        /**
         * Queried by **component class**, not by `data-testid`.
         *
         * A testid sits on the element whether or not Angular ever resolved it to a component, so
         * a testid-only assertion passes against a misspelled selector and the failure only shows
         * up as an NG8001 at build time. That is exactly what happened here once.
         */
        it('offers the site/folder and Locale chips when no content language is given', () => {
            expect(spectator.query(AddRelationshipsSiteChipComponent)).toBeTruthy();
            expect(spectator.query(DotLanguageFilterChipComponent)).toBeTruthy();
        });

        it('lists only the language of the content being edited, with no Locale chip', () => {
            input = { ...input, contentletContext: { languageId: 2 } };
            mountWith(withResults);

            expect(spectator.query(AddRelationshipsSiteChipComponent)).toBeTruthy();
            expect(spectator.query(DotLanguageFilterChipComponent)).toBeNull();
            expect(searchMock).toHaveBeenLastCalledWith(
                expect.objectContaining({ language: ['2'] })
            );
        });

        /**
         * FR-004. The target content type is a caller restriction, not a filter — offering the
         * chip would let the editor widen the result set past the relationship's own type, which
         * is the one thing this dialog must never allow.
         */
        it('does NOT offer the content-type chip', () => {
            expect(spectator.query(byTestId('add-relationships-content-type-chip'))).toBeNull();
        });

        /**
         * The bar's button returns the dialog to the locale and site it opened with; it never
         * empties anything, so "Clear all" would promise a state this dialog does not have.
         */
        it('labels the reset button for what it does', () => {
            expect(spectator.query(DotFilterBarComponent)?.$clearAllLabel()).toBe(
                'dot.relationship.add.dialog.reset.filters'
            );
        });
    });

    describe('empty states', () => {
        /**
         * The listing's empty state, not one of the dialog's own. An empty first page shows the
         * message alone, with no table header, as every listing does (#38379); the dialog's own
         * search and filters stay, and they are what get the editor out of an empty result.
         */
        it('shows the listing empty state, with no table, when a search matches nothing', () => {
            expect(spectator.query(byTestId('empty-state'))).toBeTruthy();
            expect(spectator.query(byTestId('header-row'))).toBeNull();
        });

        it('shows an empty state, not an error, when the target content type has no content', () => {
            expect(spectator.query(byTestId('empty-state'))).toBeTruthy();
            expect(spectator.query(byTestId('add-relationships-error'))).toBeNull();
        });

        it('shows results rather than the empty state when the search returns content', () => {
            mountWith(withResults);

            expect(spectator.query(byTestId('empty-state'))).toBeNull();
        });
    });

    /**
     * US2 — what the dialog closes with.
     *
     * The two outcomes are not interchangeable: `[]` means the editor confirmed an empty selection
     * and the relationship is emptied; `undefined` means they cancelled and it is left alone. Read
     * one as the other and either cancel wipes the field or confirming-empty does nothing.
     */
    describe('closing (US2)', () => {
        it('cancels with undefined, never with an empty array', () => {
            const ref = spectator.inject(DynamicDialogRef);

            spectator.click(
                spectator
                    .query(byTestId('dialog-close-btn'))
                    ?.querySelector('button') as HTMLElement
            );

            expect(ref.close).toHaveBeenCalledWith(undefined);
        });

        it('confirms with the whole selection, including items not on the current page', () => {
            const related = createFakeContentlet({
                inode: 'inode-9',
                identifier: 'id-9',
                title: 'Related elsewhere'
            });
            input = { ...input, selected: [related] };
            spectator = createComponent();
            spectator.detectChanges();

            const ref = spectator.inject(DynamicDialogRef);
            const confirm = spectator
                .query(byTestId('add-relationships-confirm'))
                ?.querySelector('button');
            spectator.click(confirm as HTMLElement);

            expect(ref.close).toHaveBeenCalledWith([related]);
        });

        it('confirms with an empty array when the editor unchecked everything', () => {
            const ref = spectator.inject(DynamicDialogRef);
            const confirm = spectator
                .query(byTestId('add-relationships-confirm'))
                ?.querySelector('button');
            spectator.click(confirm as HTMLElement);

            expect(ref.close).toHaveBeenCalledWith([]);
        });
    });

    /**
     * Manual-QA findings, 2026-09-11. Each of these is a defect that a green unit suite let through,
     * so each is asserted on **the thing the browser actually reads** rather than on internal state.
     */
    describe('QA findings', () => {
        /** T099 — the toggle must use the icon set every other dotCMS dialog uses. */
        it('renders the full-screen toggle as a Material Symbol, not a PrimeIcon', () => {
            const toggle = spectator.query(byTestId('add-relationships-fullscreen'));

            expect(toggle?.querySelector('.material-symbols-outlined')?.textContent?.trim()).toBe(
                'open_in_full'
            );
            expect(toggle?.querySelector('[class*="pi-window"]')).toBeNull();
        });

        /**
         * T103 — the store knowing what is selected is not enough.
         *
         * `dot-folder-list-view` is **controlled**: it renders the `selection` input and only
         * reports changes. The dialog seeded its store correctly and never passed it, so
         * already-related rows opened unchecked — FR-009 implemented everywhere except where the
         * editor could see it. Asserted on the list's input for that reason.
         */
        it('hands the already-related rows to the list as its selection', () => {
            const related = createFakeContentlet({
                inode: 'inode-9',
                identifier: 'id-9',
                title: 'Already related'
            });
            input = { ...input, selected: [related] };
            mountWith(withResults);

            const list = spectator.query(DotFolderListViewComponent);

            expect(list?.$selection()).toEqual([related]);
        });

        it('labels each locale with its name and ISO code, the format the field table uses', () => {
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)?.$localeFormat()).toBe(
                'nameAndCode'
            );
        });

        it('passes an empty selection when the field relates nothing', () => {
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)?.$selection()).toEqual([]);
        });

        /**
         * The same mistake as T103, one layer down.
         *
         * The store loaded the claimed identifiers and `toggleSelection` refused them, and the
         * store's own tests passed on `$isConstrained`. But nothing handed the set to the list, so
         * the row rendered exactly like the others: the control toggled under the cursor, the
         * editor confirmed, and the pick was dropped with nothing on screen to explain it.
         *
         * Asserted on the list's input, because that is the only place the refusal becomes
         * visible.
         */
        it('hands the claimed identifiers to the list as its unselectable rows', () => {
            constrainedMock.mockReturnValue(of(new Map([['id-1', '']])));
            input = {
                ...input,
                cardinality: 2,
                isParentField: true,
                parentContentTypeId: 'parent-type',
                fieldVariable: 'rel'
            };
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)?.$unselectable()).toEqual(['id-1']);
        });

        /**
         * A greyed-out row with nothing saying why reads as a fault (#37958). Each refused row
         * names the item that already holds it, or says so generically when that item has no
         * title.
         */
        it('tells the list why each claimed row is refused, naming the item that holds it', () => {
            constrainedMock.mockReturnValue(
                of(
                    new Map([
                        ['id-1', 'Parent A'],
                        ['id-2', '']
                    ])
                )
            );
            input = {
                ...input,
                cardinality: 2,
                isParentField: true,
                parentContentTypeId: 'parent-type',
                fieldVariable: 'rel'
            };
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)?.$unselectableReasons()).toEqual({
                'id-1': 'Already related to Parent A',
                'id-2': 'This content is already related to another item'
            });
        });

        it('leaves every row selectable when nothing is claimed', () => {
            mountWith(withResults);

            expect(spectator.query(DotFolderListViewComponent)?.$unselectable()).toEqual([]);
        });

        /**
         * The paginator and the request have to agree on what page means.
         *
         * `dot-folder-list-view` emits `page` already 1-based (`Math.floor(first / rows) + 1`,
         * falling back to 1) and the store takes it 1-based. Adding one on the way through sent
         * every request a page ahead of the footer: the cursor for that page had never been
         * bookmarked, so the request fell back to `contentCursor: 0` and re-fetched the first page
         * while the paginator showed the second. Paging forward through a large content type
         * silently showed the same rows over and over.
         *
         * Asserted on the store's page, because that is what `buildRequest` reads — a spy on
         * `setPage` would have passed with the wrong number in it.
         */
        it('moves to the page the footer asked for, not one past it', () => {
            mountWith(withResults);

            const list = spectator.query(DotFolderListViewComponent);
            // What the shared list emits when "next" is pressed from page one at 20 rows.
            list?.paginate.emit({ first: 20, rows: 20, page: 2 });
            spectator.detectChanges();

            expect(spectator.component.store.page().number).toBe(2);
        });

        /**
         * The third of the list's outputs. `paginate` has two cases and `selectionChange` several;
         * this one had none, and it is the one that translates PrimeNG's numeric order into the
         * store's vocabulary — a translation is exactly where a silent inversion hides.
         */
        it('translates the list sort into the store vocabulary', () => {
            mountWith(withResults);

            spectator.query(DotFolderListViewComponent)?.sort.emit({ field: 'title', order: 1 });
            spectator.detectChanges();

            expect(spectator.component.store.sort()).toEqual({ field: 'title', order: 'asc' });
        });

        it('reads any order other than ascending as descending', () => {
            mountWith(withResults);

            spectator.query(DotFolderListViewComponent)?.sort.emit({ field: 'title', order: -1 });
            spectator.detectChanges();

            expect(spectator.component.store.sort()).toEqual({ field: 'title', order: 'desc' });
        });

        /**
         * An empty search renders no table, so the list's rows-per-page picker is rebuilt when
         * results come back. Bound from the store, it comes back at the size the store fetches
         * instead of the list's default 20.
         */
        it('gives the list the page size the store fetches', () => {
            mountWith(withResults);

            spectator.query(DotFolderListViewComponent)?.paginate.emit({
                first: 0,
                rows: 40,
                page: 1
            });
            spectator.detectChanges();

            expect(spectator.query(DotFolderListViewComponent)?.$rows()).toBe(40);
        });

        /** Same as the page size: the rebuilt table shows the sort the store fetches. */
        it('gives the list the sort the store fetches', () => {
            mountWith(withResults);

            spectator.query(DotFolderListViewComponent)?.sort.emit({ field: 'title', order: 1 });
            spectator.detectChanges();

            const list = spectator.query(DotFolderListViewComponent);
            expect(list?.$sortField()).toBe('title');
            expect(list?.$sortOrder()).toBe(1);
        });

        it('stays on the first page when the list reports no page', () => {
            mountWith(withResults);

            spectator.query(DotFolderListViewComponent)?.paginate.emit({ first: 0, rows: 20 });
            spectator.detectChanges();

            expect(spectator.component.store.page().number).toBe(1);
        });
    });
});
