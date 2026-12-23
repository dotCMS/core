import { isDevMode, signal } from '@angular/core';

import { isPlainObject } from '@dotcms/utils';

import {
    DotStorageEntry,
    DotStorageKind,
    reportDeclarationError,
    StorageArea
} from './dot-storage.entries';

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

/**
 * The current context. A signal so reactive readers can follow it; `signal()` needs no
 * injection context, so code outside Angular can use the core too.
 */
const context = signal<DotStorageContext>({ userId: null, loginAs: false });

/**
 * Whether the context changed from a known user within this page load (Sign In As, Sign Out As).
 * Screens still open from before the change would save what they show as the new person's, so
 * per-user writes and removes stay in memory until the page reloads. A reload starts from no
 * user, which clears it.
 */
let switchedInPage = false;

/**
 * Bumped whenever what `get` returns may have changed: the context changed, a value was saved or
 * removed, a value kept in memory was added or removed, or another tab changed a dot-storage key.
 * Reactive readers depend on it to re-read.
 */
const revision = signal(0);

/** Tells reactive readers that what `get` returns may have changed. */
function bumpRevision(): void {
    revision.update((count) => count + 1);
}

/**
 * Follows changes other tabs make to `localStorage`: a dot-storage key, or every key at once
 * (`key` is `null` after a `clear()`). The browser fires `storage` only in the other tabs, never
 * in the tab that wrote.
 */
function onStorageEvent(event: StorageEvent): void {
    if (event.key === null || event.key.startsWith(DOT_STORAGE_PREFIX)) {
        bumpRevision();
    }
}

// Registered once, when the module loads. Skipped where there is no window, such as in a worker.
if (typeof window !== 'undefined') {
    window.addEventListener('storage', onStorageEvent);
}

/**
 * Values that were set but not saved, by area and storage key: while the user isn't known,
 * during Login As for per-user entries, or while storage is blocked or still full after making
 * room. `get` checks it before storage. It is cleared on every context change, so it never
 * shows one person's values to another.
 */
const overlay = new Map<string, unknown>();

/** Declared entries by path, filled by `defineDotStorage`. */
const registeredEntries = new Map<string, DotStorageEntry<unknown>>();

/** Paths already reported as undeclared, so each is reported once. Development only. */
const reportedUndeclaredPaths = new Set<string>();

/**
 * Read-only view of the revision counter, for `injectStored` and `withStoredState`. Not part
 * of the public API.
 */
export const dotStorageRevision = revision.asReadonly();

/**
 * Sets who storage is used for. App bootstraps call it: in `dotcms-ui`, `provideDotStorage()`
 * does. An embedded web component that hosts a moved feature must call it from its own
 * bootstrap, or its per-user entries keep returning their defaults.
 *
 * When the user or the Login As state changes, values kept only in memory are dropped and
 * reactive readers re-read. Setting the same context again changes nothing. A change from a known
 * user keeps per-user writes in memory until the page reloads (see {@link switchedInPage}).
 *
 * @returns `true` when this call changed the context from a known user: a switch within the page
 */
export function setDotStorageContext(next: DotStorageContext): boolean {
    const current = context();

    if (current.userId === next.userId && current.loginAs === next.loginAs) {
        return false;
    }

    switchedInPage = current.userId !== null;
    context.set({ userId: next.userId, loginAs: next.loginAs });
    overlay.clear();
    bumpRevision();

    return switchedInPage;
}

/**
 * Whether Login As is active, as the app last told dot-storage. During Login As, per-user
 * entries read the administrator's own values and save nothing, so a feature that must not act
 * on those values (the Content Drive's remembered runs) checks this, from the same source.
 *
 * @returns `true` while Login As is active
 */
export function isDotStorageLoginAs(): boolean {
    return context().loginAs;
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
 * In development, reports an entry whose path no `defineDotStorage` call declared, once per
 * path. Its values still read and write, but the startup sweep deletes the stored values of
 * undeclared paths, so they would be lost on every load. A contract's raw key isn't swept, so
 * its report only asks for the declaration.
 */
function reportIfUndeclared(entry: DotStorageEntry<unknown>): void {
    if (
        !isDevMode() ||
        registeredEntries.has(entry.path) ||
        reportedUndeclaredPaths.has(entry.path)
    ) {
        return;
    }

    reportedUndeclaredPaths.add(entry.path);
    reportDeclarationError(
        entry.kind === 'contract'
            ? `the entry "${entry.path}" isn't declared with defineDotStorage. Declare it in DOT_STORAGE.`
            : `the entry "${entry.path}" isn't declared with defineDotStorage, so the startup sweep deletes its stored values on every load. Declare it in DOT_STORAGE.`
    );
}

/**
 * The browser storage for an area, or `null` when the browser blocks it. Read on every call,
 * because access can be refused at any time. Not part of the public API.
 */
export function storageFor(area: StorageArea): Storage | null {
    try {
        return area === 'local' ? globalThis.localStorage : globalThis.sessionStorage;
    } catch (error) {
        logStorageFailure('the browser blocks this storage', `${area}Storage`, error);

        return null;
    }
}

/**
 * The storage key for an entry: its raw key for a contract, `dotcms:app:<path>` for other
 * shared entries and `dotcms:u=<userId>:<path>` for per-user ones. `null` for a per-user entry
 * while the user isn't known.
 */
function keyFor(entry: DotStorageEntry<unknown>): string | null {
    if (entry.kind === 'contract' && entry.rawKey !== undefined) {
        return entry.rawKey;
    }

    if (entry.scope === 'app') {
        return `${DOT_STORAGE_PREFIX}app:${entry.path}`;
    }

    const { userId } = context();

    if (userId === null) {
        return null;
    }

    return `${DOT_STORAGE_PREFIX}u=${encodeURIComponent(userId)}:${entry.path}`;
}

/**
 * Splits a key built by `keyFor` into its scope (`app` or `u=<userId>`) and its entry path.
 * `null` when the key doesn't start with `dotcms:` or has no scope before the next `:`. The
 * user ID is encoded, so the first `:` after the prefix always ends the scope. Not part of the
 * public API.
 */
export function parseKey(key: string): { scope: string; path: string } | null {
    if (!key.startsWith(DOT_STORAGE_PREFIX)) {
        return null;
    }

    const rest = key.slice(DOT_STORAGE_PREFIX.length);
    const separator = rest.indexOf(':');

    if (separator <= 0) {
        return null;
    }

    return { scope: rest.slice(0, separator), path: rest.slice(separator + 1) };
}

/**
 * The overlay key for an entry: its area and storage key, or, while the user isn't known, its
 * area and path.
 */
function overlayKeyFor(entry: DotStorageEntry<unknown>): string {
    return `${entry.area}|${keyFor(entry) ?? `unknown-user:${entry.path}`}`;
}

/** Keeps a value in memory only. The caller tells reactive readers. */
function keepInMemory(entry: DotStorageEntry<unknown>, value: unknown): void {
    overlay.set(overlayKeyFor(entry), value);
}

/** Drops an in-memory value, if there is one. The caller tells reactive readers. */
function dropFromMemory(entry: DotStorageEntry<unknown>): void {
    overlay.delete(overlayKeyFor(entry));
}

/** Whether a parsed value has the envelope shape: an object with numeric `v` and `at`. */
function isEnvelope(raw: unknown): raw is StoredEnvelope {
    return isPlainObject(raw) && typeof raw['v'] === 'number' && typeof raw['at'] === 'number';
}

/**
 * Logs a storage failure dot-storage handled on its own, with `console.debug`, in development
 * only: what failed, the key (or the storage, when no key is involved) and the error. Nothing is
 * logged in production. Not part of the public API.
 */
export function logStorageFailure(what: string, key: string, error: unknown): void {
    if (isDevMode()) {
        // Debug level on purpose: these failures are handled, so they are not warnings (PR #38886 review).
        // eslint-disable-next-line no-console
        console.debug(`dot-storage: ${what}: ${key}`, error);
    }
}

/** Removes a key; a removal storage refuses is only logged, in development. Not part of the public API. */
export function removeQuietly(storage: Storage, key: string): void {
    try {
        storage.removeItem(key);
    } catch (error) {
        logStorageFailure('storage refused to remove the key', key, error);
    }
}

/**
 * Reads an entry's stored value. Returns the default when nothing valid is stored. A value of
 * another version, or one the check rejects, is deleted so it stops taking up space.
 */
function readStored<T>(entry: DotStorageEntry<T>): T {
    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (!storage || key === null) {
        return entry.defaultValue;
    }

    if (entry.kind === 'contract') {
        return readContract(entry, storage, key);
    }

    let parsed: unknown;

    try {
        const raw = storage.getItem(key);

        if (raw === null) {
            return entry.defaultValue;
        }

        parsed = JSON.parse(raw);
    } catch (error) {
        logStorageFailure('could not read the key, or its value is not JSON', key, error);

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

/**
 * Reads a contract's stored value the way the older code that owns it does: JSON when it
 * parses, the raw text otherwise. When the check rejects the parsed value, the raw text is
 * tried too, so a text contract holding `42` or `true` reads as that text. A value the check
 * still rejects reads as the default but is left in place, because the older code may still
 * need it.
 */
function readContract<T>(entry: DotStorageEntry<T>, storage: Storage, key: string): T {
    let raw: string | null;

    try {
        raw = storage.getItem(key);
    } catch (error) {
        logStorageFailure('could not read the key', key, error);

        return entry.defaultValue;
    }

    if (raw === null) {
        return entry.defaultValue;
    }

    let parsed: unknown;

    try {
        parsed = JSON.parse(raw);
    } catch {
        // Not a failure: a contract may hold plain text, which is read as it is.
        parsed = raw;
    }

    return entry.check(parsed) ?? entry.check(raw) ?? entry.defaultValue;
}

/** Reads an entry: the value kept in memory if there is one, otherwise the stored value. */
function read<T>(entry: DotStorageEntry<T>): T {
    const key = overlayKeyFor(entry);

    return overlay.has(key) ? (overlay.get(key) as T) : readStored(entry);
}

/**
 * Whether an error from `setItem` means storage is full: a `DOMException` named
 * `QuotaExceededError`, or carrying the legacy codes 22 (older WebKit and Chrome) or 1014
 * (older Firefox). Anything that isn't a `DOMException` is some other failure.
 */
function isQuotaError(error: unknown): boolean {
    return (
        error instanceof DOMException &&
        (error.name === 'QuotaExceededError' || error.code === 22 || error.code === 1014)
    );
}

/** The outcome of one `setItem`: saved, refused because storage is full, or refused otherwise. */
type SetOutcome = 'saved' | 'full' | 'refused';

/** Calls `setItem` and says what happened, without throwing. */
function trySetItem(storage: Storage, key: string, text: string): SetOutcome {
    try {
        storage.setItem(key, text);

        return 'saved';
    } catch (error) {
        if (isQuotaError(error)) {
            return 'full';
        }

        logStorageFailure('storage refused to save the key', key, error);

        return 'refused';
    }
}

/** A key that may be removed to make room: its write time, and its removal rank. */
interface EvictionCandidate {
    key: string;
    /** When it was last written; older goes first within a rank. */
    at: number;
    /** Lower goes first. */
    rank: number;
}

/** The rank of a `dotcms:` key whose stored value can't be read: removed before any other. */
const UNREADABLE_RANK = 0;

/**
 * The removal rank of each kind that may be removed to make room (research R7). Preference
 * and contract keys have none, so they are never removed.
 */
const EVICTION_RANK: Partial<Record<DotStorageKind, number>> = {
    cache: 1,
    history: 2,
    handoff: 3
};

/**
 * The keys that may be removed to make room in one storage, in removal order (research R7):
 * first `dotcms:` keys whose stored value can't be read, then cache keys, then history keys,
 * then handoff keys, each oldest first. Preference and contract keys are never listed, and
 * neither is the key being written.
 */
function evictionCandidates(storage: Storage, area: StorageArea, writingKey: string): string[] {
    const candidates: EvictionCandidate[] = [];

    for (let index = 0; index < storage.length; index++) {
        const key = storage.key(index);

        if (key === null || key === writingKey || !key.startsWith(DOT_STORAGE_PREFIX)) {
            continue;
        }

        let parsed: unknown;

        try {
            parsed = JSON.parse(storage.getItem(key) ?? '');
        } catch {
            // Not a failure to report: an unreadable value is exactly what gets removed first.
            parsed = undefined;
        }

        if (!isEnvelope(parsed)) {
            // No write time to read; the sort is stable, so these keep storage order.
            candidates.push({ key, at: 0, rank: UNREADABLE_RANK });
            continue;
        }

        const path = parseKey(key)?.path;
        const entry = path === undefined ? undefined : registeredEntries.get(path);
        const rank = entry?.area === area ? EVICTION_RANK[entry.kind] : undefined;

        if (rank !== undefined) {
            candidates.push({ key, at: parsed.at, rank });
        }
    }

    return candidates.sort((a, b) => a.rank - b.rank || a.at - b.at).map(({ key }) => key);
}

/**
 * The text stored for a value: for a contract, text as it is and anything else as JSON; for
 * every other kind, the value wrapped with its version and write time.
 */
function serialize<T>(entry: DotStorageEntry<T>, value: T): string {
    if (entry.kind === 'contract') {
        return typeof value === 'string' ? value : JSON.stringify(value);
    }

    const envelope: StoredEnvelope = { v: entry.version, at: Date.now(), d: value };

    return JSON.stringify(envelope);
}

/**
 * Saves an entry's value. When storage is full, it removes one candidate at a time and
 * retries, until the write succeeds or nothing removable is left. Returns whether storage
 * accepted the value.
 */
function writeStored<T>(entry: DotStorageEntry<T>, value: T): boolean {
    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (!storage || key === null) {
        return false;
    }

    const text = serialize(entry, value);
    let outcome = trySetItem(storage, key, text);

    if (outcome === 'full') {
        for (const candidate of evictionCandidates(storage, entry.area, key)) {
            removeQuietly(storage, candidate);
            outcome = trySetItem(storage, key, text);

            if (outcome !== 'full') {
                break;
            }
        }
    }

    return outcome === 'saved';
}

/** A history value trimmed to its newest `max` items; any other value as it is. */
function trimmed<T>(entry: DotStorageEntry<T>, value: T): T {
    if (entry.kind === 'history' && entry.max !== undefined && Array.isArray(value)) {
        return value.slice(-entry.max) as T;
    }

    return value;
}

/**
 * Whether a write to this entry must stay in memory: per-user entries during Login As, so the
 * admin's saved choices never change while they act as someone else, and after the context
 * changed within this page load, so a screen still open from before can't save what it shows as
 * the new person's.
 */
function isMemoryOnly(entry: DotStorageEntry<unknown>): boolean {
    return entry.scope !== 'app' && (context().loginAs || switchedInPage);
}

/**
 * Writes an entry. When the value can't be saved (the user isn't known, Login As is active or
 * the context changed within this page load for a per-user entry, or storage is blocked or
 * refuses it), it is kept in memory so the screen
 * still shows it for this session.
 */
function write<T>(entry: DotStorageEntry<T>, value: T): void {
    const toWrite = trimmed(entry, value);

    if (!isMemoryOnly(entry) && writeStored(entry, toWrite)) {
        dropFromMemory(entry);
    } else {
        keepInMemory(entry, toWrite);
    }

    bumpRevision();
}

/**
 * Deletes an entry's stored value and any value kept in memory. During Login As, a per-user
 * entry's stored value belongs to the admin and is left alone: the default is kept in memory
 * instead, so `get` returns it until the context changes. The same applies after the context
 * changed within this page load.
 */
function remove(entry: DotStorageEntry<unknown>): void {
    if (isMemoryOnly(entry)) {
        keepInMemory(entry, entry.defaultValue);
        bumpRevision();

        return;
    }

    dropFromMemory(entry);

    const storage = storageFor(entry.area);
    const key = keyFor(entry);

    if (storage && key !== null) {
        removeQuietly(storage, key);
    }

    bumpRevision();
}

/**
 * Reads and writes declared entries without Angular, for code such as the block editors.
 * Angular code uses `injectStored` or `withStoredState`, which go through this.
 *
 * Nothing here throws because of what is in storage or whether storage is available:
 * - `get` returns a value that passed the entry's check, or the entry's default. A value set
 *   but not saved during this session is returned first.
 * - `set` saves the value when it can. When it can't (the user isn't known yet, Login As is
 *   active or the context changed within this page load for a per-user entry, or storage is
 *   blocked or refuses the write), the value is kept in memory for this session instead. Values
 *   kept in memory are dropped when the context changes, so ending Login As shows the admin's
 *   saved values again.
 * - `remove` deletes the stored value and any value kept in memory, so `get` returns the
 *   default. During Login As it leaves a per-user stored value alone (it belongs to the
 *   admin) and keeps the default in memory until the context changes.
 * - `take` is for handoff entries: it returns the value once and deletes it, so the next
 *   `take` returns `null`.
 *
 * When storage is full, `set` makes room by removing cache keys, then history keys, then
 * handoff keys, each oldest first. Preference and contract keys are never removed.
 *
 * In development, an entry no `defineDotStorage` call declared is reported with
 * `console.error`, once per path: the startup sweep would delete its stored values.
 */
export const dotStorage = {
    get<T>(entry: DotStorageEntry<T>): T {
        reportIfUndeclared(entry);

        return read(entry);
    },
    set<T>(entry: DotStorageEntry<T>, value: T): void {
        reportIfUndeclared(entry);
        write(entry, value);
    },
    remove(entry: DotStorageEntry<unknown>): void {
        reportIfUndeclared(entry);
        remove(entry);
    },
    take<T>(entry: DotStorageEntry<T | null>): T | null {
        reportIfUndeclared(entry);
        const value = read(entry);
        remove(entry);

        return value;
    }
};
