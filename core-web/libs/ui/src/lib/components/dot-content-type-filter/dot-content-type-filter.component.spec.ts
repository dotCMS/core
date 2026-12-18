import { patchState } from '@ngrx/signals';
import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { DebugElement, signal } from '@angular/core';
import { By } from '@angular/platform-browser';

import { Listbox } from 'primeng/listbox';
import { Popover } from 'primeng/popover';

import { DotContentTypeService, DotMessageService } from '@dotcms/data-access';
import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentType,
    DotPagination,
    StructureTypeView
} from '@dotcms/dotcms-models';
import { createFakeContentType, MockDotMessageService } from '@dotcms/utils-testing';

import {
    DotContentTypeFilterComponent,
    DotContentTypeFilterSelection
} from './dot-content-type-filter.component';

import { DotChipFilterComponent } from '../dot-chip-filter/dot-chip-filter.component';
import { DOT_FILTER_FACADE, DotFilterFacade } from '../dot-filter-bar/filter-facade.token';

const BASE_TYPES: StructureTypeView[] = [
    { name: 'CONTENT', label: 'Content', types: [] },
    { name: 'FILEASSET', label: 'File', types: [] },
    { name: 'HTMLPAGE', label: 'Page', types: [] },
    { name: 'WIDGET', label: 'Widget', types: [] },
    { name: 'FORM', label: 'Form', types: [] }
];

const CONTENT_TYPES: DotCMSContentType[] = [
    {
        id: '1',
        name: 'Blog',
        variable: 'blog',
        baseType: 'CONTENT',
        system: false
    } as DotCMSContentType,
    {
        id: '2',
        name: 'Banner',
        variable: 'banner',
        baseType: 'CONTENT',
        system: false
    } as DotCMSContentType,
    {
        id: '3',
        name: 'Video File',
        variable: 'videoFile',
        baseType: 'FILEASSET',
        system: false
    } as DotCMSContentType,
    {
        id: '4',
        name: 'Code',
        variable: 'code',
        baseType: 'FILEASSET',
        system: false
    } as DotCMSContentType,
    {
        id: '5',
        name: 'Landing',
        variable: 'landing',
        baseType: 'HTMLPAGE',
        system: false
    } as DotCMSContentType,
    {
        id: '6',
        name: 'Form A',
        variable: 'formA',
        baseType: 'FORM',
        system: false
    } as DotCMSContentType,
    {
        id: '7',
        name: 'Sys',
        variable: 'sys',
        baseType: 'CONTENT',
        system: true
    } as DotCMSContentType
];

describe('DotContentTypeFilterComponent', () => {
    let spectator: Spectator<DotContentTypeFilterComponent>;
    let contentTypeService: SpyObject<DotContentTypeService>;
    let selections: DotContentTypeFilterSelection[];
    let missingReports: string[][];

    /** Last selection handed to the host, or `undefined` if nothing was emitted. */
    const lastSelection = () => selections[selections.length - 1];

    /** Bumped to ask the panel, like every filter overlay, to close. */
    const closeOverlays = signal(0);

    const createComponent = createComponentFactory({
        component: DotContentTypeFilterComponent,
        providers: [
            // Inside the filter bar the surface's facade is in reach; the selector reads only its
            // request to close.
            {
                provide: DOT_FILTER_FACADE,
                useValue: { $closeOverlays: closeOverlays } as Partial<DotFilterFacade>
            },
            mockProvider(DotContentTypeService, {
                getAllContentTypes: vi.fn().mockReturnValue(of(BASE_TYPES)),
                getContentTypesWithPagination: vi.fn().mockReturnValue(
                    of({
                        contentTypes: CONTENT_TYPES,
                        pagination: {
                            currentPage: 1,
                            perPage: 10,
                            totalEntries: CONTENT_TYPES.length,
                            totalPages: 1
                        }
                    })
                )
            }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'content-drive.type-filter.title': 'Content Types',
                    'content-drive.type-filter.all-content-types': 'All Content Types',
                    'content-drive.type-filter.all': 'All',
                    'content-drive.type-filter.column.base-type': 'Base Type',
                    'content-drive.type-filter.column.content-type': 'Content Type',
                    'content-drive.content-type-field.empty-state': 'No content types found',
                    'content-drive.chip-filter.overflow-label': '{0} and {1} more',
                    search: 'Search',
                    'dot.common.remove': 'Remove',
                    'custom.base-type.file': 'My Files'
                })
            },
            provideHttpClient()
        ],
        detectChanges: false
    });

    /**
     * Open the popover so the listboxes are rendered. Asserts $popoverOpen
     * is actually `true` afterwards so the helper can't silently leave the
     * panel hidden (which would make every assertion that follows trivially
     * pass against an empty DOM).
     */
    const openPopover = () => {
        const chip = spectator.fixture.debugElement.query(By.directive(DotChipFilterComponent));
        spectator.triggerEventHandler(chip, 'clicked', new MouseEvent('click'));
        spectator.detectChanges();
        expect(spectator.component.$popoverOpen()).toBe(true);
    };

    const findListbox = (predicate: (l: Listbox) => boolean): DebugElement =>
        spectator.fixture.debugElement
            .queryAll(By.directive(Listbox))
            .find((de) => predicate(de.componentInstance as Listbox)) as DebugElement;

    const leftListbox = () => findListbox((l) => !l.multiple);
    const rightListbox = () => findListbox((l) => l.multiple);

    const triggerFocusChange = (name: string | null) => {
        spectator.triggerEventHandler(leftListbox(), 'ngModelChange', name);
        spectator.detectChanges();
    };

    /**
     * Click the base-type checkbox. The component computes the next state
     * from the current selection so the value emitted by p-checkbox is ignored
     * (and intentionally not asserted on).
     */
    const triggerBaseTypeToggle = (name: string) => {
        spectator.triggerEventHandler(`[data-testid="base-type-checkbox-${name}"]`, 'onChange', {
            checked: false
        });
        spectator.detectChanges();
    };

    const triggerContentTypeChange = (items: DotCMSContentType[] | null) => {
        spectator.triggerEventHandler(rightListbox(), 'ngModelChange', items);
        spectator.detectChanges();
    };

    const triggerSearchInput = (value: string) => {
        spectator.triggerEventHandler(
            '[data-testid="content-type-search"]',
            'ngModelChange',
            value
        );
        spectator.detectChanges();
    };

    const triggerLazyLoad = (event: { first: number; last: number }) => {
        spectator.triggerEventHandler(rightListbox(), 'onLazyLoad', event);
        spectator.detectChanges();
    };

    const triggerPanelHide = () => {
        const popover = spectator.fixture.debugElement.query(By.directive(Popover));
        spectator.triggerEventHandler(popover, 'onHide', undefined);
        spectator.detectChanges();
    };

    const triggerChipRemoved = () => {
        const chip = spectator.fixture.debugElement.query(By.directive(DotChipFilterComponent));
        spectator.triggerEventHandler(chip, 'removed', undefined);
        spectator.detectChanges();
    };

    beforeAll(() => vi.useFakeTimers());
    afterAll(() => vi.useRealTimers());

    beforeEach(() => {
        spectator = createComponent();
        contentTypeService = spectator.inject(DotContentTypeService, true);

        selections = [];
        spectator
            .output<DotContentTypeFilterSelection>('selectionChange')
            .subscribe((selection) => selections.push(selection));
        missingReports = [];
        spectator
            .output<string[]>('contentTypesMissing')
            .subscribe((missing) => missingReports.push(missing));

        // Reset implementations so per-test mockImplementation calls don't leak.
        contentTypeService.getAllContentTypes.mockReset().mockReturnValue(of(BASE_TYPES));
        contentTypeService.getContentTypesWithPagination.mockReset().mockReturnValue(
            of({
                contentTypes: CONTENT_TYPES,
                pagination: {
                    currentPage: 1,
                    perPage: 10,
                    totalEntries: CONTENT_TYPES.length,
                    totalPages: 1
                }
            })
        );
    });

    afterEach(() => {
        vi.clearAllTimers();
        vi.clearAllMocks();
        // Puts back the spies a test made (such as on `console.error`), even when it failed.
        vi.restoreAllMocks();
    });

    describe('Initialization', () => {
        it('should load base types excluding FORM', () => {
            spectator.detectChanges();
            expect(contentTypeService.getAllContentTypes).toHaveBeenCalled();
            expect(spectator.component.$state.baseTypes().map((b) => b.name)).toEqual([
                'CONTENT',
                'FILEASSET',
                'HTMLPAGE',
                'WIDGET'
            ]);
        });

        it('should load initial content types excluding FORM and system', () => {
            spectator.detectChanges();
            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ per_page: 10 })
            );
            const visible = spectator.component.$state.contentTypes();
            expect(visible.every((ct) => ct.baseType !== DotCMSBaseTypesContentTypes.FORM)).toBe(
                true
            );
            expect(visible.every((ct) => !ct.system)).toBe(true);
        });

        it('should default focus to ALL_CONTENT', () => {
            spectator.detectChanges();
            expect(spectator.component.$focusedBaseType()).toBe('__ALL_CONTENT__');
        });

        it('should hydrate selected base types from the host', () => {
            spectator.setInput('selectedBaseTypes', ['CONTENT', 'FILEASSET']);
            spectator.detectChanges();
            expect(spectator.component.$selectedBaseTypes()).toEqual(['CONTENT', 'FILEASSET']);
        });

        it('should hydrate selected content types from the host via the cache', () => {
            spectator.setInput('selectedContentTypes', ['blog', 'videoFile']);
            spectator.detectChanges();
            expect(
                spectator.component
                    .$selectedContentTypes()
                    .map((ct) => ct.variable)
                    .sort()
            ).toEqual(['blog', 'videoFile']);
        });

        it('should ensure the host-selected content types on the first fetch', () => {
            spectator.setInput('selectedContentTypes', ['blog', 'videoFile']);
            spectator.detectChanges();

            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ ensure: 'blog,videoFile' })
            );
        });

        it('should not inject any portlet store', () => {
            // Only DotContentTypeService + DotMessageService are provided, so a successful
            // instantiation is the assertion.
            expect(() => spectator.detectChanges()).not.toThrow();
        });
    });

    describe('Content types selected without their base type', () => {
        it('should show the content type in the chip', () => {
            spectator.setInput('selectedContentTypes', ['blog']);
            spectator.detectChanges();

            expect(spectator.component.$chipSelections()).toEqual(['Blog']);
        });

        it('should select the base type the content type belongs to', () => {
            spectator.setInput('selectedContentTypes', ['blog', 'videoFile']);
            spectator.detectChanges();

            expect(spectator.component.$selectedBaseTypes()).toEqual(['CONTENT', 'FILEASSET']);
        });

        it('should keep the base types the host selected', () => {
            spectator.setInput('selectedBaseTypes', ['HTMLPAGE']);
            spectator.setInput('selectedContentTypes', ['blog']);
            spectator.detectChanges();

            expect(spectator.component.$selectedBaseTypes()).toEqual(['HTMLPAGE', 'CONTENT']);
            expect(spectator.component.$chipSelections()).toEqual(['Page (All)', 'Blog']);
        });

        it('should not emit when every selected content type is found', () => {
            spectator.setInput('selectedContentTypes', ['blog']);
            spectator.detectChanges();

            expect(selections).toEqual([]);
            expect(missingReports).toEqual([]);
        });

        // Only the missing types are reported, not a selection: the host may hold another one by
        // the time the list loads, as after Back then Forward, and a selection built from what
        // was asked would put the older one back. Dropping a type is not a pick either, so no
        // base type the kept ones imply reaches the host (#38089).
        it('should report the content types the server does not return, and hand over no selection', () => {
            spectator.setInput({
                selectedBaseTypes: [DotCMSBaseTypesContentTypes.HTMLPAGE],
                selectedContentTypes: ['blog', 'deletedType']
            });
            spectator.detectChanges();

            expect(missingReports).toEqual([['deletedType']]);
            expect(selections).toEqual([]);
        });

        it('should not emit when the host dropped the missing type before the list loaded', () => {
            const page$ = new Subject<{
                contentTypes: DotCMSContentType[];
                pagination: DotPagination;
            }>();
            contentTypeService.getContentTypesWithPagination.mockReturnValue(page$);
            spectator.setInput('selectedContentTypes', ['blog', 'deletedType']);
            spectator.detectChanges();

            spectator.setInput('selectedContentTypes', ['blog']);
            page$.next({
                contentTypes: CONTENT_TYPES,
                pagination: { currentPage: 1, perPage: 10, totalEntries: 1 }
            });
            spectator.detectChanges();

            expect(selections).toEqual([]);
            expect(missingReports).toEqual([]);
        });

        it('should report the only content type when it is not found', () => {
            spectator.setInput('selectedContentTypes', ['deletedType']);
            spectator.detectChanges();

            expect(missingReports).toEqual([['deletedType']]);
        });

        it('should keep the selection when the content types cannot be loaded', () => {
            contentTypeService.getContentTypesWithPagination.mockReturnValue(
                throwError(() => new Error('network'))
            );
            spectator.setInput('selectedContentTypes', ['blog']);
            spectator.detectChanges();

            expect(selections).toEqual([]);
            expect(missingReports).toEqual([]);
        });
    });

    // A host may select a type this filter never fetched: Content Drive's content type offer,
    // its reset, or Back and Forward. The chip must name it as soon as it can, with no further
    // user event (#38092, FR-029).
    /** A type past the first page, which the server returns only when asked to ensure it. */
    const YOUTUBE = createFakeContentType({
        name: 'YouTube',
        variable: 'youtube',
        baseType: 'CONTENT',
        system: false
    });
    const PAGINATION = { currentPage: 1, perPage: 10, totalEntries: 8, totalPages: 1 };
    const serveYouTubeWhenEnsured = () =>
        contentTypeService.getContentTypesWithPagination.mockImplementation(
            (options?: { ensure?: string }) =>
                of({
                    contentTypes: options?.ensure?.split(',').includes('youtube')
                        ? [...CONTENT_TYPES, YOUTUBE]
                        : CONTENT_TYPES,
                    pagination: PAGINATION
                })
        );
    const chipText = () =>
        (spectator.fixture.nativeElement.textContent as string).replace(/\s+/g, ' ').trim();

    describe('A host selection outside the loaded types', () => {
        beforeEach(() => {
            serveYouTubeWhenEnsured();
            spectator.detectChanges();
        });

        it('should name a type it never fetched once the host selects it', () => {
            spectator.setInput('selectedContentTypes', ['youtube']);
            spectator.detectChanges();

            expect(chipText()).toContain('YouTube');
        });

        it('should ask the server only for the types it has not fetched', () => {
            spectator.setInput('selectedContentTypes', ['blog', 'youtube']);
            spectator.detectChanges();

            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenLastCalledWith(
                expect.objectContaining({ ensure: 'youtube' })
            );
        });

        it('should report a selected type that does not exist, asking for it only once', () => {
            spectator.setInput('selectedContentTypes', ['deletedType']);
            spectator.detectChanges();
            spectator.setInput('selectedContentTypes', ['deletedType', 'blog']);
            spectator.detectChanges();

            expect(missingReports).toEqual([['deletedType']]);
            expect(
                contentTypeService.getContentTypesWithPagination.mock.calls.filter(([params]) =>
                    params?.ensure?.includes('deletedType')
                )
            ).toHaveLength(1);
        });

        it('should ask again on the next selection after a failed request, and log the failure', () => {
            const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
            contentTypeService.getContentTypesWithPagination.mockReturnValueOnce(
                throwError(() => new Error('network'))
            );

            spectator.setInput('selectedContentTypes', ['youtube']);
            spectator.detectChanges();

            expect(chipText()).not.toContain('YouTube');
            expect(missingReports).toEqual([]);
            expect(error).toHaveBeenCalledWith(
                '[DotContentTypeFilterComponent] Error loading content types:',
                expect.any(Error)
            );

            spectator.setInput('selectedContentTypes', ['youtube', 'blog']);
            spectator.detectChanges();

            expect(chipText()).toContain('YouTube');
        });

        it('should ask nothing more when the host selects a type it already has', () => {
            const calls = contentTypeService.getContentTypesWithPagination.mock.calls.length;

            spectator.setInput('selectedContentTypes', ['banner']);
            spectator.detectChanges();

            expect(contentTypeService.getContentTypesWithPagination.mock.calls.length).toBe(calls);
            expect(chipText()).toContain('Banner');
        });
    });

    describe('A failed first load', () => {
        it("should ask again for the host's types, and name them on the next change", () => {
            serveYouTubeWhenEnsured();
            contentTypeService.getContentTypesWithPagination.mockReturnValueOnce(
                throwError(() => new Error('network'))
            );
            spectator.setInput('selectedContentTypes', ['youtube']);
            spectator.detectChanges();

            spectator.setInput('selectedContentTypes', ['youtube', 'blog']);
            spectator.detectChanges();

            expect(chipText()).toContain('YouTube');
        });
    });

    describe('Chip label rules', () => {
        beforeEach(() => spectator.detectChanges());

        it('shows "Name (All)" when a base type is selected with no narrowed content types', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            expect(spectator.component.$chipSelections()).toEqual(['Content (All)']);
        });

        it('shows multiple base types each with "(All)" suffix', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT', 'HTMLPAGE']);
            expect(spectator.component.$chipSelections()).toEqual(['Content (All)', 'Page (All)']);
        });

        it('shows specific content type names instead of "(All)" when narrowed', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            expect(spectator.component.$chipSelections()).toEqual(['Blog']);
        });

        it('mixes "(All)" and specific names across base types', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT', 'HTMLPAGE']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            expect(spectator.component.$chipSelections()).toEqual(['Blog', 'Page (All)']);
        });
    });

    // Content Drive calls the dotAsset base type "Asset", while the server and the AssetPicker
    // call it "DotAsset" (#38379). The host names its own label for a base type, as a message key.
    describe('Base type labels from the host', () => {
        const baseTypeLabels = () =>
            spectator
                .queryAll('[data-testid="base-type-listbox"] dot-filter-list-item')
                .map((item) => item.textContent?.trim());

        beforeEach(() => {
            spectator.setInput('baseTypeLabels', { FILEASSET: 'custom.base-type.file' });
            spectator.detectChanges();
        });

        it('lists the base type under the label the host gives', () => {
            openPopover();

            expect(baseTypeLabels()).toContain('My Files');
            expect(baseTypeLabels()).not.toContain('File');
        });

        it('names the base type in the chip with the label the host gives', () => {
            spectator.setInput('selectedBaseTypes', ['FILEASSET']);
            spectator.detectChanges();

            expect(spectator.query(byTestId('content-type-filter-chip'))?.textContent).toContain(
                'My Files (All)'
            );
        });

        it('keeps the server label for the base types the host does not name', () => {
            openPopover();

            expect(baseTypeLabels()).toContain('Content');
        });
    });

    describe('Cascade selection', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('adds the parent base type when a content type is selected (cascade up)', () => {
            triggerContentTypeChange([CONTENT_TYPES[2]]); // Video File / FILEASSET

            expect(spectator.component.$selectedBaseTypes()).toContain('FILEASSET');
            expect(lastSelection()).toEqual({
                baseTypes: ['FILEASSET'],
                contentTypes: ['videoFile']
            });
        });

        it('drops the parent base type when its last content type is unselected (cascade down)', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            spectator.detectChanges();

            triggerContentTypeChange([]);

            expect(spectator.component.$selectedBaseTypes()).toEqual([]);
            expect(lastSelection()).toEqual({ baseTypes: [], contentTypes: [] });
        });

        it('keeps the base type when other content types of it remain selected', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0], CONTENT_TYPES[1]]);
            spectator.detectChanges();

            triggerContentTypeChange([CONTENT_TYPES[1]]); // unselect Blog, keep Banner

            expect(spectator.component.$selectedBaseTypes()).toEqual(['CONTENT']);
        });

        it('clears the base AND its content types when a partial checkbox is clicked', () => {
            // Partial = base selected with narrowing content types selected.
            // Clicking it clears everything: users who see "some are
            // selected" expect a click to clear, not to promote the
            // selection to "all".
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            spectator.detectChanges();

            triggerBaseTypeToggle('CONTENT');

            expect(spectator.component.$selectedBaseTypes()).toEqual([]);
            expect(spectator.component.$selectedContentTypes()).toEqual([]);
            expect(lastSelection()).toEqual({ baseTypes: [], contentTypes: [] });
        });

        it('does not auto-select content types when a base type is selected alone', () => {
            triggerBaseTypeToggle('CONTENT');

            expect(spectator.component.$selectedBaseTypes()).toEqual(['CONTENT']);
            expect(spectator.component.$selectedContentTypes()).toEqual([]);
            expect(lastSelection()).toEqual({ baseTypes: ['CONTENT'], contentTypes: [] });
        });

        it('drops the base when its fully-checked checkbox is clicked', () => {
            // Fully checked = base selected with no narrowing content types.
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.detectChanges();

            triggerBaseTypeToggle('CONTENT');

            expect(spectator.component.$selectedBaseTypes()).toEqual([]);
            expect(lastSelection()).toEqual({ baseTypes: [], contentTypes: [] });
        });
    });

    describe('Focus vs selection', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('changes focus without altering selection', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.detectChanges();

            triggerFocusChange('FILEASSET');

            expect(spectator.component.$focusedBaseType()).toBe('FILEASSET');
            expect(spectator.component.$selectedBaseTypes()).toEqual(['CONTENT']);
        });

        it('falls back to ALL_CONTENT when focus is cleared', () => {
            triggerFocusChange('FILEASSET');
            triggerFocusChange(null);
            expect(spectator.component.$focusedBaseType()).toBe('__ALL_CONTENT__');
        });

        it('refetches immediately with the focused base type as the type param', () => {
            vi.clearAllMocks();
            triggerFocusChange('FILEASSET');

            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ type: 'FILEASSET', page: 1 })
            );
        });

        it('refetches without a type param when focus is ALL_CONTENT', () => {
            triggerFocusChange('FILEASSET');
            vi.clearAllMocks();

            triggerFocusChange('__ALL_CONTENT__');

            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ type: undefined, page: 1 })
            );
        });

        it('eagerly clears the right list when focus changes', () => {
            patchState(spectator.component.$state, {
                contentTypes: CONTENT_TYPES.slice(0, 3)
            });
            // Make the service hang so we can observe the cleared state.
            contentTypeService.getContentTypesWithPagination.mockReturnValue(of() as never);

            triggerFocusChange('FILEASSET');

            expect(spectator.component.$state.contentTypes()).toEqual([]);
            expect(spectator.component.$state.loading()).toBe(true);
        });
    });

    describe('Focus follows checkbox toggle', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('focuses a base type when its checkbox is checked (right list shows its content types)', () => {
            triggerBaseTypeToggle('FILEASSET');

            expect(spectator.component.$focusedBaseType()).toBe('FILEASSET');
            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ type: 'FILEASSET', page: 1 })
            );
        });

        it('resets focus to ALL_CONTENT when the focused base type is unchecked', () => {
            triggerBaseTypeToggle('CONTENT'); // check → focus CONTENT
            expect(spectator.component.$focusedBaseType()).toBe('CONTENT');

            triggerBaseTypeToggle('CONTENT'); // uncheck the focused base type

            expect(spectator.component.$focusedBaseType()).toBe('__ALL_CONTENT__');
        });

        it('leaves focus untouched when a base type other than the focused one is unchecked', () => {
            triggerBaseTypeToggle('CONTENT'); // check → focus CONTENT
            triggerBaseTypeToggle('WIDGET'); // check → focus WIDGET
            expect(spectator.component.$focusedBaseType()).toBe('WIDGET');

            triggerBaseTypeToggle('CONTENT'); // uncheck the NON-focused base type

            expect(spectator.component.$focusedBaseType()).toBe('WIDGET');
            expect(spectator.component.$selectedBaseTypes()).toEqual(['WIDGET']);
        });

        it('stops mousedown propagation on the checkbox so a sibling popover stays dismissable', () => {
            // Without this, PrimeNG's popover marks selfClick=true on the
            // checkbox mousedown and never resets it (the click is
            // stopPropagation'd), leaving this popover open when another chip
            // is clicked.
            const event = { stopPropagation: vi.fn() };

            spectator.triggerEventHandler(
                '[data-testid="base-type-checkbox-CONTENT"]',
                'mousedown',
                event
            );

            expect(event.stopPropagation).toHaveBeenCalled();
        });
    });

    describe('Indeterminate base-type checkbox', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('flags isBaseTypePartial when the base has narrowing content types', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            spectator.detectChanges();

            expect(spectator.component['isBaseTypePartial']('CONTENT')).toBe(true);
        });

        it('is not partial when the base type is selected alone', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.detectChanges();

            expect(spectator.component['isBaseTypePartial']('CONTENT')).toBe(false);
        });

        it('is not partial when the base type is not selected at all', () => {
            expect(spectator.component['isBaseTypePartial']('CONTENT')).toBe(false);
        });

        it('paints the box + icon with checked-state tokens via [pt] in partial state', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            spectator.detectChanges();

            const box = spectator.query(
                '[data-testid="base-type-checkbox-CONTENT"] .p-checkbox-box'
            ) as HTMLElement | null;
            const icon = spectator.query(
                '[data-testid="base-type-checkbox-CONTENT"] .p-checkbox-icon'
            ) as HTMLElement | null;

            expect(box?.style.background).toContain('--p-checkbox-checked-background');
            expect(box?.style.borderColor).toContain('--p-checkbox-checked-border-color');
            expect(icon?.style.color).toContain('--p-checkbox-icon-checked-color');
        });
    });

    describe('"All content types selected" banner', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('is hidden when focus is ALL_CONTENT', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.detectChanges();

            expect(spectator.component['$showAllBanner']()).toBe(false);
        });

        it('shows when the focused base type is selected with no narrowing', () => {
            spectator.component.$selectedBaseTypes.set(['FILEASSET']);
            triggerFocusChange('FILEASSET');

            expect(spectator.component['$showAllBanner']()).toBe(true);
        });

        it('hides when the focused base type has narrowing content types', () => {
            spectator.component.$selectedBaseTypes.set(['FILEASSET']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[2]]); // videoFile
            triggerFocusChange('FILEASSET');

            expect(spectator.component['$showAllBanner']()).toBe(false);
        });

        it('disappears when clicking the active checkbox (clears the base type)', () => {
            // Reaching "all" mode and then clicking the now-checked checkbox
            // clears the base type — banner goes away alongside it.
            spectator.component.$selectedBaseTypes.set(['FILEASSET']);
            triggerFocusChange('FILEASSET');
            expect(spectator.component['$showAllBanner']()).toBe(true);

            triggerBaseTypeToggle('FILEASSET');

            expect(spectator.component['$showAllBanner']()).toBe(false);
        });
    });

    describe('Filter input', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('debounces filter changes and calls the service with the latest value', () => {
            vi.clearAllMocks();
            triggerSearchInput('b');
            triggerSearchInput('bl');
            triggerSearchInput('blog');
            vi.advanceTimersByTime(600);

            const calls = contentTypeService.getContentTypesWithPagination.mock.calls;
            const last = calls[calls.length - 1]?.[0] as { filter?: string };
            expect(last?.filter).toBe('blog');
        });

        it('resets the filter when the popover hides', () => {
            patchState(spectator.component.$state, { contentTypeFilter: 'blog' });
            triggerPanelHide();
            expect(spectator.component.$state.contentTypeFilter()).toBe('');
        });

        it('handles fetch errors gracefully', () => {
            contentTypeService.getContentTypesWithPagination.mockReturnValue(
                throwError(() => new Error('boom'))
            );
            vi.clearAllMocks();
            triggerSearchInput('blog');
            vi.advanceTimersByTime(600);

            expect(spectator.component.$state.contentTypes()).toEqual([]);
            expect(spectator.component.$state.loading()).toBe(false);
        });
    });

    describe('Lazy load', () => {
        beforeEach(() => {
            spectator.detectChanges();
            openPopover();
        });

        it('loads the next page based on the last visible index', () => {
            patchState(spectator.component.$state, {
                contentTypes: CONTENT_TYPES.slice(0, 5),
                currentPage: 1,
                canLoadMore: true,
                loading: false
            });
            const next = [
                {
                    id: '8',
                    name: 'Extra',
                    variable: 'extra',
                    baseType: 'CONTENT',
                    system: false
                } as DotCMSContentType
            ];
            contentTypeService.getContentTypesWithPagination.mockReturnValue(
                of({
                    contentTypes: next,
                    pagination: { currentPage: 2, totalEntries: 6, totalPages: 2 } as never
                })
            );

            triggerLazyLoad({ first: 0, last: 10 });

            expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                expect.objectContaining({ page: 2, per_page: 10 })
            );
            expect(spectator.component.$state.contentTypes()).toHaveLength(6);
            expect(spectator.component.$state.currentPage()).toBe(2);
        });

        it('does not load when canLoadMore is false', () => {
            patchState(spectator.component.$state, { canLoadMore: false });
            vi.clearAllMocks();
            triggerLazyLoad({ first: 0, last: 40 });
            expect(contentTypeService.getContentTypesWithPagination).not.toHaveBeenCalled();
        });
    });

    describe('Chip integration', () => {
        beforeEach(() => spectator.detectChanges());

        it('renders the chip with the configured title', () => {
            const chip = spectator.query(byTestId('content-type-filter-chip'));
            expect(chip?.querySelector('[data-testid="chip-title"]')?.textContent?.trim()).toBe(
                'Content Types'
            );
        });

        it('toggles the popover when the chip is clicked', () => {
            const popoverDe = spectator.fixture.debugElement.query(By.directive(Popover));
            const popover = popoverDe.componentInstance as Popover;
            const toggleSpy = vi.spyOn(popover, 'toggle');

            const chipDe = spectator.fixture.debugElement.query(
                By.directive(DotChipFilterComponent)
            );
            spectator.triggerEventHandler(chipDe, 'clicked', new MouseEvent('click'));

            expect(toggleSpy).toHaveBeenCalled();
        });

        it('clears all selections and emits an empty selection when the chip emits removed', () => {
            spectator.component.$selectedBaseTypes.set(['CONTENT']);
            spectator.component.$selectedContentTypes.set([CONTENT_TYPES[0]]);
            spectator.detectChanges();

            triggerChipRemoved();

            expect(spectator.component.$selectedBaseTypes()).toEqual([]);
            expect(spectator.component.$selectedContentTypes()).toEqual([]);
            expect(lastSelection()).toEqual({ baseTypes: [], contentTypes: [] });
        });
    });

    describe('Listbox configuration', () => {
        it('configures the content-type listbox for multi-select with checkbox + lazy load', () => {
            spectator.detectChanges();
            openPopover();

            const right = rightListbox().componentInstance as Listbox;

            expect(right.multiple).toBe(true);
            expect(right.checkbox).toBe(true);
            expect(right.lazy).toBe(true);
            expect(right.virtualScroll).toBe(true);
        });
    });

    describe('allowedBaseTypes', () => {
        const restrictToAssets = () => {
            spectator.setInput('allowedBaseTypes', [
                DotCMSBaseTypesContentTypes.DOTASSET,
                DotCMSBaseTypesContentTypes.FILEASSET
            ]);
            spectator.detectChanges();
        };

        it('offers every base type by default (Content Drive behavior)', () => {
            spectator.detectChanges();

            expect(spectator.component.$state.baseTypes().map((b) => b.name)).toEqual([
                'CONTENT',
                'FILEASSET',
                'HTMLPAGE',
                'WIDGET'
            ]);
        });

        describe('server-side narrowing', () => {
            it('should leave the query unbounded when nothing is restricted', () => {
                spectator.detectChanges();

                expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                    expect.objectContaining({ type: undefined })
                );
            });

            it('should narrow the initial query to the allowed base types', () => {
                restrictToAssets();

                expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                    expect.objectContaining({ type: 'DOTASSET,FILEASSET' })
                );
            });

            it('should keep narrowing when the user searches with no base type focused', () => {
                restrictToAssets();
                openPopover();
                contentTypeService.getContentTypesWithPagination.mockClear();

                triggerSearchInput('logo');
                vi.advanceTimersByTime(600);

                expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                    expect.objectContaining({ type: 'DOTASSET,FILEASSET', filter: 'logo' })
                );
            });

            it('should send the focused base type instead of the whole allowed set', () => {
                restrictToAssets();
                openPopover();
                contentTypeService.getContentTypesWithPagination.mockClear();

                triggerFocusChange('FILEASSET');

                expect(contentTypeService.getContentTypesWithPagination).toHaveBeenCalledWith(
                    expect.objectContaining({ type: 'FILEASSET' })
                );
            });
        });

        it('narrows the left column to the allowed base types', () => {
            restrictToAssets();

            expect(spectator.component.$state.baseTypes().map((b) => b.name)).toEqual([
                'FILEASSET'
            ]);
        });

        it('keeps ALL_CONTENT at the head of the left column when restricted', () => {
            restrictToAssets();

            expect(spectator.component['$leftOptions']().map((o) => o.name)).toEqual([
                '__ALL_CONTENT__',
                'FILEASSET'
            ]);
        });

        it('drops content types outside the allowed base types from the right column', () => {
            restrictToAssets();

            expect(spectator.component.$state.contentTypes().map((ct) => ct.variable)).toEqual([
                'videoFile',
                'code'
            ]);
        });

        it('still excludes FORM and system content types when restricted', () => {
            spectator.setInput('allowedBaseTypes', [
                DotCMSBaseTypesContentTypes.CONTENT,
                DotCMSBaseTypesContentTypes.FORM
            ]);
            spectator.detectChanges();

            const visible = spectator.component.$state.contentTypes();

            expect(visible.map((ct) => ct.variable)).toEqual(['blog', 'banner']);
            expect(visible.every((ct) => !ct.system)).toBe(true);
        });
    });

    describe('closing the panel', () => {
        it('should reset the whole search state so a reopen is not stuck on the last result', () => {
            // Regression guard. Clearing only the term leaves `canLoadMore` false whenever the search
            // fitted in one page, and the lazy load the reopen fires is then dropped by the guard in
            // `onLazyLoad` — the panel reopened showing the previous narrow result with no way past it.
            patchState(spectator.component.$state, {
                contentTypeFilter: 'blog',
                currentPage: 3,
                canLoadMore: false
            });

            spectator.component['onPanelHide']();

            expect(spectator.component.$state.contentTypeFilter()).toBe('');
            expect(spectator.component.$state.currentPage()).toBe(1);
            // `canLoadMore` is deliberately not asserted here: the reset refetches, so it settles
            // from the response's pagination rather than staying at the optimistic `true` the reset
            // sets on its way out. What matters is that the stale `false` is gone — covered by the
            // reload assertion below, which is the state that guard would otherwise block.
        });

        it('should reload the unfiltered list, not just clear the flags', () => {
            // Flags alone do not recover the list: the reopen's lazy load computes the NEXT page and
            // appends to whatever `contentTypes` still holds, and it is rejected while
            // `page <= currentPage`. Without a refetch the panel returns showing the narrow result.
            patchState(spectator.component.$state, {
                contentTypes: [CONTENT_TYPES[0]],
                contentTypeFilter: 'blog',
                currentPage: 3,
                canLoadMore: false
            });

            spectator.component['onPanelHide']();

            expect(spectator.component.$state.contentTypes().length).toBeGreaterThan(1);
        });

        it('should keep the focused base type across sessions', () => {
            spectator.component.$focusedBaseType.set('CONTENT');

            spectator.component['onPanelHide']();

            expect(spectator.component.$focusedBaseType()).toBe('CONTENT');
        });
    });

    // A Content Drive site switch asks for this: the panel was opened for the old site (#38089, FR-007).
    it('closes its panel when the surface asks every filter overlay to close', () => {
        spectator.detectChanges();
        openPopover();
        expect(spectator.query(Popover)?.overlayVisible).toBe(true);

        closeOverlays.update((count) => count + 1);
        spectator.detectChanges();

        expect(spectator.query(Popover)?.overlayVisible).toBe(false);
    });
});
