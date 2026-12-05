import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { DotPaletteViewMode } from '@dotcms/dotcms-models';

import { dotStorage, setDotStorageContext } from './dot-storage.core';
import { oneOf, preference } from './dot-storage.entries';
import { defineDotStorage } from './dot-storage.registry';
import { withStoredState } from './with-stored-state.feature';

/** Entries used only by this file; paths start with `spec.storedState.`. */
const entries = {
    layout: defineDotStorage({
        spec: {
            storedState: {
                layout: preference<DotPaletteViewMode>('grid', oneOf('grid', 'list'))
            }
        }
    }).spec.storedState.layout
};

const { layout } = entries;

/** A store with one stored field (`layout`) and one that is not stored (`other`). */
const TestStore = signalStore(
    withState({ layout: 'grid' as DotPaletteViewMode, other: 0 }),
    withStoredState(entries),
    withMethods((store) => ({
        setLayout(value: DotPaletteViewMode): void {
            patchState(store, { layout: value });
        },
        setOther(value: number): void {
            patchState(store, { other: value });
        }
    }))
);

/**
 * Keeping SignalStore fields in storage (spec User Story 1, FR-013).
 */
describe('withStoredState', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;

    const createStore = createServiceFactory({
        service: TestStore,
        providers: [TestStore]
    });

    /** Creates the store and lets its storage effects run. */
    const create = () => {
        spectator = createStore();
        spectator.flushEffects();

        return spectator.service;
    };

    beforeEach(() => {
        localStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
    });

    it('hydrates the field from storage on init', () => {
        dotStorage.set(layout, 'list');

        const store = create();

        expect(store.layout()).toBe('list');
    });

    it('keeps the initial state when nothing is stored', () => {
        const store = create();

        expect(store.layout()).toBe('grid');
    });

    it('writes the field to storage when the state changes', () => {
        const store = create();

        store.setLayout('list');
        spectator.flushEffects();

        expect(dotStorage.get(layout)).toBe('list');
    });

    it('patches the state when storage changes from outside the store', () => {
        const store = create();

        dotStorage.set(layout, 'list');
        spectator.flushEffects();

        expect(store.layout()).toBe('list');
    });

    it('writes once per change, without a loop between state and storage', () => {
        const store = create();
        const setItem = vi.spyOn(Storage.prototype, 'setItem');

        store.setLayout('list');
        spectator.flushEffects();
        spectator.flushEffects();

        expect(setItem).toHaveBeenCalledTimes(1);
    });

    it('does not write when a field that is not stored changes', () => {
        const store = create();
        const setItem = vi.spyOn(Storage.prototype, 'setItem');

        store.setOther(1);
        spectator.flushEffects();

        expect(setItem).not.toHaveBeenCalled();
    });

    it('refuses a field whose type differs from the entry (checked by tsc)', () => {
        // @ts-expect-error `layout` is a number in the state, but the entry holds a view mode
        const mismatched = () => signalStore(withState({ layout: 0 }), withStoredState(entries));

        expect(mismatched).toBeTypeOf('function');
    });
});
