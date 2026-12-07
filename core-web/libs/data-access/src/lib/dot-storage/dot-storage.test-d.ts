import { signalStore, withState } from '@ngrx/signals';
import { describe, expectTypeOf, it } from 'vitest';

import { DotPaletteViewMode } from '@dotcms/dotcms-models';

import {
    asArrayOf,
    asString,
    contract,
    DotStorageEntry,
    handoff,
    history,
    oneOf,
    preference
} from './dot-storage.entries';
import { withStoredState } from './with-stored-state.feature';

/**
 * Type-level tests for dot-storage (spec FR-003, FR-013). Vitest runs this file through the
 * TypeScript compiler (`typecheck` in `libs/data-access/vite.config.mts`) and never executes it:
 * a failed `expectTypeOf`, or a `@ts-expect-error` whose line compiles, fails `nx test
 * data-access`.
 */
describe('dot-storage entry types', () => {
    it('widens a plain literal default to its base type', () => {
        expectTypeOf(preference(false)).toEqualTypeOf<DotStorageEntry<boolean>>();
        expectTypeOf(preference(0)).toEqualTypeOf<DotStorageEntry<number>>();
        expectTypeOf(preference('grid')).toEqualTypeOf<DotStorageEntry<string>>();
    });

    it('keeps a literal union when the type is given with a check', () => {
        expectTypeOf(preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'))).toEqualTypeOf<
            DotStorageEntry<DotPaletteViewMode>
        >();
    });

    it('types oneOf as the union of its values', () => {
        expectTypeOf(oneOf('grid', 'list')).returns.toEqualTypeOf<'grid' | 'list' | undefined>();
    });

    it('accepts an array history default and refuses any other', () => {
        expectTypeOf(history<string[]>([], asArrayOf(asString))).toEqualTypeOf<
            DotStorageEntry<string[]>
        >();

        // @ts-expect-error a history default must be an array
        history('recent', asString);
    });

    it('types handoff and contract values as nullable', () => {
        expectTypeOf(handoff(asString)).toEqualTypeOf<DotStorageEntry<string | null>>();
        expectTypeOf(contract('spec-entries-type', { area: 'local' })).toEqualTypeOf<
            DotStorageEntry<string | null>
        >();
    });

    it('accepts a default that is not a plain value only with a check', () => {
        expectTypeOf(
            preference({ a: 1 }, (raw) =>
                typeof raw === 'object' && raw !== null ? { a: 1 } : undefined
            )
        ).toEqualTypeOf<DotStorageEntry<{ a: number }>>();

        // @ts-expect-error an object default needs a check
        preference({ a: 1 });
    });
});

describe('withStoredState types', () => {
    const entries = { layout: preference<DotPaletteViewMode>('grid', oneOf('grid', 'list')) };

    it('accepts a state field with the entry type', () => {
        signalStore(withState({ layout: 'grid' as DotPaletteViewMode }), withStoredState(entries));
    });

    it('refuses a state field whose type differs from the entry', () => {
        // @ts-expect-error `layout` is a number in the state, but the entry holds a view mode
        signalStore(withState({ layout: 0 }), withStoredState(entries));
    });
});
