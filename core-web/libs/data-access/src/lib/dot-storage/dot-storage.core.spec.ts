import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { dotStorage, setDotStorageContext } from './dot-storage.core';
import { oneOf, preference } from './dot-storage.entries';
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
            flag: preference(false, { scope: 'app' })
        }
    }
});

const { view, flag } = TEST_STORAGE.spec.core;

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

    describe('switching users', () => {
        it("shows the next user the default and keeps the previous user's value", () => {
            setDotStorageContext({ userId: USER_A, loginAs: false });
            dotStorage.set(view, 'list');

            setDotStorageContext({ userId: USER_B, loginAs: false });

            expect(dotStorage.get(view)).toBe('grid');
            expect(localStorage.getItem(KEY_A)).not.toBeNull();
        });

        it("returns the previous user's value when they come back", () => {
            setDotStorageContext({ userId: USER_A, loginAs: false });
            dotStorage.set(view, 'list');
            setDotStorageContext({ userId: USER_B, loginAs: false });

            setDotStorageContext({ userId: USER_A, loginAs: false });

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

    it("ending Login As drops the in-memory value and shows the admin's saved value", () => {
        dotStorage.set(view, 'grid');
        expect(dotStorage.get(view)).toBe('grid');

        setDotStorageContext({ userId: ADMIN, loginAs: false });

        expect(dotStorage.get(view)).toBe('list');
        expect(localStorage.getItem(ADMIN_KEY)).toBe(ADMIN_SAVED);
    });
});
