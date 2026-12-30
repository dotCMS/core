import {
    DOT_STORAGE_PREFIX,
    getRegisteredEntry,
    logStorageFailure,
    parseKey,
    removeQuietly,
    storageFor
} from './dot-storage.core';
import { StorageArea } from './dot-storage.entries';

/**
 * Whether a `dotcms:` key belongs to a declared entry: its path is in the registry, the entry
 * lives in this area, and the scope matches the entry (`app` for shared entries, `u=<id>` for
 * per-user ones). Contracts never use the prefix, so a prefixed key can't belong to one.
 */
function isDeclared(key: string, area: StorageArea): boolean {
    const parsed = parseKey(key);

    if (!parsed) {
        return false;
    }

    const entry = getRegisteredEntry(parsed.path);

    if (!entry || entry.kind === 'contract' || entry.area !== area) {
        return false;
    }

    return entry.scope === 'app' ? parsed.scope === 'app' : /^u=.+/.test(parsed.scope);
}

/** Deletes the undeclared `dotcms:` keys in one storage. */
function sweepArea(area: StorageArea): void {
    const storage = storageFor(area);

    if (!storage) {
        return;
    }

    try {
        const keys: string[] = [];

        for (let index = 0; index < storage.length; index++) {
            const key = storage.key(index);

            if (key?.startsWith(DOT_STORAGE_PREFIX)) {
                keys.push(key);
            }
        }

        for (const key of keys) {
            if (!isDeclared(key, area)) {
                // A refused removal is logged in development; the next app load tries again.
                removeQuietly(storage, key);
            }
        }
    } catch (error) {
        // Storage refused to list its keys. The next app load tries again.
        logStorageFailure('storage refused to list its keys', `${area}Storage`, error);
    }
}

/**
 * Deletes every `dotcms:` key the registry doesn't declare, in both local and session
 * storage: entries that were removed or renamed, a key under the wrong scope, or a key in the
 * wrong storage. Values of other users stay, because their entries are still declared. Keys
 * without the `dotcms:` prefix, including contract keys and the names used before dot-storage,
 * are never touched. It never throws.
 *
 * App bootstraps call it once, after every entry is declared: in `dotcms-ui`,
 * `provideDotStorage()` does. An entry declared later, in a lazily loaded chunk, isn't in the
 * registry yet when this runs, so its keys would be deleted on every load; declare entries in
 * `DOT_STORAGE`.
 */
export function sweepDotStorage(): void {
    sweepArea('local');
    sweepArea('session');
}
