import { patchState, signalStoreFeature, type, withHooks } from '@ngrx/signals';

import { effect, Signal, untracked } from '@angular/core';

import { DotStorageEntry, StoredValue } from './dot-storage.entries';
import { injectStored, sameJson } from './inject-stored';

/** Stored entries by the name of the state field each one keeps. */
type StoredStateEntries = Record<string, DotStorageEntry<unknown>>;

/**
 * SignalStore feature that keeps top-level state fields in dot-storage.
 *
 * For each field in `entries`:
 * - on init, the field takes the stored value (the entry's default when nothing valid is stored);
 * - when the field changes, the new value is saved;
 * - when the stored value changes elsewhere (`dotStorage`, another tab, a change of signed-in
 *   user or Login As state), the field is patched.
 *
 * During Login As, per-user fields still change in the store but aren't saved, so the admin's
 * own choices stay as they were.
 *
 * Values are compared as JSON, so a value that came from storage is not written back, and a
 * saved value does not patch the state again.
 *
 * The store's state must declare every mapped field with the entry's value type; a field of
 * another type doesn't compile. Nested fields aren't supported: lift them to the top level.
 *
 * @example
 * export const PaletteStore = signalStore(
 *     withState({ layoutMode: 'grid' as DotPaletteViewMode }),
 *     withStoredState({ layoutMode: DOT_STORAGE.uve.palette.layout })
 * );
 *
 * @param entries - The stored entry for each state field to keep
 * @returns The feature
 */
export function withStoredState<M extends StoredStateEntries>(entries: M) {
    return signalStoreFeature(
        { state: type<{ [K in keyof M]: StoredValue<M[K]> }>() },
        withHooks({
            onInit(store) {
                const fields = store as unknown as Record<string, Signal<unknown>>;
                const patch = (values: Record<string, unknown>): void => {
                    patchState(store as Parameters<typeof patchState>[0], values);
                };
                const patchField = (field: string, value: unknown): void => {
                    patch({ [field]: value });
                };
                const storedFields = Object.entries(entries).map(
                    ([field, entry]) => [field, injectStored(entry)] as const
                );

                // Load every stored field in one state change, so nothing sees a half-loaded store.
                patch(Object.fromEntries(storedFields.map(([field, stored]) => [field, stored()])));

                // The effects are created once, here in onInit, two per field. Each compares the
                // values as JSON before writing, so a write in one direction can't loop back.
                for (const [field, stored] of storedFields) {
                    // Storage to state: runs when the stored value changes.
                    effect(() => {
                        const value = stored();

                        if (!sameJson(value, untracked(fields[field]))) {
                            patchField(field, value);
                        }
                    });

                    // State to storage: runs when the field changes.
                    effect(() => {
                        const value = fields[field]();

                        if (!sameJson(value, untracked(stored))) {
                            stored.set(value);
                        }
                    });
                }
            }
        })
    );
}
