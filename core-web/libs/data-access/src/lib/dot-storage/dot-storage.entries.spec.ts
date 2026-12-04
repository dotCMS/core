import { describe, expect, expectTypeOf, it } from 'vitest';

import { DotPaletteViewMode } from '@dotcms/dotcms-models';

import {
    asArrayOf,
    asBoolean,
    asNumber,
    asRecordOf,
    asString,
    DotStorageEntry,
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
