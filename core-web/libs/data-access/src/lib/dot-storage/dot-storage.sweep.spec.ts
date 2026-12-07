import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Imported from the public barrel: the sweep is part of the public API (contracts/dot-storage-api.md).
import {
    asString,
    cache,
    contract,
    defineDotStorage,
    handoff,
    preference,
    sweepDotStorage
} from './index';

/**
 * Entries used only by this file; paths start with `spec.sweep.`. Importing the barrel also
 * declares the real `DOT_STORAGE` entries, so their keys must survive the sweep too.
 */
defineDotStorage({
    spec: {
        sweep: {
            /** Per user, local. */
            perUser: preference('grid'),
            /** Shared, local. */
            shared: cache(''),
            /** Shared, session. */
            tab: handoff(asString),
            /** Stored under its raw key. */
            legacy: contract('spec-sweep-legacy', { area: 'local' })
        }
    }
});

/** A stored value in the format dot-storage writes. */
function envelope(data: unknown): string {
    return JSON.stringify({ v: 1, at: 1, d: data });
}

/** Seeds every key in `keys` into `storage` with a valid stored value. */
function seed(storage: Storage, keys: readonly string[]): void {
    for (const key of keys) {
        storage.setItem(key, envelope('value'));
    }
}

/** Which of `keys` are still in `storage`. */
function remaining(storage: Storage, keys: readonly string[]): string[] {
    return keys.filter((key) => storage.getItem(key) !== null);
}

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
 * The startup sweep deletes `dotcms:` keys the registry doesn't declare, and touches nothing
 * else (spec User Story 6, FR-014, FR-021; research R3).
 */
describe('sweepDotStorage', () => {
    beforeEach(() => {
        localStorage.clear();
        sessionStorage.clear();
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        sessionStorage.clear();
    });

    describe('deletes', () => {
        it('a dotcms: key whose path is not declared, in both storages', () => {
            seed(localStorage, ['dotcms:app:does.not.exist', 'dotcms:u=a:does.not.exist']);
            seed(sessionStorage, ['dotcms:app:does.not.exist']);

            sweepDotStorage();

            expect(Object.keys(localStorage)).toEqual([]);
            expect(Object.keys(sessionStorage)).toEqual([]);
        });

        it('a per-user path stored under app, and a shared path stored under a user', () => {
            const mismatched = ['dotcms:app:spec.sweep.perUser', 'dotcms:u=a:spec.sweep.shared'];
            seed(localStorage, mismatched);

            sweepDotStorage();

            expect(remaining(localStorage, mismatched)).toEqual([]);
        });

        it('a declared key found in the other storage', () => {
            seed(sessionStorage, ['dotcms:u=a:spec.sweep.perUser', 'dotcms:app:spec.sweep.shared']);
            seed(localStorage, ['dotcms:app:spec.sweep.tab']);

            sweepDotStorage();

            expect(Object.keys(sessionStorage)).toEqual([]);
            expect(Object.keys(localStorage)).toEqual([]);
        });

        it('a dotcms: key with no scope, or a scope that is neither app nor u=', () => {
            const malformed = [
                'dotcms:',
                'dotcms:spec.sweep.perUser',
                'dotcms:x=a:spec.sweep.perUser'
            ];
            seed(localStorage, malformed);

            sweepDotStorage();

            expect(remaining(localStorage, malformed)).toEqual([]);
        });

        it('a dotcms: key with an empty scope, a scope and no path, or an empty path', () => {
            const malformed = ['dotcms::spec.sweep.shared', 'dotcms:app', 'dotcms:app:'];
            seed(localStorage, malformed);

            sweepDotStorage();

            expect(remaining(localStorage, malformed)).toEqual([]);
        });
    });

    describe('keeps', () => {
        it('declared keys for several users, and declared shared keys in their own storage', () => {
            const local = [
                'dotcms:u=a:spec.sweep.perUser',
                'dotcms:u=b:spec.sweep.perUser',
                'dotcms:u=a:uve.palette.layout',
                'dotcms:app:spec.sweep.shared'
            ];
            seed(localStorage, local);
            seed(sessionStorage, ['dotcms:app:spec.sweep.tab']);

            sweepDotStorage();

            expect(remaining(localStorage, local)).toEqual(local);
            expect(sessionStorage.getItem('dotcms:app:spec.sweep.tab')).not.toBeNull();
        });

        it('the old pre-change names, untouched', () => {
            localStorage.setItem('dot-uve-palette-layout-mode', 'list');
            localStorage.setItem('dot-uve-palette-sort-options', '{"orderby":"name"}');
            localStorage.setItem('dot-favorite-content-types', '[]');

            sweepDotStorage();

            expect(localStorage.getItem('dot-uve-palette-layout-mode')).toBe('list');
            expect(localStorage.getItem('dot-uve-palette-sort-options')).toBe('{"orderby":"name"}');
            expect(localStorage.getItem('dot-favorite-content-types')).toBe('[]');
        });

        it("a contract's raw key and unrelated keys", () => {
            localStorage.setItem('spec-sweep-legacy', 'legacy value');
            localStorage.setItem('some-other-app', 'x');
            localStorage.setItem('dotcms-theme', 'dark');
            sessionStorage.setItem('some-other-app', 'y');

            sweepDotStorage();

            expect(localStorage.getItem('spec-sweep-legacy')).toBe('legacy value');
            expect(localStorage.getItem('some-other-app')).toBe('x');
            expect(localStorage.getItem('dotcms-theme')).toBe('dark');
            expect(sessionStorage.getItem('some-other-app')).toBe('y');
        });

        it('every value as it was: the sweep only deletes, it never writes', () => {
            seed(localStorage, ['dotcms:u=a:spec.sweep.perUser', 'dotcms:app:does.not.exist']);
            const setItem = vi.spyOn(Storage.prototype, 'setItem');

            sweepDotStorage();

            expect(setItem).not.toHaveBeenCalled();
            expect(localStorage.getItem('dotcms:u=a:spec.sweep.perUser')).toBe(envelope('value'));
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

        it('does not throw, and still sweeps the storage that works', () => {
            seed(sessionStorage, ['dotcms:app:does.not.exist']);

            expect(() => sweepDotStorage()).not.toThrow();
            expect(Object.keys(sessionStorage)).toEqual([]);
        });
    });

    describe('when storage refuses a removal', () => {
        afterEach(() => {
            vi.restoreAllMocks();
        });

        it('logs what failed and the key with console.debug, in development', () => {
            seed(localStorage, ['dotcms:app:does.not.exist']);
            const refusal = new DOMException('The operation is insecure.', 'SecurityError');
            vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => {
                throw refusal;
            });
            const debug = vi.spyOn(console, 'debug').mockImplementation(() => undefined);

            sweepDotStorage();

            expect(debug).toHaveBeenCalledWith(
                expect.stringContaining('dotcms:app:does.not.exist'),
                refusal
            );
        });
    });
});
