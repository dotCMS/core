import { describe, expect, it } from 'vitest';

import {
    browsingParamsOf,
    hasAddressState,
    parseSortParam,
    readSavedParams,
    sortParamOf
} from './saved-state';

import { DEFAULT_SORT } from '../shared/constants';
import { DotContentDriveSavedParams, DotContentDriveSortOrder } from '../shared/models';

const SCREEN = 'content-drive';

/** Saved params with every param set. */
const SAVED: DotContentDriveSavedParams = {
    path: '/products/',
    filters: 'title:pricing;status:ARCHIVED',
    sort: 'title:asc',
    isTreeExpanded: 'false'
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

        it('should read a field that contains the separator, splitting at the last one', () => {
            expect(parseSortParam('us.when:modDate:desc')).toEqual({
                field: 'us.when:modDate',
                order: DotContentDriveSortOrder.DESC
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

    describe('browsingParamsOf (FR-007)', () => {
        it('should write each browsing param as the address carries it', () => {
            expect(
                browsingParamsOf({
                    path: '/products/',
                    filters: { title: 'pricing', status: ['ARCHIVED', 'PUBLISHED'] },
                    sort: { field: 'title', order: DotContentDriveSortOrder.ASC },
                    isTreeExpanded: false
                })
            ).toEqual({
                path: '/products/',
                filters: 'title:pricing;status:ARCHIVED,PUBLISHED',
                sort: 'title:asc',
                isTreeExpanded: 'false'
            });
        });

        it('should leave out no folder, no filters and the default sort', () => {
            expect(
                browsingParamsOf({
                    path: '',
                    filters: {},
                    sort: DEFAULT_SORT,
                    isTreeExpanded: true
                })
            ).toEqual({ path: null, filters: null, sort: null, isTreeExpanded: 'true' });
        });
    });

    describe('readSavedParams (FR-023)', () => {
        it("should read the screen's saved params", () => {
            expect(readSavedParams({ [SCREEN]: SAVED }, SCREEN)).toEqual(SAVED);
        });

        it("should not read another screen's saved params (FR-014)", () => {
            expect(readSavedParams({ c_blogs: SAVED }, SCREEN)).toEqual({});
        });

        it.each([
            ['text', 'garbage'],
            ['a list', [SAVED]],
            ['nothing', null]
        ])('should read nothing from a screen entry that is %s', (_case, entry) => {
            expect(readSavedParams({ [SCREEN]: entry }, SCREEN)).toEqual({});
        });

        it('should ignore alone a param that is not text', () => {
            expect(
                readSavedParams(
                    {
                        [SCREEN]: { ...SAVED, filters: { title: 'pricing' }, isTreeExpanded: false }
                    },
                    SCREEN
                )
            ).toEqual({ path: '/products/', sort: 'title:asc' });
        });

        it('should ignore a key that is not a browsing param', () => {
            expect(readSavedParams({ [SCREEN]: { ...SAVED, viewType: 'card' } }, SCREEN)).toEqual(
                SAVED
            );
        });
    });
});
