import { DOT_STORAGE_PREFIX, getRegisteredEntry } from './dot-storage.core';
import { StorageArea } from './dot-storage.entries';

/** The browser storage for an area, or `null` when the browser blocks it. */
function storageFor(area: StorageArea): Storage | null {
    try {
        return area === 'local' ? globalThis.localStorage : globalThis.sessionStorage;
    } catch {
        return null;
    }
}

/**
 * Whether a `dotcms:` key belongs to a declared entry: its path is in the registry, the entry
 * lives in this area, and the scope matches the entry (`app` for shared entries, `u=<id>` for
 * per-user ones). Contracts never use the prefix, so a prefixed key can't belong to one.
 */
function isDeclared(key: string, area: StorageArea): boolean {
    const rest = key.slice(DOT_STORAGE_PREFIX.length);
    const separator = rest.indexOf(':');

    if (separator <= 0) {
        return false;
    }

    const scope = rest.slice(0, separator);
    const entry = getRegisteredEntry(rest.slice(separator + 1));

    if (!entry || entry.kind === 'contract' || entry.area !== area) {
        return false;
    }

    return entry.scope === 'app' ? scope === 'app' : /^u=.+/.test(scope);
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
                storage.removeItem(key);
            }
        }
    } catch {
        // Storage refused to be read or changed. The next app load tries again.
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
