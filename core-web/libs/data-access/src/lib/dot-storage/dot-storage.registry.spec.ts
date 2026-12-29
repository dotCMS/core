import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { dotStorage } from './dot-storage.core';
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
    describe('DOT_STORAGE.contentDrive.runs', () => {
        const { runs } = DOT_STORAGE.contentDrive;

        it('declares the runs as a per-user preference in local storage that defaults to none', () => {
            expect(runs.path).toBe('contentDrive.runs');
            expect(runs.kind).toBe('preference');
            expect(runs.scope).toBe('user');
            expect(runs.area).toBe('local');
            expect(runs.defaultValue).toEqual({});
        });

        it('accepts records keyed by job id, each with a known run type', () => {
            const value = {
                'job-1': { type: 'upload' },
                'job-2': { type: 'delete' },
                'job-3': { type: 'duplicate' },
                'job-4': { type: 'import' }
            };

            expect(runs.check(value)).toEqual(value);
        });

        it('drops only the records that are not a known run type', () => {
            expect(
                runs.check({
                    'job-1': { type: 'upload' },
                    'job-2': { type: 'refresh' },
                    'job-3': 'import',
                    'job-4': null
                })
            ).toEqual({ 'job-1': { type: 'upload' } });
        });

        it('rejects a value that is not an object', () => {
            expect(runs.check([{ type: 'upload' }])).toBeUndefined();
            expect(runs.check('job-1')).toBeUndefined();
            expect(runs.check(null)).toBeUndefined();
        });
    });
    describe('DOT_STORAGE.contentDrive.viewType', () => {
        const { viewType } = DOT_STORAGE.contentDrive;

        it('declares the view as a per-user preference in local storage that defaults to none', () => {
            expect(viewType.path).toBe('contentDrive.viewType');
            expect(viewType.kind).toBe('preference');
            expect(viewType.scope).toBe('user');
            expect(viewType.area).toBe('local');
            expect(viewType.defaultValue).toEqual({});
        });

        it('accepts a list or card view per screen', () => {
            const value = { 'content-drive': 'card', c_blogs: 'list' };

            expect(viewType.check(value)).toEqual(value);
        });

        it('drops only the screens whose value is not a view', () => {
            expect(
                viewType.check({ 'content-drive': 'card', c_blogs: 'mosaic', c_news: 3 })
            ).toEqual({ 'content-drive': 'card' });
        });

        it('rejects a value that is not an object', () => {
            expect(viewType.check('card')).toBeUndefined();
            expect(viewType.check(['card'])).toBeUndefined();
            expect(viewType.check(null)).toBeUndefined();
        });
    });

    describe('DOT_STORAGE.contentDrive.savedStates', () => {
        const { savedStates } = DOT_STORAGE.contentDrive;

        it('declares the saved states as a per-user preference in local storage that defaults to none', () => {
            expect(savedStates.path).toBe('contentDrive.savedStates');
            expect(savedStates.kind).toBe('preference');
            expect(savedStates.scope).toBe('user');
            expect(savedStates.area).toBe('local');
            expect(savedStates.defaultValue).toEqual({});
        });

        it('hands every screen to the Drive as it was stored, bad fields included', () => {
            const value = {
                'content-drive': { filters: { title: 42 }, sort: 'nope' },
                c_blogs: 'not a state'
            };

            expect(savedStates.check(value)).toEqual(value);
        });

        it('rejects a value that is not an object of states', () => {
            expect(savedStates.check('card')).toBeUndefined();
            expect(savedStates.check(['card'])).toBeUndefined();
            expect(savedStates.check(null)).toBeUndefined();
        });
    });

    describe('DOT_STORAGE.contentDrive.editorContentType', () => {
        const { editorContentType } = DOT_STORAGE.contentDrive;

        afterEach(() => sessionStorage.clear());

        it('declares the content type as a handoff in session storage', () => {
            expect(editorContentType.path).toBe('contentDrive.editorContentType');
            expect(editorContentType.kind).toBe('handoff');
            expect(editorContentType.area).toBe('session');
            expect(editorContentType.defaultValue).toBeNull();
        });

        it('hands the content type over once', () => {
            dotStorage.set(editorContentType, 'blog');

            expect(dotStorage.take(editorContentType)).toBe('blog');
            expect(dotStorage.take(editorContentType)).toBeNull();
        });

        it('rejects a value that is not text', () => {
            expect(editorContentType.check(3)).toBeUndefined();
        });
    });

    describe('DOT_STORAGE.assetPicker.lastLocation', () => {
        const { lastLocation } = DOT_STORAGE.assetPicker;

        it('declares the location as a per-user value in session storage that defaults to none', () => {
            expect(lastLocation.path).toBe('assetPicker.lastLocation');
            expect(lastLocation.scope).toBe('user');
            expect(lastLocation.area).toBe('session');
            expect(lastLocation.defaultValue).toBeNull();
        });

        it('accepts a site with or without a folder', () => {
            const site = { siteId: 'site-1', hostname: 'demo.dotcms.com' };

            expect(lastLocation.check(site)).toEqual(site);
            expect(lastLocation.check({ ...site, path: '/images/' })).toEqual({
                ...site,
                path: '/images/'
            });
        });

        it('rejects a location without a site, or with a folder that is not text', () => {
            expect(lastLocation.check('/images/')).toBeUndefined();
            expect(lastLocation.check({ path: '/images/' })).toBeUndefined();
            expect(lastLocation.check({ siteId: '', hostname: '' })).toBeUndefined();
            expect(
                lastLocation.check({ siteId: 'site-1', hostname: 'demo.dotcms.com', path: 3 })
            ).toBeUndefined();
        });
    });

    describe('DOT_STORAGE.legacy.lastSelectedBundle', () => {
        const { lastSelectedBundle } = DOT_STORAGE.legacy;

        beforeEach(() => sessionStorage.clear());
        afterEach(() => sessionStorage.clear());

        it('declares the bundle as a contract on the legacy key in session storage', () => {
            expect(lastSelectedBundle.path).toBe('legacy.lastSelectedBundle');
            expect(lastSelectedBundle.kind).toBe('contract');
            expect(lastSelectedBundle.rawKey).toBe('lastSelectedBundle');
            expect(lastSelectedBundle.area).toBe('session');
            expect(lastSelectedBundle.defaultValue).toBeNull();
        });

        it('reads a bundle the legacy dialog wrote, keeping its other fields', () => {
            const bundle = { id: 'b-1', name: 'Release 1', expireDate: null };
            sessionStorage.setItem('lastSelectedBundle', JSON.stringify(bundle));

            expect(dotStorage.get(lastSelectedBundle)).toEqual(bundle);
        });

        it('writes the bundle as the legacy dialog reads it', () => {
            dotStorage.set(lastSelectedBundle, { id: 'b-1', name: 'Release 1' });

            expect(JSON.parse(sessionStorage.getItem('lastSelectedBundle') ?? 'null')).toEqual({
                id: 'b-1',
                name: 'Release 1'
            });
        });

        it('rejects a value without a string id and name', () => {
            expect(lastSelectedBundle.check({ id: 'b-1' })).toBeUndefined();
            expect(lastSelectedBundle.check({ id: 1, name: 'Release 1' })).toBeUndefined();
            expect(lastSelectedBundle.check('Release 1')).toBeUndefined();
        });
    });
});
