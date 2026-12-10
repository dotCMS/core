import { afterEach, describe, expect, it, vi } from 'vitest';

import { contract, DotStorageEntry, DotStorageTree, preference } from './dot-storage.entries';
import { DOT_STORAGE, defineDotStorage } from './dot-storage.registry';

/** Every contract raw key declared in a registry tree, duplicates included. */
function contractRawKeys(tree: DotStorageTree): string[] {
    return Object.values(tree).flatMap((node) => {
        if (typeof node['kind'] === 'string') {
            const entry = node as DotStorageEntry<unknown>;

            return entry.kind === 'contract' && entry.rawKey ? [entry.rawKey] : [];
        }

        return contractRawKeys(node as DotStorageTree);
    });
}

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

    /**
     * Two contracts must not share a raw key (spec User Story 5, data-model validation). The
     * mistake is reported with `console.error`, which is silenced and checked here.
     */
    describe('contract raw keys', () => {
        afterEach(() => {
            vi.restoreAllMocks();
        });

        it('reports two contracts with the same raw key, once', () => {
            const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

            defineDotStorage({
                spec: {
                    registry: {
                        first: contract('spec-registry-duplicate', { area: 'local' }),
                        second: contract('spec-registry-duplicate', { area: 'session' })
                    }
                }
            });

            expect(consoleError).toHaveBeenCalledTimes(1);
        });

        it('reports a raw key already declared by an earlier call, once', () => {
            const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

            defineDotStorage({
                spec: { registry: { earlier: contract('spec-registry-shared', { area: 'local' }) } }
            });
            expect(consoleError).not.toHaveBeenCalled();

            defineDotStorage({
                spec: { registry: { later: contract('spec-registry-shared', { area: 'local' }) } }
            });

            expect(consoleError).toHaveBeenCalledTimes(1);
        });

        it('reports nothing for contracts with different raw keys', () => {
            const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

            defineDotStorage({
                spec: {
                    registry: {
                        one: contract('spec-registry-one', { area: 'local' }),
                        two: contract('spec-registry-two', { area: 'local' })
                    }
                }
            });

            expect(consoleError).not.toHaveBeenCalled();
        });

        it('DOT_STORAGE declares no raw key twice', () => {
            const rawKeys = contractRawKeys(DOT_STORAGE);

            expect(new Set(rawKeys).size).toBe(rawKeys.length);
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
            expect(sort.defaultValue).toEqual({ orderby: 'name', direction: 'ASC' });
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

    describe('DOT_STORAGE.editContent', () => {
        const { sidebarOpen, lastTab, sidebarTab, localeSelectorTab, betaMessageVisible } =
            DOT_STORAGE.editContent;

        it('keeps every entry as a per-user preference in sessionStorage', () => {
            for (const entry of [
                sidebarOpen,
                lastTab,
                sidebarTab,
                localeSelectorTab,
                betaMessageVisible
            ]) {
                expect(entry.path.startsWith('editContent.')).toBe(true);
                expect(entry.kind).toBe('preference');
                expect(entry.area).toBe('session');
                expect(entry.scope).toBe('user');
            }
        });

        it('defaults to an open sidebar on its first tab, every locale and the beta message shown', () => {
            expect(sidebarOpen.defaultValue).toBe(true);
            expect(sidebarTab.defaultValue).toBe(0);
            expect(localeSelectorTab.defaultValue).toBe('all');
            expect(betaMessageVisible.defaultValue).toBe(true);
            expect(lastTab.defaultValue).toBeNull();
        });

        it('accepts only the three locale selector tabs', () => {
            expect(localeSelectorTab.check('pending')).toBe('pending');
            expect(localeSelectorTab.check('other')).toBeUndefined();
        });

        it('accepts a remembered tab with an identifier, a title and a whole index, or none', () => {
            const value = { identifier: 'abc', title: 'Content', index: 2 };

            expect(lastTab.check(value)).toEqual(value);
            expect(lastTab.check(null)).toBeNull();
        });

        it.each([
            ['an empty identifier', { identifier: '', title: 'Content', index: 0 }],
            ['no title', { identifier: 'abc', index: 0 }],
            ['a negative index', { identifier: 'abc', title: 'Content', index: -1 }],
            ['a fractional index', { identifier: 'abc', title: 'Content', index: 1.5 }],
            ['a text index', { identifier: 'abc', title: 'Content', index: '1' }],
            ['not an object', 'Content']
        ])('rejects a remembered tab with %s', (_label, value) => {
            expect(lastTab.check(value)).toBeUndefined();
        });
    });
});
