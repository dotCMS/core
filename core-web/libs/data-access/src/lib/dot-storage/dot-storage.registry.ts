import {
    DEFAULT_PALETTE_SORT,
    DotCMSContentType,
    DotPaletteSortOption,
    DotPaletteViewMode
} from '@dotcms/dotcms-models';

import { registerEntries } from './dot-storage.core';
import {
    asArrayOf,
    Check,
    DotStorageEntry,
    DotStorageTree,
    isPlainObject,
    oneOf,
    preference
} from './dot-storage.entries';

/** Whether a registry node is an entry (a leaf) rather than a group of entries. */
function isEntry(
    node: DotStorageEntry<unknown> | DotStorageTree
): node is DotStorageEntry<unknown> {
    return typeof node['kind'] === 'string' && typeof node['check'] === 'function';
}

/**
 * Copies a tree, giving every entry its dotted path and collecting the entries. Groups and
 * entries in the copy are frozen.
 */
function assignPaths(
    tree: DotStorageTree,
    prefix: string,
    collected: DotStorageEntry<unknown>[]
): DotStorageTree {
    const copy: Record<string, DotStorageEntry<unknown> | DotStorageTree> = {};

    for (const [name, node] of Object.entries(tree)) {
        const path = prefix ? `${prefix}.${name}` : name;

        if (isEntry(node)) {
            const entry = Object.freeze({ ...node, path });
            collected.push(entry);
            copy[name] = entry;
        } else {
            copy[name] = assignPaths(node, path, collected);
        }
    }

    return Object.freeze(copy);
}

/**
 * Declares a tree of stored values. Each entry gets its path from where it sits in the tree
 * (`{ uve: { palette: { layout } } }` gives `uve.palette.layout`) and is added to the shared
 * index the startup cleanup and the full-storage handling use. Several calls add to the same
 * index. Returns the tree, frozen, with its types intact.
 */
export function defineDotStorage<Tree extends DotStorageTree>(tree: Tree): Readonly<Tree> {
    const collected: DotStorageEntry<unknown>[] = [];
    const defined = assignPaths(tree, '', collected);

    registerEntries(collected);

    return defined as Readonly<Tree>;
}

/** Accepts a palette sort whose `orderby` and `direction` are both allowed values. */
const asPaletteSort: Check<DotPaletteSortOption> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    const orderby = oneOf('name', 'usage')(raw['orderby']);
    const direction = oneOf('ASC', 'DESC')(raw['direction']);

    return orderby && direction ? { orderby, direction } : undefined;
};

/**
 * Accepts a favorite content type: an object with a string `id`, `variable` and `name`. The
 * rest of the stored content type is kept as it is, so the palette can show it without
 * another request.
 */
const asFavoriteContentType: Check<DotCMSContentType> = (raw) =>
    isPlainObject(raw) &&
    typeof raw['id'] === 'string' &&
    typeof raw['variable'] === 'string' &&
    typeof raw['name'] === 'string'
        ? (raw as unknown as DotCMSContentType)
        : undefined;

/**
 * Every value core-web keeps in browser storage. To store a new value, add an entry here and
 * read it with `dotStorage`, `injectStored` or `withStoredState`. A value that is no longer
 * declared is deleted from users' browsers on the next app load.
 */
export const DOT_STORAGE = defineDotStorage({
    uve: {
        palette: {
            /** The palette's view: grid or list. */
            layout: preference<DotPaletteViewMode>('grid', oneOf('grid', 'list')),
            /** The palette's sort order. */
            sort: preference<DotPaletteSortOption>(DEFAULT_PALETTE_SORT, asPaletteSort),
            /** The content types the user marked as favorites. */
            favorites: preference<DotCMSContentType[]>([], asArrayOf(asFavoriteContentType))
        }
    }
});
