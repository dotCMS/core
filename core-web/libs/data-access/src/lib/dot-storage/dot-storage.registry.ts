import {
    DEFAULT_PALETTE_SORT,
    DotCMSContentType,
    DotPaletteSortOption,
    DotPaletteViewMode,
    RememberedTab
} from '@dotcms/dotcms-models';
import { asArrayOf, Check, isPlainObject, oneOf } from '@dotcms/utils';

import { registerEntries } from './dot-storage.core';
import {
    DotStorageEntry,
    DotStorageTree,
    preference,
    reportDeclarationError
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

/** The path of the contract that declared each raw key, across every `defineDotStorage` call. */
const contractPathsByRawKey = new Map<string, string>();

/**
 * Reports a contract whose raw key another contract already declared, in this call or an
 * earlier one. Two contracts on one key would overwrite each other's values. Declaring the same
 * path again (as hot reload does) is not a duplicate.
 */
function checkContractKeys(entries: readonly DotStorageEntry<unknown>[]): void {
    for (const { kind, rawKey, path } of entries) {
        if (kind !== 'contract' || rawKey === undefined) {
            continue;
        }

        const declaredAt = contractPathsByRawKey.get(rawKey);

        if (declaredAt !== undefined && declaredAt !== path) {
            reportDeclarationError(
                `the contract key "${rawKey}" is declared at both "${declaredAt}" and "${path}". Each contract needs its own key.`
            );
            continue;
        }

        contractPathsByRawKey.set(rawKey, path);
    }
}

/**
 * Declares a tree of stored values. Each entry gets its path from where it sits in the tree
 * (`{ uve: { palette: { layout } } }` gives `uve.palette.layout`) and is added to the shared
 * index the startup cleanup and the full-storage handling use. Several calls add to the same
 * index. A contract key already declared by another contract is reported in development.
 * Returns the tree, frozen, with its types intact.
 *
 * Declare core-web's entries in `DOT_STORAGE`, which loads with the app. The startup sweep only
 * knows entries declared before it runs: an entry declared with `defineDotStorage` in a lazily
 * loaded chunk isn't in the registry yet, so the sweep deletes its stored values on every load.
 */
export function defineDotStorage<Tree extends DotStorageTree>(tree: Tree): Readonly<Tree> {
    const collected: DotStorageEntry<unknown>[] = [];
    const defined = assignPaths(tree, '', collected);

    checkContractKeys(collected);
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
 * Accepts a remembered Edit Content tab: a non-empty string `identifier`, a string `title` and a
 * non-negative whole `index`. Anything else is forgotten, so no contentlet reopens on a broken
 * tab.
 */
const asRememberedTab: Check<RememberedTab> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    const { identifier, title, index } = raw;

    return typeof identifier === 'string' &&
        identifier.length > 0 &&
        typeof title === 'string' &&
        typeof index === 'number' &&
        Number.isInteger(index) &&
        index >= 0
        ? { identifier, title, index }
        : undefined;
};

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
    },
    /**
     * The Edit Content editor's UI. Kept in sessionStorage, so it lives only as long as the tab,
     * as it always has.
     */
    editContent: {
        /** Whether the editor's sidebar is open. */
        sidebarOpen: preference(true, { area: 'session' }),
        /** The tab the last shown contentlet was on, reopened with that contentlet (#38858). */
        lastTab: preference<RememberedTab | null>(
            null,
            (raw) => (raw === null ? null : asRememberedTab(raw)),
            { area: 'session' }
        ),
        /** The index of the sidebar tab shown. */
        sidebarTab: preference(0, { area: 'session' }),
        /** The locale selector's filter: every locale, the translated ones or the pending ones. */
        localeSelectorTab: preference<'all' | 'translated' | 'pending'>(
            'all',
            oneOf('all', 'translated', 'pending'),
            { area: 'session' }
        ),
        /** Whether the beta message above the editor is shown; the user can dismiss it. */
        betaMessageVisible: preference(true, { area: 'session' })
    }
});
