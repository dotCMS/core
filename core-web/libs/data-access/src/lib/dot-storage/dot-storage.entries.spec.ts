import {
    afterEach,
    beforeEach,
    describe,
    expect,
    expectTypeOf,
    it,
    MockInstance,
    vi
} from 'vitest';

import { DotPaletteViewMode } from '@dotcms/dotcms-models';

import {
    asArrayOf,
    asBoolean,
    asNumber,
    asRecordOf,
    asString,
    cache,
    contract,
    DotStorageEntry,
    handoff,
    history,
    oneOf,
    preference
} from './dot-storage.entries';

/**
 * Entry builders and checks (spec User Story 4, FR-002, FR-003).
 *
 * The type tests at the bottom are checked by the compiler, not by Vitest: run
 * `pnpm exec tsc --noEmit -p libs/data-access/tsconfig.spec.json` and look for errors in this
 * file. A `@ts-expect-error` that is no longer needed is itself an error.
 */
describe('dot-storage entries', () => {
    describe('checks', () => {
        it('asBoolean accepts true and false and rejects anything else', () => {
            expect(asBoolean(true)).toBe(true);
            expect(asBoolean(false)).toBe(false);
            expect(asBoolean('true')).toBeUndefined();
            expect(asBoolean(1)).toBeUndefined();
            expect(asBoolean(null)).toBeUndefined();
        });

        it('asString accepts text, including empty text, and rejects anything else', () => {
            expect(asString('grid')).toBe('grid');
            expect(asString('')).toBe('');
            expect(asString(1)).toBeUndefined();
            expect(asString(null)).toBeUndefined();
        });

        it('asNumber accepts finite numbers and rejects NaN, Infinity and numeric text', () => {
            expect(asNumber(0)).toBe(0);
            expect(asNumber(-1.5)).toBe(-1.5);
            expect(asNumber(Number.NaN)).toBeUndefined();
            expect(asNumber(Number.POSITIVE_INFINITY)).toBeUndefined();
            expect(asNumber(Number.NEGATIVE_INFINITY)).toBeUndefined();
            expect(asNumber('1')).toBeUndefined();
        });

        it('oneOf accepts its members and rejects other values', () => {
            const check = oneOf('grid', 'list');

            expect(check('grid')).toBe('grid');
            expect(check('list')).toBe('list');
            expect(check('tiles')).toBeUndefined();
            expect(check(undefined)).toBeUndefined();
        });

        it('asArrayOf accepts an array whose items all pass', () => {
            expect(asArrayOf(asString)(['a', 'b'])).toEqual(['a', 'b']);
            expect(asArrayOf(asString)([])).toEqual([]);
        });

        it('asArrayOf rejects the whole array when one item fails, and rejects non-arrays', () => {
            expect(asArrayOf(asString)(['a', 1])).toBeUndefined();
            expect(asArrayOf(asString)('a')).toBeUndefined();
            expect(asArrayOf(asString)(null)).toBeUndefined();
        });

        it('asRecordOf accepts a plain object whose values all pass', () => {
            expect(asRecordOf(asBoolean)({ a: true, b: false })).toEqual({ a: true, b: false });
            expect(asRecordOf(asBoolean)({})).toEqual({});
        });

        it('asRecordOf rejects arrays, null, non-objects and objects with a failing value', () => {
            expect(asRecordOf(asBoolean)([true])).toBeUndefined();
            expect(asRecordOf(asBoolean)(null)).toBeUndefined();
            expect(asRecordOf(asBoolean)('a')).toBeUndefined();
            expect(asRecordOf(asBoolean)({ a: 'yes' })).toBeUndefined();
        });
    });

    describe('preference', () => {
        it('defaults to long-lived, per-user storage at version 1', () => {
            const entry = preference(false);

            expect(entry.kind).toBe('preference');
            expect(entry.defaultValue).toBe(false);
            expect(entry.area).toBe('local');
            expect(entry.scope).toBe('user');
            expect(entry.version).toBe(1);
        });

        it('checks a plain default with the matching built-in check', () => {
            expect(preference(false).check(true)).toBe(true);
            expect(preference(false).check('true')).toBeUndefined();
            expect(preference(0).check(3)).toBe(3);
            expect(preference(0).check(Number.NaN)).toBeUndefined();
            expect(preference('').check('x')).toBe('x');
            expect(preference('').check(1)).toBeUndefined();
        });

        it('uses the check it is given', () => {
            const entry = preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'));

            expect(entry.defaultValue).toBe('grid');
            expect(entry.check('list')).toBe('list');
            expect(entry.check('tiles')).toBeUndefined();
        });

        it('lets scope and version be overridden', () => {
            const entry = preference(false, { scope: 'app', version: 2 });

            expect(entry.scope).toBe('app');
            expect(entry.version).toBe(2);
            expect(entry.area).toBe('local');
        });

        it('lets options be overridden next to a check', () => {
            const entry = preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'), {
                area: 'session',
                version: 3
            });

            expect(entry.area).toBe('session');
            expect(entry.version).toBe(3);
            expect(entry.scope).toBe('user');
        });
    });

    /**
     * The other four kinds (spec User Story 5). Their declaration mistakes are reported with
     * `console.error`, which is silenced and checked here.
     */
    describe('the other kinds', () => {
        let consoleError: MockInstance<typeof console.error>;

        beforeEach(() => {
            consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
        });

        afterEach(() => {
            vi.restoreAllMocks();
        });

        describe('history', () => {
            it('defaults to long-lived, per-user storage', () => {
                const entry = history<string[]>([], asArrayOf(asString));

                expect(entry.kind).toBe('history');
                expect(entry.defaultValue).toEqual([]);
                expect(entry.area).toBe('local');
                expect(entry.scope).toBe('user');
                expect(entry.version).toBe(1);
                expect(entry.max).toBeUndefined();
            });

            it('keeps a positive integer max', () => {
                const entry = history<string[]>([], asArrayOf(asString), { max: 3 });

                expect(entry.max).toBe(3);
                expect(consoleError).not.toHaveBeenCalled();
            });

            it('reports a max of 0 and ignores it', () => {
                const entry = history<string[]>([], asArrayOf(asString), { max: 0 });

                expect(entry.max).toBeUndefined();
                expect(consoleError).toHaveBeenCalledTimes(1);
            });

            it('reports a max that is not a whole number and ignores it', () => {
                const entry = history<string[]>([], asArrayOf(asString), { max: 1.5 });

                expect(entry.max).toBeUndefined();
                expect(consoleError).toHaveBeenCalledTimes(1);
            });
        });

        describe('cache', () => {
            it('defaults to long-lived storage shared by everyone', () => {
                const entry = cache('');

                expect(entry.kind).toBe('cache');
                expect(entry.area).toBe('local');
                expect(entry.scope).toBe('app');
                expect(entry.check('x')).toBe('x');
                expect(entry.check(1)).toBeUndefined();
            });
        });

        describe('handoff', () => {
            it('defaults to tab-only storage shared by everyone, with null as its default', () => {
                const entry = handoff(asRecordOf(asString));

                expect(entry.kind).toBe('handoff');
                expect(entry.area).toBe('session');
                expect(entry.scope).toBe('app');
                expect(entry.defaultValue).toBeNull();
                expect(entry.check({ a: 'b' })).toEqual({ a: 'b' });
                expect(entry.check({ a: 1 })).toBeUndefined();
            });
        });

        describe('contract', () => {
            it('is shared by everyone, lives in the area it declares, and keeps its raw key', () => {
                const local = contract('spec-entries-contract', { area: 'local' });
                const session = contract('spec-entries-contract-session', { area: 'session' });

                expect(local.kind).toBe('contract');
                expect(local.scope).toBe('app');
                expect(local.area).toBe('local');
                expect(local.rawKey).toBe('spec-entries-contract');
                expect(local.defaultValue).toBeNull();
                expect(session.area).toBe('session');
                expect(consoleError).not.toHaveBeenCalled();
            });

            it('uses the check it is given', () => {
                const entry = contract('spec-entries-contract-checked', asBoolean, {
                    area: 'local'
                });

                expect(entry.check(true)).toBe(true);
                expect(entry.check('true')).toBeUndefined();
            });

            it('reports a raw key that starts with dotcms:', () => {
                contract('dotcms:spec-entries-contract', { area: 'local' });

                expect(consoleError).toHaveBeenCalledTimes(1);
            });
        });
    });

    describe('types (checked by tsc)', () => {
        it('widens a plain literal default to its base type', () => {
            expectTypeOf(preference(false)).toEqualTypeOf<DotStorageEntry<boolean>>();
            expectTypeOf(preference(0)).toEqualTypeOf<DotStorageEntry<number>>();
            expectTypeOf(preference('grid')).toEqualTypeOf<DotStorageEntry<string>>();
        });

        it('keeps a literal union when the type is given with a check', () => {
            expectTypeOf(
                preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'))
            ).toEqualTypeOf<DotStorageEntry<DotPaletteViewMode>>();
        });

        it('types oneOf as the union of its values', () => {
            expectTypeOf(oneOf('grid', 'list')).returns.toEqualTypeOf<
                'grid' | 'list' | undefined
            >();
        });

        it('refuses a history default that is not an array', () => {
            // @ts-expect-error a history default must be an array
            const declareWithText = () => history('recent', asString);
            const declareWithArray = () => history<string[]>([], asArrayOf(asString));

            expect(declareWithText).toBeTypeOf('function');
            expect(declareWithArray).toBeTypeOf('function');
        });

        it('types handoff and contract values as nullable', () => {
            expectTypeOf(handoff(asString)).toEqualTypeOf<DotStorageEntry<string | null>>();
            expectTypeOf(contract('spec-entries-type', { area: 'local' })).toEqualTypeOf<
                DotStorageEntry<string | null>
            >();
        });

        it('refuses a default that is not a plain value unless a check is given', () => {
            // @ts-expect-error an object default needs a check
            const declareWithoutCheck = () => preference({ a: 1 });
            const declareWithCheck = () =>
                preference({ a: 1 }, (raw) =>
                    typeof raw === 'object' && raw !== null ? { a: 1 } : undefined
                );

            expect(declareWithoutCheck).toBeTypeOf('function');
            expect(declareWithCheck).toBeTypeOf('function');
        });
    });
});
