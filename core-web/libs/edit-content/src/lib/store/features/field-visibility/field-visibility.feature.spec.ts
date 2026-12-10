import { signalStore, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { withFieldVisibility } from './field-visibility.feature';

import { initialRootState } from '../../edit-content.store';
import { EditContentState } from '../../edit-content.store.model';

/** The feature over the editor's full root state, as the real store composes it. */
const TestStore = signalStore(withState<EditContentState>(initialRootState), withFieldVisibility());

describe('FieldVisibilityFeature', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;

    const createStore = createServiceFactory({
        service: TestStore
    });

    beforeEach(() => {
        spectator = createStore();
        store = spectator.service;
    });

    describe('initial state', () => {
        it('should have an empty hiddenFields record', () => {
            expect(store.hiddenFields()).toEqual({});
        });
    });

    describe('setFieldVisibility', () => {
        it('should add a field to hiddenFields when visible is false', () => {
            store.setFieldVisibility('myField', false);
            expect(store.hiddenFields()['myField']).toBe(true);
        });

        it('should remove a field from hiddenFields when visible is true', () => {
            store.setFieldVisibility('myField', false);
            expect(store.hiddenFields()['myField']).toBe(true);

            store.setFieldVisibility('myField', true);
            expect(store.hiddenFields()['myField']).toBeUndefined();
        });

        it('should handle multiple fields independently', () => {
            store.setFieldVisibility('fieldA', false);
            store.setFieldVisibility('fieldB', false);

            expect(store.hiddenFields()['fieldA']).toBe(true);
            expect(store.hiddenFields()['fieldB']).toBe(true);

            store.setFieldVisibility('fieldA', true);

            expect(store.hiddenFields()['fieldA']).toBeUndefined();
            expect(store.hiddenFields()['fieldB']).toBe(true);
        });

        it('should be a no-op when hiding an already hidden field', () => {
            store.setFieldVisibility('myField', false);
            const keysAfterFirst = Object.keys(store.hiddenFields()).length;

            store.setFieldVisibility('myField', false);
            expect(Object.keys(store.hiddenFields()).length).toBe(keysAfterFirst);
        });

        it('should be a no-op when showing an already visible field', () => {
            store.setFieldVisibility('myField', true);
            expect(Object.keys(store.hiddenFields()).length).toBe(0);
        });
    });
});
