import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WritableSignal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { oneOf } from '@dotcms/utils';

import { dotStorage, setDotStorageContext } from './dot-storage.core';
import { preference } from './dot-storage.entries';
import { defineDotStorage } from './dot-storage.registry';
import { injectStored } from './inject-stored';

type View = 'grid' | 'list';

/** Entries used only by this file; paths start with `spec.injectStored.`. */
const { view } = defineDotStorage({
    spec: { injectStored: { view: preference<View>('grid', oneOf('grid', 'list')) } }
}).spec.injectStored;

const KEY_U1 = 'dotcms:u=u1:spec.injectStored.view';

/** A stored value in the format dot-storage writes, as another tab would leave it. */
function envelope(data: unknown): string {
    return JSON.stringify({ v: 1, at: 1, d: data });
}

/** Tells this tab that another tab changed `key`, the way the browser does. */
function storageEventFromAnotherTab(key: string | null): void {
    window.dispatchEvent(
        new StorageEvent('storage', {
            key,
            newValue: key ? localStorage.getItem(key) : null,
            storageArea: localStorage
        })
    );
}

/** Creates the signal inside an injection context, as a component or service would. */
function createStored(): WritableSignal<View> {
    return TestBed.runInInjectionContext(() => injectStored(view));
}

/**
 * The reactive value for Angular code (spec User Story 1, FR-013).
 */
describe('injectStored', () => {
    beforeEach(() => {
        // Start as a page load does, with no user, so no test inherits a user switch.
        setDotStorageContext({ userId: null, loginAs: false });
        localStorage.clear();
        setDotStorageContext({ userId: 'u1', loginAs: false });
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
    });

    it('starts from the stored value', () => {
        dotStorage.set(view, 'list');

        expect(createStored()()).toBe('list');
    });

    it('starts from the default when nothing is stored', () => {
        expect(createStored()()).toBe('grid');
    });

    it('writes through on set', () => {
        const stored = createStored();

        stored.set('list');

        expect(stored()).toBe('list');
        expect(dotStorage.get(view)).toBe('list');
        expect(JSON.parse(localStorage.getItem(KEY_U1) ?? 'null')).toMatchObject({ d: 'list' });
    });

    it('writes through on update', () => {
        const stored = createStored();

        stored.update((current) => (current === 'grid' ? 'list' : 'grid'));

        expect(stored()).toBe('list');
        expect(dotStorage.get(view)).toBe('list');
    });

    it('follows a dotStorage.set made elsewhere in this tab', () => {
        const stored = createStored();
        expect(stored()).toBe('grid');

        dotStorage.set(view, 'list');

        expect(stored()).toBe('list');
    });

    it('follows a change another tab made to its key', () => {
        const stored = createStored();
        expect(stored()).toBe('grid');

        localStorage.setItem(KEY_U1, envelope('list'));
        storageEventFromAnotherTab(KEY_U1);

        expect(stored()).toBe('list');
    });

    it('re-reads when another tab clears storage (an event with no key)', () => {
        dotStorage.set(view, 'list');
        const stored = createStored();
        expect(stored()).toBe('list');

        localStorage.clear();
        storageEventFromAnotherTab(null);

        expect(stored()).toBe('grid');
    });

    it("re-reads the new user's value when the user changes", () => {
        dotStorage.set(view, 'list');
        const stored = createStored();
        expect(stored()).toBe('list');

        setDotStorageContext({ userId: 'u2', loginAs: false });
        expect(stored()).toBe('grid');

        setDotStorageContext({ userId: 'u1', loginAs: false });
        expect(stored()).toBe('list');
    });

    describe('during Login As (spec User Story 3)', () => {
        const KEY_ADMIN = 'dotcms:u=admin:spec.injectStored.view';

        beforeEach(() => {
            localStorage.setItem(KEY_ADMIN, envelope('list'));
            setDotStorageContext({ userId: 'admin', loginAs: true });
        });

        it('set updates the signal and writes nothing', () => {
            const stored = createStored();
            expect(stored()).toBe('list');
            const setItem = vi.spyOn(Storage.prototype, 'setItem');

            stored.set('grid');

            expect(stored()).toBe('grid');
            expect(setItem).not.toHaveBeenCalled();
            expect(localStorage.getItem(KEY_ADMIN)).toBe(envelope('list'));
        });

        it('shows the saved value again once Login As ends', () => {
            const stored = createStored();
            stored.set('grid');

            setDotStorageContext({ userId: 'admin', loginAs: false });

            expect(stored()).toBe('list');
        });
    });

    it('ignores an event for a key that is not dot-storage', () => {
        const stored = createStored();
        expect(stored()).toBe('grid');

        localStorage.setItem('other-key', 'value');

        expect(() => storageEventFromAnotherTab('other-key')).not.toThrow();
        expect(stored()).toBe('grid');
    });
});
