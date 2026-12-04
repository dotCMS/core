import { DotStorageEntry, isPlainObject, StorageArea } from './dot-storage.entries';

/**
 * Who storage is being used for.
 *
 * - `userId`: the person actually signed in, never the user being impersonated through
 *   Login As. `null` until that person is known.
 * - `loginAs`: whether Login As is active.
 */
export interface DotStorageContext {
    userId: string | null;
    loginAs: boolean;
}

/** Every key dot-storage writes, except contract keys, starts with this prefix. */
export const DOT_STORAGE_PREFIX = 'dotcms:';

/** What is stored for every entry except contract entries: version, write time and data. */
interface StoredEnvelope {
    v: number;
    at: number;
    d: unknown;
}

let context: DotStorageContext = { userId: null, loginAs: false };

/** Declared entries by path, filled by `defineDotStorage`. */
const registeredEntries = new Map<string, DotStorageEntry<unknown>>();

/**
 * Sets who storage is used for. App bootstraps call it: in `dotcms-ui`, `provideDotStorage()`
 * does. An embedded web component that hosts a moved feature must call it from its own
 * bootstrap, or its per-user entries keep returning their defaults.
 */
export function setDotStorageContext(next: DotStorageContext): void {
    context = { userId: next.userId, loginAs: next.loginAs };
}

/**
 * Adds declared entries to the shared index, by path. `defineDotStorage` calls it; several
 * calls add to the same index. Not part of the public API.
 */
export function registerEntries(entries: readonly DotStorageEntry<unknown>[]): void {
    for (const entry of entries) {
        registeredEntries.set(entry.path, entry);
    }
}

/**
 * The declared entry for a path, or `undefined` when the path isn't declared. Not part of the
 * public API.
 */
export function getRegisteredEntry(path: string): DotStorageEntry<unknown> | undefined {
    return registeredEntries.get(path);
}

/**
 * The browser storage for an area, or `null` when the browser blocks it. Read on every call,
 * because access can be refused at any time.
 */
function storageFor(area: StorageArea): Storage | null {
    try {
        return area === 'local' ? globalThis.localStorage : globalThis.sessionStorage;
    } catch {
        return null;
    }
}

/**
 * The storage key for an entry: `dotcms:app:<path>` for shared entries and
 * `dotcms:u=<userId>:<path>` for per-user ones. `null` for a per-user entry while the user
 * isn't known.
 */
function keyFor(entry: DotStorageEntry<unknown>): string | null {
    if (entry.scope === 'app') {
        return `${DOT_STORAGE_PREFIX}app:${entry.path}`;
    }

    if (context.userId === null) {
        return null;
    }

    return `${DOT_STORAGE_PREFIX}u=${encodeURIComponent(context.userId)}:${entry.path}`;
}

/** Whether a parsed value has the envelope shape: an object with numeric `v` and `at`. */
function isEnvelope(raw: unknown): raw is StoredEnvelope {
    return isPlainObject(raw) && typeof raw['v'] === 'number' && typeof raw['at'] === 'number';
}

/** Removes a key, ignoring any storage error. */
function removeQuietly(storage: Storage, key: string): void {
    try {
        storage.removeItem(key);
    } catch {
        // Storage refused the removal. Nothing else to do.
    }
}

/**
 * Reads an entry's stored value. Returns the default when nothing valid is stored. A value of
 * another version, or one the check rejects, is deleted so it stops taking up space.
 */
function read<T>(entry: DotStorageEntry<T>): T {
    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (!storage || key === null) {
        return entry.defaultValue;
    }

    let parsed: unknown;

    try {
        const raw = storage.getItem(key);

        if (raw === null) {
            return entry.defaultValue;
        }

        parsed = JSON.parse(raw);
    } catch {
        return entry.defaultValue;
    }

    if (!isEnvelope(parsed)) {
        return entry.defaultValue;
    }

    if (parsed.v !== entry.version) {
        removeQuietly(storage, key);

        return entry.defaultValue;
    }

    const checked = entry.check(parsed.d);

    if (checked === undefined) {
        removeQuietly(storage, key);

        return entry.defaultValue;
    }

    return checked;
}

/** Writes an entry's value with its version and write time. Skips silently when it can't. */
function write<T>(entry: DotStorageEntry<T>, value: T): void {
    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (!storage || key === null) {
        return;
    }

    const envelope: StoredEnvelope = { v: entry.version, at: Date.now(), d: value };

    try {
        storage.setItem(key, JSON.stringify(envelope));
    } catch {
        // Storage is full or refused the write. The value isn't saved.
    }
}

/** Deletes an entry's stored value, if any. */
function remove(entry: DotStorageEntry<unknown>): void {
    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (storage && key !== null) {
        removeQuietly(storage, key);
    }
}

/**
 * Reads and writes declared entries without Angular, for code such as the block editors.
 * Angular code uses `injectStored` or `withStoredState`, which go through this.
 *
 * Nothing here throws because of what is in storage or whether storage is available:
 * - `get` returns a value that passed the entry's check, or the entry's default.
 * - `set` saves the value when it can, and otherwise skips silently.
 * - `remove` deletes the stored value, so `get` returns the default.
 */
export const dotStorage = {
    get<T>(entry: DotStorageEntry<T>): T {
        return read(entry);
    },
    set<T>(entry: DotStorageEntry<T>, value: T): void {
        write(entry, value);
    },
    remove(entry: DotStorageEntry<unknown>): void {
        remove(entry);
    }
};
