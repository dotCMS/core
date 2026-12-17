import { describe, expect, it } from 'vitest';

import { DOT_DRIVE_UNREADABLE_SAVED_STATES } from '@dotcms/data-access';

import {
    hasAddressState,
    parseSortParam,
    readSavedState,
    sortParamOf,
    toSavedState
} from './saved-state';

import {
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED,
    SHARED_ASSETS_DISABLED_VALUE,
    SHARED_ASSETS_ENABLED_VALUE
} from '../shared/constants';
import {
    DOT_CONTENT_DRIVE_DROPPED_KIND,
    DotContentDriveSavedState,
    DotContentDriveSortOrder
} from '../shared/models';

const SCREEN = 'content-drive';

/** A state with every field set to something other than its default. */
const FULL_STATE: DotContentDriveSavedState = {
    filters: {
        title: 'pricing',
        searchScope: 'TITLE',
        contentType: ['blog', 'news'],
        languageId: ['2'],
        status: ['ARCHIVED'],
        'us.author': 'jane'
    },
    path: '/products/',
    sort: { field: 'title', order: DotContentDriveSortOrder.ASC },
    isTreeExpanded: false
};

describe('saved state (#38092)', () => {
    describe('hasAddressState (Terms: address with state)', () => {
        it.each([
            ['a folder', { path: '/a/folder/' }],
            ['filters that decode to a filter', { filters: 'contentType:blog' }],
            ['only the seeded default language', { filters: 'languageId:1' }]
        ])('should count an address with %s', (_case, params) => {
            expect(hasAddressState(params)).toBe(true);
        });

        it.each([
            ['nothing', {}],
            ['filters that decode to nothing', { filters: 'status:BOGUS' }],
            ['only a view', { viewType: 'card' }],
            ['only a tree toggle', { isTreeExpanded: 'false' }],
            ['only a sort', { sort: 'title:asc' }],
            ['only an edit panel', { editContent: 'abc' }],
            ['an empty folder', { path: '' }]
        ])('should not count an address with %s', (_case, params) => {
            expect(hasAddressState(params)).toBe(false);
        });
    });

    describe('parseSortParam (FR-009)', () => {
        it('should read a field and a known order', () => {
            expect(parseSortParam('title:asc')).toEqual({
                field: 'title',
                order: DotContentDriveSortOrder.ASC
            });
        });

        it("should accept a content type's own list field", () => {
            expect(parseSortParam('releaseDate:desc')).toEqual({
                field: 'releaseDate',
                order: DotContentDriveSortOrder.DESC
            });
        });

        it.each([
            undefined,
            null,
            '',
            'title',
            ':asc',
            'title:',
            'title:sideways',
            ['title:asc'],
            3
        ])('should not accept %j', (value) => {
            expect(parseSortParam(value)).toBeNull();
        });
    });

    describe('sortParamOf (FR-009)', () => {
        it('should leave the default sort out of the address', () => {
            expect(sortParamOf(DEFAULT_SORT)).toBeNull();
        });

        it('should write any other sort as field and order', () => {
            expect(sortParamOf({ field: 'title', order: DotContentDriveSortOrder.ASC })).toBe(
                'title:asc'
            );
        });

        it('should write the default field in the other order', () => {
            expect(sortParamOf({ field: 'modDate', order: DotContentDriveSortOrder.ASC })).toBe(
                'modDate:asc'
            );
        });
    });

    describe('readSavedState (FR-025, FR-025a)', () => {
        it('should restore every field of a readable state', () => {
            expect(readSavedState({ [SCREEN]: FULL_STATE }, SCREEN)).toEqual({
                state: FULL_STATE,
                unreadable: false,
                dropped: []
            });
        });

        it('should read nothing saved when this screen has no state', () => {
            expect(readSavedState({ c_blogs: FULL_STATE }, SCREEN)).toEqual({
                state: null,
                unreadable: false,
                dropped: []
            });
        });

        it('should report the states as unreadable when they were not an object of states', () => {
            expect(readSavedState(DOT_DRIVE_UNREADABLE_SAVED_STATES, SCREEN)).toEqual({
                state: null,
                unreadable: true,
                dropped: []
            });
        });

        it.each(['a state', ['a', 'state'], null, 7])(
            "should report this screen's state %j as unreadable",
            (value) => {
                expect(readSavedState({ [SCREEN]: value }, SCREEN)).toEqual({
                    state: null,
                    unreadable: true,
                    dropped: []
                });
            }
        );

        it("should restore this screen's state when another screen's is unreadable", () => {
            expect(
                readSavedState({ [SCREEN]: FULL_STATE, c_blogs: 'broken' }, SCREEN).state
            ).toEqual(FULL_STATE);
        });

        it('should fill the fields a state does not hold with their defaults', () => {
            expect(readSavedState({ [SCREEN]: {} }, SCREEN).state).toEqual({
                filters: {},
                sort: DEFAULT_SORT,
                isTreeExpanded: DEFAULT_TREE_EXPANDED
            });
        });

        it('should drop a search term that is not text, and restore the rest', () => {
            const read = readSavedState(
                { [SCREEN]: { ...FULL_STATE, filters: { title: 42, contentType: ['blog'] } } },
                SCREEN
            );

            expect(read.state?.filters).toEqual({ contentType: ['blog'] });
            expect(read.state?.path).toBe('/products/');
            expect(read.dropped).toEqual([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.SEARCH_TERM }]);
        });

        it('should drop an unknown filter key and keep field filters', () => {
            const read = readSavedState(
                { [SCREEN]: { filters: { colour: 'red', 'us.author': 'jane' } } },
                SCREEN
            );

            expect(read.state?.filters).toEqual({ 'us.author': 'jane' });
            expect(read.dropped).toEqual([
                { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTER, value: 'colour' }
            ]);
        });

        it('should drop only the value of a list that is not text', () => {
            const read = readSavedState(
                { [SCREEN]: { filters: { contentType: ['blog', 3] } } },
                SCREEN
            );

            expect(read.state?.filters).toEqual({ contentType: ['blog'] });
            expect(read.dropped).toEqual([
                { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.CONTENT_TYPE, value: '3' }
            ]);
        });

        it('should drop a value the address checks drop, keeping the filter its other values', () => {
            const read = readSavedState(
                { [SCREEN]: { filters: { status: ['BOGUS', 'ARCHIVED'] } } },
                SCREEN
            );

            expect(read.state?.filters).toEqual({ status: ['ARCHIVED'] });
            expect(read.dropped).toEqual([
                { kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTER, value: 'status' }
            ]);
        });

        it('should drop the filters when they are not an object, and restore the rest', () => {
            const read = readSavedState({ [SCREEN]: { ...FULL_STATE, filters: 'blog' } }, SCREEN);

            expect(read.state).toEqual({ ...FULL_STATE, filters: {} });
            expect(read.dropped).toEqual([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FILTERS }]);
        });

        it('should drop a folder that is not text', () => {
            const read = readSavedState({ [SCREEN]: { ...FULL_STATE, path: 12 } }, SCREEN);

            expect(read.state?.path).toBeUndefined();
            expect(read.dropped).toEqual([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.FOLDER }]);
        });

        it.each(['title', 'languageId', 'contentType', 'modUser', 'modDate'])(
            'should restore a sort on the fixed column %s',
            (field) => {
                const sort = { field, order: DotContentDriveSortOrder.ASC };

                expect(readSavedState({ [SCREEN]: { sort } }, SCREEN).state?.sort).toEqual(sort);
            }
        );

        it.each([
            ['a field outside the fixed columns', { field: 'releaseDate', order: 'asc' }],
            ['an unknown order', { field: 'title', order: 'sideways' }],
            ['a value that is not a sort', 'title:asc']
        ])('should reset a sort on %s to the default and report it', (_case, sort) => {
            const read = readSavedState({ [SCREEN]: { sort } }, SCREEN);

            expect(read.state?.sort).toEqual(DEFAULT_SORT);
            expect(read.dropped).toEqual([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.SORT }]);
        });

        it('should reset a tree toggle that is not true or false and report it', () => {
            const read = readSavedState({ [SCREEN]: { isTreeExpanded: 'no' } }, SCREEN);

            expect(read.state?.isTreeExpanded).toBe(DEFAULT_TREE_EXPANDED);
            expect(read.dropped).toEqual([{ kind: DOT_CONTENT_DRIVE_DROPPED_KIND.TREE }]);
        });
    });

    describe('toSavedState (FR-011a, FR-025a)', () => {
        it('should save every field the Drive shows', () => {
            expect(toSavedState(FULL_STATE, 1)).toEqual(FULL_STATE);
        });

        it('should not save a language filter that is exactly the default language', () => {
            expect(
                toSavedState({ ...FULL_STATE, filters: { languageId: ['1'] } }, 1).filters
            ).toEqual({});
        });

        it('should save a language filter that holds more than the default language', () => {
            expect(
                toSavedState({ ...FULL_STATE, filters: { languageId: ['1', '2'] } }, 1).filters
            ).toEqual({ languageId: ['1', '2'] });
        });

        it('should save the language filter as it is when the default language is unknown', () => {
            expect(
                toSavedState({ ...FULL_STATE, filters: { languageId: ['1'] } }, undefined).filters
            ).toEqual({ languageId: ['1'] });
        });

        it('should not save the shared assets toggle at its default', () => {
            expect(
                toSavedState(
                    { ...FULL_STATE, filters: { sharedAssets: SHARED_ASSETS_ENABLED_VALUE } },
                    1
                ).filters
            ).toEqual({});
        });

        it('should save the shared assets toggle when it is off', () => {
            expect(
                toSavedState(
                    { ...FULL_STATE, filters: { sharedAssets: SHARED_ASSETS_DISABLED_VALUE } },
                    1
                ).filters
            ).toEqual({ sharedAssets: SHARED_ASSETS_DISABLED_VALUE });
        });

        it("should save the default sort in place of a sort on a content type's own field", () => {
            expect(
                toSavedState(
                    {
                        ...FULL_STATE,
                        sort: { field: 'releaseDate', order: DotContentDriveSortOrder.ASC }
                    },
                    1
                ).sort
            ).toEqual(DEFAULT_SORT);
        });

        it('should save no folder when the Drive shows all of the site', () => {
            expect(toSavedState({ ...FULL_STATE, path: undefined }, 1)).not.toHaveProperty('path');
        });
    });
});
