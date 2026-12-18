import { afterEach, beforeEach, describe, expect, it, MockInstance, vi } from 'vitest';

import { asArrayOf, asNumber, asRecordOf, asString, oneOf } from '@dotcms/utils';

import { dotStorage, isDotStorageLoginAs, setDotStorageContext } from './dot-storage.core';
import {
    cache,
    contract,
    DotStorageEntry,
    handoff,
    history,
    preference
} from './dot-storage.entries';
import { defineDotStorage } from './dot-storage.registry';

type View = 'grid' | 'list';

/**
 * Entries used only by this file. Paths start with `spec.core.` so they can't collide with
 * real entries in the shared index.
 */
const TEST_STORAGE = defineDotStorage({
    spec: {
        core: {
            view: preference<View>('grid', oneOf('grid', 'list')),
            flag: preference(false, { scope: 'app' }),
            label: preference('')
        }
    }
});

const { view, flag, label } = TEST_STORAGE.spec.core;

const USER_ID = 'dotcms.org.1';
const VIEW_KEY = `dotcms:u=${USER_ID}:spec.core.view`;
const FLAG_KEY = 'dotcms:app:spec.core.flag';

/**
 * Makes every access to `window.localStorage` throw, the way a browser does when storage is
 * disabled. Returns a function that puts the real storage back.
 */
function blockLocalStorage(): () => void {
    const original = Object.getOwnPropertyDescriptor(window, 'localStorage');

    Object.defineProperty(window, 'localStorage', {
        configurable: true,
        get() {
            throw new DOMException('The operation is insecure.', 'SecurityError');
        }
    });

    return () => {
        if (original) {
            Object.defineProperty(window, 'localStorage', original);
        }
    };
}

/**
 * Typed, never-throwing reads and writes (spec User Story 4, FR-004 to FR-006).
 */
describe('dotStorage: typed reads and writes', () => {
    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: USER_ID, loginAs: false });
    });

    afterEach(() => {
        localStorage.clear();
        sessionStorage.clear();
    });

    describe('round trip', () => {
        it('returns what was set', () => {
            dotStorage.set(view, 'list');

            expect(dotStorage.get(view)).toBe('list');
        });

        it('returns the default after remove', () => {
            dotStorage.set(view, 'list');
            dotStorage.remove(view);

            expect(dotStorage.get(view)).toBe('grid');
            expect(localStorage.getItem(VIEW_KEY)).toBeNull();
        });
    });

    describe('key format and stored value', () => {
        it('stores a per-user entry under the user scope, wrapped with its version and write time', () => {
            const before = Date.now();
            dotStorage.set(view, 'list');
            const after = Date.now();

            const stored = JSON.parse(localStorage.getItem(VIEW_KEY) ?? 'null');

            expect(Object.keys(localStorage)).toEqual([VIEW_KEY]);
            expect(stored).toEqual({ v: 1, at: expect.any(Number), d: 'list' });
            expect(stored.at).toBeGreaterThanOrEqual(before);
            expect(stored.at).toBeLessThanOrEqual(after);
        });

        it('stores an app-scope entry under the app scope', () => {
            dotStorage.set(flag, true);

            expect(Object.keys(localStorage)).toEqual([FLAG_KEY]);
            expect(JSON.parse(localStorage.getItem(FLAG_KEY) ?? 'null')).toEqual({
                v: 1,
                at: expect.any(Number),
                d: true
            });
        });
    });

    describe('get returns the default', () => {
        it('when nothing is stored', () => {
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('when the stored value is not JSON', () => {
            localStorage.setItem(VIEW_KEY, 'not json');

            expect(() => dotStorage.get(view)).not.toThrow();
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('when the stored JSON is not an object', () => {
            localStorage.setItem(VIEW_KEY, '"list"');
            expect(dotStorage.get(view)).toBe('grid');

            localStorage.setItem(VIEW_KEY, '42');
            expect(dotStorage.get(view)).toBe('grid');

            localStorage.setItem(VIEW_KEY, 'null');
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('when the version or the write time is missing or not a number', () => {
            localStorage.setItem(VIEW_KEY, JSON.stringify({ at: 1, d: 'list' }));
            expect(dotStorage.get(view)).toBe('grid');

            localStorage.setItem(VIEW_KEY, JSON.stringify({ v: 1, d: 'list' }));
            expect(dotStorage.get(view)).toBe('grid');

            localStorage.setItem(VIEW_KEY, JSON.stringify({ v: '1', at: 1, d: 'list' }));
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('when the stored version differs from the entry version, and deletes the stored value', () => {
            localStorage.setItem(VIEW_KEY, JSON.stringify({ v: 2, at: 1, d: 'list' }));

            expect(dotStorage.get(view)).toBe('grid');
            expect(localStorage.getItem(VIEW_KEY)).toBeNull();
        });

        it('when the check rejects the stored data, and deletes the stored value', () => {
            localStorage.setItem(VIEW_KEY, JSON.stringify({ v: 1, at: 1, d: 'tiles' }));

            expect(dotStorage.get(view)).toBe('grid');
            expect(localStorage.getItem(VIEW_KEY)).toBeNull();
        });

        it('but reads a valid stored value written by someone else', () => {
            localStorage.setItem(VIEW_KEY, JSON.stringify({ v: 1, at: 1, d: 'list' }));

            expect(dotStorage.get(view)).toBe('list');
        });
    });

    describe('blocked storage', () => {
        let unblock: () => void;

        beforeEach(() => {
            unblock = blockLocalStorage();
        });

        afterEach(() => {
            unblock();
        });

        it('get returns the default without throwing', () => {
            expect(() => dotStorage.get(view)).not.toThrow();
            expect(dotStorage.get(view)).toBe('grid');
            expect(dotStorage.get(flag)).toBe(false);
        });

        it('set and remove do not throw', () => {
            expect(() => dotStorage.set(view, 'list')).not.toThrow();
            expect(() => dotStorage.set(flag, true)).not.toThrow();
            expect(() => dotStorage.remove(view)).not.toThrow();
        });
    });
});

/** A stored value in the format dot-storage writes, for seeding storage directly. */
function envelope(data: unknown): string {
    return JSON.stringify({ v: 1, at: 1, d: data });
}

/**
 * Values belong to the signed-in user (spec User Story 2, FR-007).
 */
describe('dotStorage: identity', () => {
    const USER_A = 'user-a';
    const USER_B = 'user-b';
    const KEY_A = `dotcms:u=${USER_A}:spec.core.view`;

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        sessionStorage.clear();
    });

    describe('isDotStorageLoginAs', () => {
        it('should say whether Login As is active, as last set', () => {
            setDotStorageContext({ userId: USER_A, loginAs: true });
            expect(isDotStorageLoginAs()).toBe(true);

            setDotStorageContext({ userId: USER_A, loginAs: false });
            expect(isDotStorageLoginAs()).toBe(false);
        });
    });

    describe('while the user is not known', () => {
        beforeEach(() => {
            setDotStorageContext({ userId: null, loginAs: false });
        });

        it('get returns the default, even when another user has a stored value', () => {
            localStorage.setItem(KEY_A, envelope('list'));

            expect(dotStorage.get(view)).toBe('grid');
        });

        it('set writes nothing to storage, but get returns the new value for this session', () => {
            const setItem = vi.spyOn(Storage.prototype, 'setItem');

            dotStorage.set(view, 'list');

            expect(setItem).not.toHaveBeenCalled();
            expect(Object.keys(localStorage)).toEqual([]);
            expect(dotStorage.get(view)).toBe('list');
        });

        it('still reads and writes app-scope entries', () => {
            dotStorage.set(flag, true);

            expect(localStorage.getItem(FLAG_KEY)).not.toBeNull();
            expect(dotStorage.get(flag)).toBe(true);
        });
    });

    // Another user signs in on a new page load (signing out reloads), which starts from no user.
    describe('switching users', () => {
        function signIn(userId: string): void {
            setDotStorageContext({ userId: null, loginAs: false });
            setDotStorageContext({ userId, loginAs: false });
        }

        it("shows the next user the default and keeps the previous user's value", () => {
            signIn(USER_A);
            dotStorage.set(view, 'list');

            signIn(USER_B);

            expect(dotStorage.get(view)).toBe('grid');
            expect(localStorage.getItem(KEY_A)).not.toBeNull();
        });

        it("returns the previous user's value when they come back", () => {
            signIn(USER_A);
            dotStorage.set(view, 'list');
            signIn(USER_B);

            signIn(USER_A);

            expect(dotStorage.get(view)).toBe('list');
        });
    });

    describe('values kept only in memory', () => {
        it('are cleared when the context changes', () => {
            setDotStorageContext({ userId: null, loginAs: false });
            dotStorage.set(view, 'list');
            expect(dotStorage.get(view)).toBe('list');

            setDotStorageContext({ userId: USER_A, loginAs: false });

            expect(dotStorage.get(view)).toBe('grid');
            expect(Object.keys(localStorage)).toEqual([]);

            setDotStorageContext({ userId: null, loginAs: false });

            expect(dotStorage.get(view)).toBe('grid');
        });
    });

    describe('key encoding', () => {
        it('encodes a user id that contains a colon', () => {
            setDotStorageContext({ userId: 'dotcms:user/1', loginAs: false });

            dotStorage.set(view, 'list');

            expect(Object.keys(localStorage)).toEqual([
                'dotcms:u=dotcms%3Auser%2F1:spec.core.view'
            ]);
            expect(dotStorage.get(view)).toBe('list');
        });
    });
});

/**
 * Login As never changes the admin's saved choices (spec User Story 3, FR-008).
 */
describe('dotStorage: Login As', () => {
    const ADMIN = 'admin';
    const ADMIN_KEY = `dotcms:u=${ADMIN}:spec.core.view`;
    /** The admin's saved value, written before Login As started. */
    const ADMIN_SAVED = JSON.stringify({ v: 1, at: 1, d: 'list' });

    beforeEach(() => {
        localStorage.clear();
        localStorage.setItem(ADMIN_KEY, ADMIN_SAVED);
        setDotStorageContext({ userId: ADMIN, loginAs: true });
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        setDotStorageContext({ userId: null, loginAs: false });
    });

    it("get on a per-user entry returns the admin's saved value", () => {
        expect(dotStorage.get(view)).toBe('list');
    });

    it('set on a per-user entry writes nothing, but get returns the new value', () => {
        const setItem = vi.spyOn(Storage.prototype, 'setItem');

        dotStorage.set(view, 'grid');

        expect(setItem).not.toHaveBeenCalled();
        expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
        expect(dotStorage.get(view)).toBe('grid');
    });

    it('set on an app-scope entry is still written to storage', () => {
        dotStorage.set(flag, true);

        expect(JSON.parse(localStorage.getItem(FLAG_KEY) ?? 'null')).toMatchObject({ d: true });
        expect(dotStorage.get(flag)).toBe(true);
    });

    it("remove on a per-user entry deletes nothing, and get returns the default instead of the admin's value", () => {
        const removeItem = vi.spyOn(Storage.prototype, 'removeItem');

        dotStorage.remove(view);

        expect(removeItem).not.toHaveBeenCalled();
        expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
        expect(dotStorage.get(view)).toBe('grid');
    });

    it('remove on a per-user entry drops a value set during Login As', () => {
        dotStorage.set(label, 'draft');
        expect(dotStorage.get(label)).toBe('draft');

        dotStorage.remove(label);

        expect(dotStorage.get(label)).toBe('');
        expect(Object.keys(localStorage)).toEqual([ADMIN_KEY]);
    });

    it("ending Login As after a remove shows the admin's saved value again", () => {
        dotStorage.remove(view);

        setDotStorageContext({ userId: ADMIN, loginAs: false });

        expect(dotStorage.get(view)).toBe('list');
    });

    it('remove on an app-scope entry still deletes it from storage', () => {
        dotStorage.set(flag, true);

        dotStorage.remove(flag);

        expect(localStorage.getItem(FLAG_KEY)).toBeNull();
    });

    it("ending Login As drops the in-memory value and shows the admin's saved value", () => {
        dotStorage.set(view, 'grid');
        expect(dotStorage.get(view)).toBe('grid');

        setDotStorageContext({ userId: ADMIN, loginAs: false });

        expect(dotStorage.get(view)).toBe('list');
        expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
    });
});

/**
 * A page that changes who storage is for without reloading (Sign In As, Sign Out As) may still
 * have screens open that save what they show as the new person's. From that change until the
 * page reloads, per-user writes and removes stay in memory. A reload starts from no user, so a
 * real Log In stores normally (spec FR-015).
 */
describe('dotStorage: Log In, Login As and switches within the page', () => {
    const ADMIN = 'admin';
    const CHRIS = 'chris';
    const ADMIN_KEY = `dotcms:u=${ADMIN}:spec.core.view`;
    const CHRIS_KEY = `dotcms:u=${CHRIS}:spec.core.view`;
    const ADMIN_SAVED = JSON.stringify({ v: 1, at: 1, d: 'list' });
    const CHRIS_SAVED = JSON.stringify({ v: 1, at: 2, d: 'list' });

    /** What a page load does: it starts from no user, then the app sets who is signed in. */
    function loadPage(next: { userId: string; loginAs: boolean }): void {
        setDotStorageContext({ userId: null, loginAs: false });
        setDotStorageContext(next);
    }

    beforeEach(() => {
        localStorage.clear();
        localStorage.setItem(ADMIN_KEY, ADMIN_SAVED);
        localStorage.setItem(CHRIS_KEY, CHRIS_SAVED);
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        setDotStorageContext({ userId: null, loginAs: false });
    });

    it('should keep a write during Login As out of every key', () => {
        loadPage({ userId: ADMIN, loginAs: true });

        dotStorage.set(view, 'grid');

        expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
        expect(localStorage.getItem(CHRIS_KEY)).toBe(CHRIS_SAVED);
        expect(Object.keys(localStorage).sort()).toEqual([ADMIN_KEY, CHRIS_KEY]);
    });

    it('should give the impersonated user their own value at their next Log In', () => {
        loadPage({ userId: ADMIN, loginAs: true });
        dotStorage.set(view, 'grid');

        loadPage({ userId: CHRIS, loginAs: false });

        expect(dotStorage.get(view)).toBe('list');
    });

    it('should store normally after a fresh Log In, even when the page before switched users', () => {
        loadPage({ userId: ADMIN, loginAs: false });
        setDotStorageContext({ userId: CHRIS, loginAs: false });

        loadPage({ userId: CHRIS, loginAs: false });
        dotStorage.set(view, 'grid');

        expect(JSON.parse(localStorage.getItem(CHRIS_KEY) ?? 'null')).toMatchObject({ d: 'grid' });
    });

    it('should report whether a context change starts from a known user', () => {
        expect(setDotStorageContext({ userId: ADMIN, loginAs: false })).toBe(false);
        expect(setDotStorageContext({ userId: ADMIN, loginAs: false })).toBe(false);
        expect(setDotStorageContext({ userId: ADMIN, loginAs: true })).toBe(true);
        expect(setDotStorageContext({ userId: null, loginAs: false })).toBe(true);
    });

    describe.each([
        {
            when: 'Sign Out As',
            from: { userId: ADMIN, loginAs: true },
            to: { userId: ADMIN, loginAs: false }
        },
        {
            when: 'Sign In As',
            from: { userId: ADMIN, loginAs: false },
            to: { userId: ADMIN, loginAs: true }
        },
        {
            when: 'another user',
            from: { userId: ADMIN, loginAs: false },
            to: { userId: CHRIS, loginAs: false }
        }
    ])('after a switch within the page ($when)', ({ from, to }) => {
        beforeEach(() => {
            loadPage(from);
            setDotStorageContext(to);
        });

        it('should write a per-user entry to no key, and read it back from memory', () => {
            const setItem = vi.spyOn(Storage.prototype, 'setItem');

            dotStorage.set(view, 'grid');

            expect(setItem).not.toHaveBeenCalled();
            expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
            expect(localStorage.getItem(CHRIS_KEY)).toBe(CHRIS_SAVED);
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('should remove a per-user entry from no key, and read the default from memory', () => {
            const removeItem = vi.spyOn(Storage.prototype, 'removeItem');

            dotStorage.remove(view);

            expect(removeItem).not.toHaveBeenCalled();
            expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
            expect(localStorage.getItem(CHRIS_KEY)).toBe(CHRIS_SAVED);
            expect(dotStorage.get(view)).toBe('grid');
        });

        it('should still write an app-scope entry', () => {
            dotStorage.set(flag, true);

            expect(JSON.parse(localStorage.getItem(FLAG_KEY) ?? 'null')).toMatchObject({ d: true });
        });
    });
});

/**
 * Returns `create()`'s result, calling it on first use only. The US5 entries are declared this
 * way, not at load time, so a missing builder fails only the tests that use it, and each
 * contract is declared once.
 */
function once<T>(create: () => T): () => T {
    let value: T | undefined;

    return () => (value ??= create());
}

/** Declares the entries for the "kinds" tests. */
function defineKindEntries() {
    return defineDotStorage({
        spec: {
            kinds: {
                recent: history<string[]>([], asArrayOf(asString), { max: 3 }),
                handoff: handoff(asRecordOf(asString)),
                rawText: contract('spec-kinds-raw-text', { area: 'local' }),
                rawObject: contract('spec-kinds-raw-object', asRecordOf(asNumber), {
                    area: 'local'
                })
            }
        }
    }).spec.kinds;
}

/**
 * Each kind behaves the way its purpose needs (spec User Story 5, FR-010 to FR-012).
 */
describe('dotStorage: kinds', () => {
    const RECENT_KEY = `dotcms:u=${USER_ID}:spec.kinds.recent`;
    const HANDOFF_KEY = 'dotcms:app:spec.kinds.handoff';

    const kinds = once(defineKindEntries);

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: USER_ID, loginAs: false });
    });

    afterEach(() => {
        localStorage.clear();
        sessionStorage.clear();
    });

    describe('history', () => {
        it('keeps only the newest max items', () => {
            dotStorage.set(kinds().recent, ['a', 'b', 'c', 'd', 'e']);

            expect(dotStorage.get(kinds().recent)).toEqual(['c', 'd', 'e']);
            expect(JSON.parse(localStorage.getItem(RECENT_KEY) ?? 'null')).toMatchObject({
                d: ['c', 'd', 'e']
            });
        });
    });

    describe('handoff', () => {
        it('set writes to session storage only', () => {
            dotStorage.set(kinds().handoff, { folder: '/images' });

            expect(JSON.parse(sessionStorage.getItem(HANDOFF_KEY) ?? 'null')).toMatchObject({
                d: { folder: '/images' }
            });
            expect(Object.keys(localStorage)).toEqual([]);
        });

        it('take returns the value once, then null', () => {
            dotStorage.set(kinds().handoff, { folder: '/images' });

            expect(dotStorage.take(kinds().handoff)).toEqual({ folder: '/images' });
            expect(sessionStorage.getItem(HANDOFF_KEY)).toBeNull();
            expect(dotStorage.take(kinds().handoff)).toBeNull();
        });

        it('take returns null when nothing is stored', () => {
            expect(dotStorage.take(kinds().handoff)).toBeNull();
        });
    });

    describe('contract', () => {
        it('stores text under its exact raw key, as-is, with no prefix and no wrapper', () => {
            dotStorage.set(kinds().rawText, 'plain value');

            expect(Object.keys(localStorage)).toEqual(['spec-kinds-raw-text']);
            expect(localStorage.getItem('spec-kinds-raw-text')).toBe('plain value');
        });

        it('stores anything else as JSON, with no wrapper', () => {
            dotStorage.set(kinds().rawObject, { width: 320 });

            expect(localStorage.getItem('spec-kinds-raw-object')).toBe('{"width":320}');
            expect(dotStorage.get(kinds().rawObject)).toEqual({ width: 320 });
        });

        it('reads text that happens to parse as JSON back as text when there is no check', () => {
            localStorage.setItem('spec-kinds-raw-text', '42');
            expect(dotStorage.get(kinds().rawText)).toBe('42');

            localStorage.setItem('spec-kinds-raw-text', 'true');
            expect(dotStorage.get(kinds().rawText)).toBe('true');
        });

        it('reads text that is not JSON back as it is', () => {
            localStorage.setItem('spec-kinds-raw-text', 'written by a JSP');

            expect(dotStorage.get(kinds().rawText)).toBe('written by a JSP');
        });

        it('reads stored JSON through the check, and returns null when the check rejects it', () => {
            localStorage.setItem('spec-kinds-raw-object', '{"width":320}');
            expect(dotStorage.get(kinds().rawObject)).toEqual({ width: 320 });

            localStorage.setItem('spec-kinds-raw-object', '{"width":"wide"}');
            expect(dotStorage.get(kinds().rawObject)).toBeNull();
        });
    });
});

/** Declares the entries for the "quota" tests. */
function defineQuotaEntries() {
    return defineDotStorage({
        spec: {
            quota: {
                target: preference(''),
                kept: preference(''),
                cacheOld: cache(''),
                cacheNew: cache(''),
                cacheBroken: cache(''),
                sessionCache: cache('', { area: 'session' }),
                historyOld: history<string[]>([], asArrayOf(asString)),
                historyNew: history<string[]>([], asArrayOf(asString)),
                legacy: contract('spec-quota-contract', { area: 'local' }),
                sessionTarget: preference('', { area: 'session' }),
                sessionKept: preference('', { area: 'session' }),
                sessionHistory: history<string[]>([], asArrayOf(asString), { area: 'session' }),
                handoffOld: handoff(asString),
                handoffNew: handoff(asString),
                sessionLegacy: contract('spec-quota-session-contract', { area: 'session' })
            }
        }
    }).spec.quota;
}

/** A stored value with a given write time, for seeding storage directly. */
function envelopeAt(at: number, data: unknown): string {
    return JSON.stringify({ v: 1, at, d: data });
}

/**
 * Making room when storage is full (spec User Story 5, FR-009; research R7).
 */
describe('dotStorage: quota', () => {
    const TARGET_KEY = `dotcms:u=${USER_ID}:spec.quota.target`;
    const KEPT_KEY = `dotcms:u=${USER_ID}:spec.quota.kept`;
    const CACHE_OLD = 'dotcms:app:spec.quota.cacheOld';
    const CACHE_NEW = 'dotcms:app:spec.quota.cacheNew';
    const CACHE_BROKEN = 'dotcms:app:spec.quota.cacheBroken';
    const SESSION_CACHE = 'dotcms:app:spec.quota.sessionCache';
    const HISTORY_OLD = `dotcms:u=${USER_ID}:spec.quota.historyOld`;
    const HISTORY_NEW = `dotcms:u=${USER_ID}:spec.quota.historyNew`;
    const CONTRACT_KEY = 'spec-quota-contract';
    const SESSION_TARGET = `dotcms:u=${USER_ID}:spec.quota.sessionTarget`;
    const SESSION_KEPT = `dotcms:u=${USER_ID}:spec.quota.sessionKept`;
    const SESSION_HISTORY = `dotcms:u=${USER_ID}:spec.quota.sessionHistory`;
    const HANDOFF_OLD = 'dotcms:app:spec.quota.handoffOld';
    const HANDOFF_NEW = 'dotcms:app:spec.quota.handoffNew';
    const SESSION_CONTRACT_KEY = 'spec-quota-session-contract';

    const quota = once(defineQuotaEntries);

    /**
     * Seeds one key of every kind. Insertion order and write times are chosen so that neither
     * storage order nor write time alone gives the expected removal order: history is older
     * than cache, and the newer key of each pair is stored first.
     */
    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: USER_ID, loginAs: false });

        localStorage.setItem(KEPT_KEY, envelopeAt(1, 'kept'));
        localStorage.setItem(CONTRACT_KEY, 'legacy value');
        localStorage.setItem(HISTORY_NEW, envelopeAt(20, ['new']));
        localStorage.setItem(HISTORY_OLD, envelopeAt(10, ['old']));
        localStorage.setItem(CACHE_NEW, envelopeAt(200, 'new'));
        localStorage.setItem(CACHE_OLD, envelopeAt(100, 'old'));
        localStorage.setItem(CACHE_BROKEN, 'not json');
        sessionStorage.setItem(SESSION_CACHE, envelopeAt(1, 'session'));
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        sessionStorage.clear();
    });

    /**
     * Makes `setItem` throw `error` until `removalsNeeded` keys have been removed, the way a
     * full browser storage refuses writes until space is freed. Returns the spy on
     * `removeItem`, which records what was removed and in which order.
     */
    function fillStorage(removalsNeeded: number, error: unknown = quotaError()) {
        const realSetItem = Storage.prototype.setItem;
        const removeItem = vi.spyOn(Storage.prototype, 'removeItem');

        vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (
            this: Storage,
            key: string,
            value: string
        ) {
            if (removeItem.mock.calls.length < removalsNeeded) {
                throw error;
            }

            realSetItem.call(this, key, value);
        });

        return removeItem;
    }

    /** The error current browsers throw when storage is full. */
    function quotaError(): DOMException {
        return new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    }

    /**
     * A DOMException carrying a legacy quota code under another name, as older browsers threw
     * it. The constructor only sets `code` from a known name (22 comes with the name
     * QuotaExceededError, and nothing produces 1014), so `code` is redefined on the instance.
     */
    function legacyQuotaError(name: string, code: number): DOMException {
        const error = new DOMException('The quota has been exceeded.', name);

        Object.defineProperty(error, 'code', { value: code });

        return error;
    }

    /** The keys removed so far, in order. */
    function removedKeys(removeItem: MockInstance<Storage['removeItem']>): string[] {
        return removeItem.mock.calls.map(([key]) => key);
    }

    it('removes unreadable keys first, then cache oldest first, then history oldest first', () => {
        const removeItem = fillStorage(5);

        dotStorage.set(quota().target, 'saved');

        expect(removedKeys(removeItem)).toEqual([
            CACHE_BROKEN,
            CACHE_OLD,
            CACHE_NEW,
            HISTORY_OLD,
            HISTORY_NEW
        ]);
        expect(JSON.parse(localStorage.getItem(TARGET_KEY) ?? 'null')).toMatchObject({
            d: 'saved'
        });
    });

    it('stops removing as soon as the write succeeds', () => {
        const removeItem = fillStorage(2);

        dotStorage.set(quota().target, 'saved');

        expect(removedKeys(removeItem)).toEqual([CACHE_BROKEN, CACHE_OLD]);
        expect(localStorage.getItem(CACHE_NEW)).not.toBeNull();
        expect(localStorage.getItem(HISTORY_OLD)).not.toBeNull();
        expect(localStorage.getItem(TARGET_KEY)).not.toBeNull();
    });

    it('never removes preference or contract keys, or keys in the other storage area', () => {
        const removeItem = fillStorage(Number.POSITIVE_INFINITY);

        dotStorage.set(quota().target, 'saved');

        expect(removedKeys(removeItem)).not.toContain(KEPT_KEY);
        expect(removedKeys(removeItem)).not.toContain(CONTRACT_KEY);
        expect(removedKeys(removeItem)).not.toContain(SESSION_CACHE);
        expect(localStorage.getItem(KEPT_KEY)).toBe(envelopeAt(1, 'kept'));
        expect(localStorage.getItem(CONTRACT_KEY)).toBe('legacy value');
        expect(sessionStorage.getItem(SESSION_CACHE)).toBe(envelopeAt(1, 'session'));
    });

    it('keeps the value in memory when storage is still full after removing everything it may', () => {
        fillStorage(Number.POSITIVE_INFINITY);

        expect(() => dotStorage.set(quota().target, 'saved')).not.toThrow();

        expect(dotStorage.get(quota().target)).toBe('saved');
        expect(localStorage.getItem(TARGET_KEY)).toBeNull();
        expect(localStorage.getItem(CACHE_OLD)).toBeNull();
        expect(localStorage.getItem(HISTORY_OLD)).toBeNull();
    });

    it('recognizes the legacy quota code 22', () => {
        const removeItem = fillStorage(1, legacyQuotaError('QUOTA_EXCEEDED_ERR', 22));

        dotStorage.set(quota().target, 'saved');

        expect(removedKeys(removeItem)).toEqual([CACHE_BROKEN]);
        expect(localStorage.getItem(TARGET_KEY)).not.toBeNull();
    });

    it('recognizes the legacy quota code 1014', () => {
        const removeItem = fillStorage(1, legacyQuotaError('NS_ERROR_DOM_QUOTA_REACHED', 1014));

        dotStorage.set(quota().target, 'saved');

        expect(removedKeys(removeItem)).toEqual([CACHE_BROKEN]);
        expect(localStorage.getItem(TARGET_KEY)).not.toBeNull();
    });

    it('does not treat an error that is not a DOMException as full storage', () => {
        const removeItem = fillStorage(Number.POSITIVE_INFINITY, {
            name: 'QuotaExceededError',
            code: 22
        });

        dotStorage.set(quota().target, 'saved');

        expect(removeItem).not.toHaveBeenCalled();
        expect(dotStorage.get(quota().target)).toBe('saved');
    });

    /**
     * Handoffs are removed when storage is full (spec User Story 5 kinds table): oldest first,
     * after cache and history. Handoffs live in session storage, so these cases fill it. The
     * handoffs are the oldest keys there, so write time alone would remove them first.
     */
    describe('in session storage', () => {
        beforeEach(() => {
            sessionStorage.setItem(SESSION_KEPT, envelopeAt(1, 'kept'));
            sessionStorage.setItem(SESSION_CONTRACT_KEY, 'legacy value');
            sessionStorage.setItem(HANDOFF_NEW, envelopeAt(3, 'new'));
            sessionStorage.setItem(HANDOFF_OLD, envelopeAt(2, 'old'));
            sessionStorage.setItem(SESSION_HISTORY, envelopeAt(50, ['recent']));
        });

        it('removes cache, then history, then handoff keys oldest first', () => {
            const removeItem = fillStorage(4);

            dotStorage.set(quota().sessionTarget, 'saved');

            expect(removedKeys(removeItem)).toEqual([
                SESSION_CACHE,
                SESSION_HISTORY,
                HANDOFF_OLD,
                HANDOFF_NEW
            ]);
            expect(JSON.parse(sessionStorage.getItem(SESSION_TARGET) ?? 'null')).toMatchObject({
                d: 'saved'
            });
        });

        it('never removes preference or contract keys', () => {
            const removeItem = fillStorage(Number.POSITIVE_INFINITY);

            dotStorage.set(quota().sessionTarget, 'saved');

            expect(removedKeys(removeItem)).not.toContain(SESSION_KEPT);
            expect(removedKeys(removeItem)).not.toContain(SESSION_CONTRACT_KEY);
            expect(sessionStorage.getItem(SESSION_KEPT)).toBe(envelopeAt(1, 'kept'));
            expect(sessionStorage.getItem(SESSION_CONTRACT_KEY)).toBe('legacy value');
            expect(sessionStorage.getItem(HANDOFF_OLD)).toBeNull();
            expect(dotStorage.get(quota().sessionTarget)).toBe('saved');
        });
    });

    it('removes nothing when the write fails for another reason', () => {
        const removeItem = fillStorage(
            Number.POSITIVE_INFINITY,
            new DOMException('The operation is insecure.', 'SecurityError')
        );

        dotStorage.set(quota().target, 'saved');

        expect(removeItem).not.toHaveBeenCalled();
        expect(dotStorage.get(quota().target)).toBe('saved');
    });
});

/** Declares one entry of each non-preference kind at version 2, for the read-safety matrix. */
function defineMatrixEntries() {
    return defineDotStorage({
        spec: {
            matrix: {
                history: history<string[]>(['fallback'], asArrayOf(asString), { version: 2 }),
                cache: cache('fallback', { version: 2 }),
                handoff: handoff(asString, { version: 2 }),
                contract: contract('spec-matrix-contract', { area: 'local' })
            }
        }
    }).spec.matrix;
}

/**
 * Makes every access to `window[name]` throw, the way a browser does when storage is disabled.
 * Returns a function that puts the real storage back.
 */
function blockStorage(name: 'localStorage' | 'sessionStorage'): () => void {
    const original = Object.getOwnPropertyDescriptor(window, name);

    Object.defineProperty(window, name, {
        configurable: true,
        get() {
            throw new DOMException('The operation is insecure.', 'SecurityError');
        }
    });

    return () => {
        if (original) {
            Object.defineProperty(window, name, original);
        }
    };
}

/**
 * Makes every `setItem` throw the error browsers throw when storage is full, however much is
 * removed. Returns the spy, so the test can restore the real `setItem`.
 */
function fillStorageCompletely(): MockInstance<Storage['setItem']> {
    return vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    });
}

/**
 * Every kind reads safely: missing, corrupt, wrong-shape, older-version and blocked-storage
 * values all read as the default; a write to full storage keeps the value for this session; and
 * nothing throws (spec SC-003, FR-004). Preference entries
 * are covered by the "typed reads and writes" block above.
 */
describe('dotStorage: every kind reads safely', () => {
    const matrix = once(defineMatrixEntries);

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: USER_ID, loginAs: false });
    });

    afterEach(() => {
        localStorage.clear();
        sessionStorage.clear();
    });

    /** One row per kind: its entry, where it's stored, and values to seed. */
    interface MatrixRow {
        kind: string;
        entry: () => DotStorageEntry<unknown>;
        key: string;
        area: 'localStorage' | 'sessionStorage';
        fallback: unknown;
        valid: unknown;
        wrongShape: unknown;
    }

    const kinds: MatrixRow[] = [
        {
            kind: 'history',
            entry: () => matrix().history,
            key: `dotcms:u=${USER_ID}:spec.matrix.history`,
            area: 'localStorage',
            fallback: ['fallback'],
            valid: ['saved'],
            wrongShape: 'saved'
        },
        {
            kind: 'cache',
            entry: () => matrix().cache,
            key: 'dotcms:app:spec.matrix.cache',
            area: 'localStorage',
            fallback: 'fallback',
            valid: 'saved',
            wrongShape: 42
        },
        {
            kind: 'handoff',
            entry: () => matrix().handoff,
            key: 'dotcms:app:spec.matrix.handoff',
            area: 'sessionStorage',
            fallback: null,
            valid: 'saved',
            wrongShape: 42
        }
    ];

    describe.each(kinds)('$kind', ({ entry, key, area, fallback, valid, wrongShape }) => {
        const storage = () => (area === 'localStorage' ? localStorage : sessionStorage);

        it('reads the default when nothing is stored', () => {
            expect(dotStorage.get(entry())).toEqual(fallback);
        });

        it('reads the default when the stored value is not JSON', () => {
            storage().setItem(key, 'not json');

            expect(() => dotStorage.get(entry())).not.toThrow();
            expect(dotStorage.get(entry())).toEqual(fallback);
        });

        it('reads the default when the stored data has the wrong shape, and deletes it', () => {
            storage().setItem(key, JSON.stringify({ v: 2, at: 1, d: wrongShape }));

            expect(dotStorage.get(entry())).toEqual(fallback);
            expect(storage().getItem(key)).toBeNull();
        });

        it('reads the default for a value saved under an older version, and deletes it', () => {
            storage().setItem(key, JSON.stringify({ v: 1, at: 1, d: valid }));

            expect(dotStorage.get(entry())).toEqual(fallback);
            expect(storage().getItem(key)).toBeNull();
        });

        it('reads a valid value saved under the current version', () => {
            storage().setItem(key, JSON.stringify({ v: 2, at: 1, d: valid }));

            expect(dotStorage.get(entry())).toEqual(valid);
        });

        describe('when storage is blocked', () => {
            let unblock: () => void;

            beforeEach(() => {
                unblock = blockStorage(area);
            });

            afterEach(() => {
                unblock();
            });

            it('get, set and remove do not throw, and get reads the default', () => {
                expect(() => dotStorage.get(entry())).not.toThrow();
                expect(dotStorage.get(entry())).toEqual(fallback);
                expect(() => dotStorage.remove(entry())).not.toThrow();
            });

            it('set does not throw', () => {
                expect(() => dotStorage.set(entry(), valid)).not.toThrow();
            });
        });

        describe('when storage is full', () => {
            let setItem: MockInstance<Storage['setItem']>;

            beforeEach(() => {
                setItem = fillStorageCompletely();
            });

            afterEach(() => {
                setItem.mockRestore();
            });

            it('set does not throw, and get returns the value just set', () => {
                expect(() => dotStorage.set(entry(), valid)).not.toThrow();
                expect(dotStorage.get(entry())).toEqual(valid);
            });
        });
    });

    describe('contract', () => {
        it('reads null when nothing is stored', () => {
            expect(dotStorage.get(matrix().contract)).toBeNull();
        });

        describe('when storage is blocked', () => {
            let unblock: () => void;

            beforeEach(() => {
                unblock = blockStorage('localStorage');
            });

            afterEach(() => {
                unblock();
            });

            it('get, set and remove do not throw, and get reads null', () => {
                expect(() => dotStorage.get(matrix().contract)).not.toThrow();
                expect(dotStorage.get(matrix().contract)).toBeNull();
                expect(() => dotStorage.set(matrix().contract, 'value')).not.toThrow();
                expect(() => dotStorage.remove(matrix().contract)).not.toThrow();
            });
        });

        describe('when storage is full', () => {
            let setItem: MockInstance<Storage['setItem']>;

            beforeEach(() => {
                setItem = fillStorageCompletely();
            });

            afterEach(() => {
                setItem.mockRestore();
            });

            it('set does not throw, and get returns the value just set', () => {
                expect(() => dotStorage.set(matrix().contract, 'value')).not.toThrow();
                expect(dotStorage.get(matrix().contract)).toBe('value');
            });
        });
    });

    it('handoff take reads null and does not throw when session storage is blocked', () => {
        const unblock = blockStorage('sessionStorage');

        try {
            expect(() => dotStorage.take(matrix().handoff)).not.toThrow();
            expect(dotStorage.take(matrix().handoff)).toBeNull();
        } finally {
            unblock();
        }
    });
});

/**
 * An entry the registry index doesn't know is reported in development: the startup sweep
 * deletes the stored values of undeclared paths, so they would vanish on every load.
 */
describe('dotStorage: entries missing from the registry', () => {
    let consoleError: MockInstance<typeof console.error>;

    /** An entry whose path no `defineDotStorage` call declared. */
    function undeclared<T>(entry: DotStorageEntry<T>, path: string): DotStorageEntry<T> {
        return { ...entry, path };
    }

    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
        setDotStorageContext({ userId: USER_ID, loginAs: false });
        consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        sessionStorage.clear();
    });

    it('get reports the path and says the sweep deletes its stored values', () => {
        dotStorage.get(undeclared(preference('x'), 'spec.unregistered.get'));

        expect(consoleError).toHaveBeenCalledTimes(1);
        expect(consoleError.mock.calls[0][0]).toContain('"spec.unregistered.get"');
        expect(consoleError.mock.calls[0][0]).toContain('sweep');
    });

    it('set reports the path', () => {
        dotStorage.set(undeclared(preference('x'), 'spec.unregistered.set'), 'y');

        expect(consoleError).toHaveBeenCalledTimes(1);
        expect(consoleError.mock.calls[0][0]).toContain('"spec.unregistered.set"');
    });

    it('remove reports the path', () => {
        dotStorage.remove(undeclared(preference('x'), 'spec.unregistered.remove'));

        expect(consoleError).toHaveBeenCalledTimes(1);
        expect(consoleError.mock.calls[0][0]).toContain('"spec.unregistered.remove"');
    });

    it('take reports the path once', () => {
        dotStorage.take(undeclared(handoff(asString), 'spec.unregistered.take'));

        expect(consoleError).toHaveBeenCalledTimes(1);
        expect(consoleError.mock.calls[0][0]).toContain('"spec.unregistered.take"');
    });

    it('reports a path only once, however often it is used', () => {
        const entry = undeclared(preference('x'), 'spec.unregistered.once');

        dotStorage.get(entry);
        dotStorage.set(entry, 'y');
        dotStorage.get(entry);
        dotStorage.remove(entry);

        expect(consoleError).toHaveBeenCalledTimes(1);
    });

    it('reports nothing for a declared entry', () => {
        dotStorage.set(view, 'list');
        dotStorage.get(view);
        dotStorage.remove(view);

        expect(consoleError).not.toHaveBeenCalled();
    });

    it('still reads and writes the undeclared entry', () => {
        const entry = undeclared(preference('x', { scope: 'app' }), 'spec.unregistered.works');

        dotStorage.set(entry, 'y');

        expect(dotStorage.get(entry)).toBe('y');
        expect(localStorage.getItem('dotcms:app:spec.unregistered.works')).not.toBeNull();
    });
});
