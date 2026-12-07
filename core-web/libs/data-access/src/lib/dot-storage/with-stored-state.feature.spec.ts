import {
    patchState,
    signalStore,
    watchState,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { TestBed } from '@angular/core/testing';

import { DotPaletteViewMode } from '@dotcms/dotcms-models';
import { asNumber, asRecordOf, oneOf } from '@dotcms/utils';

import { dotStorage, setDotStorageContext } from './dot-storage.core';
import { preference } from './dot-storage.entries';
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

/** An object-valued entry, and one the stores don't keep, saved to make the others re-read. */
const objectEntries = defineDotStorage({
    spec: {
        storedStateObject: {
            range: preference<Record<string, number>>({ from: 0 }, asRecordOf(asNumber)),
            unrelated: preference('')
        }
    }
}).spec.storedStateObject;

/** A store with one object-valued stored field. */
const ObjectStore = signalStore(
    withState({ range: { from: 0 } as Record<string, number> }),
    withStoredState({ range: objectEntries.range }),
    withMethods((store) => ({
        setRange(value: Record<string, number>): void {
            patchState(store, { range: value });
        }
    }))
);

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
 * Keeping SignalStore fields in storage (spec User Story 1, FR-013). The state-type check is
 * tested in `dot-storage.test-d.ts`.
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

    it('loads every stored field with one state change on init', () => {
        /** Every state the store goes through, from the moment it exists. */
        const states: unknown[] = [];
        const TwoFieldStore = signalStore(
            withState({
                layout: 'grid' as DotPaletteViewMode,
                range: { from: 0 } as Record<string, number>
            }),
            // Runs before withStoredState's onInit, so it sees the initial load.
            withHooks({
                onInit(store) {
                    watchState(store, (state) => states.push(state));
                }
            }),
            withStoredState({ layout, range: objectEntries.range })
        );
        dotStorage.set(layout, 'list');
        dotStorage.set(objectEntries.range, { from: 3 });

        TestBed.runInInjectionContext(() => new TwoFieldStore());

        // The first state is the one watchState reports at once; then a single load.
        expect(states).toEqual([
            { layout: 'grid', range: { from: 0 } },
            { layout: 'list', range: { from: 3 } }
        ]);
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

    describe('with an object-valued field', () => {
        let objectSpectator: SpectatorService<InstanceType<typeof ObjectStore>>;

        const createObjectStore = createServiceFactory({
            service: ObjectStore,
            providers: [ObjectStore]
        });

        beforeEach(() => {
            // A saved value: each read parses it into a new object.
            dotStorage.set(objectEntries.range, { from: 1 });
            objectSpectator = createObjectStore();
            objectSpectator.flushEffects();
        });

        it('keeps a field change when another entry is saved before effects run', () => {
            const store = objectSpectator.service;

            store.setRange({ from: 5 });
            dotStorage.set(objectEntries.unrelated, 'saved elsewhere');
            objectSpectator.flushEffects();

            expect(store.range()).toEqual({ from: 5 });
            expect(dotStorage.get(objectEntries.range)).toEqual({ from: 5 });
        });

        it('does not patch the field when another entry is saved', () => {
            const store = objectSpectator.service;
            const before = store.range();

            dotStorage.set(objectEntries.unrelated, 'saved elsewhere');
            objectSpectator.flushEffects();

            expect(store.range()).toBe(before);
        });
    });
});
