import { SpectatorService, createServiceFactory, mockProvider } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { describe, expect, vi } from 'vitest';

import { TestBed } from '@angular/core/testing';

import {
    DotContentTypeService,
    DotFieldService,
    DotHttpErrorManagerService,
    DotPropertiesService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentType,
    DotLanguage,
    FeaturedFlags
} from '@dotcms/dotcms-models';
import {
    createFakeContentlet,
    createFakeContentType,
    createFakeRelationshipField
} from '@dotcms/utils-testing';

import { RelationshipFieldService } from './relationship-field.service';
import { RELATED_PAGE_SIZE, RelationshipFieldStore } from './relationship-field.store';

import { DotEditContentService } from '../../../services/dot-edit-content.service';

describe('RelationshipFieldStore', () => {
    let spectator: SpectatorService<InstanceType<typeof RelationshipFieldStore>>;
    let store: InstanceType<typeof RelationshipFieldStore>;

    const mockData = [
        createFakeContentlet({
            inode: 'inode1',
            identifier: 'identifier1',
            id: '1'
        }),
        createFakeContentlet({
            inode: 'inode2',
            identifier: 'identifier2',
            id: '2'
        }),
        createFakeContentlet({
            inode: 'inode3',
            identifier: 'identifier3',
            id: '3'
        })
    ];

    const mockContentlet = createFakeContentlet({
        id: '123',
        inode: '123',
        variable: 'relationship_field'
    });

    const mockContentType = {
        id: 'test-content-type',
        name: 'Test Content Type',
        metadata: {
            [FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED]: true
        }
    };

    const createStoreService = createServiceFactory({
        service: RelationshipFieldStore,
        providers: [
            RelationshipFieldService,
            mockProvider(DotContentTypeService, {
                getContentType: vi.fn().mockReturnValue(of(mockContentType))
            }),
            mockProvider(DotFieldService),
            mockProvider(DotHttpErrorManagerService, {
                handle: vi.fn()
            }),
            mockProvider(DotEditContentService, {
                getContentById: vi.fn().mockReturnValue(of({}))
            }),
            // Provided only so the cases below can show the store never asks for flags.
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of({}))
            })
        ]
    });

    beforeEach(() => {
        spectator = createStoreService();
        store = spectator.inject(RelationshipFieldStore);
    });

    it('should be created', () => {
        expect(store).toBeTruthy();
    });

    // The field asks its host to open content and reads no flag to decide how (#38303, R8).
    describe('feature flags', () => {
        it('should fetch none', () => {
            expect(spectator.inject(DotPropertiesService).getFeatureFlags).not.toHaveBeenCalled();
        });

        it('should expose no flags slice', () => {
            expect('flags' in store).toBe(false);
        });
    });

    describe('Initial State', () => {
        it('should have correct initial state', () => {
            expect(store.data()).toEqual([]);
            expect(store.status()).toBe(ComponentStatus.INIT);
            expect(store.selectionMode()).toBeNull();
            expect(store.showingAll()).toBe(false);
        });
    });

    describe('State Management', () => {
        describe('initialize', () => {
            it('should set single selection mode for ONE_TO_ONE relationship', () => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: { cardinality: 2, isParentField: true, velocityVar: 'AllTypes' }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });

                expect(store.selectionMode()).toBe('single');
            });

            it('should set multiple selection mode for other relationship types', () => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: { cardinality: 0, isParentField: true, velocityVar: 'AllTypes' }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });

                expect(store.selectionMode()).toBe('multiple');
            });

            it('should initialize data from contentlet', () => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: { cardinality: 0, isParentField: true, velocityVar: 'AllTypes' }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });

                expect(store.data()).toBeDefined();
            });

            it('should load content type when initialized', () => {
                const dotContentTypeService = spectator.inject(DotContentTypeService);

                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 0,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });

                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });

                expect(dotContentTypeService.getContentType).toHaveBeenCalledWith(
                    'test-content-type'
                );
                expect(store.status()).toBe(ComponentStatus.LOADED);
                expect(store.contentType()).toEqual(mockContentType);
                expect(store.isNewEditorEnabled()).toBe(true);
            });
        });

        describe('setData', () => {
            it('should set data correctly', () => {
                store.setData(mockData);

                expect(store.data()).toEqual(mockData);
            });
        });

        describe('reorderData', () => {
            it('should apply the new order and mark the change as a user edit', () => {
                const items = Array.from({ length: 8 }, (_, i) =>
                    createFakeContentlet({
                        inode: `reorder-inode-${i + 1}`,
                        identifier: `reorder-identifier-${i + 1}`,
                        id: `${i + 1}`
                    })
                );
                store.setData(items);

                const reordered = [...items];
                [reordered[0], reordered[1]] = [reordered[1], reordered[0]];
                store.reorderData(reordered);

                expect(store.data()[0].inode).toBe('reorder-inode-2');
                expect(store.data()[1].inode).toBe('reorder-inode-1');
                expect(store.lastChangeSource()).toBe('user');
            });
        });

        describe('refreshItem', () => {
            it('should replace the matching item by identifier, keeping revealed rows revealed', () => {
                const eightItems = Array.from({ length: 8 }, (_, i) =>
                    createFakeContentlet({
                        inode: `refresh-inode-${i + 1}`,
                        identifier: `refresh-identifier-${i + 1}`,
                        id: `${i + 1}`
                    })
                );
                store.setData(eightItems);

                // The editor has revealed a second page of rows and is looking at one they just
                // edited elsewhere.
                store.toggleShowAll();
                expect(store.showingAll()).toBe(true);

                // A save mints a new inode; the identifier is what stays stable.
                store.refreshItem(
                    createFakeContentlet({
                        inode: 'inode-after-save',
                        identifier: 'refresh-identifier-7',
                        title: 'Edited elsewhere'
                    })
                );

                // Collapsing the revealed rows would lose the editor's place — this is why the
                // method exists instead of reusing setData.
                expect(store.showingAll()).toBe(true);
                expect(store.data()[6].inode).toBe('inode-after-save');
                expect(store.data()[6].title).toBe('Edited elsewhere');
                expect(store.data().length).toBe(8);
            });

            it('should mark the change as a load so it never dirties the form', () => {
                store.setData(mockData);
                expect(store.lastChangeSource()).toBe('user');

                store.refreshItem(
                    createFakeContentlet({ inode: 'new-inode', identifier: 'identifier1' })
                );

                // The relationship itself did not change — only the version of one entry.
                expect(store.lastChangeSource()).toBe('load');
            });

            it('should be a no-op when the identifier is not in the list', () => {
                store.setData(mockData);
                const before = store.data();

                store.refreshItem(
                    createFakeContentlet({ inode: 'x', identifier: 'not-related-here' })
                );

                expect(store.data()).toBe(before);
            });
        });

        describe('deleteItem', () => {
            it('should delete item by inode', () => {
                store.setData(mockData);
                store.deleteItem('inode1');

                expect(store.data().length).toBe(2);
                expect(store.data().find((item) => item.inode === 'inode1')).toBeUndefined();
            });
        });
    });

    // #38884: the field is loading only while it has stored related items to show.
    describe('isLoading', () => {
        const field = createFakeRelationshipField({
            variable: 'relationship_field',
            relationships: { cardinality: 0, isParentField: true, velocityVar: 'AllTypes' }
        });
        const withStoredItems = createFakeContentlet({
            inode: 'parent',
            relationship_field: mockData
        });

        it('should be loading while the stored related items are being prepared', () => {
            const contentType$ = new Subject<DotCMSContentType>();
            spectator
                .inject(DotContentTypeService)
                .getContentType.mockReturnValueOnce(contentType$.asObservable());

            store.initialize({ field, contentlet: withStoredItems });

            expect(store.isLoading()).toBe(true);
            expect(store.status()).toBe(ComponentStatus.LOADING);

            contentType$.next(createFakeContentType(mockContentType));

            expect(store.isLoading()).toBe(false);
            expect(store.status()).toBe(ComponentStatus.LOADED);
            expect(store.data()).toEqual(mockData);
        });

        it('should stop loading when the request fails, so the field is never stuck disabled', () => {
            spectator
                .inject(DotContentTypeService)
                .getContentType.mockReturnValueOnce(throwError(() => new Error('boom')));

            store.initialize({ field, contentlet: withStoredItems });

            expect(store.isLoading()).toBe(false);
            expect(store.status()).toBe(ComponentStatus.ERROR);
        });

        it('should keep the loaded items, without loading, while a later re-init refreshes them', () => {
            store.initialize({ field, contentlet: withStoredItems });
            expect(store.status()).toBe(ComponentStatus.LOADED);

            const contentType$ = new Subject<DotCMSContentType>();
            spectator
                .inject(DotContentTypeService)
                .getContentType.mockReturnValueOnce(contentType$.asObservable());

            store.initialize({
                field,
                contentlet: {
                    ...withStoredItems,
                    inode: 'saved',
                    relationship_field: [mockData[0]]
                }
            });

            expect(store.isLoading()).toBe(false);
            expect(store.data()).toEqual(mockData);

            contentType$.next(createFakeContentType(mockContentType));

            expect(store.data()).toEqual([mockData[0]]);
            expect(store.lastChangeSource()).toBe('load');
        });

        it('should not load for new content, which has no related items yet', () => {
            spectator
                .inject(DotContentTypeService)
                .getContentType.mockReturnValueOnce(new Subject<DotCMSContentType>());

            store.initialize({ field, contentlet: createFakeContentlet({ inode: 'new' }) });

            expect(store.isLoading()).toBe(false);
        });
    });

    describe('Computed Properties', () => {
        describe('isDisabledCreateNewContent', () => {
            beforeEach(() => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 2,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });
            });

            it('should disable for single mode with one item', () => {
                store.setData([mockData[0]]);

                expect(store.isDisabledCreateNewContent()).toBe(true);
            });

            it('should not disable for single mode with no items', () => {
                store.setData([]);

                expect(store.isDisabledCreateNewContent()).toBe(false);
            });

            it('should not disable for multiple mode regardless of items', () => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 0,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });
                store.setData(mockData);

                expect(store.isDisabledCreateNewContent()).toBe(false);
            });
        });

        describe('showThumbnail', () => {
            it('should return false when no items have title images', () => {
                store.setData([
                    createFakeContentlet({ inode: '1', hasTitleImage: false }),
                    createFakeContentlet({ inode: '2', hasTitleImage: false })
                ]);

                expect(store.showThumbnail()).toBe(false);
            });

            it('should return true when at least one item has a title image', () => {
                store.setData([
                    createFakeContentlet({ inode: '1', hasTitleImage: false }),
                    createFakeContentlet({ inode: '2', hasTitleImage: true })
                ]);

                expect(store.showThumbnail()).toBe(true);
            });

            it('should return false when data is empty', () => {
                expect(store.showThumbnail()).toBe(false);
            });

            it('should return true when hasTitleImage is string "true"', () => {
                store.setData([
                    createFakeContentlet({
                        inode: '1',
                        hasTitleImage: 'true' as unknown as boolean
                    })
                ]);

                expect(store.showThumbnail()).toBe(true);
            });

            it('should return false when hasTitleImage is string "false"', () => {
                store.setData([
                    createFakeContentlet({
                        inode: '1',
                        hasTitleImage: 'false' as unknown as boolean
                    })
                ]);

                expect(store.showThumbnail()).toBe(false);
            });
        });

        describe('formattedRelationship', () => {
            it('should format relationship IDs correctly', () => {
                store.setData(mockData);

                expect(store.formattedRelationship()).toBe('identifier1,identifier2,identifier3');
            });

            it('should handle empty data', () => {
                expect(store.formattedRelationship()).toBe('');
            });

            it('should handle single item', () => {
                store.setData([mockData[0]]);

                expect(store.formattedRelationship()).toBe('identifier1');
            });

            it('should handle data with different identifiers', () => {
                const customData = [
                    createFakeContentlet({ identifier: 'abc123', id: 'abc123' }),
                    createFakeContentlet({ identifier: 'def456', id: 'def456' })
                ];
                store.setData(customData);

                expect(store.formattedRelationship()).toBe('abc123,def456');
            });

            it('should handle data with special characters in identifiers', () => {
                const specialData = [
                    createFakeContentlet({ identifier: 'test-123', id: 'test-123' }),
                    createFakeContentlet({ identifier: 'test_456', id: 'test_456' })
                ];
                store.setData(specialData);

                expect(store.formattedRelationship()).toBe('test-123,test_456');
            });
        });
    });

    describe('Edge Cases', () => {
        describe('data manipulation', () => {
            it('should handle deletion of non-existent item gracefully', () => {
                store.setData(mockData);
                const initialLength = store.data().length;

                store.deleteItem('non-existent-inode');

                expect(store.data().length).toBe(initialLength);
            });

            it('should handle multiple deletions correctly', () => {
                store.setData(mockData);

                store.deleteItem('inode1');
                store.deleteItem('inode2');

                expect(store.data().length).toBe(1);
                expect(store.data()[0].inode).toBe('inode3');
            });
        });

        describe('locale resolution (targetLanguageId)', () => {
            const mockLanguage: DotLanguage = {
                id: 42,
                language: 'Spanish',
                languageCode: 'es',
                isoCode: 'es-ES'
            };

            let dotEditContentService: InstanceType<typeof DotEditContentService>;
            let relationshipFieldService: RelationshipFieldService;
            let mockField: ReturnType<typeof createFakeRelationshipField>;

            beforeEach(() => {
                dotEditContentService = spectator.inject(DotEditContentService);
                relationshipFieldService = spectator.inject(RelationshipFieldService);
                mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 0,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });
            });

            it('should skip locale resolution when targetLanguageId is not provided', () => {
                const items = [createFakeContentlet({ inode: 'inode1', identifier: 'id1' })];
                store.setData(items);

                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({ field: mockField, contentlet: null });

                expect(dotEditContentService.getContentById).not.toHaveBeenCalled();
            });

            it('should skip locale resolution when dataToProcess is empty', () => {
                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({
                    field: mockField,
                    contentlet: null,
                    targetLanguageId: 42,
                    targetLanguage: mockLanguage
                });

                expect(dotEditContentService.getContentById).not.toHaveBeenCalled();
            });

            it('should call getContentById for each item when targetLanguageId is provided', () => {
                const items = [
                    createFakeContentlet({ inode: 'inode1', identifier: 'id1' }),
                    createFakeContentlet({ inode: 'inode2', identifier: 'id2' })
                ];
                store.setData(items);

                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({
                    field: mockField,
                    contentlet: null,
                    targetLanguageId: 42,
                    targetLanguage: mockLanguage
                });

                expect(dotEditContentService.getContentById).toHaveBeenCalledWith({
                    id: 'id1',
                    languageId: 42
                });
                expect(dotEditContentService.getContentById).toHaveBeenCalledWith({
                    id: 'id2',
                    languageId: 42
                });
            });

            it('should patch language to the full DotLanguage object on each resolved item', () => {
                const items = [createFakeContentlet({ inode: 'inode1', identifier: 'id1' })];
                store.setData(items);

                const fetched = createFakeContentlet({ inode: 'resolved', identifier: 'id1' });
                vi.spyOn(dotEditContentService, 'getContentById').mockReturnValue(of(fetched));
                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({
                    field: mockField,
                    contentlet: null,
                    targetLanguageId: 42,
                    targetLanguage: mockLanguage
                });

                expect((store.data()[0] as { language: DotLanguage }).language).toEqual(
                    mockLanguage
                );
            });

            it('should fall back to the original item when getContentById fails', () => {
                const original = createFakeContentlet({ inode: 'inode1', identifier: 'id1' });
                store.setData([original]);

                vi.spyOn(dotEditContentService, 'getContentById').mockReturnValue(
                    throwError(() => new Error('Not found'))
                );
                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({
                    field: mockField,
                    contentlet: null,
                    targetLanguageId: 42,
                    targetLanguage: mockLanguage
                });

                expect(store.data()[0].inode).toBe('inode1');
            });

            it('should use existingData (captured before reset) when contentlet is null', () => {
                const existingItems = [
                    createFakeContentlet({ inode: 'existing1', identifier: 'exist-id' })
                ];
                store.setData(existingItems);

                vi.spyOn(relationshipFieldService, 'prepareField').mockReturnValue(
                    of({
                        data: [],
                        contentType: mockContentType,
                        columns: [],
                        selectionMode: 'multiple',
                        isNewEditorEnabled: false
                    } as never)
                );

                store.initialize({
                    field: mockField,
                    contentlet: null,
                    targetLanguageId: 42,
                    targetLanguage: mockLanguage
                });

                expect(dotEditContentService.getContentById).toHaveBeenCalledWith({
                    id: 'exist-id',
                    languageId: 42
                });
            });
        });

        describe('initialization edge cases', () => {
            it('should handle initialization with empty contentlet', () => {
                const emptyContentlet = createFakeContentlet({
                    id: 'empty',
                    inode: 'empty',
                    variable: 'relationship_field'
                });
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 0,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });
                store.initialize({
                    field: mockField,
                    contentlet: emptyContentlet
                });

                expect(store.data()).toBeDefined();
                expect(store.data().length).toBe(0);
            });

            it('should handle extreme cardinality values', () => {
                const mockField = createFakeRelationshipField({
                    variable: 'relationship_field',
                    relationships: {
                        cardinality: 9999,
                        isParentField: true,
                        velocityVar: 'test-content-type'
                    }
                });
                store.initialize({
                    field: mockField,
                    contentlet: mockContentlet
                });

                expect(store.status()).toBe(ComponentStatus.ERROR);
            });
        });
    });

    describe('Show all / Show less (US4)', () => {
        const many = (n: number) =>
            Array.from({ length: n }, (_, i) =>
                createFakeContentlet({
                    inode: `inode${i}`,
                    identifier: `identifier${i}`,
                    id: `${i}`
                })
            );

        it('starts by rendering the first page and no more', () => {
            store.setData(many(95));

            expect(store.showingAll()).toBe(false);
            expect(store.$visibleItems()).toHaveLength(RELATED_PAGE_SIZE);
        });

        it('offers no toggle for a list that already fits', () => {
            store.setData(many(12));

            expect(store.$visibleItems()).toHaveLength(12);
            expect(store.$canToggleAll()).toBe(false);
        });

        it('offers the toggle once the list outgrows one page', () => {
            store.setData(many(RELATED_PAGE_SIZE + 1));

            expect(store.$canToggleAll()).toBe(true);
        });

        /**
         * One step each way, not an incremental reveal: the control shows everything, then returns
         * to the first page. There is no intermediate amount.
         */
        it('shows everything in one step and collapses back to the first page', () => {
            store.setData(many(95));

            store.toggleShowAll();
            expect(store.$visibleItems()).toHaveLength(95);

            store.toggleShowAll();
            expect(store.$visibleItems()).toHaveLength(RELATED_PAGE_SIZE);
        });

        /**
         * FR-023. The bug `DotKeyValueComponent` hit and documented: with the count derived from
         * the data, a single removal after revealing rows snapped the table back to 40.
         */
        it('stays expanded when an item is removed', () => {
            store.setData(many(95));
            store.toggleShowAll();
            store.deleteItem('inode0');

            expect(store.showingAll()).toBe(true);
            expect(store.$visibleItems()).toHaveLength(94);
        });

        it('stays expanded when the list is reordered', () => {
            store.setData(many(95));
            store.toggleShowAll();
            store.reorderData(many(95).reverse());

            expect(store.showingAll()).toBe(true);
        });

        /**
         * FR-022. Withholding is a rendering limit, never a change to the value: everything the
         * field holds is emitted regardless of how much of it is on screen.
         */
        it('emits every item, including the withheld ones', () => {
            store.setData(many(95));

            expect(store.data()).toHaveLength(95);
            expect(store.formattedRelationship().split(',')).toHaveLength(95);
        });

        it('does not lose withheld items when a visible row is removed', () => {
            store.setData(many(95));
            store.deleteItem('inode0');

            expect(store.data()).toHaveLength(94);
        });

        /**
         * The acceptance criterion itself: "drag-reordering works across **all** related items (not
         * just a single page)".
         *
         * Reported in review as the gap — the case below proves the negative (a drag inside the
         * visible slice leaves the withheld rows alone) and nothing proved the positive. It works
         * because the rendered rows are always a prefix of `data`, so the indices the table reports
         * need no translation; that is precisely the kind of invariant worth pinning, because the
         * day the list stops being a prefix this fails instead of silently reordering the wrong row.
         */
        it('moves a withheld item to the front of the list', () => {
            const items = many(95);
            store.setData(items);

            // Item 90 is well past the 40 rendered, so it can only be dragged once expanded.
            store.toggleShowAll();

            const withheld = items[90];
            const reordered = [withheld, ...items.filter((i) => i.inode !== withheld.inode)];
            store.reorderData(reordered);

            expect(store.data()[0].inode).toBe(withheld.inode);
            expect(store.data()).toHaveLength(95);
            expect(store.$visibleItems()[0].inode).toBe(withheld.inode);
        });

        /**
         * `setData` is the picker's close path, and the one most likely to produce a "the table
         * snapped back to 40 rows" report. It leaves `showingAll` alone for the same reason
         * `deleteItem` and `reorderData` do.
         */
        it('keeps revealed rows revealed when the picker writes a new set', () => {
            store.setData(many(95));
            store.toggleShowAll();

            store.setData(many(95));

            expect(store.showingAll()).toBe(true);
        });

        it('does not reorder withheld items as a side effect of a drag', () => {
            const items = many(95);
            store.setData(items);
            const reordered = [items[1], items[0], ...items.slice(2)];
            store.reorderData(reordered);

            expect(
                store
                    .data()
                    .map((i) => i.inode)
                    .slice(2)
            ).toEqual(items.slice(2).map((i) => i.inode));
        });
    });

    /**
     * US4 / T060 — the regression guard.
     *
     * Passes today and must never stop passing. A programmatic load that marks the form dirty makes
     * the unsaved-changes guard fire on content the editor never touched, and this state lives
     * right beside the paging state being deleted.
     */
    describe('lastChangeSource is untouched by the paging removal (US4)', () => {
        it('stays "user" for an explicit edit', () => {
            store.setData([createFakeContentlet({ inode: 'a', identifier: 'a' })]);
            expect(store.lastChangeSource()).toBe('user');
        });

        it('stays "user" for a removal and for a reorder', () => {
            store.setData([
                createFakeContentlet({ inode: 'a', identifier: 'a' }),
                createFakeContentlet({ inode: 'b', identifier: 'b' })
            ]);
            store.deleteItem('a');
            expect(store.lastChangeSource()).toBe('user');

            store.reorderData([createFakeContentlet({ inode: 'b', identifier: 'b' })]);
            expect(store.lastChangeSource()).toBe('user');
        });
    });
});

describe('RelationshipFieldStore - Instance Isolation', () => {
    afterEach(() => TestBed.resetTestingModule());

    const mockContentType = {
        id: 'test-content-type',
        name: 'Test Content Type',
        metadata: {
            [FeaturedFlags.FEATURE_FLAG_CONTENT_EDITOR2_ENABLED]: true
        }
    };

    const storeProviders = [
        RelationshipFieldStore,
        RelationshipFieldService,
        mockProvider(DotContentTypeService, {
            getContentType: vi.fn().mockReturnValue(of(mockContentType))
        }),
        mockProvider(DotFieldService),
        mockProvider(DotHttpErrorManagerService, {
            handle: vi.fn()
        }),
        mockProvider(DotEditContentService, {
            getContentById: vi.fn().mockReturnValue(of({}))
        })
    ];

    /**
     * These tests use TestBed directly because Spectator's createServiceFactory
     * shares the same TestBed context — calling it twice returns the same singleton.
     * TestBed.resetTestingModule() is needed to create truly independent injectors.
     */

    it('should create independent instances that do not share state', () => {
        const injector1 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store1 = injector1.inject(RelationshipFieldStore);

        TestBed.resetTestingModule();

        const injector2 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store2 = injector2.inject(RelationshipFieldStore);

        expect(store1).not.toBe(store2);

        const dataA = [
            createFakeContentlet({ inode: 'a1', identifier: 'id-a1', id: 'a1' }),
            createFakeContentlet({ inode: 'a2', identifier: 'id-a2', id: 'a2' })
        ];
        const dataB = [createFakeContentlet({ inode: 'b1', identifier: 'id-b1', id: 'b1' })];

        store1.setData(dataA);
        store2.setData(dataB);

        expect(store1.data().length).toBe(2);
        expect(store2.data().length).toBe(1);
        expect(store1.formattedRelationship()).toBe('id-a1,id-a2');
        expect(store2.formattedRelationship()).toBe('id-b1');
    });

    it('should not reset one instance when another initializes', () => {
        const injector1 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store1 = injector1.inject(RelationshipFieldStore);

        TestBed.resetTestingModule();

        const injector2 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store2 = injector2.inject(RelationshipFieldStore);

        const data = [createFakeContentlet({ inode: 'x1', identifier: 'id-x1', id: 'x1' })];
        store1.setData(data);

        const mockField = createFakeRelationshipField({
            variable: 'other_field',
            relationships: { cardinality: 0, isParentField: true, velocityVar: 'test-content-type' }
        });
        const mockContentlet = createFakeContentlet({ id: '999', inode: '999' });

        store2.initialize({ field: mockField, contentlet: mockContentlet });

        expect(store1.data().length).toBe(1);
        expect(store1.formattedRelationship()).toBe('id-x1');
    });

    it('should not affect other instance when deleting items', () => {
        const injector1 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store1 = injector1.inject(RelationshipFieldStore);

        TestBed.resetTestingModule();

        const injector2 = TestBed.configureTestingModule({ providers: [...storeProviders] });
        const store2 = injector2.inject(RelationshipFieldStore);

        const sharedItem = createFakeContentlet({
            inode: 'shared-inode',
            identifier: 'shared-id',
            id: 'shared'
        });

        store1.setData([sharedItem]);
        store2.setData([sharedItem]);

        store1.deleteItem('shared-inode');

        expect(store1.data().length).toBe(0);
        expect(store2.data().length).toBe(1);
    });

    /**
     * US4 — the related list drops paging and reveals rows in pages of 40 instead.
     *
     * Mirrors `DotKeyValueComponent`, whose comments already record the trap: deriving the visible
     * count from the data collapses the table to the first page on every edit.
     */
});
