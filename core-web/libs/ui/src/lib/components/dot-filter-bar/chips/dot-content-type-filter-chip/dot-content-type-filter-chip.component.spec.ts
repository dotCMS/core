import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotContentTypeService, DotMessageService } from '@dotcms/data-access';
import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentType,
    DotPagination
} from '@dotcms/dotcms-models';
import { createFakeContentType, MockDotMessageService } from '@dotcms/utils-testing';

import { DotContentTypeFilterChipComponent } from './dot-content-type-filter-chip.component';

import { DotContentTypeFilterComponent } from '../../../dot-content-type-filter/dot-content-type-filter.component';
import { DOT_FILTER_FACADE, DotFilterFacade } from '../../filter-facade.token';

describe('DotContentTypeFilterChipComponent', () => {
    let spectator: Spectator<DotContentTypeFilterChipComponent>;

    const stored = signal<Record<string, string | string[]>>({});
    const patchFilters = vi.fn();
    const removeFilter = vi.fn();

    const facade: DotFilterFacade = {
        getFilterValue: vi.fn((key: string) => stored()[key]),
        patchFilters,
        removeFilter,
        clearFilters: vi.fn(),
        $hasNonDefaultFilters: signal(false)
    };

    const createComponent = createComponentFactory({
        component: DotContentTypeFilterChipComponent,
        providers: [
            { provide: DOT_FILTER_FACADE, useValue: facade },
            mockProvider(DotContentTypeService, {
                getAllContentTypes: vi.fn().mockReturnValue(of([])),
                // A server that has every type it is asked to ensure. The selector asks about the
                // stored types and reports the ones the server lacks, and these tests trigger
                // that report themselves.
                getContentTypesWithPagination: vi.fn(({ ensure }: { ensure?: string }) =>
                    of({
                        contentTypes: (ensure?.split(',') ?? []).map((variable) =>
                            createFakeContentType({
                                variable,
                                name: variable,
                                baseType: 'CONTENT',
                                system: false
                            })
                        ),
                        pagination: {}
                    })
                )
            }),
            { provide: DotMessageService, useValue: new MockDotMessageService({}) }
        ]
    });

    const inner = () => spectator.query(DotContentTypeFilterComponent);

    beforeEach(() => {
        stored.set({});
        spectator = createComponent();
        spectator.detectChanges();
    });

    afterEach(() => vi.clearAllMocks());

    it('should identify itself for the canonical order check', () => {
        expect(spectator.element.getAttribute('data-filter-chip')).toBe('contentType');
    });

    it('should bind the stored selection into the presentational filter', () => {
        stored.set({ baseType: [DotCMSBaseTypesContentTypes.DOTASSET], contentType: ['Blog'] });
        spectator.detectChanges();

        expect(inner()?.$baseTypes()).toEqual([DotCMSBaseTypesContentTypes.DOTASSET]);
        expect(inner()?.$contentTypes()).toEqual(['Blog']);
    });

    it('should pass the caller restriction through as a bound, not as a selection', () => {
        // `allowedBaseTypes` is what the surface may ever OFFER; the selection is what is picked.
        // Conflating them is what once let a File field list Pages.
        spectator.setInput('allowedBaseTypes', [DotCMSBaseTypesContentTypes.FILEASSET]);
        spectator.detectChanges();

        expect(inner()?.$allowedBaseTypes()).toEqual([DotCMSBaseTypesContentTypes.FILEASSET]);
    });

    it('should pass the caller labels for base types through to the presentational filter', () => {
        // Content Drive calls the dotAsset base type "Asset"; the AssetPicker keeps "DotAsset".
        spectator.setInput('baseTypeLabels', { DOTASSET: 'content-drive.base-type.dotasset' });
        spectator.detectChanges();

        expect(inner()?.$baseTypeLabels()).toEqual({
            DOTASSET: 'content-drive.base-type.dotasset'
        });
    });

    it('should survive a single stored string rather than an array', () => {
        // `DotFilterValue` is `string | string[]`, and Content Drive's own status filter documents
        // that a bare string is what a URL decoder produces when it loses the array shape. A cast
        // would let that reach the presentational filter as a non-array.
        stored.set({
            baseType: 'DOTASSET' as unknown as string[],
            contentType: 'Blog' as unknown as string[]
        });
        spectator.detectChanges();

        expect(inner()?.$baseTypes()).toEqual(['DOTASSET']);
        expect(inner()?.$contentTypes()).toEqual(['Blog']);
    });

    it('should write a selection through the facade', () => {
        spectator.triggerEventHandler(DotContentTypeFilterComponent, 'selectionChange', {
            baseTypes: [DotCMSBaseTypesContentTypes.DOTASSET],
            contentTypes: ['Blog']
        });

        expect(patchFilters).toHaveBeenCalledWith({
            baseType: [DotCMSBaseTypesContentTypes.DOTASSET]
        });
        expect(patchFilters).toHaveBeenCalledWith({ contentType: ['Blog'] });
    });

    it('should remove a key rather than write an empty selection', () => {
        // An empty array and an absent key mean different things downstream, and only the absent
        // one leaves the request byte-identical to never having filtered.
        spectator.triggerEventHandler(DotContentTypeFilterComponent, 'selectionChange', {
            baseTypes: [],
            contentTypes: []
        });

        expect(removeFilter).toHaveBeenCalledWith('baseType');
        expect(removeFilter).toHaveBeenCalledWith('contentType');
        expect(patchFilters).not.toHaveBeenCalled();
    });

    // The selector reports the content types the server does not have (#38089, FR-008c). They are
    // taken out of what the surface holds now, which may have changed since the selector asked.
    describe('content types the server does not have', () => {
        it('should remove them from the stored selection and leave the base types alone', () => {
            stored.set({ contentType: ['Blog', 'Gone'] });

            spectator.triggerEventHandler(DotContentTypeFilterComponent, 'contentTypesMissing', [
                'Gone'
            ]);

            expect(patchFilters).toHaveBeenCalledTimes(1);
            expect(patchFilters).toHaveBeenCalledWith({ contentType: ['Blog'] });
            expect(removeFilter).not.toHaveBeenCalled();
        });

        it('should remove the key when none is left', () => {
            stored.set({ contentType: ['Gone'] });

            spectator.triggerEventHandler(DotContentTypeFilterComponent, 'contentTypesMissing', [
                'Gone'
            ]);

            expect(removeFilter).toHaveBeenCalledTimes(1);
            expect(removeFilter).toHaveBeenCalledWith('contentType');
            expect(patchFilters).not.toHaveBeenCalled();
        });

        it('should write nothing when the stored selection no longer names them', () => {
            stored.set({ contentType: ['News'] });

            spectator.triggerEventHandler(DotContentTypeFilterComponent, 'contentTypesMissing', [
                'Gone'
            ]);

            expect(patchFilters).not.toHaveBeenCalled();
            expect(removeFilter).not.toHaveBeenCalled();
        });

        // Back then Forward: the selector asked about the older address, and the surface holds the
        // newer one before the answer arrives and before the selector's inputs catch up. The
        // answer must not put the older types back (#38089, FR-008c).
        it('should keep a selection the surface changed to while the selector was loading', () => {
            const page$ = new Subject<{
                contentTypes: DotCMSContentType[];
                pagination: DotPagination;
            }>();
            spectator
                .inject(DotContentTypeService)
                .getContentTypesWithPagination.mockReturnValueOnce(page$);
            stored.set({ contentType: ['Destination', 'Gone'] });
            spectator = createComponent();
            spectator.detectChanges();

            stored.set({ contentType: ['Activity'] });
            page$.next({
                contentTypes: [
                    { variable: 'Destination', baseType: 'CONTENT' } as DotCMSContentType
                ],
                pagination: { currentPage: 1, perPage: 40, totalEntries: 1 }
            });

            expect(patchFilters).not.toHaveBeenCalled();
            expect(removeFilter).not.toHaveBeenCalled();
        });
    });
});
