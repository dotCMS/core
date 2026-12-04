import { describe, expect, it } from 'vitest';

import { DEFAULT_PALETTE_SORT } from '@dotcms/dotcms-models';

import { preference } from './dot-storage.entries';
import { DOT_STORAGE, defineDotStorage } from './dot-storage.registry';

/**
 * The registry (spec FR-001, FR-016). Paths used here start with `spec.registry.` so they can't
 * collide with real entries, because `defineDotStorage` adds them to the shared index.
 */
describe('dot-storage registry', () => {
    describe('defineDotStorage', () => {
        it('gives each leaf its dotted path in the tree', () => {
            const tree = defineDotStorage({
                spec: {
                    registry: {
                        flag: preference(false),
                        nested: { deep: { leaf: preference('') } }
                    }
                }
            });

            expect(tree.spec.registry.flag.path).toBe('spec.registry.flag');
            expect(tree.spec.registry.nested.deep.leaf.path).toBe('spec.registry.nested.deep.leaf');
        });

        it('keeps each entry as it was declared, apart from its path', () => {
            const tree = defineDotStorage({
                spec: { registry: { versioned: preference(0, { scope: 'app', version: 4 }) } }
            });

            const entry = tree.spec.registry.versioned;

            expect(entry.kind).toBe('preference');
            expect(entry.defaultValue).toBe(0);
            expect(entry.scope).toBe('app');
            expect(entry.version).toBe(4);
        });
    });

    describe('DOT_STORAGE.uve.palette', () => {
        const { layout, sort, favorites } = DOT_STORAGE.uve.palette;

        it('declares the view as a per-user preference that defaults to grid', () => {
            expect(layout.path).toBe('uve.palette.layout');
            expect(layout.kind).toBe('preference');
            expect(layout.scope).toBe('user');
            expect(layout.defaultValue).toBe('grid');
            expect(layout.check('list')).toBe('list');
            expect(layout.check('tiles')).toBeUndefined();
        });

        it('declares the sort as a per-user preference that defaults to the palette default', () => {
            expect(sort.path).toBe('uve.palette.sort');
            expect(sort.kind).toBe('preference');
            expect(sort.scope).toBe('user');
            expect(sort.defaultValue).toEqual(DEFAULT_PALETTE_SORT);
        });

        it('accepts a sort whose fields are both allowed values', () => {
            const value = { orderby: 'usage', direction: 'DESC' };

            expect(sort.check(value)).toEqual(value);
        });

        it('rejects a sort with an unknown field value or a missing field', () => {
            expect(sort.check({ orderby: 'date', direction: 'ASC' })).toBeUndefined();
            expect(sort.check({ orderby: 'name', direction: 'UP' })).toBeUndefined();
            expect(sort.check({ orderby: 'name' })).toBeUndefined();
            expect(sort.check('name')).toBeUndefined();
            expect(sort.check(null)).toBeUndefined();
        });

        it('declares favorites as a per-user preference that defaults to none', () => {
            expect(favorites.path).toBe('uve.palette.favorites');
            expect(favorites.kind).toBe('preference');
            expect(favorites.scope).toBe('user');
            expect(favorites.defaultValue).toEqual([]);
        });

        it('accepts favorites whose items have a string id, variable and name', () => {
            const value = [
                { id: '1', variable: 'blogPost', name: 'Blog Post', icon: 'article' },
                { id: '2', variable: 'news', name: 'News' }
            ];

            expect(favorites.check(value)).toEqual(value);
        });

        it('rejects favorites when an item is missing a string id, variable or name', () => {
            expect(favorites.check([{ variable: 'blogPost', name: 'Blog Post' }])).toBeUndefined();
            expect(favorites.check([{ id: '1', name: 'Blog Post' }])).toBeUndefined();
            expect(favorites.check([{ id: '1', variable: 'blogPost' }])).toBeUndefined();
            expect(
                favorites.check([{ id: 1, variable: 'blogPost', name: 'Blog Post' }])
            ).toBeUndefined();
            expect(
                favorites.check([{ id: '1', variable: 'blogPost', name: 'Blog Post' }, null])
            ).toBeUndefined();
        });
    });
});
