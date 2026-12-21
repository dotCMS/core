import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { By } from '@angular/platform-browser';

import { LazyLoadEvent } from 'primeng/api';
import { Table, TableCheckbox, TableHeaderCheckbox } from 'primeng/table';
import { Tooltip } from 'primeng/tooltip';

import { DotFormatDateService, DotLanguagesService, DotMessageService } from '@dotcms/data-access';
import { DotcmsConfigService } from '@dotcms/dotcms-js';
import { DotContentDriveItem, DotLanguage } from '@dotcms/dotcms-models';
import { DotcmsConfigServiceMock, MockDotMessageService } from '@dotcms/utils-testing';

import { DOT_DRAG_ITEM, HEADER_COLUMNS } from './constants';
import { DotFolderListViewComponent } from './dot-folder-list-view.component';
import { mockItems } from './mocks';

// Mock DragEvent since it's not available in Jest environment
class DragEventMock extends Event {
    override preventDefault = vi.fn();
    override stopPropagation = vi.fn();
    dataTransfer: {
        effectAllowed?: string;
        setData?: ReturnType<typeof vi.fn>;
        setDragImage?: ReturnType<typeof vi.fn>;
        types?: string[];
        files?: FileList | File[];
    } | null = null;

    constructor(type: string) {
        super(type);
        this.dataTransfer = {
            effectAllowed: '',
            setData: vi.fn(),
            setDragImage: vi.fn(),
            types: [],
            files: []
        };
    }
}

// Override global DragEvent with our mock
(global as unknown as { DragEvent: typeof DragEventMock }).DragEvent = DragEventMock;

// Helper function to create properly mocked drag event
function createDragStartEvent(): DragEvent {
    return new DragEvent('dragstart');
}

// Helper function to create drag over event with internal drag type
function createDragOverEvent(types: string[] = [DOT_DRAG_ITEM]): DragEvent {
    const event = new DragEvent('dragover');
    Object.defineProperty(event, 'dataTransfer', {
        value: {
            types,
            files: []
        },
        writable: true
    });
    return event;
}

// Helper function to create drag over event with files
function createFileDragOverEvent(files: File[] = []): DragEvent {
    const event = new DragEvent('dragover');
    Object.defineProperty(event, 'dataTransfer', {
        value: {
            types: ['Files'],
            files
        },
        writable: true
    });
    return event;
}

const mockLanguages: DotLanguage[] = [
    {
        id: 1,
        language: 'English',
        languageCode: 'en',
        isoCode: 'en-us',
        countryCode: 'US',
        country: 'United States'
    },
    {
        id: 2,
        language: 'Spanish',
        languageCode: 'es',
        isoCode: 'es-es',
        countryCode: 'ES',
        country: 'Spain'
    }
];

describe('DotFolderListViewComponent', () => {
    let spectator: Spectator<DotFolderListViewComponent>;

    const createComponent = createComponentFactory({
        component: DotFolderListViewComponent,
        imports: [],
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    Folder: 'Folder',
                    Published: 'Published',
                    Archived: 'Archived',
                    Revision: 'Revision',
                    Draft: 'Draft',
                    New: 'New',
                    'content-drive.list-view.edited-by.unknown': 'Unknown user'
                })
            },
            mockProvider(DotcmsConfigService, new DotcmsConfigServiceMock()),
            mockProvider(DotFormatDateService),
            mockProvider(DotLanguagesService, {
                get: vi.fn(() => of(mockLanguages))
            }),
            provideHttpClient()
        ],
        declarations: [],
        detectChanges: true
    });

    beforeEach(() => {
        // Mounted on a page of items: an empty first page shows the empty state, not the table
        // (#38379), and most of what follows is about the table. The empty cases set their own.
        spectator = createComponent({ props: { items: mockItems } as never });
    });

    describe('Input Properties', () => {
        it('should set items input property', () => {
            spectator.setInput('items', mockItems);

            expect(spectator.component.$items()).toEqual(mockItems);
        });

        it('should set totalItems input property', () => {
            const mockTotalItems = 10;

            spectator.setInput('totalItems', mockTotalItems);

            expect(spectator.component.$totalItems()).toEqual(mockTotalItems);
        });

        it('should set loading input property', () => {
            spectator.setInput('loading', true);

            expect(spectator.component.$loading()).toBe(true);
        });

        it('should set offset input property', () => {
            spectator.setInput('offset', 20);

            expect(spectator.component.$offset()).toBe(20);
        });
    });

    describe('Languages Service', () => {
        it('should call languages service on init', () => {
            const languagesService = spectator.inject(DotLanguagesService);

            expect(languagesService.get).toHaveBeenCalled();
        });

        it('should populate languagesMap with languages from service', () => {
            const languagesMap = spectator.component.state.languagesMap();

            expect(languagesMap.size).toBe(2);
            expect(languagesMap.get(1)).toEqual(mockLanguages[0]);
            expect(languagesMap.get(2)).toEqual(mockLanguages[1]);
        });

        it('should convert languages array to Map with id as key', () => {
            const languagesMap = spectator.component.state.languagesMap();

            expect(languagesMap.get(1)?.language).toBe('English');
            expect(languagesMap.get(1)?.languageCode).toBe('en');
            expect(languagesMap.get(2)?.language).toBe('Spanish');
            expect(languagesMap.get(2)?.languageCode).toBe('es');
        });
    });

    describe('Output Properties', () => {
        it('should emit selectionChange event when selection changes', () => {
            spectator.setInput('items', mockItems);

            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');
            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));

            spectator.triggerEventHandler(table, 'selectionChange', mockItems);

            expect(selectionChangeSpy).toHaveBeenCalledWith(mockItems);
        });

        it('should emit paginate event when page changes', () => {
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));

            spectator.setInput('loading', false);

            spectator.triggerEventHandler(table, 'onPage', { first: 10, rows: 10 });

            expect(paginateSpy).toHaveBeenCalledWith({ first: 10, rows: 10, page: 2 });
        });

        it('should emit sort event when sort changes', () => {
            const sortSpy = vi.spyOn(spectator.component.sort, 'emit');
            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));

            spectator.triggerEventHandler(table, 'onSort', { field: 'title', order: 1 });

            expect(sortSpy).toHaveBeenCalledWith({ field: 'title', order: 1 });
        });
    });

    describe('DOM', () => {
        it('should show the table', () => {
            const table = spectator.query(byTestId('table'));

            expect(table).toBeTruthy();
        });

        describe('Header', () => {
            it('should show the header', () => {
                const header = spectator.query(byTestId('header-row'));

                expect(header).toBeTruthy();
            });

            it('should show sortable columns with sort icon', () => {
                const sortableColumnsCount = HEADER_COLUMNS.filter((col) => col.sortable).length;
                const sortableColumns = spectator.queryAll(byTestId('header-column-sortable'));
                const sortIcons = spectator.queryAll(byTestId('sort-icon'));

                expect(sortableColumns.length).toBe(sortableColumnsCount);
                expect(sortIcons.length).toBe(sortableColumnsCount);
            });

            it('should show not sortable columns', () => {
                const notSortableColumnsCount = HEADER_COLUMNS.filter(
                    (col) => !col.sortable
                ).length;
                const notSortableColumns = spectator.queryAll(
                    byTestId('header-column-not-sortable')
                );

                expect(notSortableColumns.length).toBe(notSortableColumnsCount);
            });

            it('should have a checkbox column', () => {
                const checkboxColumn = spectator.query(byTestId('header-checkbox'));

                expect(checkboxColumn).toBeTruthy();
            });
        });
    });

    describe('Styles and Pagination', () => {
        // An empty first page draws no table: with many extra columns its header alone was wider
        // than the screen, so the listing scrolled sideways and the message went with it (#38379).
        // The grid view already shows its empty state on its own; the table does the same.
        it('should show only the empty state, with no table, when the first page has no items', () => {
            spectator.setInput('loading', false);
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 0);
            spectator.setInput('offset', 0);
            spectator.detectChanges();

            expect(spectator.query(byTestId('table'))).toBeNull();
            expect(spectator.query(byTestId('empty-state'))?.textContent).toContain(
                'content.drive.empty.state.title'
            );
        });

        it('should keep the table, with its loading rows, while an empty listing loads', () => {
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 0);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('table'))).toBeTruthy();
        });

        it('should bring the table back when items arrive', () => {
            spectator.setInput('loading', false);
            spectator.setInput('items', []);
            spectator.detectChanges();

            spectator.setInput('items', mockItems);
            spectator.setInput('totalItems', mockItems.length);
            spectator.detectChanges();

            expect(spectator.query(byTestId('table'))).toBeTruthy();
        });

        // Past the first page the paginator is the way back: a page emptied by a delete or a
        // workflow action keeps the table and its paging.
        it('should keep the table and its paginator on an empty page past the first', () => {
            spectator.setInput('loading', false);
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 40);
            spectator.setInput('offset', 20);
            spectator.detectChanges();

            expect(spectator.query(byTestId('table'))).toBeTruthy();
            expect(spectator.query('.p-paginator')).toBeTruthy();
        });

        // A search can stop at its scan budget with no rows yet and more beyond: the server still
        // counts them, so the paginator is the way to reach them.
        it('should keep the table and its paginator when an empty page still has results to page to', () => {
            spectator.setInput('loading', false);
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 25);
            spectator.setInput('offset', 0);
            spectator.detectChanges();

            expect(spectator.query(byTestId('table'))).toBeTruthy();
            expect(spectator.query('.p-paginator')).toBeTruthy();
        });

        // The table is rebuilt when results come back after an empty page; scrolling it must still
        // be reported, which is what closes Content Drive's context menu.
        it('should report scrolling of a table rebuilt after an empty page', () => {
            spectator.setInput('loading', false);
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 0);
            spectator.detectChanges();
            spectator.setInput('items', mockItems);
            spectator.setInput('totalItems', mockItems.length);
            spectator.detectChanges();
            const scrollSpy = vi.spyOn(spectator.component.scroll, 'emit');

            const scrollEvent = new Event('scroll');
            (spectator.query('.p-datatable-table-container') as HTMLElement).dispatchEvent(
                scrollEvent
            );

            expect(scrollSpy).toHaveBeenCalledWith(scrollEvent);
        });

        it('should always show pagination regardless of totalItems', () => {
            spectator.setInput('totalItems', 20);
            spectator.detectChanges();

            // Paginator is always rendered ([paginator]="true")
            const paginator = spectator.query('.p-paginator');
            expect(paginator).toBeTruthy();
        });

        it('should emit paginate event when calling onPage', () => {
            spectator.setInput('totalItems', 50); // Enable pagination
            spectator.detectChanges();

            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            const mockEvent = { first: 20, rows: 20 };
            spectator.component.onPage(mockEvent);
            spectator.detectChanges();

            expect(paginateSpy).toHaveBeenCalledWith({ ...mockEvent, page: 2 });
        });

        it('should sync table first value when firstChange event is emitted', () => {
            spectator.setInput('offset', 40);
            spectator.setInput('totalItems', 50); // Enable pagination so table renders
            spectator.detectChanges();

            // Mock the dataTable viewChild to return a mock table
            const mockTable = { first: 0 };
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => mockTable,
                writable: true
            });

            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));
            spectator.triggerEventHandler(table, 'firstChange', null);

            expect(mockTable.first).toBe(40);
        });

        it('should not throw when firstChange event is emitted without table instance', () => {
            spectator.setInput('offset', 40);
            spectator.setInput('totalItems', 50);
            spectator.detectChanges();

            // Mock the dataTable viewChild to return undefined
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => undefined,
                writable: true
            });

            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));

            expect(() => spectator.triggerEventHandler(table, 'firstChange', null)).not.toThrow();
        });
    });

    /**
     * Row identity. The browsing grid keys on `identifier`, but language variants of one contentlet
     * share an identifier and differ only by inode — and inodes are what bulk actions fire on. A
     * caller that acts per variant has to be able to key on `inode` instead.
     */
    /**
     * Which rows an operation is currently running on. Narrower than `loading`, which says the whole
     * listing is being fetched.
     */
    describe('edited by', () => {
        it("should name an unknown editor in the product's words, in the cell and on hover", () => {
            // Not the English literal: the fallback is user-facing text like any other.
            spectator.setInput('items', [{ ...mockItems[0], modUserName: undefined }]);
            spectator.detectChanges();

            const cell = spectator.query(byTestId('item-mod-user-name'));

            expect(cell?.textContent?.trim()).toBe('Unknown user');
            expect(cell?.getAttribute('title')).toBe('Unknown user');
        });
    });

    describe('wrapLabels', () => {
        const longTitle = 'demo-drawing-with-a-name-longer-than-its-column.png';
        const longEditor = 'My Project Manager With A Long Name';

        beforeEach(() => {
            spectator.setInput('items', [
                { ...mockItems[0], title: longTitle, modUserName: longEditor }
            ]);
            spectator.setInput('loading', false);
        });

        it('should clip the name and the editor to one line by default', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-title-text'))).toHaveClass('truncate');
            expect(spectator.query(byTestId('item-mod-user-name'))).toHaveClass('truncate');
            expect(spectator.query(byTestId('item-mod-user-name-text'))).toBeNull();
        });

        it('should wrap the name and the editor to two lines instead of clipping them at one', () => {
            spectator.setInput('wrapLabels', true);
            spectator.detectChanges();

            const title = spectator.query(byTestId('item-title-text'));
            const editorCell = spectator.query(byTestId('item-mod-user-name'));
            const editor = spectator.query(byTestId('item-mod-user-name-text'));

            expect(title).toHaveClass('line-clamp-2', 'wrap-anywhere');
            expect(title).not.toHaveClass('truncate');
            expect(title).toHaveText(longTitle);
            expect(title?.getAttribute('title')).toBe(longTitle);

            // `line-clamp` sets `display: -webkit-box`, which would stop the cell being a cell, so
            // the clamp goes on an inner element.
            expect(editorCell).not.toHaveClass('truncate');
            expect(editorCell?.getAttribute('title')).toBe(longEditor);
            expect(editor).toHaveClass('line-clamp-2', 'wrap-anywhere');
            expect(editor).toHaveText(longEditor);
        });
    });

    describe('current page report', () => {
        // The report template the component hands PrimeNG, not PrimeNG's rendered markup.
        const pageReport = () => spectator.query(Table)?.currentPageReportTemplate;

        it('should report the page being fetched while the first count is still loading', () => {
            // The count arrives with the rows, so on every first load PrimeNG has no records to
            // divide into pages and reported "Page 0" until the response landed (#38965).
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 0);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            expect(pageReport()).toBe('Page 1');
        });

        it('should report the page at the requested offset while its count is still loading', () => {
            spectator.setInput('items', []);
            spectator.setInput('totalItems', 0);
            spectator.setInput('rows', 20);
            spectator.setInput('offset', 40);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            expect(pageReport()).toBe('Page 3');
        });

        it('should let PrimeNG fill in the current page once there is a count', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('totalItems', 50);
            spectator.setInput('rows', 20);
            spectator.setInput('offset', 20);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(pageReport()).toBe('Page {currentPage}');
        });
    });

    describe('busyRows', () => {
        const busyItem = { ...mockItems[0], inode: 'busy-inode' };

        beforeEach(() => {
            spectator.setInput('items', [busyItem]);
            spectator.setInput('loading', false);
        });

        it('should leave rows unmarked when nothing is running', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('row-busy'))).toBeFalsy();
        });

        it('should mark a row whose inode is running', () => {
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('row-busy'))).toBeTruthy();
        });

        it('should mark a row named by its identifier rather than its inode', () => {
            // The sidebar tree's `isNodeInFlight` matches on either key, and the two surfaces are
            // meant to give one answer (FR-014). A run registers both because the search service
            // only backfills `inode` from `identifier` when the API returned none — so a producer
            // that sends only the identifier would otherwise mark the folder in the tree and leave
            // it live here.
            spectator.setInput('busyRows', [busyItem.identifier]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('row-busy'))).toBeTruthy();
        });

        it('should keep a busy row readable rather than replacing it', () => {
            // The whole point. Swapping it for a skeleton would repeat, one row at a time, the bug
            // this feature removes: the row the author wants to watch is the one that vanishes.
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-title-text'))).toBeTruthy();
            expect(spectator.query(byTestId('loading-row'))).toBeFalsy();
        });

        it('should keep the title cell’s shape when a row is busy', () => {
            // Regression: the marker first *replaced* the thumbnail's container rather than its
            // contents. That container is the title cell's first grid column and it is sized, so
            // removing it collapsed the column and the row visibly lost its layout. Counting the
            // cell's direct children pins the grid's shape without asserting any styling.
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            // The box must survive, with the marker inside it. Counting the cell's children does
            // NOT catch this - the broken version still rendered exactly one element there, just
            // an unsized one - which is why this asserts the container itself is still present.
            const box = spectator.query(byTestId('item-thumbnail-box'));

            expect(box).toBeTruthy();
            expect(box?.querySelector('[data-testid="row-busy"]')).toBeTruthy();
        });

        it('should report a busy row to assistive technology', () => {
            // #37063 FR-014a. The marking is conveyed by reduced opacity and disabled pointer
            // events, both of which reach one sense only. For an operation that permanently
            // destroys things, an author who cannot see the marking must still be told the row is
            // busy before they act on it.
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-row'))?.getAttribute('aria-busy')).toBe('true');
        });

        it('should not report an untouched row as busy', () => {
            spectator.setInput('busyRows', ['some-other-inode']);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-row'))?.getAttribute('aria-busy')).toBeNull();
        });

        it('should leave rows the operation is not touching alone', () => {
            spectator.setInput('busyRows', ['some-other-inode']);
            spectator.detectChanges();

            expect(spectator.query(byTestId('row-busy'))).toBeFalsy();
        });

        it('should stop a busy row being selected into another action', () => {
            // Asserted through the output rather than the checkbox's markup: what matters is that
            // the row cannot join a second action while the first is still running on it.
            const selectionChange = vi.fn();

            spectator.output('selectionChange').subscribe(selectionChange);
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            spectator.click(spectator.query(byTestId('item-checkbox')));
            spectator.detectChanges();

            expect(selectionChange).not.toHaveBeenCalled();
        });

        it('should not announce each row it marks', () => {
            // The toolbar indicator is the polite live region for a run. A row marker that also
            // announced would repeat the same news once per row.
            spectator.setInput('busyRows', [busyItem.inode]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('row-busy'))?.getAttribute('aria-live')).toBe('off');
        });
    });

    describe('dataKey', () => {
        const variantA = { ...mockItems[0], identifier: 'shared-id', inode: 'inode-en' };
        const variantB = { ...mockItems[0], identifier: 'shared-id', inode: 'inode-es' };

        it('should key rows on identifier by default', () => {
            expect(spectator.query(Table).dataKey).toBe('identifier');
        });

        it('should treat rows sharing an identifier as the same row by default', () => {
            // Not a defect for the grid — it lists one row per identifier — but it is exactly why
            // the default cannot be reused where variants are listed separately.
            spectator.setInput('items', [variantA, variantB]);
            spectator.setInput('selection', [variantA]);
            spectator.detectChanges();

            const table = spectator.query(Table);

            expect(table.isSelected(variantA)).toBe(true);
            expect(table.isSelected(variantB)).toBe(true);
        });

        it('should distinguish rows sharing an identifier when keyed on inode', () => {
            spectator.setInput('items', [variantA, variantB]);
            spectator.setInput('dataKey', 'inode');
            spectator.setInput('selection', [variantA]);
            spectator.detectChanges();

            const table = spectator.query(Table);

            expect(table.isSelected(variantA)).toBe(true);
            expect(table.isSelected(variantB)).toBe(false);
        });
    });

    /**
     * Rows the caller will not accept.
     *
     * The bug this exists for: refusing the pick only in the caller's handler leaves the control
     * toggling under the cursor. The user checks a row, sees it checked, confirms — and nothing is
     * added, with no message. So the assertions here are on what the row **renders**, not on the
     * set the component holds.
     */
    describe('unselectable', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('unselectable', [mockItems[0].identifier]);
            spectator.detectChanges();
        });

        it('should disable the control of a refused row only', () => {
            const controls = spectator.queryAll('[data-testId="item-checkbox"] input');

            expect(controls.length).toBeGreaterThan(1);
            expect((controls[0] as HTMLInputElement).disabled).toBe(true);
            expect((controls[1] as HTMLInputElement).disabled).toBe(false);
        });

        it('should mark the refused row aria-disabled and leave the others alone', () => {
            const rows = spectator.queryAll('[data-testId="item-row"]');

            expect(rows[0].getAttribute('aria-disabled')).toBe('true');
            expect(rows[1].getAttribute('aria-disabled')).toBeNull();
        });

        it('should still render the refused row — it exists, it is just not pickable', () => {
            expect(spectator.queryAll('[data-testId="item-row"]').length).toBe(mockItems.length);
        });

        it('should refuse the row to the table itself, so a range cannot sweep it in', () => {
            // `pSelectableRowDisabled` is what keeps shift-click and the table's own range
            // shortcuts off the row. Without it the control looks disabled and a range still
            // selects it.
            expect(spectator.queryAll('[data-testId="item-row"]')[0]).toHaveClass('opacity-50');
        });

        /**
         * Why a row is refused is the caller's to say (`unselectableReasons`, keyed like
         * `unselectable`). A greyed-out row with nothing explaining it reads as a fault, so the
         * reason shows on hover and is read out with the row.
         */
        describe('with a reason', () => {
            const REASON = 'Already related to Parent A';
            const tooltipOf = (row: Element) =>
                spectator.debugElement
                    .queryAll(By.directive(Tooltip))
                    .find((d) => d.nativeElement === row)
                    ?.injector.get(Tooltip);

            beforeEach(() => {
                spectator.setInput('unselectableReasons', { [mockItems[0].identifier]: REASON });
                spectator.detectChanges();
            });

            it('should show the reason as the refused row tooltip', () => {
                const tooltip = tooltipOf(spectator.queryAll('[data-testId="item-row"]')[0]);

                expect(tooltip?.content).toBe(REASON);
                expect(tooltip?.disabled).toBeFalsy();
            });

            it('should read the reason out with the refused row', () => {
                const row = spectator.queryAll('[data-testId="item-row"]')[0];

                expect(row.querySelector('[data-testId="item-unselectable-reason"]')).toHaveText(
                    REASON
                );
            });

            it('should give a selectable row no reason and no tooltip', () => {
                const row = spectator.queryAll('[data-testId="item-row"]')[1];

                expect(row.querySelector('[data-testId="item-unselectable-reason"]')).toBeNull();
                expect(tooltipOf(row)?.disabled ?? true).toBeTruthy();
            });
        });

        it('should show no reason for a refused row the caller gave none for', () => {
            const row = spectator.queryAll('[data-testId="item-row"]')[0];

            expect(row.querySelector('[data-testId="item-unselectable-reason"]')).toBeNull();
        });

        it('should leave every row selectable when nothing is refused', () => {
            spectator.setInput('unselectable', []);
            spectator.detectChanges();

            const controls = spectator.queryAll('[data-testId="item-checkbox"] input');

            expect(controls.every((c) => !(c as HTMLInputElement).disabled)).toBe(true);
        });
    });

    /**
     * Where the rows come from. The grid is lazy: it holds one page and asks the parent for the
     * next. A caller that already has every row in memory pages locally instead.
     */
    describe('lazy', () => {
        /** More rows than fit on a page, so paging is observable. */
        const manyItems = Array.from({ length: 25 }, (_, index) => ({
            ...mockItems[0],
            identifier: `id-${index}`,
            inode: `inode-${index}`,
            // Distinct titles so a test can tell *which* page it is looking at, not just how many
            // rows it has.
            title: `Item ${index}`
        }));

        it('should delegate paging to the parent by default', () => {
            expect(spectator.query(Table).lazy).toBe(true);
        });

        it('should honour the offset when paging an in-memory list', () => {
            // The discriminating behaviour. PrimeNG slices to `rows` either way, but pins the slice
            // to index 0 while lazy — the parent is expected to have fetched the right page. Only a
            // non-lazy table moves through a list it already holds.
            spectator.setInput('items', manyItems);
            spectator.setInput('offset', 20);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            // Page two of twenty-five: the last five rows, not the first twenty over again.
            expect(spectator.queryAll(byTestId('item-row')).length).toBe(5);
        });

        it('should reach page two without the caller binding an offset', () => {
            // A non-lazy caller has no reason to bind `offset` — it holds every row and does not
            // fetch pages. `onFirstChange` used to pin `first` back to `$offset()` (still 0) on
            // every page change, so the paginator advanced and snapped straight back, leaving
            // everything past row 20 unreachable.
            spectator.setInput('items', manyItems);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            spectator.click('.p-paginator-next');
            spectator.detectChanges();

            const titles = spectator
                .queryAll(byTestId('item-title-text'))
                .map((cell) => cell.textContent.trim());

            // Page two of twenty-five holds the last five rows.
            expect(titles.length).toBe(5);
            expect(titles[0]).toBe(manyItems[20].title);
        });

        it('should keep an in-memory list in the order it was given', () => {
            // The grid opens sorted by modDate desc, which is right for browsing a page of results.
            // A non-lazy caller has already chosen an order — the action preview's rows are the
            // user's selection, in the order the grid showed it — and PrimeNG sorts non-lazy data
            // on render, so that default silently reshuffled it.
            const chosenOrder = [
                {
                    ...mockItems[0],
                    identifier: 'older',
                    inode: 'older',
                    title: 'Chosen first',
                    modDate: '2020-01-01T00:00:00Z'
                },
                {
                    ...mockItems[0],
                    identifier: 'newer',
                    inode: 'newer',
                    title: 'Chosen second',
                    modDate: '2030-01-01T00:00:00Z'
                }
            ];

            spectator.setInput('items', chosenOrder);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(
                spectator
                    .queryAll(byTestId('item-title-text'))
                    .map((cell) => cell.textContent.trim())
            ).toEqual(['Chosen first', 'Chosen second']);
        });

        it('should not reorder the array the caller passed in', () => {
            // PrimeNG's non-lazy path sorts `value` **in place** (`sortSingle`), and the array a
            // caller hands over is the one it holds itself — for the action preview, the very array
            // behind `$previewItems()` and the parent's included set. Reordering it from outside
            // Angular would be a side effect on the caller's own state, not just a display choice.
            const given = [
                { ...mockItems[0], inode: 'older', title: 'Chosen first', modDate: '2020-01-01' },
                { ...mockItems[0], inode: 'newer', title: 'Chosen second', modDate: '2030-01-01' }
            ];
            const originalOrder = [...given];

            spectator.setInput('items', given);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(given).toEqual(originalOrder);
        });

        it('should not ask the parent to fetch a page it already holds', () => {
            // `paginate` means "fetch me this page from the server" — a request a caller holding
            // every row cannot satisfy, and it also resets the skeleton rows on each page turn.
            spectator.setInput('items', manyItems);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.click('.p-paginator-next');
            spectator.detectChanges();

            expect(paginateSpy).not.toHaveBeenCalled();
        });

        it('should still ask the parent to fetch a page while lazy', () => {
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', false);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.component.onPage({ first: 20, rows: 20 });

            expect(paginateSpy).toHaveBeenCalled();
        });

        it('should not ask for another page while a search is in flight', () => {
            // The paginator stays mounted while rows are swapped for skeletons, so an ungated click
            // fires a second search for a page the user cannot see yet, and whichever response lands
            // last wins regardless of which page was actually requested.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', true);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.component.onPage({ first: 20, rows: 20 });

            expect(paginateSpy).not.toHaveBeenCalled();
        });

        it('should ask for the page again once the search settles', () => {
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', true);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.setInput('loading', false);
            spectator.detectChanges();
            spectator.component.onPage({ first: 20, rows: 20 });

            expect(paginateSpy).toHaveBeenCalledWith({ first: 20, rows: 20, page: 2 });
        });

        it('should not fire a second request from a rapid second click before loading catches up', () => {
            // `loading` only flips to `true` after this component's `paginate` output round-trips
            // through the caller's store, at least one microtask away. A second `onPage` call in
            // that gap must not slip past the `$loading()` guard the way a real fast double click
            // would (issue #37212) -- exercised here without advancing the input at all, which is
            // the whole point: this proves the guard does not depend on `loading` having caught up.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', false);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.component.onPage({ first: 20, rows: 20 });
            spectator.component.onPage({ first: 20, rows: 20 });

            expect(paginateSpy).toHaveBeenCalledTimes(1);
        });

        it('should accept a new page change once loading reflects the first one', () => {
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', false);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            spectator.component.onPage({ first: 20, rows: 20 });

            // The caller's store has now caught up and reflects the in-flight request.
            spectator.setInput('loading', true);
            spectator.detectChanges();

            // The caller's store has settled -- the local guard must have been released by the
            // `loading` transition above, not still be holding from the first click.
            spectator.setInput('loading', false);
            spectator.detectChanges();

            spectator.component.onPage({ first: 40, rows: 20 });

            expect(paginateSpy).toHaveBeenCalledTimes(2);
        });

        it('should take the paginator out of play while loading', () => {
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            expect(spectator.component.$ptConfig().pcPaginator.root.class).toContain(
                'pointer-events-none'
            );
            // Real DOM assertions, not just the computed pt object: issue #37212 QA follow-up #2
            // found that `paginator` is not a section PrimeNG's `p-table` recognizes for its
            // paginator sub-component (the real key is `pcPaginator`), so an earlier version of
            // this lockout never reached the rendered DOM even though the computed object above
            // looked correct -- CI stayed green because nothing here checked the actual button.
            const nextBtn = spectator.query('.p-paginator-next') as HTMLButtonElement;
            const prevBtn = spectator.query('.p-paginator-prev') as HTMLButtonElement;
            expect(nextBtn).toBeTruthy();
            expect(prevBtn.disabled).toBe(true);
            expect(nextBtn.disabled).toBe(true);
        });

        it('should leave the paginator usable once loading finishes', () => {
            // Offset 20 of 100 (a mid-list page, neither first nor last) rather than the default
            // 0: at offset 0 PrimeNG's own `isFirstPage()` natively disables Previous, which would
            // make this assertion pass for the wrong reason. This test is about our lockout getting
            // out of the way when unlocked, not about PrimeNG's boundary logic (found in review,
            // issue #37212 QA follow-up #3 -- `disabled: locked || undefined` used to leave a
            // `disabled: undefined` key behind when unlocked, and `Bind`'s effect treats that as
            // "clear the attribute", which overrode PrimeNG's own `isFirstPage()`/`isLastPage()`
            // disabling on every unlocked render, at every page, not just the boundaries).
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('offset', 20);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(spectator.component.$ptConfig().pcPaginator.root.class).toBe('');
            const prevBtn = spectator.query('.p-paginator-prev') as HTMLButtonElement;
            const nextBtn = spectator.query('.p-paginator-next') as HTMLButtonElement;
            expect(prevBtn.disabled).toBe(false);
            expect(nextBtn.disabled).toBe(false);
        });

        it('should disable Previous at the first page once unlocked', () => {
            // Two regressions this pins, in sequence. First (QA follow-up #3): `disabled: locked ||
            // undefined` still wrote a `disabled` key (value `undefined`) into the pt object when
            // unlocked. `Bind`'s effect iterates every present key, including ones whose value is
            // `undefined`, and clears the DOM attribute for it -- forcing the property to `false`
            // regardless of what PrimeNG's own `[disabled]="isFirstPage() || empty()"` binding had
            // just set, so Previous stayed clickable at offset 0.
            //
            // The fix for that (omit the key entirely when unlocked, leaving PrimeNG's own binding
            // in sole control) carried a second regression (QA follow-up #4, see the dedicated
            // transition test below): Angular's template binding only re-writes a property when its
            // own evaluated boolean differs from the value it last recorded, so once `pBind` forced
            // `disabled = true` while locked, unlocking anywhere `isFirstPage()` was already `false`
            // both before and after (any page but the first) left Previous stuck disabled forever.
            //
            // `prev`/`next` now compute the boundary themselves on every render, locked or not, so
            // there is exactly one writer of `disabled` and it is never omitted -- this test just
            // confirms the boundary computation itself is still correct after that change.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('offset', 0);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            const prevBtn = spectator.query('.p-paginator-prev') as HTMLButtonElement;
            expect(prevBtn.disabled).toBe(true);
        });

        it('should release Previous/Next after a loading transition that leaves the page unchanged', () => {
            // Issue #37212 QA follow-up #4: a real `loading: true -> false` transition at the SAME
            // offset (the common case -- offset updates together with `loading` turning true, so by
            // the time it turns back off the offset has already been sitting at its new value for
            // the whole request) used to leave Previous/Next stuck disabled on every page but the
            // first, because nothing but `pBind`'s own forced write was mutating the property and
            // omitting the key on unlock relied on PrimeNG's own binding to notice a change that, at
            // a mid-list page, never happened. Computing the boundary ourselves on every render
            // means `pBind` is exercised on the unlock render too, so this releases correctly.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('offset', 20);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            const prevBtn = () => spectator.query('.p-paginator-prev') as HTMLButtonElement;
            const nextBtn = () => spectator.query('.p-paginator-next') as HTMLButtonElement;
            expect(prevBtn().disabled).toBe(true);
            expect(nextBtn().disabled).toBe(true);

            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(prevBtn().disabled).toBe(false);
            expect(nextBtn().disabled).toBe(false);
        });

        it('should take the paginator out of play as soon as a click is accepted, before loading catches up', () => {
            // Issue #37212 QA follow-up #1: `$ptConfig` used to react only to `$loading()`, which
            // still reads `false` for at least one microtask after a click is accepted (see
            // `onPage`'s `#pageChangeAccepted` doc comment). A real second mouse click landing in
            // that gap is not stopped by CSS yet, so it reaches PrimeNG's own paginator button,
            // which mutates its internal current-page pointer synchronously regardless of what
            // `onPage` does with the event -- `onPage`'s guard blocks the resulting duplicate
            // request, but the paginator's Previous/Next disabled state is left desynced from the
            // page actually on screen (this is the failure Rafael's QA pass reported: only one
            // control looked disabled, and the other navigated to the wrong page). Gating
            // `$ptConfig` on `#pageChangeAccepted` too closes the gap at the DOM level instead of
            // trying to correct it after the fact.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            spectator.component.onPage({ first: 20, rows: 20 });
            spectator.detectChanges();

            // `loading` is still `false` here -- the caller's store has not round-tripped yet.
            expect(spectator.component.$loading()).toBe(false);
            expect(spectator.component.$ptConfig().pcPaginator.root.class).toContain(
                'pointer-events-none'
            );
            const prevBtn = spectator.query('.p-paginator-prev') as HTMLButtonElement;
            const nextBtn = spectator.query('.p-paginator-next') as HTMLButtonElement;
            expect(prevBtn.disabled).toBe(true);
            expect(nextBtn.disabled).toBe(true);
        });

        it('should ignore a real click on Previous while a page is loading, via PrimeNG DOM events, not just the programmatic onPage() call', () => {
            // Issue #37212 QA follow-up #2, Rafael's exact repro: click Next, then click Previous
            // while the page is still loading. Dispatches real clicks on the rendered PrimeNG
            // buttons (`.click()`), which exercises PrimeNG's own `changePage`/`onPageChange` chain
            // end to end -- calling `onPage()` directly, as the other tests in this suite do, never
            // reaches PrimeNG's internal button state at all, which is exactly why this class of
            // bug shipped green.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 100);
            spectator.setInput('offset', 0);
            spectator.setInput('loading', false);
            spectator.detectChanges();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            const nextBtn = () => spectator.query('.p-paginator-next') as HTMLButtonElement;
            const prevBtn = () => spectator.query('.p-paginator-prev') as HTMLButtonElement;

            spectator.click(nextBtn());
            spectator.detectChanges();
            expect(paginateSpy).toHaveBeenCalledTimes(1);

            // The caller's store round-trips: offset advances, loading flips true, as the real
            // shell does synchronously inside `onPaginate`.
            spectator.setInput('offset', 20);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            expect(prevBtn().disabled).toBe(true);
            expect(nextBtn().disabled).toBe(true);

            spectator.click(prevBtn());
            spectator.detectChanges();

            expect(paginateSpy).toHaveBeenCalledTimes(1);
        });

        it('should not fetch languages when the locale column is hidden', () => {
            // The preview is a second instance of this grid, built and torn down on every drill-in,
            // and it hides the locale column — so the map that request builds is never read.
            const languagesService = spectator.inject(DotLanguagesService, true);
            languagesService.get.mockClear();

            const scoped = createComponent({
                props: { items: mockItems, visibleColumns: ['title', 'live', 'contentType'] }
            });
            scoped.detectChanges();

            expect(languagesService.get).not.toHaveBeenCalled();
        });

        it('should fetch languages when the locale column is shown', () => {
            const languagesService = spectator.inject(DotLanguagesService, true);

            expect(languagesService.get).toHaveBeenCalled();
        });

        it('should count the in-memory list rather than the totalItems input', () => {
            // `totalItems` is the server's count and means nothing to a caller holding every row —
            // left at 0 here, which would collapse the paginator to a single page if it were used.
            spectator.setInput('items', manyItems);
            spectator.setInput('totalItems', 0);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(spectator.query(Table).totalRecords).toBe(manyItems.length);
        });

        it('should hide the paginator when an in-memory list fits on one page', () => {
            // Dead weight on a short confirmation list. The lazy grid always shows it, because it
            // cannot know whether the server has more.
            spectator.setInput('items', mockItems);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(spectator.query('.p-paginator')).toBeNull();
        });

        it('should show the paginator when an in-memory list outgrows a page', () => {
            spectator.setInput('items', manyItems);
            spectator.setInput('lazy', false);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(spectator.query('.p-paginator')).toBeTruthy();
        });
    });

    /**
     * Freezes the selection while the caller is mid-flight. `loading` is about rows arriving; this
     * is about the set the user has already picked being acted on, where letting them change it
     * would desync what the dialog shows from what was actually submitted.
     */
    describe('disabled', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
        });

        it('should leave the checkboxes usable by default', () => {
            spectator.detectChanges();

            expect(spectator.query(TableCheckbox).disabled()).toBeFalsy();
            expect(spectator.query(TableHeaderCheckbox).disabled()).toBeFalsy();
        });

        it('should freeze the row and header checkboxes while disabled', () => {
            spectator.setInput('disabled', true);
            spectator.detectChanges();

            expect(spectator.query(TableCheckbox).disabled()).toBe(true);
            expect(spectator.query(TableHeaderCheckbox).disabled()).toBe(true);
        });

        it('should select a row by clicking it when not disabled', () => {
            spectator.detectChanges();
            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

            spectator.click(byTestId('item-row'));

            expect(selectionChangeSpy).toHaveBeenCalled();
        });

        it('should not select a row by clicking it while disabled', () => {
            // Rows are selectable by click, not only by checkbox — freezing the boxes alone would
            // leave a way straight around the freeze.
            spectator.setInput('disabled', true);
            spectator.detectChanges();
            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

            spectator.click(byTestId('item-row'));

            expect(selectionChangeSpy).not.toHaveBeenCalled();
        });
    });

    /**
     * Which of the fixed columns to render. The full set assumes the portlet's full width; inside a
     * dialog it overflows, squeezing the title to an ellipsis and pushing the rest out of view.
     */
    describe('visibleColumns', () => {
        /** Header cells excluding the leading checkbox column. */
        const headerCells = (): HTMLElement[] => spectator.queryAll('thead th').slice(1);

        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
        });

        it('should render every fixed column by default', () => {
            spectator.detectChanges();

            expect(headerCells().length).toBe(HEADER_COLUMNS.length);
        });

        it('should render only the requested columns', () => {
            spectator.setInput('visibleColumns', ['title', 'live', 'modUser']);
            spectator.detectChanges();

            expect(headerCells().length).toBe(3);
        });

        it('should drop the body cells of the columns it hides', () => {
            // Header and body have to agree, or the cells shift out from under their headings.
            spectator.setInput('visibleColumns', ['title', 'live', 'modUser']);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-title'))).toBeTruthy();
            expect(spectator.query(byTestId('item-status'))).toBeTruthy();
            expect(spectator.query(byTestId('item-mod-user-name'))).toBeTruthy();

            expect(spectator.query(byTestId('item-language'))).toBeFalsy();
            expect(spectator.query(byTestId('item-content-type'))).toBeFalsy();
            expect(spectator.query(byTestId('item-mod-date'))).toBeFalsy();
            expect(spectator.query(byTestId('item-actions'))).toBeFalsy();
        });

        it('should keep the requested columns in their canonical order', () => {
            // Display order stays the table's, not the order the caller happened to list.
            spectator.setInput('visibleColumns', ['modUser', 'title']);
            spectator.detectChanges();

            expect(headerCells().map((cell) => cell.textContent.trim())).toEqual([
                'name',
                'Edited-By'
            ]);
        });

        it('should keep the leading checkbox column whatever is hidden', () => {
            spectator.setInput('visibleColumns', ['title']);
            spectator.detectChanges();

            expect(spectator.query(byTestId('header-checkbox'))).toBeTruthy();
            expect(spectator.query(byTestId('item-checkbox'))).toBeTruthy();
        });

        it('should size the title column so extras cannot collapse it', () => {
            // Leaving it unsized makes it the leftover column, and `table-layout: fixed` satisfies the
            // sized columns, the 3rem checkbox one and every Show-In-List extra first — so two or three
            // extras drove the leftover to zero and the title collapsed under its own status badge.
            // Measured at a 1200px container: unsized gave 316px with no extras, 50px at two and 0px at
            // three; 28% holds ~325px throughout. `min-width` is no substitute, since fixed layout
            // sizes columns from `width` and ignores a cell's min-width.
            spectator.setInput('visibleColumns', ['title', 'live', 'contentType']);
            spectator.detectChanges();

            const [title, status, type] = headerCells();

            // Rescaled, not authored: see the subset test below for why.
            expect(parseFloat(title.style.width)).toBeGreaterThan(28);
            expect(parseFloat(status.style.width)).toBeGreaterThan(10);
            expect(parseFloat(type.style.width)).toBeGreaterThan(15);
        });

        describe('a subset of columns', () => {
            /**
             * Measured in Chrome before this rescale, rendering `title, live, contentType` in the
             * Action Center preview (a 586px table): the authored 28/10/15 sum to 53%, and the 47%
             * left over went entirely to the **leading 3rem checkbox column**, which rendered 275px
             * instead of 48. That pushed Name far right of its heading and squeezed Status to 59px,
             * so its "Published" badge overflowed into Type. Rescaling to the same 96% the full set
             * totals put the checkbox column back to 42px and Status to 103px.
             *
             * The leftover does NOT land on the title column, which is what the previous comment
             * here assumed.
             */
            const subsetWidths = () =>
                headerCells()
                    .map((cell) => cell.style.width)
                    .filter((width) => width.endsWith('%'))
                    .map(parseFloat);

            it('should rescale the percentages to the total the full set carries', () => {
                spectator.setInput('visibleColumns', ['title', 'live', 'contentType']);
                spectator.detectChanges();

                const total = subsetWidths().reduce((sum, width) => sum + width, 0);

                expect(total).toBeCloseTo(96, 0);
            });

            it('should keep the authored proportions between the columns it does show', () => {
                spectator.setInput('visibleColumns', ['title', 'live', 'contentType']);
                spectator.detectChanges();

                const [title, status, type] = subsetWidths();

                // 28 : 10 : 15 preserved.
                expect(title / status).toBeCloseTo(2.8, 1);
                expect(type / status).toBeCloseTo(1.5, 1);
            });

            it('should stay under 100% so the checkbox column still fits inside the table', () => {
                for (const columns of [
                    ['title'],
                    ['title', 'live'],
                    ['title', 'live', 'contentType'],
                    ['title', 'modUser', 'modDate']
                ]) {
                    spectator.setInput('visibleColumns', columns);
                    spectator.detectChanges();

                    const total = subsetWidths().reduce((sum, width) => sum + width, 0);

                    expect(total).toBeLessThan(100);
                }
            });

            // Same class of bug as the subset case: with the actions column hidden the shown
            // percentages total 91%, not the 96% budget, so the leftover would land on the leading
            // checkbox column again. Rescaling has to key off what is actually rendered, not off
            // whether the caller asked for a subset.
            it('should rescale the full set when the actions column is hidden', () => {
                spectator.setInput('visibleColumns', []);
                spectator.setInput('showActions', false);
                spectator.detectChanges();

                const total = headerCells()
                    .map((cell) => cell.style.width)
                    .filter((width) => width.endsWith('%'))
                    .map(parseFloat)
                    .reduce((sum, width) => sum + width, 0);

                expect(total).toBeCloseTo(96, 0);
            });

            it('should leave the full set at its authored widths', () => {
                // Nothing to rescale: the authored percentages already total 96%.
                spectator.setInput('visibleColumns', []);
                spectator.detectChanges();

                expect(headerCells().map((cell) => cell.style.width)).toEqual(
                    HEADER_COLUMNS.map((column) => column.width ?? '')
                );
            });
        });

        it('should leave room for the checkbox column instead of overflowing the table', () => {
            // Regression guard: percentages adding up to a full 100% put the `table-layout: fixed`
            // table 3rem past its container, which reads as a horizontal scrollbar that scrolls
            // nothing. Every subset has to stay under 100% so the checkbox column fits inside it.
            for (const columns of [
                [],
                ['title', 'live', 'contentType'],
                ['title', 'modUser', 'modDate']
            ]) {
                spectator.setInput('visibleColumns', columns);
                spectator.setInput('showActions', columns.length === 0);
                spectator.detectChanges();

                const total = headerCells()
                    .map((cell) => Number.parseFloat(cell.style.width) || 0)
                    .reduce((sum, width) => sum + width, 0);

                expect(total).toBeLessThan(100);
            }
        });

        it('should keep extra columns under their own heading when Type is hidden', () => {
            // The body anchors the extra-column loop at the Type slot whether or not Type renders,
            // so the header has to do the same. Appending them instead left the cells one place
            // early — an extra value sitting under the "Edited-By" heading.
            //
            // The case above hides everything after the title, which makes both orderings coincide;
            // it takes a visible column *after* Type to tell them apart.
            spectator.setInput('visibleColumns', ['title', 'modUser']);
            spectator.setInput('extraColumns', [
                { field: 'author', header: 'Author', order: 1, type: 'text' }
            ]);
            spectator.detectChanges();

            expect(headerCells().map((cell) => cell.textContent.trim())).toEqual([
                'name',
                'Author',
                'Edited-By'
            ]);

            // Same sequence in the body, which is the assertion that actually catches a mismatch.
            const cells = [...spectator.query(byTestId('item-row')).querySelectorAll('td')].map(
                (cell) => cell.getAttribute('data-testid') ?? cell.getAttribute('data-testId')
            );

            expect(cells).toEqual([
                'item-checkbox',
                'item-title',
                'item-extra-author',
                'item-mod-user-name'
            ]);
        });

        it('should still append caller-provided extra columns', () => {
            // Extras are explicitly passed in, so they are never what the caller meant to hide.
            spectator.setInput('visibleColumns', ['title']);
            spectator.setInput('extraColumns', [
                { field: 'author', header: 'Author', order: 1, type: 'text' }
            ]);
            spectator.detectChanges();

            expect(headerCells().length).toBe(2);
            expect(spectator.query('[data-testid="item-extra-author"]')).toBeTruthy();
        });
    });

    /**
     * Sorting is a browsing affordance: it reorders a page of results the parent then re-fetches.
     * A confirmation list has nothing to re-fetch, and re-ordering the rows a user is checking off
     * only loses their place — so `readOnly` takes the sort controls with it.
     */
    describe('sorting under readOnly', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
        });

        it('should offer sortable headers by default', () => {
            spectator.detectChanges();

            expect(spectator.queryAll(byTestId('sort-icon')).length).toBeGreaterThan(0);
            expect(spectator.queryAll(byTestId('header-column-sortable')).length).toBeGreaterThan(
                0
            );
        });

        it('should render no sort controls while readOnly', () => {
            spectator.setInput('readOnly', true);
            spectator.detectChanges();

            expect(spectator.queryAll(byTestId('sort-icon')).length).toBe(0);
            expect(spectator.queryAll(byTestId('header-column-sortable')).length).toBe(0);
        });

        it('should not emit sort when a header is clicked while readOnly', () => {
            spectator.setInput('readOnly', true);
            spectator.detectChanges();
            const sortSpy = vi.spyOn(spectator.component.sort, 'emit');

            spectator.click(spectator.queryAll('thead th')[1]);

            expect(sortSpy).not.toHaveBeenCalled();
        });
    });

    describe('Loading', () => {
        it('should show the loading row', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            const loadingRow = spectator.query(byTestId('loading-row'));

            expect(loadingRow).toBeTruthy();
        });

        it('should not show the loading row', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            const loadingRow = spectator.query(byTestId('loading-row'));

            expect(loadingRow).toBeNull();
        });

        it('should show loading row when loading is true and items is empty', () => {
            spectator.setInput('items', []);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            const loadingRows = spectator.queryAll(byTestId('loading-row'));

            expect(loadingRows.length).toBeGreaterThan(0);
        });

        it('should show loading row instead of data rows when loading is true and items has data', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            const loadingRows = spectator.queryAll(byTestId('loading-row'));
            const itemRows = spectator.queryAll(byTestId('item-row'));

            expect(loadingRows.length).toBe(mockItems.length);
            expect(itemRows.length).toBe(0);
        });

        it('should render loading row with checkbox-sized skeleton in first column', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', true);
            spectator.detectChanges();

            const loadingRow = spectator.query(byTestId('loading-row'));
            const firstCell = loadingRow?.querySelector('td');
            const skeleton = firstCell?.querySelector('p-skeleton');

            expect(firstCell).toBeTruthy();
            expect(skeleton).toBeTruthy();
            expect(skeleton?.getAttribute('height')).toBe('1.5rem');
            expect(skeleton?.getAttribute('width')).toBe('1.5rem');
        });

        it('should set $loadingRows length to event.rows when onPage is called', () => {
            spectator.setInput('totalItems', 50);
            spectator.detectChanges();

            spectator.component.onPage({ first: 0, rows: 40 } as LazyLoadEvent);
            spectator.detectChanges();

            expect(spectator.component.$loadingRows().length).toBe(40);
        });
    });

    describe('onPage page number calculation', () => {
        it('should resolve page 1 when first=0 (falsy)', () => {
            spectator.setInput('totalItems', 50);
            spectator.detectChanges();

            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            spectator.component.onPage({ first: 0, rows: 20 });

            // first=0 is falsy → page defaults to 1
            expect(paginateSpy).toHaveBeenCalledWith({ first: 0, rows: 20, page: 1 });
        });

        it('should resolve page 2 when first=20, rows=20', () => {
            spectator.setInput('totalItems', 50);
            spectator.detectChanges();

            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            spectator.component.onPage({ first: 20, rows: 20 });

            expect(paginateSpy).toHaveBeenCalledWith({ first: 20, rows: 20, page: 2 });
        });

        it('should resolve page 3 when first=40, rows=20', () => {
            spectator.setInput('totalItems', 80);
            spectator.detectChanges();

            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            spectator.component.onPage({ first: 40, rows: 20 });

            expect(paginateSpy).toHaveBeenCalledWith({ first: 40, rows: 20, page: 3 });
        });
    });

    describe('Empty state and pass-through config', () => {
        it('should set table height and width 100% in $ptConfig when items is empty', () => {
            spectator.setInput('items', []);
            spectator.detectChanges();

            const ptConfig = spectator.component.$ptConfig();
            const tableStyle = ptConfig.table?.style as { height?: string; width?: string };

            expect(tableStyle?.height).toBe('100%');
            expect(tableStyle?.width).toBe('100%');
        });

        it('should not set full size in $ptConfig when items has data', () => {
            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            const ptConfig = spectator.component.$ptConfig();
            const tableStyle = ptConfig.table?.style as { height?: string; width?: string };

            expect(tableStyle?.height).toBeUndefined();
            expect(tableStyle?.width).toBeUndefined();
        });
    });

    describe('Item Row', () => {
        const firstItem = mockItems[0];
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        it('should show the item row', () => {
            const itemRow = spectator.query(byTestId('item-row'));

            expect(itemRow).toBeTruthy();
        });

        /**
         * Long values must clip, never widen the table or grow the row.
         *
         * The columns carry fixed percentage widths, which only hold under `table-layout: fixed` —
         * with the default `auto` layout a long title stretches the table past its container and
         * pushes the trailing columns behind a horizontal scrollbar.
         */
        describe('overflowing cell values', () => {
            const longTitle = 'Easy Snowboard Tricks You can Start Using Right Away';

            it('should lay the table out with fixed columns so the widths are honoured', () => {
                expect(spectator.query('table').style.tableLayout).toBe('fixed');
            });

            it('should truncate a long title rather than widen the table', () => {
                spectator.setInput('items', [{ ...firstItem, title: longTitle }]);
                spectator.detectChanges();

                const title = spectator.query(byTestId('item-title-text'));

                expect(title.classList.contains('truncate')).toBe(true);
            });

            it('should keep the full title reachable on hover once it is clipped', () => {
                // Truncating without this loses the information outright — the row shows an ellipsis
                // and there is no way to read the rest.
                spectator.setInput('items', [{ ...firstItem, title: longTitle }]);
                spectator.detectChanges();

                const title = spectator.query(byTestId('item-title-text'));

                expect(title.getAttribute('title')).toBe(longTitle);
            });

            it('should truncate a long content type instead of wrapping the row', () => {
                // The type column is a fixed 15%; without clipping a long variable name wraps to a
                // second line and the row grows taller than its neighbours.
                spectator.setInput('items', [
                    { ...firstItem, contentType: 'AVeryLongContentTypeVariableName' }
                ]);
                spectator.detectChanges();

                const contentType = spectator.query(byTestId('item-content-type'));

                expect(contentType.classList.contains('truncate')).toBe(true);
            });
        });

        it('should have a checkbox column', () => {
            const checkboxColumn = spectator.query(byTestId('header-checkbox'));

            expect(checkboxColumn).toBeTruthy();
        });

        it('should have a title column', () => {
            const titleColumn = spectator.query(byTestId('item-title'));
            const titleText = spectator.query(byTestId('item-title-text'));

            expect(titleColumn).toBeTruthy();
            expect(titleText.textContent.trim()).toBe(firstItem.title);
        });

        it('should have a status column', () => {
            const statusColumn = spectator.query(byTestId('item-status'));

            expect(statusColumn).toBeTruthy();
        });

        it('should have a language column', () => {
            const languageColumn = spectator.query(byTestId('item-language'));

            expect(languageColumn).toBeTruthy();
        });

        describe('localeFormat', () => {
            it('should label the locale with the ISO code alone by default', () => {
                const languageColumn = spectator.query(byTestId('item-language'));

                expect(languageColumn?.textContent?.trim()).toBe('en-us');
            });

            it('should label the locale with its name and ISO code when asked to', () => {
                spectator.setInput('localeFormat', 'nameAndCode');
                spectator.detectChanges();

                const languageColumn = spectator.query(byTestId('item-language'));

                expect(languageColumn?.textContent?.trim()).toBe('English (en-us)');
            });
        });

        it('should have a content type column', () => {
            const contentTypeColumn = spectator.query(byTestId('item-content-type'));

            expect(contentTypeColumn).toBeTruthy();
        });

        it('should have a mod user name column', () => {
            const modUserNameColumn = spectator.query(byTestId('item-mod-user-name'));
            const modUserName = 'modUserName' in firstItem ? firstItem.modUserName : 'Unknown';

            expect(modUserNameColumn.textContent.trim()).toBe(modUserName);
        });

        it('should offer the full editor name on hover, since a long one is clipped to the column', () => {
            const modUserNameColumn = spectator.query(byTestId('item-mod-user-name'));
            const modUserName = 'modUserName' in firstItem ? firstItem.modUserName : 'Unknown';

            expect(modUserNameColumn?.getAttribute('title')).toBe(modUserName);
        });

        it('should have a mod date column', () => {
            const modDateColumn = spectator.query(byTestId('item-mod-date'));

            expect(modDateColumn).toBeTruthy();
        });

        it('should have a contentlet thumbnail', () => {
            const contentletThumbnail = spectator.query(byTestId('contentlet-thumbnail'));

            expect(contentletThumbnail).toBeTruthy();
        });

        it('should show contentlet thumbnail instead of folder icon for non-folder items', () => {
            const contentletThumbnail = spectator.query(byTestId('contentlet-thumbnail'));
            const folderIcon = spectator.query(byTestId('folder-icon'));

            expect(contentletThumbnail).toBeTruthy();
            expect(folderIcon).toBeFalsy();
        });

        it('should have a contentlet title', () => {
            const contentletTitle = spectator.query(byTestId('item-title-text'));

            expect(contentletTitle.textContent.trim()).toBe(firstItem.title);
        });

        it('should have item title text with truncate class', () => {
            const itemTitleText = spectator.query(byTestId('item-title-text'));

            expect(itemTitleText).toBeTruthy();
            expect(itemTitleText.classList.contains('truncate')).toBe(true);
        });

        it('should not have max-width: 100% style on item-title td', () => {
            const itemTitleTd = spectator.query(byTestId('item-title'));
            const computedStyle = window.getComputedStyle(itemTitleTd);

            expect(computedStyle.maxWidth).not.toBe('100%');
        });

        describe('Lock Icon', () => {
            it('should show lock icon when item is locked', () => {
                const lockedItem = { ...mockItems[0], locked: true };
                spectator.setInput('items', [lockedItem]);
                spectator.setInput('loading', false);
                spectator.detectChanges();

                const lockIcon = spectator.query(byTestId('lock-icon'));
                const lockOpenIcon = spectator.query(byTestId('lock-open-icon'));

                expect(lockIcon).toBeTruthy();
                expect(lockOpenIcon).toBeFalsy();
            });

            it('should show open lock icon when item is unlocked', () => {
                const unlockedItem = { ...mockItems[0], locked: false };
                spectator.setInput('items', [unlockedItem]);
                spectator.setInput('loading', false);
                spectator.detectChanges();

                const lockIcon = spectator.query(byTestId('lock-icon'));
                const lockOpenIcon = spectator.query(byTestId('lock-open-icon'));

                expect(lockIcon).toBeFalsy();
                expect(lockOpenIcon).toBeTruthy();
            });

            /**
             * A lock the current user does not hold reads differently from one they do: only the
             * holder or a CMS Administrator can release it, so a bulk Unlock may be refused on
             * these rows and the user needs to see which before firing.
             *
             * Which rows those are is the caller's call, not the table's — the decision needs the
             * user's admin role, which lives in the portlet. An administrator releases every lock,
             * so their caller passes nothing and no row is marked.
             */
            describe('shared-asset hint', () => {
                it('should flag a row that lives on SYSTEM_HOST', () => {
                    spectator.setInput('items', [{ ...mockItems[0], host: 'SYSTEM_HOST' }]);
                    spectator.setInput('loading', false);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('shared-asset-hint'))).toBeTruthy();
                });

                it('should explain the hint on hover', () => {
                    spectator.setInput('items', [{ ...mockItems[0], host: 'SYSTEM_HOST' }]);
                    spectator.setInput('loading', false);
                    spectator.detectChanges();

                    expect(
                        spectator.query(byTestId('shared-asset-hint')).getAttribute('title')
                    ).toBe('content-drive.list-view.shared-asset');
                });

                it('should label the row by scope and keep the full phrase on hover', () => {
                    // Two keys on purpose. The visible marker has to be short (the row is tight) and
                    // has to name the axis: "Shared" alone reads as shared with other users, which is
                    // not what this means. The full sentence lives in the tooltip.
                    spectator.setInput('items', [{ ...mockItems[0], host: 'SYSTEM_HOST' }]);
                    spectator.setInput('loading', false);
                    spectator.detectChanges();

                    const hint = spectator.query(byTestId('shared-asset-hint'));

                    expect(hint.textContent.trim()).toBe(
                        'content-drive.list-view.shared-asset.label'
                    );
                    expect(hint.getAttribute('title')).toBe('content-drive.list-view.shared-asset');
                });

                it('should not flag a row that lives on a real site', () => {
                    spectator.setInput('items', [{ ...mockItems[0], host: 'demo.dotcms.com' }]);
                    spectator.setInput('loading', false);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('shared-asset-hint'))).toBeFalsy();
                });

                it('should not flag a folder row', () => {
                    // A folder carries `hostId`, never `host`, so the narrowing guard skips it even when
                    // the folder itself sits on SYSTEM_HOST.
                    const folder = {
                        ...mockItems[0],
                        type: 'folder',
                        name: 'shared-folder',
                        hostId: 'SYSTEM_HOST',
                        host: undefined
                    } as unknown as DotContentDriveItem;

                    spectator.setInput('items', [folder]);
                    spectator.setInput('loading', false);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('folder-icon'))).toBeTruthy();
                    expect(spectator.query(byTestId('shared-asset-hint'))).toBeFalsy();
                });
            });

            describe('locks held by another user', () => {
                const lockedItem = { ...mockItems[0], locked: true, inode: 'locked-inode' };

                beforeEach(() => {
                    spectator.setInput('items', [lockedItem]);
                    spectator.setInput('loading', false);
                });

                it('should show the plain lock icon when no rows are marked', () => {
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('lock-icon'))).toBeTruthy();
                    expect(spectator.query(byTestId('lock-foreign-icon'))).toBeFalsy();
                });

                it('should mark a locked row whose inode the caller flagged', () => {
                    spectator.setInput('lockedByOthers', [lockedItem.inode]);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('lock-foreign-icon'))).toBeTruthy();
                    expect(spectator.query(byTestId('lock-icon'))).toBeFalsy();
                });

                it('should explain the marker on hover', () => {
                    spectator.setInput('lockedByOthers', [lockedItem.inode]);
                    spectator.detectChanges();

                    expect(
                        spectator.query(byTestId('lock-foreign-icon')).getAttribute('title')
                    ).toBe('content-drive.list-view.locked-by-another-user');
                });

                it('should leave the current user’s own lock unmarked', () => {
                    // Same selection, different row: only the flagged inodes are marked, so a lock
                    // the user holds keeps reading as an ordinary lock.
                    spectator.setInput('lockedByOthers', ['some-other-inode']);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('lock-icon'))).toBeTruthy();
                    expect(spectator.query(byTestId('lock-foreign-icon'))).toBeFalsy();
                });

                it('should not mark an unlocked row even when its inode is flagged', () => {
                    // Defensive: a stale flag must not put a lock icon on a row that has none.
                    spectator.setInput('items', [{ ...lockedItem, locked: false }]);
                    spectator.setInput('lockedByOthers', [lockedItem.inode]);
                    spectator.detectChanges();

                    expect(spectator.query(byTestId('lock-open-icon'))).toBeTruthy();
                    expect(spectator.query(byTestId('lock-foreign-icon'))).toBeFalsy();
                });
            });
        });

        /**
         * The grid's row affordances make no sense in a modal confirmation list: there is nowhere to
         * drag to, the context menu acts on a grid that is not visible, and opening an item would
         * navigate away from the dialog. `readOnly` strips them; the checkboxes stay.
         */
        describe('readOnly', () => {
            beforeEach(() => {
                spectator.setInput('items', mockItems);
                spectator.setInput('loading', false);
                spectator.setInput('readOnly', true);
                spectator.detectChanges();
            });

            it('should not make rows draggable', () => {
                expect(spectator.query(byTestId('item-row')).getAttribute('draggable')).toBe(
                    'false'
                );
            });

            it('should not emit dragStart when a drag is started anyway', () => {
                // The attribute only stops the user; the handler has to stop everything else.
                const dragStartSpy = vi.spyOn(spectator.component.dragStart, 'emit');

                spectator.component.onDragStart(createDragStartEvent(), mockItems[0]);

                expect(dragStartSpy).not.toHaveBeenCalled();
            });

            it('should not render the kebab menu button', () => {
                expect(spectator.query(byTestId('kebab-menu-button'))).toBeFalsy();
            });

            it('should not emit rightClick on context menu', () => {
                const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');

                spectator.dispatchFakeEvent(spectator.query(byTestId('item-row')), 'contextmenu');

                expect(rightClickSpy).not.toHaveBeenCalled();
            });

            it('should not emit doubleClick on a double click', () => {
                const doubleClickSpy = vi.spyOn(spectator.component.doubleClick, 'emit');

                spectator.dispatchFakeEvent(spectator.query(byTestId('item-row')), 'dblclick');

                expect(doubleClickSpy).not.toHaveBeenCalled();
            });

            it('should not open the item when its title is clicked', () => {
                // The title and thumbnail carry their own click-to-open handlers, separate from the
                // row's dblclick — both have to go or the dialog navigates out from under itself.
                const doubleClickSpy = vi.spyOn(spectator.component.doubleClick, 'emit');

                spectator.click(byTestId('item-title-text'));

                expect(doubleClickSpy).not.toHaveBeenCalled();
            });

            it('should still render the row checkboxes', () => {
                expect(spectator.query(byTestId('item-checkbox'))).toBeTruthy();
            });

            it('should not toggle a row when a cell without its own click handler is clicked', () => {
                // Rows are `pSelectableRow`, and PrimeNG's `metaKeySelection` defaults to false, so a
                // plain click toggles. The checkbox, title and thumbnail cells all stop propagation;
                // the status and type cells do not. In a confirmation list that means glancing at a
                // status badge can silently drop that row from what Execute fires — with nothing
                // suggesting the row was clickable. The table this replaced toggled on the checkbox
                // alone.
                const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

                spectator.click(spectator.query(byTestId('item-status')));

                expect(selectionChangeSpy).not.toHaveBeenCalled();
            });
        });

        describe('Status', () => {
            it('should have a published status', () => {
                // Update firstItem to have all required properties for Published status
                spectator.setInput('items', [
                    {
                        ...firstItem,
                        live: true,
                        working: true,
                        hasLiveVersion: true
                    }
                ]);
                spectator.detectChanges();

                const statusColumn = spectator.query(byTestId('item-status'));

                expect(statusColumn.textContent.trim()).toBe('Published');
            });

            it('should have a archived status', () => {
                spectator.setInput('items', [
                    {
                        ...firstItem,
                        live: false,
                        archived: true
                    }
                ]);
                spectator.detectChanges();

                const statusColumn = spectator.query(byTestId('item-status'));

                expect(statusColumn.textContent.trim()).toBe('Archived');
            });

            it('should have a draft status', () => {
                spectator.setInput('items', [
                    {
                        ...firstItem,
                        live: false,
                        archived: false,
                        working: false,
                        hasLiveVersion: false
                    }
                ]);
                spectator.detectChanges();

                const statusColumn = spectator.query(byTestId('item-status'));

                expect(statusColumn.textContent.trim()).toBe('Draft');
            });
        });

        describe('Folder-specific rendering', () => {
            const mockFolder: DotContentDriveItem = {
                __icon__: 'folderIcon',
                defaultFileType: 'FileAsset',
                description: 'Test folder',
                extension: 'folder',
                filesMasks: '*',
                hasTitleImage: false,
                hostId: 'host-123',
                iDate: Date.now(),
                identifier: 'folder-123',
                inode: 'folder-inode-123',
                mimeType: 'folder',
                modDate: Date.now(),
                name: 'Test Folder',
                owner: 'admin',
                parent: '/',
                path: '/documents/',
                permissions: [],
                showOnMenu: true,
                sortOrder: 0,
                title: 'Test Folder',
                type: 'folder'
            };

            beforeEach(() => {
                spectator.setInput('items', [mockFolder]);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should not show lock icon for folders', () => {
                const lockIcon = spectator.query(byTestId('lock-icon'));
                const lockOpenIcon = spectator.query(byTestId('lock-open-icon'));

                expect(lockIcon).toBeFalsy();
                expect(lockOpenIcon).toBeFalsy();
            });

            it('should not show status badge for folders', () => {
                const statusColumn = spectator.query(byTestId('item-status'));
                const statusBadge = statusColumn?.querySelector('dot-contentlet-status-badge');

                expect(statusBadge).toBeFalsy();
                expect(statusColumn?.textContent?.trim()).toBe('');
            });

            it('should not show language tag for folders', () => {
                const languageColumn = spectator.query(byTestId('item-language'));
                const languageTag = languageColumn?.querySelector('p-tag');

                expect(languageTag).toBeFalsy();
                expect(languageColumn?.textContent?.trim()).toBe('');
            });

            it('should have a content type column for folders', () => {
                // Query the content type column (same pattern as regular items test)
                const contentTypeColumn = spectator.query(byTestId('item-content-type'));

                expect(contentTypeColumn).toBeTruthy();
            });

            it('should show owner instead of modUserName for folders', () => {
                const modUserNameColumn = spectator.query(byTestId('item-mod-user-name'));

                expect(modUserNameColumn?.textContent?.trim()).toBe('admin');
            });

            it('should show folder title', () => {
                const titleColumn = spectator.query(byTestId('item-title'));

                expect(titleColumn?.textContent?.trim()).toContain('Test Folder');
            });

            it('should show folder icon instead of contentlet thumbnail for folders', () => {
                const contentletThumbnail = spectator.query(byTestId('contentlet-thumbnail'));
                const folderIcon = spectator.query(byTestId('folder-icon'));

                expect(contentletThumbnail).toBeFalsy();
                expect(folderIcon).toBeTruthy();
            });

            it('should have kebab menu button for folders', () => {
                const kebabButton = spectator.query(byTestId('kebab-menu-button'));

                expect(kebabButton).toBeTruthy();
            });

            it('should emit rightClick when folder row is right clicked', () => {
                const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
                const row = spectator.query(byTestId('item-row'));

                spectator.dispatchFakeEvent(row, 'contextmenu');

                expect(rightClickSpy).toHaveBeenCalledWith({
                    event: expect.any(Event),
                    contentlet: mockFolder
                });
            });

            it('should emit rightClick when folder kebab menu button is clicked', () => {
                const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
                const kebabButton = spectator.debugElement.query(
                    By.css('[data-testId="kebab-menu-button"]')
                );

                spectator.triggerEventHandler(kebabButton, 'onClick', new Event('click'));

                expect(rightClickSpy).toHaveBeenCalledWith({
                    event: expect.any(Event),
                    contentlet: mockFolder
                });
            });
        });
    });

    describe('Selection Management', () => {
        it('should clear selected items when items input changes', () => {
            const firstItem = mockItems[0];
            const secondItem = mockItems[1];

            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            // Set some selected items
            spectator.component.selectedItems = [firstItem, secondItem];
            expect(spectator.component.selectedItems).toEqual([firstItem, secondItem]);

            // Change items input
            const newItems = [mockItems[2], mockItems[3]];
            spectator.setInput('items', newItems);
            spectator.detectChanges();

            // Selected items should be cleared
            expect(spectator.component.selectedItems).toEqual([]);
        });

        it('should clear selected items even when items array is empty', () => {
            const firstItem = mockItems[0];

            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            // Set some selected items
            spectator.component.selectedItems = [firstItem];
            expect(spectator.component.selectedItems).toEqual([firstItem]);

            // Change to empty items
            spectator.setInput('items', []);
            spectator.detectChanges();

            // Selected items should be cleared
            expect(spectator.component.selectedItems).toEqual([]);
        });

        /**
         * A caller-provided `selection` makes the table controlled: the parent owns the checked set
         * and this component only reports changes to it. Without an input the table stays
         * uncontrolled and keeps the behaviour the two cases above describe.
         *
         * The Action Center's action preview needs the controlled mode — it lets the user uncheck
         * rows before firing, and that set has to live in the dialog, not in the table.
         */
        describe('caller-provided selection', () => {
            const [firstItem, secondItem, thirdItem] = mockItems;

            /**
             * Checked state per row, read from what the checkbox renders from: `TableCheckbox`
             * assigns `this.checked = dt.isSelected(value)`. Not the `input` element's `checked`
             * property — that is a focus proxy PrimeNG never drives, so it reads false even for a
             * genuinely selected row.
             */
            const rowChecked = (): boolean[] => {
                const table = spectator.query(Table);

                return mockItems.map((item) => table.isSelected(item));
            };

            beforeEach(() => {
                spectator.setInput('items', mockItems);
                spectator.detectChanges();
            });

            it('should render the caller-provided selection as the checked set', () => {
                spectator.setInput('selection', [firstItem, secondItem]);
                spectator.detectChanges();

                expect(spectator.component.selectedItems).toEqual([firstItem, secondItem]);
            });

            it('should pass the caller-provided selection down to the table', () => {
                // Guards the template binding, not just the component field: an internal signal that
                // never reaches `p-table` would leave every checkbox unchecked.
                spectator.setInput('selection', [firstItem]);
                spectator.detectChanges();

                expect(spectator.query(Table).selection).toEqual([firstItem]);
            });

            it('should follow the caller-provided selection when it changes', () => {
                spectator.setInput('selection', [firstItem]);
                spectator.detectChanges();

                spectator.setInput('selection', [secondItem, thirdItem]);
                spectator.detectChanges();

                expect(spectator.component.selectedItems).toEqual([secondItem, thirdItem]);
            });

            it('should NOT discard a caller-provided selection when items change', () => {
                // The regression this whole mode exists to avoid. The clearing effect above is right
                // for the browsing grid — a new page of results has nothing to do with the old
                // selection — but in the preview the rows and the selection are the same data, so
                // clearing on an items change would empty the payload the user is about to fire.
                spectator.setInput('selection', [firstItem, secondItem]);
                spectator.detectChanges();

                spectator.setInput('items', [...mockItems]);
                spectator.detectChanges();

                expect(spectator.component.selectedItems).toEqual([firstItem, secondItem]);
            });

            it('should emit selectionChange without taking ownership of the set', () => {
                // Controlled means the parent decides: this reports the user's intent and waits to
                // be told the new set, rather than applying it locally and drifting from the parent.
                const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

                spectator.setInput('selection', [firstItem]);
                spectator.detectChanges();

                spectator.component.onSelectionChange([firstItem, secondItem]);

                expect(selectionChangeSpy).toHaveBeenCalledWith([firstItem, secondItem]);
                expect(spectator.component.selectedItems).toEqual([firstItem]);
            });

            it('should stay on the parent’s set when the parent declines a change', () => {
                // The point of controlled mode: the parent can refuse. PrimeNG mutates its own
                // selection on a checkbox click, and if the parent then hands back an unchanged
                // input, Angular sees no change and re-runs nothing — leaving the checkbox visually
                // ahead of the set that will actually be fired.
                spectator.setInput('selection', [firstItem, secondItem]);
                spectator.detectChanges();

                expect(rowChecked()).toEqual([true, true, false, false, false]);

                spectator.click(spectator.queryAll(byTestId('item-row'))[0].querySelector('input'));
                spectator.detectChanges();

                // Parent said nothing, so the row is still in — and the box has to say so. Asserted
                // on what the row renders, not on the model: the model was already right, and it was
                // the box drifting away from it.
                expect(spectator.component.selectedItems).toEqual([firstItem, secondItem]);
                expect(rowChecked()).toEqual([true, true, false, false, false]);
            });

            it('should follow the parent when it narrows the set to something else', () => {
                // The parent normalising rather than echoing: what it returns is what renders, not
                // what the click implied.
                spectator.setInput('selection', [firstItem, secondItem]);
                spectator.detectChanges();

                spectator.click(spectator.queryAll(byTestId('item-row'))[0].querySelector('input'));
                spectator.setInput('selection', [thirdItem]);
                spectator.detectChanges();

                expect(rowChecked()).toEqual([false, false, true, false, false]);
            });

            it('should drag the caller-provided selection', () => {
                // `onDragStart` reads the effective selection; it must see the caller's, not a
                // stale internal one. (The preview sets `readOnly`, but the input pair is
                // independent of that and the grid should stay coherent either way.)
                const dragStartSpy = vi.spyOn(spectator.component.dragStart, 'emit');

                spectator.setInput('selection', [firstItem, secondItem]);
                spectator.detectChanges();

                spectator.component.onDragStart(createDragStartEvent(), firstItem);

                expect(dragStartSpy).toHaveBeenCalledWith([firstItem, secondItem]);
            });
        });
    });

    describe('selectionMode', () => {
        it('should default to multiple and show header checkbox', () => {
            expect(spectator.component.$selectionMode()).toBe('multiple');
            expect(spectator.query(byTestId('header-checkbox'))).toBeTruthy();
            expect(spectator.query(byTestId('item-radio'))).toBeFalsy();
        });

        it('should hide header checkbox and show radios in single mode', () => {
            spectator.setInput('selectionMode', 'single');
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('header-checkbox'))).toBeFalsy();
            expect(spectator.queryAll(byTestId('item-radio')).length).toBeGreaterThan(0);
        });

        it('should emit a one-item array when selection changes in single mode', () => {
            spectator.setInput('selectionMode', 'single');
            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');
            const table = spectator.debugElement.query(By.css('[data-testId="table"]'));

            spectator.triggerEventHandler(table, 'selectionChange', mockItems[0]);

            expect(selectionChangeSpy).toHaveBeenCalledWith([mockItems[0]]);
            expect(spectator.component.selectedItems).toEqual(mockItems[0]);
        });

        it('should clear selection to null when items change in single mode', () => {
            spectator.setInput('selectionMode', 'single');
            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            spectator.component.selectedItems = mockItems[0];
            spectator.setInput('items', [mockItems[1]]);
            spectator.detectChanges();

            expect(spectator.component.selectedItems).toBeNull();
        });
    });

    describe('showActions', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        it('should default to showing row actions so Content Drive is unchanged', () => {
            expect(spectator.component.$showActions()).toBe(true);
            expect(spectator.query(byTestId('kebab-menu-button'))).toBeTruthy();
        });

        it('should drop the kebab column when actions are off', () => {
            // The AssetPicker's rows are things you pick, not things you manage.
            spectator.setInput('showActions', false);
            spectator.detectChanges();

            expect(spectator.query(byTestId('kebab-menu-button'))).toBeFalsy();
            expect(spectator.query(byTestId('item-actions'))).toBeFalsy();
        });

        it('should drop the actions header cell too, so the columns stay aligned', () => {
            const withActions = spectator.queryAll(
                '[data-testId="header-column-sortable"], [data-testId="header-column-not-sortable"]'
            ).length;

            spectator.setInput('showActions', false);
            spectator.detectChanges();

            expect(
                spectator.queryAll(
                    '[data-testId="header-column-sortable"], [data-testId="header-column-not-sortable"]'
                ).length
            ).toBe(withActions - 1);
        });

        it('should leave the browser context menu alone when actions are off', () => {
            spectator.setInput('showActions', false);
            spectator.detectChanges();

            const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
            const event = new MouseEvent('contextmenu', { cancelable: true });

            spectator.component.onContextMenu(event, mockItems[0]);

            expect(rightClickSpy).not.toHaveBeenCalled();
            expect(event.defaultPrevented).toBe(false);
        });
    });

    describe('Drag Events', () => {
        const firstItem = mockItems[0];
        const secondItem = mockItems[1];
        // Only a folder takes a drop, so the drag-over and drop tests drag over folders.
        const folderItems = mockItems.map(
            (item) => ({ ...item, type: 'folder' }) as unknown as DotContentDriveItem
        );
        const [firstFolder, secondFolder] = folderItems;
        let dragStartSpy: ReturnType<typeof vi.spyOn>;

        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();

            dragStartSpy = vi.spyOn(spectator.component.dragStart, 'emit');
        });

        afterEach(() => {
            vi.clearAllMocks();
        });

        describe('onDragStart', () => {
            describe('single drag', () => {
                it('should handle drag of a single item not in selection', () => {
                    const dragEvent = createDragStartEvent();

                    spectator.component.onSelectionChange([]);
                    spectator.component.onDragStart(dragEvent, firstItem);

                    expect(dragEvent.stopPropagation).toHaveBeenCalled();
                    expect(dragEvent.dataTransfer?.effectAllowed).toBe('move');
                    expect(dragEvent.dataTransfer?.setData).toHaveBeenCalledWith(DOT_DRAG_ITEM, '');
                    expect(dragStartSpy).toHaveBeenCalledWith([firstItem]);
                });

                it('should not proceed when dataTransfer is null', () => {
                    const dragEvent = createDragStartEvent();
                    // Override dataTransfer to null for testing
                    Object.defineProperty(dragEvent, 'dataTransfer', {
                        value: null,
                        writable: true
                    });

                    spectator.component.onSelectionChange([]);
                    spectator.component.onDragStart(dragEvent, firstItem);

                    expect(dragEvent.stopPropagation).not.toHaveBeenCalled();
                    expect(dragStartSpy).not.toHaveBeenCalled();
                });
            });

            describe('multiple selection', () => {
                it('should handle drag of multiple selected items', () => {
                    const dragEvent = createDragStartEvent();

                    spectator.component.onSelectionChange([firstItem, secondItem]);
                    spectator.component.onDragStart(dragEvent, firstItem);

                    expect(dragEvent.stopPropagation).toHaveBeenCalled();
                    expect(dragEvent.dataTransfer?.effectAllowed).toBe('move');
                    expect(dragEvent.dataTransfer?.setData).toHaveBeenCalledWith(DOT_DRAG_ITEM, '');
                    expect(dragStartSpy).toHaveBeenCalledWith([firstItem, secondItem]);
                });

                it('should drag all selected items when dragging one of them', () => {
                    const dragEvent = createDragStartEvent();

                    spectator.component.onSelectionChange([firstItem, secondItem]);
                    // Drag the second item which is in selection
                    spectator.component.onDragStart(dragEvent, secondItem);

                    expect(dragStartSpy).toHaveBeenCalledWith([firstItem, secondItem]);
                });
            });

            describe('multiple selection but single drag', () => {
                it('should not drag selected items when dragging a different item', () => {
                    const dragEvent = createDragStartEvent();
                    const thirdItem = mockItems[2];

                    spectator.component.onSelectionChange([firstItem, secondItem]);
                    spectator.component.onDragStart(dragEvent, thirdItem);

                    // Should emit only the third item, not the selected items
                    expect(dragStartSpy).toHaveBeenCalledWith([thirdItem]);
                    expect(dragStartSpy).not.toHaveBeenCalledWith([firstItem, secondItem]);
                });
            });
        });

        describe('onDragEnd', () => {
            it('should emit dragEnd with void', () => {
                const dragEndSpy = vi.spyOn(spectator.component.dragEnd, 'emit');

                spectator.component.onDragEnd();

                expect(dragEndSpy).toHaveBeenCalledWith();
            });

            it('should reset isDragging state to false', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                // Start dragging first
                spectator.component.onDragStart(event, item);
                expect(spectator.component.state.isDragging()).toBe(true);

                // Then end dragging
                spectator.component.onDragEnd();

                expect(spectator.component.state.isDragging()).toBe(false);
            });
        });

        describe('isDragging state management', () => {
            beforeEach(() => {
                spectator.setInput('items', mockItems);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should initialize isDragging state as false', () => {
                expect(spectator.component.state.isDragging()).toBe(false);
            });

            it('should set isDragging to true when drag starts', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                spectator.component.onDragStart(event, item);

                expect(spectator.component.state.isDragging()).toBe(true);
            });

            it('should set isDragging to false when drag ends', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                // Start dragging
                spectator.component.onDragStart(event, item);
                expect(spectator.component.state.isDragging()).toBe(true);

                // End dragging
                spectator.component.onDragEnd();
                expect(spectator.component.state.isDragging()).toBe(false);
            });

            it('should maintain isDragging state through complete drag lifecycle', () => {
                const event = createDragStartEvent();
                const firstItem = mockItems[0];

                // Initial state
                expect(spectator.component.state.isDragging()).toBe(false);

                // Start first drag
                spectator.component.onDragStart(event, firstItem);
                expect(spectator.component.state.isDragging()).toBe(true);

                // End first drag
                spectator.component.onDragEnd();
                expect(spectator.component.state.isDragging()).toBe(false);

                // Start second drag
                spectator.component.onDragStart(event, firstItem);
                expect(spectator.component.state.isDragging()).toBe(true);

                // End second drag
                spectator.component.onDragEnd();
                expect(spectator.component.state.isDragging()).toBe(false);
            });

            it('should apply cursor-grabbing class to row when isDragging is true', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                spectator.component.onDragStart(event, item);
                spectator.detectChanges();

                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(row.classList.contains('cursor-grabbing')).toBe(true);
                expect(spectator.component.state.isDragging()).toBe(true);
            });

            it('should remove cursor-grabbing class from row when isDragging is false', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                // Start dragging
                spectator.component.onDragStart(event, item);
                spectator.detectChanges();

                let row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(row.classList.contains('cursor-grabbing')).toBe(true);
                expect(spectator.component.state.isDragging()).toBe(true);

                // End dragging
                spectator.component.onDragEnd();
                spectator.detectChanges();

                row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(row.classList.contains('cursor-grabbing')).toBe(false);
                expect(spectator.component.state.isDragging()).toBe(false);
            });

            it('should reflect isDragging state changes in the DOM immediately', () => {
                const event = createDragStartEvent();
                const item = mockItems[0];

                // Verify initial state in DOM
                let row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(row.classList.contains('cursor-grabbing')).toBe(false);

                // Start drag and verify state + DOM
                spectator.component.onDragStart(event, item);
                spectator.detectChanges();

                row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(spectator.component.state.isDragging()).toBe(true);
                expect(row.classList.contains('cursor-grabbing')).toBe(true);

                // End drag and verify state + DOM
                spectator.component.onDragEnd();
                spectator.detectChanges();

                row = spectator.query(byTestId('item-row')) as HTMLElement;
                expect(spectator.component.state.isDragging()).toBe(false);
                expect(row.classList.contains('cursor-grabbing')).toBe(false);
            });
        });

        describe('onDragOver', () => {
            beforeEach(() => {
                spectator.setInput('items', folderItems);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should neither accept nor highlight a drag over a content row', () => {
                spectator.setInput('items', mockItems);
                spectator.detectChanges();
                const dragOverEvent = createDragOverEvent();
                const preventDefaultSpy = vi.spyOn(dragOverEvent, 'preventDefault');

                spectator.query(byTestId('item-row'))?.dispatchEvent(dragOverEvent);

                expect(spectator.component.state.dragOverRowId()).toBeNull();
                expect(preventDefaultSpy).not.toHaveBeenCalled();
            });

            it('should clear the highlight when the drag leaves the row', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;

                row.dispatchEvent(createDragOverEvent());
                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);

                row.dispatchEvent(new DragEvent('dragleave'));

                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });

            it('should set dragOverRowId when dragging over a row with internal drag', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragOverEvent = createDragOverEvent();
                const preventDefaultSpy = vi.spyOn(dragOverEvent, 'preventDefault');

                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);
                expect(preventDefaultSpy).toHaveBeenCalled();
            });

            it('should not set dragOverRowId when dragging over with file drop', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const mockFile = new File(['test'], 'test.jpg', { type: 'image/jpeg' });
                const dragOverEvent = createFileDragOverEvent([mockFile]);

                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });

            it('should not set dragOverRowId when dataTransfer is null', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragOverEvent = new DragEvent('dragover');
                Object.defineProperty(dragOverEvent, 'dataTransfer', {
                    value: null,
                    writable: true
                });

                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });

            it('should set dragOverRowId when dragOverRowId matches item identifier', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragOverEvent = createDragOverEvent();

                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);
            });

            it('should update dragOverRowId when dragging over different rows', () => {
                const rows = spectator.queryAll(byTestId('item-row')) as HTMLElement[];
                const dragOverEvent = createDragOverEvent();

                // Drag over second item
                rows[1].dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                // dragOverRowId should be set to the second item
                expect(spectator.component.state.dragOverRowId()).toBe(secondFolder.identifier);
            });
        });

        describe('onDrop', () => {
            beforeEach(() => {
                spectator.setInput('items', folderItems);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should clear dragOverRowId when dropping on a row with internal drag', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dropSpy = vi.spyOn(spectator.component.drop, 'emit');
                const dropEvent = new DragEvent('drop');
                Object.defineProperty(dropEvent, 'dataTransfer', {
                    value: {
                        types: [DOT_DRAG_ITEM],
                        files: [],
                        preventDefault: vi.fn(),
                        stopPropagation: vi.fn()
                    },
                    writable: true
                });

                // Set dragOverRowId first
                const dragOverEvent = createDragOverEvent();
                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();
                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);

                // Now drop
                row.dispatchEvent(dropEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBeNull();
                expect(dropSpy).toHaveBeenCalledWith(firstFolder);
            });

            it('should not handle file drops and let them bubble up', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dropSpy = vi.spyOn(spectator.component.drop, 'emit');
                const mockFile = new File(['test'], 'test.jpg', { type: 'image/jpeg' });
                const dropEvent = new DragEvent('drop');
                Object.defineProperty(dropEvent, 'dataTransfer', {
                    value: {
                        types: ['Files'],
                        files: [mockFile]
                    },
                    writable: true
                });

                row.dispatchEvent(dropEvent);
                spectator.detectChanges();

                expect(dropSpy).not.toHaveBeenCalled();
            });

            it('should not handle drops that are not internal drags', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dropSpy = vi.spyOn(spectator.component.drop, 'emit');
                const dropEvent = new DragEvent('drop');
                Object.defineProperty(dropEvent, 'dataTransfer', {
                    value: {
                        types: ['text/plain'],
                        files: []
                    },
                    writable: true
                });

                row.dispatchEvent(dropEvent);
                spectator.detectChanges();

                expect(dropSpy).not.toHaveBeenCalled();
            });

            it('should clear dragOverRowId on drop even if it was set', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dropEvent = new DragEvent('drop');
                Object.defineProperty(dropEvent, 'dataTransfer', {
                    value: {
                        types: [DOT_DRAG_ITEM],
                        files: [],
                        preventDefault: vi.fn(),
                        stopPropagation: vi.fn()
                    },
                    writable: true
                });

                // Set dragOverRowId first
                const dragOverEvent = createDragOverEvent();
                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                row.dispatchEvent(dropEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });
        });

        describe('onDragEnd', () => {
            beforeEach(() => {
                spectator.setInput('items', folderItems);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should clear dragOverRowId when drag ends', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragOverEvent = createDragOverEvent();

                // Set dragOverRowId first
                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();
                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);

                // End drag
                spectator.dispatchFakeEvent(row, 'dragend');
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBeNull();
                expect(spectator.component.state.isDragging()).toBe(false);
            });

            it('should clear dragOverRowId and isDragging state together', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragStartEvent = createDragStartEvent();
                const dragOverEvent = createDragOverEvent();

                // Start drag
                row.dispatchEvent(dragStartEvent);
                spectator.detectChanges();
                // Drag over
                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.isDragging()).toBe(true);
                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);

                // End drag
                spectator.dispatchFakeEvent(row, 'dragend');
                spectator.detectChanges();

                expect(spectator.component.state.isDragging()).toBe(false);
                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });
        });

        describe('dragOverRowId state management', () => {
            beforeEach(() => {
                spectator.setInput('items', folderItems);
                spectator.setInput('loading', false);
                spectator.detectChanges();
            });

            it('should initialize dragOverRowId as null', () => {
                expect(spectator.component.state.dragOverRowId()).toBeNull();
            });

            it('should update dragOverRowId when dragging over different items', () => {
                const rows = spectator.queryAll(byTestId('item-row')) as HTMLElement[];
                const dragOverEvent = createDragOverEvent();

                // Drag over first item
                rows[0].dispatchEvent(dragOverEvent);
                spectator.detectChanges();
                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);

                // Drag over second item
                rows[1].dispatchEvent(dragOverEvent);
                spectator.detectChanges();
                expect(spectator.component.state.dragOverRowId()).toBe(secondFolder.identifier);
            });

            it('should reflect dragOverRowId state changes immediately', () => {
                const row = spectator.query(byTestId('item-row')) as HTMLElement;
                const dragOverEvent = createDragOverEvent();

                // Verify initial state
                expect(spectator.component.state.dragOverRowId()).toBeNull();

                // Drag over first item
                row.dispatchEvent(dragOverEvent);
                spectator.detectChanges();

                expect(spectator.component.state.dragOverRowId()).toBe(firstFolder.identifier);
            });
        });
    });

    describe('Context Menu Events', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        it('should emit rightClick event when row is right clicked', () => {
            const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
            const row = spectator.query(byTestId('item-row'));

            spectator.dispatchFakeEvent(row, 'contextmenu');

            expect(rightClickSpy).toHaveBeenCalledWith({
                event: expect.any(Event),
                contentlet: mockItems[0]
            });
        });

        it('should prevent default when context menu is triggered', () => {
            const mockEvent = { preventDefault: vi.fn() } as unknown as Event;

            spectator.component.onContextMenu(mockEvent, mockItems[0]);

            expect(mockEvent.preventDefault).toHaveBeenCalled();
        });

        it('should emit rightClick event when kebab menu button is clicked', () => {
            const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
            const kebabButton = spectator.debugElement.query(
                By.css('[data-testId="kebab-menu-button"]')
            );

            // PrimeNG button uses onClick event, not click
            spectator.triggerEventHandler(kebabButton, 'onClick', new Event('click'));

            expect(rightClickSpy).toHaveBeenCalledWith({
                event: expect.any(Event),
                contentlet: mockItems[0]
            });
        });

        it('should call onContextMenu with correct item when kebab menu button is clicked', () => {
            const onContextMenuSpy = vi.spyOn(spectator.component, 'onContextMenu');
            const kebabButton = spectator.debugElement.query(
                By.css('[data-testId="kebab-menu-button"]')
            );

            // PrimeNG button uses onClick event, not click
            spectator.triggerEventHandler(kebabButton, 'onClick', new Event('click'));

            expect(onContextMenuSpy).toHaveBeenCalledWith(expect.any(Event), mockItems[0]);
        });

        it('should emit rightClick with correct item for different rows', () => {
            const rightClickSpy = vi.spyOn(spectator.component.rightClick, 'emit');
            const rows = spectator.queryAll(byTestId('item-row'));

            // Right click on second row
            spectator.dispatchFakeEvent(rows[1], 'contextmenu');

            expect(rightClickSpy).toHaveBeenCalledWith({
                event: expect.any(Event),
                contentlet: mockItems[1]
            });
        });
    });

    describe('Double Click Events', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        it('should emit doubleClick event when row is double clicked', () => {
            const doubleClickSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const row = spectator.query(byTestId('item-row'));

            spectator.dispatchFakeEvent(row, 'dblclick');

            expect(doubleClickSpy).toHaveBeenCalledWith(mockItems[0]);
        });

        it('should not open the item when the row is double clicked with Shift held', () => {
            // Shift is a selection modifier, so every gesture carrying it belongs to the selection
            // and none of them opens anything. Reported from QA on #32591: a second click landing
            // inside a Shift range, or a stray double, took the author out of the listing entirely,
            // and opening a dialog drops the selection they were halfway through building.
            const doubleClickSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const row = spectator.query(byTestId('item-row'));

            row.dispatchEvent(new MouseEvent('dblclick', { shiftKey: true, bubbles: true }));
            spectator.detectChanges();

            expect(doubleClickSpy).not.toHaveBeenCalled();
        });

        it('should not open the item when its title is clicked with Shift held', () => {
            // The title and the thumbnail carry their own open handlers rather than relying on the
            // row's, so the guard has to hold on all three or the modifier only works in some parts
            // of the row.
            const emitSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const titleText = spectator.query(byTestId('item-title-text'));

            titleText.dispatchEvent(new MouseEvent('click', { shiftKey: true, bubbles: true }));
            spectator.detectChanges();

            expect(emitSpy).not.toHaveBeenCalled();
        });

        it('should not open the item when its thumbnail is clicked with Shift held', () => {
            // The third open affordance. It routes through the same handler as the title, but a
            // guard that covered only the two the report mentioned would leave this one opening.
            const emitSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const thumbnail = spectator.query(byTestId('contentlet-thumbnail'));

            thumbnail.dispatchEvent(new MouseEvent('click', { shiftKey: true, bubbles: true }));
            spectator.detectChanges();

            expect(emitSpy).not.toHaveBeenCalled();
        });

        it('should still open the item on a plain double click', () => {
            // The guard is about the modifier, not the gesture: without this the fix could pass by
            // disabling opening altogether.
            const doubleClickSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const row = spectator.query(byTestId('item-row'));

            row.dispatchEvent(new MouseEvent('dblclick', { shiftKey: false, bubbles: true }));
            spectator.detectChanges();

            expect(doubleClickSpy).toHaveBeenCalledWith(mockItems[0]);
        });

        it('should emit doubleClick event when thumbnail is clicked', () => {
            const emitSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const thumbnail = spectator.query(byTestId('contentlet-thumbnail'));

            spectator.click(thumbnail);

            expect(emitSpy).toHaveBeenCalledWith(mockItems[0]);
        });

        it('should emit doubleClick event when title text is clicked', () => {
            const emitSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            const titleText = spectator.query(byTestId('item-title-text'));

            spectator.click(titleText);

            expect(emitSpy).toHaveBeenCalledWith(mockItems[0]);
        });

        it('should let a Shift title click through so the row still selects', () => {
            // The swallow exists to stop the row selecting *on the way out* of an open. A Shift
            // click does not open, so there is nothing to swallow it for, and stopping it there
            // made the title a dead spot: the gesture neither opened the item nor extended the
            // selection it belongs to. Asserted on the row rather than on the spy, because what
            // matters is that the click reaches the element that does the selecting.
            const row = spectator.query(byTestId('item-row'));
            const titleText = spectator.query(byTestId('item-title-text'));
            let reachedRow = false;

            row.addEventListener('click', () => (reachedRow = true));
            titleText.dispatchEvent(
                new MouseEvent('click', { shiftKey: true, bubbles: true, cancelable: true })
            );
            spectator.detectChanges();

            expect(reachedRow).toBe(true);
        });

        it('should swallow the title click so the row is not selected underneath', () => {
            // Content Drive's title is an "open" affordance, distinct from selecting the row.
            const event = new MouseEvent('click', { bubbles: true, cancelable: true });
            const stopPropagation = vi.spyOn(event, 'stopPropagation');

            spectator.component.onTitleClick(event, mockItems[0]);

            expect(stopPropagation).toHaveBeenCalled();
        });
    });

    describe('titleOpensItem', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        it('should default to opening the item, leaving Content Drive untouched', () => {
            expect(spectator.component.$titleOpensItem()).toBe(true);
        });

        it('should not open the item when turned off', () => {
            spectator.setInput('titleOpensItem', false);
            spectator.detectChanges();

            const emitSpy = vi.spyOn(spectator.component.doubleClick, 'emit');
            spectator.click(spectator.query(byTestId('item-title-text')));

            expect(emitSpy).not.toHaveBeenCalled();
        });

        it('should let the title click reach the row so the whole row selects', () => {
            // The regression: the title swallowed the click, so only the cell padding selected the
            // row and the radio fell out of step with the picker's stored selection.
            spectator.setInput('titleOpensItem', false);
            spectator.detectChanges();

            const event = new MouseEvent('click', { bubbles: true, cancelable: true });
            const stopPropagation = vi.spyOn(event, 'stopPropagation');

            spectator.component.onTitleClick(event, mockItems[0]);

            expect(stopPropagation).not.toHaveBeenCalled();
        });

        it('should select the row when its title is clicked', () => {
            spectator.setInput('titleOpensItem', false);
            spectator.setInput('selectionMode', 'single');
            spectator.detectChanges();

            const selectionSpy = vi.spyOn(spectator.component.selectionChange, 'emit');
            spectator.click(spectator.query(byTestId('item-title-text')));

            expect(selectionSpy).toHaveBeenCalledWith([mockItems[0]]);
        });
    });

    describe('Scroll Events', () => {
        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.setInput('loading', false);
            spectator.detectChanges();
        });

        afterEach(() => {
            vi.clearAllMocks();
        });

        it('should emit scroll event when table body is scrolled', () => {
            const scrollSpy = vi.spyOn(spectator.component.scroll, 'emit');
            const tableBody = spectator.query('.p-datatable-table-container') as HTMLElement;

            const scrollEvent = new Event('scroll');
            tableBody.dispatchEvent(scrollEvent);

            expect(scrollSpy).toHaveBeenCalledWith(scrollEvent);
        });

        it('should add scroll event listener on ngAfterViewInit and emit scroll events', () => {
            const tableBody = spectator.query('.p-datatable-table-container') as HTMLElement;
            const addListenerSpy = vi.spyOn(tableBody, 'addEventListener');

            spectator.component.ngAfterViewInit();

            expect(addListenerSpy).toHaveBeenCalledWith('scroll', expect.any(Function));

            // Verify the listener emits scroll events
            const scrollSpy = vi.spyOn(spectator.component.scroll, 'emit');
            const scrollEvent = new Event('scroll');
            tableBody.dispatchEvent(scrollEvent);

            expect(scrollSpy).toHaveBeenCalledWith(scrollEvent);
        });

        it('should remove scroll event listener on ngOnDestroy and stop emitting', () => {
            const tableBody = spectator.query('.p-datatable-table-container') as HTMLElement;
            const removeListenerSpy = vi.spyOn(tableBody, 'removeEventListener');

            spectator.component.ngOnDestroy();

            expect(removeListenerSpy).toHaveBeenCalledWith('scroll', expect.any(Function));

            // Verify scroll events are no longer emitted after destroy
            const scrollSpy = vi.spyOn(spectator.component.scroll, 'emit');
            const scrollEvent = new Event('scroll');
            tableBody.dispatchEvent(scrollEvent);

            expect(scrollSpy).not.toHaveBeenCalled();
        });

        it('should not throw when ngOnDestroy is called without table body', () => {
            // Mock dataTable to return null for el.nativeElement.querySelector
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => ({
                    el: {
                        nativeElement: {
                            querySelector: () => null
                        }
                    }
                }),
                writable: true
            });

            expect(() => spectator.component.ngOnDestroy()).not.toThrow();
        });

        it('should not throw when ngAfterViewInit is called without table body', () => {
            // Mock dataTable to return null for el.nativeElement.querySelector
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => ({
                    el: {
                        nativeElement: {
                            querySelector: () => null
                        }
                    }
                }),
                writable: true
            });

            expect(() => spectator.component.ngAfterViewInit()).not.toThrow();
        });

        it('should not add event listener when dataTable is undefined', () => {
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => undefined,
                writable: true
            });

            expect(() => spectator.component.ngAfterViewInit()).not.toThrow();
        });

        it('should not remove event listener when dataTable is undefined', () => {
            Object.defineProperty(spectator.component, 'dataTable', {
                value: () => undefined,
                writable: true
            });

            expect(() => spectator.component.ngOnDestroy()).not.toThrow();
        });
    });

    describe('Extra columns', () => {
        const rows = [
            {
                identifier: '1',
                type: 'content',
                title: 'A',
                contentType: 'Blog',
                myText: 'hello',
                myBool: true,
                myDate: 1700000000000,
                myDateTime: 1700000000000
            },
            {
                identifier: '2',
                type: 'content',
                title: 'B',
                contentType: 'Blog',
                myText: 'a longer value here',
                myBool: false,
                myDate: 1700000000000,
                myDateTime: 1700000000000
            }
        ] as unknown as (typeof mockItems)[number][];

        const notSortableHeaders = () =>
            spectator.queryAll(byTestId('header-column-not-sortable')) as HTMLElement[];
        /** Finds a header by its label across both branches: sortable headers also carry a sort icon. */
        const headerByLabel = (label: string) =>
            (
                [
                    ...notSortableHeaders(),
                    ...(spectator.queryAll(byTestId('header-column-sortable')) as HTMLElement[])
                ] as HTMLElement[]
            ).find((th) => th.textContent?.trim().startsWith(label));

        beforeEach(() => {
            spectator.setInput('items', rows);
            spectator.setInput('loading', false);
        });

        it('should render the extra column header and a cell per row after the Type column', () => {
            spectator.setInput('extraColumns', [
                { field: 'myText', header: 'My Text', order: 0, type: 'text' }
            ]);
            spectator.detectChanges();

            expect(headerByLabel('My Text')).toBeTruthy();

            const cells = spectator.queryAll(byTestId('item-extra-myText'));
            expect(cells.length).toBe(2);
            expect(cells[0].textContent?.trim()).toBe('hello');

            // Sits right after the Type cell in the row.
            const firstRowCells = Array.from(
                spectator.query(byTestId('item-row'))?.querySelectorAll('td') ?? []
            );
            const typeIdx = firstRowCells.findIndex(
                (td) => td.getAttribute('data-testid') === 'item-content-type'
            );
            expect(firstRowCells[typeIdx + 1].getAttribute('data-testid')).toBe(
                'item-extra-myText'
            );
        });

        it('should drop an extra column whose field key collides with a fixed column', () => {
            spectator.setInput('extraColumns', [
                { field: 'title', header: 'Dup', order: 0, type: 'text' }
            ]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-extra-title'))).toBeFalsy();
            expect(headerByLabel('Dup')).toBeFalsy();
        });

        it('should render a thumbnail cell for an image column (per-field asset)', () => {
            spectator.setInput('items', [
                {
                    identifier: '1',
                    type: 'content',
                    title: 'A',
                    contentType: 'Blog',
                    photo: '/dA/abc/photo/pic.png'
                }
            ] as unknown as (typeof mockItems)[number][]);
            spectator.setInput('extraColumns', [
                { field: 'photo', header: 'Photo', order: 0, type: 'image' }
            ]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-extra-image-photo'))).toBeTruthy();
        });

        it('should render distinct boolean icons for true/false and stay blank when absent', () => {
            spectator.setInput('items', [
                { identifier: '1', type: 'content', title: 'A', myBool: true },
                { identifier: '2', type: 'content', title: 'B', myBool: false },
                { identifier: '3', type: 'content', title: 'C' } // no value → blank, not "false"
            ] as unknown as (typeof mockItems)[number][]);
            spectator.setInput('extraColumns', [
                { field: 'myBool', header: 'Bool', order: 0, type: 'boolean' }
            ]);
            spectator.detectChanges();

            const cells = spectator.queryAll(byTestId('item-extra-myBool'));
            expect(
                cells[0]
                    .querySelector('[data-testid="item-extra-bool-myBool"]')
                    ?.textContent?.trim()
            ).toBe('check_circle');
            expect(
                cells[1]
                    .querySelector('[data-testid="item-extra-bool-myBool"]')
                    ?.textContent?.trim()
            ).toBe('cancel');
            expect(cells[2].querySelector('[data-testid="item-extra-bool-myBool"]')).toBeFalsy();
        });

        it('should give each boolean column its own test id', () => {
            // The id used to be static, so two boolean columns emitted duplicates and a test could
            // not address one of them.
            spectator.setInput('items', [
                { identifier: '1', type: 'content', title: 'A', boolA: true, boolB: false }
            ] as unknown as (typeof mockItems)[number][]);
            spectator.setInput('extraColumns', [
                { field: 'boolA', header: 'A', order: 0, type: 'boolean' },
                { field: 'boolB', header: 'B', order: 1, type: 'boolean' }
            ]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-extra-bool-boolA'))?.textContent?.trim()).toBe(
                'check_circle'
            );
            expect(spectator.query(byTestId('item-extra-bool-boolB'))?.textContent?.trim()).toBe(
                'cancel'
            );
        });

        it('should include the time for datetime but not for date', () => {
            spectator.setInput('extraColumns', [
                { field: 'myDate', header: 'D', order: 0, type: 'date' },
                { field: 'myDateTime', header: 'DT', order: 1, type: 'datetime' }
            ]);
            spectator.detectChanges();

            const dateText = spectator.query(byTestId('item-extra-myDate'))?.textContent ?? '';
            const dateTimeText =
                spectator.query(byTestId('item-extra-myDateTime'))?.textContent ?? '';
            expect(dateText).not.toContain(':');
            expect(dateTimeText).toContain(':');
        });

        it('formats date/datetime/time columns in UTC, not the viewer timezone', () => {
            // dotCMS stores these fields against the server zone (UTC) and the editor shows them in
            // that zone, so the table's DatePipe pins ':UTC' — otherwise a UTC+/-N viewer sees a
            // shifted day/hour that mismatches the editor and the filter. Run under a non-UTC zone
            // and seed a near-midnight-UTC instant so the calendar day AND hour differ from UTC:
            // dropping ':UTC' would render 01/14 21:30 (EST) and fail these exact assertions.
            const originalTz = process.env.TZ;
            process.env.TZ = 'America/New_York'; // UTC-5 in January

            try {
                const epoch = Date.UTC(2026, 0, 15, 2, 30); // 2026-01-15 02:30 UTC → 2026-01-14 21:30 EST
                spectator.setInput('items', [
                    { identifier: '1', type: 'content', title: 'A', d: epoch, dt: epoch, t: epoch }
                ] as unknown as (typeof mockItems)[number][]);
                spectator.setInput('extraColumns', [
                    { field: 'd', header: 'D', order: 0, type: 'date' },
                    { field: 'dt', header: 'DT', order: 1, type: 'datetime' },
                    { field: 't', header: 'T', order: 2, type: 'time' }
                ]);
                spectator.detectChanges();

                expect(spectator.query(byTestId('item-extra-d'))?.textContent?.trim()).toBe(
                    '01/15/2026'
                );
                expect(spectator.query(byTestId('item-extra-dt'))?.textContent?.trim()).toBe(
                    '01/15/2026 2:30 AM'
                );
                expect(spectator.query(byTestId('item-extra-t'))?.textContent?.trim()).toBe(
                    '2:30 AM'
                );
            } finally {
                if (originalTz === undefined) {
                    delete process.env.TZ;
                } else {
                    process.env.TZ = originalTz;
                }
            }
        });

        it('should size a text column by content (ch) and a date column with a fixed width', () => {
            spectator.setInput('extraColumns', [
                { field: 'myText', header: 'T', order: 0, type: 'text' },
                { field: 'myDate', header: 'D', order: 1, type: 'date' }
            ]);
            spectator.detectChanges();

            expect(headerByLabel('T')?.style.width).toMatch(/ch$/);
            expect(headerByLabel('D')?.style.width).toBe('19ch');
        });

        it('should let the browser size a header so it is never cut nor over-reserved', () => {
            // `max-content` is measured, not estimated: a character count over-reserved badly (`1ch` is
            // the width of "0", wider than the average character), and it is also what stops
            // `table-layout: fixed` from squeezing a cell until even a short label like "Bool OK" lost
            // its end.
            const header = 'Bool Radio With A Deliberately Long Header';
            spectator.setInput('extraColumns', [
                { field: 'long', header, order: 0, type: 'boolean', sortable: true },
                { field: 'short', header: 'Bool OK', order: 1, type: 'boolean' }
            ]);
            spectator.detectChanges();

            expect(headerByLabel(header)?.style.minWidth).toBe('max-content');
            expect(headerByLabel('Bool OK')?.style.minWidth).toBe('max-content');
            expect(headerByLabel(header)?.getAttribute('title')).toBe(header);
        });

        it('should keep a fixed-width column from clipping a long header', () => {
            // The per-type width used to be an override, so a boolean column stayed pinned at its
            // compact width however long its header was. Under `table-layout: fixed` with a
            // `whitespace-nowrap` sortable header and no overflow clipping, the label then spilled
            // into the next header. It is a floor now: wide enough for the label, never narrower than
            // the type's own width.
            spectator.setInput('extraColumns', [
                {
                    field: 'myBool',
                    header: 'Bool Radio With A Very Long Header Name',
                    order: 0,
                    type: 'boolean'
                }
            ]);
            spectator.detectChanges();

            const width = headerByLabel('Bool Radio With A Very Long Header Name')?.style.width;

            expect(width).toBe('32ch');
        });

        it('should not over-reserve width for a long header', () => {
            // The estimate is clamped and `max-content` does the real work, so the column does not end
            // up far wider than the label — which is what a per-character reservation caused.
            spectator.setInput('extraColumns', [
                {
                    field: 'myBool',
                    header: 'Bool Radio With A Deliberately Long Header',
                    order: 0,
                    type: 'boolean'
                }
            ]);
            spectator.detectChanges();

            const width = headerByLabel('Bool Radio With A Deliberately Long Header')?.style.width;

            expect(parseInt(width ?? '0', 10)).toBeLessThanOrEqual(32);
        });

        it('should not reserve sort-indicator room when the header cannot render one', () => {
            // The header only draws a sort icon for `column.sortable && !readOnly()`, so a read-only
            // table reserving room for one is width nothing renders into. Reachable the moment a
            // caller combines read-only with extra columns; today none does, which is why this is a
            // reservation bug rather than a visible one.
            spectator.setInput('extraColumns', [
                { field: 'myBool', header: 'Bool Radio', order: 0, type: 'boolean', sortable: true }
            ]);
            spectator.setInput('readOnly', true);
            spectator.detectChanges();

            expect(headerByLabel('Bool Radio')?.style.width).toBe('13ch');
        });

        it('should reserve sort-indicator room again once the table is not read-only', () => {
            spectator.setInput('extraColumns', [
                { field: 'myBool', header: 'Bool Radio', order: 0, type: 'boolean', sortable: true }
            ]);
            spectator.setInput('readOnly', true);
            spectator.detectChanges();
            spectator.setInput('readOnly', false);
            spectator.detectChanges();

            expect(headerByLabel('Bool Radio')?.style.width).toBe('16ch');
        });

        it('should keep the compact fixed width for a short boolean header', () => {
            spectator.setInput('extraColumns', [
                { field: 'myBool', header: 'On', order: 0, type: 'boolean' }
            ]);
            spectator.detectChanges();

            // The label fits well inside the boolean floor, so the compact per-type width wins.
            expect(headerByLabel('On')?.style.width).toBe('11ch');
        });

        it('should widen a boolean column to the header a real True/False field carries', () => {
            // The reported case, in the shape it was reported in: a Radio or Select field with Data
            // Type True/False and "Show in List" on. The floor and the header estimate used to be
            // compared by converting `rem` to `ch` at a hardcoded 2 `ch` per `rem`, which assumes a
            // 16px root font while dotCMS sets 14px. A 7rem column was therefore scored as 14ch when
            // it is really 11.3ch, so the floor beat this header, and the label plus its sort icon
            // (measured at 113px in the rendered portlet) was laid out in a 98px cell and drew over
            // the next heading. Both are counted in `ch` now, so nothing is converted.
            spectator.setInput('extraColumns', [
                { field: 'myBool', header: 'Bool Radio', order: 0, type: 'boolean', sortable: true }
            ]);
            spectator.detectChanges();

            expect(headerByLabel('Bool Radio')?.style.width).toBe('16ch');
        });

        it('should reserve room for the sort indicator in a sortable header', () => {
            // A sortable header renders its label AND a sort icon, and the icon is ~2.6ch of the
            // cell. Without an allowance for it, the estimate for "Bool Radio" landed at 13ch, or
            // 112.7px, against a measured need of 113px: short by a hair, which is all it takes to
            // spill into the neighbouring header.
            spectator.setInput('extraColumns', [
                {
                    field: 'sortable',
                    header: 'Bool Radio',
                    order: 0,
                    type: 'boolean',
                    sortable: true
                },
                { field: 'plain', header: 'Bool Radio', order: 1, type: 'boolean' }
            ]);
            spectator.detectChanges();

            const [sortable] = spectator
                .queryAll(byTestId('header-column-sortable'))
                .filter((th) => th.textContent?.trim().startsWith('Bool Radio'))
                .map((th) => (th as HTMLElement).style.width);
            const [plain] = spectator
                .queryAll(byTestId('header-column-not-sortable'))
                .filter((th) => th.textContent?.trim() === 'Bool Radio')
                .map((th) => (th as HTMLElement).style.width);

            expect(sortable).toBe('16ch');
            expect(plain).toBe('13ch');
        });

        it('should clamp a text column width to the max for very long values', () => {
            spectator.setInput('items', [
                { identifier: '1', type: 'content', title: 'A', long: 'x'.repeat(200) }
            ] as unknown as (typeof mockItems)[number][]);
            spectator.setInput('extraColumns', [
                { field: 'long', header: 'L', order: 0, type: 'text' }
            ]);
            spectator.detectChanges();

            expect(headerByLabel('L')?.style.width).toBe('32ch');
        });

        it('should leave the table unchanged when no extra columns are provided', () => {
            spectator.setInput('extraColumns', []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('item-extra-myText'))).toBeFalsy();
        });
    });

    describe('non-lazy ordering', () => {
        // The table sorts client-side when it is not lazy, and it carried a hardcoded
        // `sortField="modDate"`. That silently re-sorted an array the caller had already ordered:
        // in the Action Center preview it pulled folders (older modDates) to the bottom even though
        // the grid behind the dialog listed them first.
        it('should render a non-lazy list in the order it was given', () => {
            const older = {
                ...mockItems[0],
                inode: 'older-1',
                identifier: 'older-1',
                title: 'a-older',
                modDate: new Date('2019-01-01').getTime()
            };
            const newer = {
                ...mockItems[0],
                inode: 'newer-1',
                identifier: 'newer-1',
                title: 'z-newer',
                modDate: new Date('2026-01-01').getTime()
            };

            // Created non-lazy from the start, the way the preview does it. Flipping `lazy` on an
            // already-initialised table does not re-run PrimeNG's initial sort, so setting it
            // afterwards never reproduces this.
            spectator = createComponent({
                props: { items: [older, newer], lazy: false, loading: false } as never
            });
            spectator.detectChanges();

            const rendered = spectator
                .queryAll(byTestId('item-row'))
                .map((row) => row.textContent?.replace(/\s+/g, ' ').trim() ?? '');

            expect(rendered[0]).toContain('a-older');
            expect(rendered[1]).toContain('z-newer');
        });
    });

    // -----------------------------------------------------------------------------------------
    // US2 (issue #32591) — Shift+Arrow extends a contiguous selection from the anchor.
    //
    // The anchor is the substance here. A plain arrow moves focus *and* the anchor; Shift+Arrow moves
    // focus and leaves the anchor put. Shrink-back and extend-through-the-anchor then fall out of
    // that one rule rather than needing special cases.
    // -----------------------------------------------------------------------------------------
    describe('US2 — Shift+Arrow range selection', () => {
        const rowsOf = () => spectator.queryAll<HTMLTableRowElement>(byTestId('item-row'));

        /**
         * Moves focus with a real keydown, the way the table's own arrow handler is driven.
         *
         * Holding Shift sends a keydown for the Shift key itself before the arrow, because that is
         * what a browser does and the component sees every keydown. Omitting it made these tests
         * pass against behaviour that was broken in the browser.
         */
        const arrow = (from: number, direction: 'ArrowDown' | 'ArrowUp', shiftKey = false) => {
            const row = rowsOf()[from];
            row.focus();

            if (shiftKey) {
                row.dispatchEvent(
                    new KeyboardEvent('keydown', {
                        code: 'ShiftLeft',
                        key: 'Shift',
                        shiftKey: true,
                        bubbles: true
                    })
                );
            }

            row.dispatchEvent(
                new KeyboardEvent('keydown', { code: direction, shiftKey, bubbles: true })
            );
            spectator.detectChanges();
        };

        const spyOnSelection = () => vi.spyOn(spectator.component.selectionChange, 'emit');

        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.detectChanges();
        });

        it('should extend the selection to the newly focused row', () => {
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[0], mockItems[1]]);
        });

        it('should keep extending as the arrow is held', () => {
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);
            arrow(1, 'ArrowDown', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[0], mockItems[1], mockItems[2]]);
        });

        it('should shrink back toward the anchor rather than growing the other way', () => {
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);
            arrow(1, 'ArrowDown', true);
            arrow(2, 'ArrowUp', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[0], mockItems[1]]);
        });

        it('should extend the other way once it passes through the anchor', () => {
            const spy = spyOnSelection();

            arrow(2, 'ArrowUp', true);
            arrow(1, 'ArrowUp', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[0], mockItems[1], mockItems[2]]);
        });

        it('should not extend when the arrow is pressed without shift', () => {
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown');

            expect(spy).not.toHaveBeenCalled();
        });

        it('should re-anchor after a plain arrow, so the next range starts from there', () => {
            arrow(0, 'ArrowDown');
            const spy = spyOnSelection();

            arrow(1, 'ArrowDown', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[1], mockItems[2]]);
        });

        it('should leave the selection alone at the last row of the page', () => {
            const spy = spyOnSelection();

            arrow(mockItems.length - 1, 'ArrowDown', true);

            expect(spy).not.toHaveBeenCalled();
        });

        it('should never paginate from a range', () => {
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');

            arrow(mockItems.length - 1, 'ArrowDown', true);

            expect(paginateSpy).not.toHaveBeenCalled();
        });

        // A range extends the selection, it does not become the selection. Rows picked before the
        // gesture started have to survive it.
        it('should add to an existing selection rather than replacing it', () => {
            spectator.setInput('selection', [mockItems[4]]);
            spectator.detectChanges();
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[4], mockItems[0], mockItems[1]]);
        });

        it('should still shrink the range without disturbing the rows selected before it', () => {
            spectator.setInput('selection', [mockItems[4]]);
            spectator.detectChanges();
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);
            arrow(1, 'ArrowDown', true);
            arrow(2, 'ArrowUp', true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[4], mockItems[0], mockItems[1]]);
        });

        it('should not extend a range while the listing is read-only', () => {
            spectator.setInput('readOnly', true);
            spectator.detectChanges();
            const spy = spyOnSelection();

            arrow(0, 'ArrowDown', true);

            expect(spy).not.toHaveBeenCalled();
        });
    });

    // -----------------------------------------------------------------------------------------
    // US4 (issue #32591) — Shift-clicking a checkbox extends the same range Shift+Arrow does.
    //
    // The checkbox cell stops propagation, so the row's own click handler never sees this event and
    // the table's range path is unreachable from here. The handler sits on the checkbox for that
    // reason, and reuses the anchor-and-extend logic rather than repeating it.
    // -----------------------------------------------------------------------------------------
    describe('US4 — Shift+click range selection', () => {
        const checkboxAt = (index: number) =>
            spectator.queryAll(byTestId('item-checkbox'))[index].querySelector('input');

        // `mousedown` then `click`, in that order, because that is what a browser sends and the
        // component reads the modifier from the mousedown — it is the last thing that happens before
        // the row takes focus, which is what has to be told to leave the anchor alone.
        const clickCheckbox = (index: number, shiftKey = false) => {
            const input = checkboxAt(index);
            // `cancelable` matters: a constructed MouseEvent defaults to false, which silently makes
            // `preventDefault()` a no-op and lets the checkbox toggle on top of the range. Real
            // browser clicks are cancelable.
            input.dispatchEvent(
                new MouseEvent('mousedown', { shiftKey, bubbles: true, cancelable: true })
            );
            input.dispatchEvent(
                new MouseEvent('click', { shiftKey, bubbles: true, cancelable: true })
            );
            spectator.detectChanges();
        };

        const spyOnSelection = () => vi.spyOn(spectator.component.selectionChange, 'emit');

        beforeEach(() => {
            spectator.setInput('items', mockItems);
            spectator.detectChanges();
        });

        it('should select every row between the anchor and a checkbox clicked below it', () => {
            clickCheckbox(1);
            const spy = spyOnSelection();

            clickCheckbox(3, true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[1], mockItems[2], mockItems[3]]);
        });

        it('should extend upward when the clicked checkbox is above the anchor', () => {
            clickCheckbox(3);
            const spy = spyOnSelection();

            clickCheckbox(1, true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[1], mockItems[2], mockItems[3]]);
        });

        it('should anchor on the clicked row when nothing is selected yet', () => {
            const spy = spyOnSelection();

            clickCheckbox(2, true);

            expect(spy).toHaveBeenLastCalledWith([mockItems[2]]);
        });

        it('should leave a plain checkbox click alone', () => {
            clickCheckbox(1);
            const spy = spyOnSelection();

            clickCheckbox(3);

            expect(spy).not.toHaveBeenLastCalledWith([mockItems[1], mockItems[2], mockItems[3]]);
        });
    });

    // -----------------------------------------------------------------------------------------
    // T003 probe (issue #32591) — characterises the controlled-selection round trip that
    // Shift+Arrow range selection has to survive. This is the one part of the keybindings feature
    // that was not proved out during investigation, so it is written before any implementation.
    //
    // The loop: the parent owns `selection`, this component re-asserts the effective selection onto
    // the table through `$syncTableSelection`, and the table sets `preventSelectionSetterPropagation`
    // while it emits. A range handler that wrote to the table directly would be overwritten by that
    // effect, so a range has to travel out through `selectionChange` and back in through `selection`
    // like every other selection change.
    // -----------------------------------------------------------------------------------------
    describe('Keyboard range selection round trip (T003 probe)', () => {
        const getTable = () => spectator.query(Table);

        const rowsOf = () => spectator.queryAll<HTMLTableRowElement>(byTestId('item-row'));

        /**
         * Extends a range the way a user does: focus the anchor row, hold Shift, step with the
         * arrow keys. This drives the shipped `#extendSelectionTo`.
         *
         * It used to call PrimeNG's `table.selectRange()` directly, which was right when written —
         * the probe deliberately predates the handler — but stopped testing this feature the moment
         * the handler landed, because the shipped path never calls `selectRange`. The round-trip
         * assertions below would have passed with the range logic wholly regressed.
         */
        const extendRange = (anchorIndex: number, toIndex: number) => {
            const direction = toIndex > anchorIndex ? 'ArrowDown' : 'ArrowUp';
            const step = toIndex > anchorIndex ? 1 : -1;

            rowsOf()[anchorIndex].focus();
            spectator.detectChanges();

            // A browser sends a keydown for Shift itself before the first arrow, and the component
            // sees every keydown. Omitting it hid a real bug once already.
            rowsOf()[anchorIndex].dispatchEvent(
                new KeyboardEvent('keydown', {
                    code: 'ShiftLeft',
                    key: 'Shift',
                    shiftKey: true,
                    bubbles: true
                })
            );

            for (let index = anchorIndex; index !== toIndex; index += step) {
                rowsOf()[index].dispatchEvent(
                    new KeyboardEvent('keydown', { code: direction, shiftKey: true, bubbles: true })
                );
                spectator.detectChanges();
            }
        };

        it('should emit the whole range through selectionChange when a range is extended', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('selection', [mockItems[0]]);
            spectator.detectChanges();

            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

            extendRange(0, 2);

            expect(selectionChangeSpy).toHaveBeenCalledWith([
                mockItems[0],
                mockItems[1],
                mockItems[2]
            ]);
        });

        it('should keep the rendered selection matching a range the parent echoes back', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('selection', [mockItems[0]]);
            spectator.detectChanges();

            extendRange(0, 2);

            // A controlled parent (the Content Drive store) receives the emission and pushes it back
            // down. This is the step `preventSelectionSetterPropagation` can swallow.
            const echoed = [mockItems[0], mockItems[1], mockItems[2]];
            spectator.setInput('selection', echoed);
            spectator.detectChanges();

            expect(spectator.component.selectedItems).toEqual(echoed);
            expect(getTable().selection).toEqual(echoed);
        });

        it('should let a parent that narrows the range win over what the table computed', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('selection', [mockItems[0]]);
            spectator.detectChanges();

            extendRange(0, 2);

            // What the table shows has to be what the parent holds, not what the table last computed.
            const narrowed = [mockItems[0], mockItems[1]];
            spectator.setInput('selection', narrowed);
            spectator.detectChanges();

            expect(getTable().selection).toEqual(narrowed);
        });
    });

    // -----------------------------------------------------------------------------------------
    // US1 (issue #32591) — keyboard reachability and movement.
    //
    // Two of these describe defects rather than new behaviour: on load every row is a tab stop (a
    // 20-stop tab trap), and after a column sort no row is reachable at all. Both come from the
    // underlying table comparing its selection anchor against a row index this component never
    // supplied, so the comparison is `undefined === undefined` before a sort and `null === undefined`
    // after one.
    //
    // The contract asserted here is a roving tab stop: exactly one row is tabbable at a time and it
    // follows focus. `tabindex` is asserted directly because it *is* the observable contract of a
    // roving tab stop, not styling.
    // -----------------------------------------------------------------------------------------
    describe('US1 — keyboard reachability and movement', () => {
        const rowsOf = () => spectator.queryAll<HTMLTableRowElement>(byTestId('item-row'));
        const tabIndexes = () => rowsOf().map((row) => row.getAttribute('tabindex'));
        const tabStopCount = () => tabIndexes().filter((value) => value === '0').length;
        const focusedRowIndex = () => rowsOf().findIndex((row) => row === document.activeElement);

        /** Dispatches a real keydown on a row. The table switches on `code`, so it must be set. */
        const pressOnRow = (index: number, code: string, init: KeyboardEventInit = {}) => {
            const row = rowsOf()[index];
            row.focus();
            row.dispatchEvent(new KeyboardEvent('keydown', { code, bubbles: true, ...init }));
            spectator.detectChanges();
        };

        const renderRows = () => {
            spectator.setInput('items', mockItems);
            spectator.detectChanges();
        };

        // T005
        it('should expose exactly one row as a tab stop on load', () => {
            renderRows();

            expect(rowsOf().length).toBe(mockItems.length);
            expect(tabStopCount()).toBe(1);
        });

        // T006 — the defect: sorting currently leaves every row unreachable.
        it('should still expose one tab stop after a column is sorted', () => {
            renderRows();

            spectator.click(spectator.queryAll(byTestId('header-column-sortable'))[0]);
            spectator.detectChanges();

            expect(tabStopCount()).toBe(1);
        });

        // Review finding: T007 misses this because it never moves focus first, so index 0 still
        // exists in the shorter list. Focus a row further down and the active index outlives the row
        // it pointed at, matching nothing and taking every tab stop with it. Real trigger: click or
        // focus a row down the listing, then search or filter so fewer results come back.
        it('should keep a tab stop when the list shrinks under the focused row', () => {
            renderRows();
            pressOnRow(3, 'ArrowDown');

            expect(tabStopCount()).toBe(1);

            spectator.setInput('items', [mockItems[0], mockItems[1]]);
            spectator.detectChanges();

            expect(tabStopCount()).toBe(1);
        });

        // T007
        it('should still expose one tab stop after a new page of rows arrives', () => {
            renderRows();

            spectator.setInput('items', [mockItems[2], mockItems[3]]);
            spectator.detectChanges();

            expect(tabStopCount()).toBe(1);
        });

        // T008
        it('should move focus down a row and carry the tab stop with it', () => {
            renderRows();

            pressOnRow(0, 'ArrowDown');

            expect(focusedRowIndex()).toBe(1);
            expect(tabStopCount()).toBe(1);
            expect(tabIndexes()[1]).toBe('0');
        });

        it('should move focus up a row', () => {
            renderRows();

            pressOnRow(1, 'ArrowUp');

            expect(focusedRowIndex()).toBe(0);
        });

        it('should not change the selection when moving focus', () => {
            renderRows();
            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

            pressOnRow(0, 'ArrowDown');

            expect(selectionChangeSpy).not.toHaveBeenCalled();
        });

        // T009
        it('should keep focus on the last row rather than paginating', () => {
            renderRows();
            const paginateSpy = vi.spyOn(spectator.component.paginate, 'emit');
            const lastIndex = mockItems.length - 1;

            pressOnRow(lastIndex, 'ArrowDown');

            expect(focusedRowIndex()).toBe(lastIndex);
            expect(paginateSpy).not.toHaveBeenCalled();
        });

        it('should keep focus on the first row when moving up from it', () => {
            renderRows();

            pressOnRow(0, 'ArrowUp');

            expect(focusedRowIndex()).toBe(0);
        });

        // T010 — the rule is about whatever the listing marks unselectable, not a named condition.
        // Trunk only marks rows unselectable in bulk; a per-row state will make this observable
        // row-by-row without the behaviour itself changing.
        it('should offer no keyboard tab stop while the listing is disabled', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('disabled', true);
            spectator.detectChanges();

            expect(tabStopCount()).toBe(0);
        });

        // T011
        it('should offer no keyboard tab stop while the listing is read-only', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('readOnly', true);
            spectator.detectChanges();

            expect(tabStopCount()).toBe(0);
        });

        it('should not change the selection from the keyboard while read-only', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('readOnly', true);
            spectator.detectChanges();
            const selectionChangeSpy = vi.spyOn(spectator.component.selectionChange, 'emit');

            pressOnRow(0, 'ArrowDown');

            expect(selectionChangeSpy).not.toHaveBeenCalled();
        });

        // Review finding: the rows take focus and ranges extend, but nothing told assistive
        // technology what was selected. `aria-selected` is a partial measure without `role="grid"`
        // (deliberately out of scope, it brings the full grid keyboard contract — see the row block
        // in the template and #37439), but it is the difference between a screen-reader user
        // hearing nothing and hearing the state change.
        it('should mark selected rows for assistive technology', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('selection', [mockItems[1], mockItems[2]]);
            spectator.detectChanges();

            const selected = rowsOf().map((row) => row.getAttribute('aria-selected'));

            expect(selected).toEqual(['false', 'true', 'true', 'false', 'false']);
        });

        // Pins the half-wiring back out. `aria-multiselectable` is not a supported property of
        // `role="table"`, which is the role PrimeNG renders and the one this listing keeps, so
        // setting it announces nothing and reads to the next person like the ARIA work is finished.
        // It belongs with the rest of the grid contract in #37439, not on its own.
        it('should not claim selection semantics its container role cannot carry', () => {
            spectator.setInput('items', mockItems);
            spectator.detectChanges();

            const table = spectator.query('[data-testId="table"] table');

            expect(table).not.toHaveAttribute('role', 'grid');
            expect(table?.hasAttribute('aria-multiselectable')).toBe(false);
        });

        // T012 — the single-selection consumer (the asset selection dialog) shares this component.
        //
        // It does NOT get the roving tab stop, and that is a recorded scope decision rather than a
        // defect: the underlying table short-circuits to "every row is tabbable" whenever the
        // selection is empty, which is the permanent resting state of a single-selection list, so the
        // anchor this component drives is never consulted. Confirmed structural, not a timing
        // artifact, by letting a second render settle.
        //
        // What this test guards is that the row-index binding did not *change* that consumer. The
        // asserted value is today's behaviour on trunk, so if someone later makes single-selection
        // focusable properly, this test fails and points them here rather than silently passing.
        // That work is tracked in #37441 — update this test, do not delete it.
        it('should leave single-selection tab behaviour exactly as it was', () => {
            spectator.setInput('items', mockItems);
            spectator.setInput('selectionMode', 'single');
            spectator.detectChanges();

            expect(tabStopCount()).toBe(mockItems.length);
        });
    });

    describe('rows (#37930)', () => {
        // The Drive's grid has its own paginator, and a page size picked there has to show here too
        // when the user switches back. Unbound, the table keeps today's 20.
        it('should page by 20 when no rows are given', () => {
            expect(spectator.component.dataTable()?.rows).toBe(20);
        });

        it('should page by the rows it is given', () => {
            spectator.setInput('rows', 40);
            spectator.detectChanges();

            expect(spectator.component.dataTable()?.rows).toBe(40);
        });
    });
});
