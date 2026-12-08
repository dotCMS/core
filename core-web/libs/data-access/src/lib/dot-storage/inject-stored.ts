import { linkedSignal, untracked, WritableSignal } from '@angular/core';

import { dotStorage, dotStorageRevision } from './dot-storage.core';
import { DotStorageEntry } from './dot-storage.entries';

/**
 * Whether two stored values are the same. Stored values are JSON by construction. Not part of
 * the public API.
 */
export function sameJson(a: unknown, b: unknown): boolean {
    return JSON.stringify(a) === JSON.stringify(b);
}

/**
 * A writable signal holding a stored entry's value, for Angular components and services.
 *
 * - It starts from the stored value, or the entry's default when nothing valid is stored.
 * - `set` and `update` save the new value through `dotStorage` before showing it.
 * - It re-reads whenever the value may have changed elsewhere: a `dotStorage.set` or `remove`
 *   in this tab, a change another tab made, or a change of signed-in user or Login As state.
 *   It notifies its readers only when the value it reads is different (compared as JSON), so
 *   saving another entry doesn't look like a change to this one.
 * - During Login As, a per-user value changes on screen but isn't saved, so the admin's own
 *   choices stay as they were; it goes back to the admin's value when Login As ends.
 *
 * @example
 * readonly view = injectStored(DOT_STORAGE.uve.palette.layout);
 * // template: @if (view() === 'list') { … }
 * // handler:  this.view.set('grid');
 *
 * @param entry - A declared entry, from `DOT_STORAGE`
 * @returns A signal that reads and writes the entry
 */
export function injectStored<T>(entry: DotStorageEntry<T>): WritableSignal<T> {
    const stored = linkedSignal(
        () => {
            dotStorageRevision();

            return dotStorage.get(entry);
        },
        { equal: sameJson }
    );
    const showLocally = stored.set.bind(stored);

    stored.set = (value: T): void => {
        dotStorage.set(entry, value);
        showLocally(value);
    };
    stored.update = (updateFn: (current: T) => T): void => {
        stored.set(updateFn(untracked(stored)));
    };

    return stored;
}
