import {
    DEFAULT_PALETTE_SORT,
    DotAssetPickerLocation,
    DotBundle,
    DotCMSContentType,
    DotDriveRunRecord,
    DotDriveRunType,
    DotDriveSavedStates,
    DotPaletteSortOption,
    DotPaletteViewMode
} from '@dotcms/dotcms-models';
import { asArrayOf, asString, Check, isPlainObject, oneOf } from '@dotcms/utils';

import { registerEntries } from './dot-storage.core';
import {
    contract,
    DotStorageEntry,
    DotStorageTree,
    handoff,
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

const DRIVE_RUN_TYPES: readonly DotDriveRunType[] = ['upload', 'delete', 'duplicate', 'import'];

/** One remembered Content Drive run: an object whose `type` is a run type the Drive recovers. */
const asDriveRunRecord: Check<DotDriveRunRecord> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    const type = oneOf(...DRIVE_RUN_TYPES)(raw['type']);

    return type ? { type } : undefined;
};

/**
 * The Content Drive runs remembered by job id. Unlike `asRecordOf`, a record that doesn't read is
 * dropped on its own: losing every unseen outcome because of one bad record would be worse.
 */
const asDriveRunRecords: Check<Record<string, DotDriveRunRecord>> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    return Object.fromEntries(
        Object.entries(raw).flatMap(([jobId, value]) => {
            const record = asDriveRunRecord(value);

            return record ? [[jobId, record]] : [];
        })
    );
};

/** The Content Drive's views: the table or the grid. */
type DotDriveViewType = 'list' | 'card';

/** The view remembered per screen, by portlet id. A screen whose value isn't a view is dropped. */
const asDriveViewTypes: Check<Record<string, DotDriveViewType>> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    const asView = oneOf('list', 'card');

    return Object.fromEntries(
        Object.entries(raw).flatMap(([portletId, value]) => {
            const view = asView(value);

            return view ? [[portletId, view]] : [];
        })
    );
};

/**
 * Content Drive's saved params by screen: any object, each screen read by the Drive (#38092,
 * FR-023). Anything else is rejected, so the Drive opens its default view.
 */
const asDriveSavedStates: Check<DotDriveSavedStates> = (raw) =>
    isPlainObject(raw) ? raw : undefined;

/**
 * Accepts a push-publishing bundle: an object with a string `id` and `name`. The rest is kept as
 * it is, since the legacy dialog stores the whole bundle.
 */
const asBundle: Check<DotBundle> = (raw) =>
    isPlainObject(raw) && typeof raw['id'] === 'string' && typeof raw['name'] === 'string'
        ? (raw as unknown as DotBundle)
        : undefined;

/** Accepts an AssetPicker location: a site's id and hostname, with an optional folder path. */
const asAssetPickerLocation: Check<DotAssetPickerLocation> = (raw) => {
    if (!isPlainObject(raw)) {
        return undefined;
    }

    const { siteId, hostname, path } = raw;

    if (typeof siteId !== 'string' || !siteId || typeof hostname !== 'string' || !hostname) {
        return undefined;
    }

    if (path === undefined) {
        return { siteId, hostname };
    }

    return typeof path === 'string' ? { siteId, hostname, path } : undefined;
};

/**
 * Every value core-web keeps in browser storage. To store a new value, add an entry here and
 * read it with `dotStorage`, `injectStored` or `withStoredState`. A value that is no longer
 * declared is deleted from users' browsers on the next app load.
 */
export const DOT_STORAGE = defineDotStorage({
    auth: {
        /**
         * The address the page showed when Sign In As or Sign Out As changed who is signed in.
         * The reload that follows opens on it, and it belongs to the session that ended, so a
         * screen that saves what it opens on takes it to know not to (#38092, FR-015a).
         */
        switchAddress: handoff<string>(asString)
    },
    assetPicker: {
        /**
         * The site and folder the AssetPicker reopens on, shared by every field. Kept for the
         * browser tab only: a location that outlives the session can name a site that no longer
         * exists.
         */
        lastLocation: preference<DotAssetPickerLocation | null>(null, asAssetPickerLocation, {
            area: 'session'
        })
    },
    contentDrive: {
        /**
         * Background runs the user started whose outcome this browser has not shown yet, by job
         * id. A record is removed once the run's outcome is shown or the server no longer knows it.
         */
        runs: preference<Record<string, DotDriveRunRecord>>({}, asDriveRunRecords),
        /**
         * The view the user last picked with the view switcher, by the portlet id of the screen
         * hosting the Drive, so the Drive and each custom tool remember their own.
         */
        viewType: preference<Record<string, DotDriveViewType>>({}, asDriveViewTypes),
        /**
         * The last address params for the folder, filters, sort and tree toggle, by the portlet id
         * of the screen hosting the Drive, so the Drive opens where the user left it (#38092).
         */
        savedStates: preference<DotDriveSavedStates>({}, asDriveSavedStates),
        /**
         * The content type last opened in the Content Types editor, which Content Drive offers
         * once on its next visit in this tab (#38092, FR-026).
         */
        editorContentType: handoff<string>(asString)
    },
    legacy: {
        /**
         * The bundle last used to push publish. The legacy push-publishing dialog reads and writes
         * it under this key, so it, the shared Add to Bundle dialog (`dot-add-to-bundle`) and the
         * Drive's bulk step all open on the same bundle.
         */
        lastSelectedBundle: contract('lastSelectedBundle', asBundle, { area: 'session' })
    },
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
