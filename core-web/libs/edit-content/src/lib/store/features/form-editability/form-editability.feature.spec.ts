import {
    patchState,
    signalStore,
    signalStoreFeature,
    type,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { computed } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import { withFormEditability } from './form-editability.feature';

import { initialRootState } from '../../edit-content.store';
import { EditContentState } from '../../edit-content.store.model';

/**
 * Stands in for `withLock`: the two lock computeds the feature reads, driven by plain state so
 * each row of the truth table can set them directly.
 */
function withTestLock() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withState({ testIsReadOnly: false, testIsPermissionsSettled: true }),
        withComputed((store) => ({
            isReadOnly: computed(() => store.testIsReadOnly()),
            isPermissionsSettled: computed(() => store.testIsPermissionsSettled())
        })),
        withMethods((store) => ({
            setScenario(scenario: {
                state: EditContentState['state'];
                isReadOnly: boolean;
                isPermissionsSettled: boolean;
            }): void {
                patchState(store, {
                    state: scenario.state,
                    testIsReadOnly: scenario.isReadOnly,
                    testIsPermissionsSettled: scenario.isPermissionsSettled
                });
            }
        }))
    );
}

const TestStore = signalStore(
    withState<EditContentState>(initialRootState),
    withTestLock(),
    withFormEditability()
);

describe('withFormEditability', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;

    const createStore = createServiceFactory({ service: TestStore });

    beforeEach(() => {
        spectator = createStore();
        store = spectator.service;
    });

    describe('isBusy', () => {
        it.each([
            [ComponentStatus.INIT, false],
            [ComponentStatus.LOADING, true],
            [ComponentStatus.LOADED, false],
            [ComponentStatus.SAVING, true],
            [ComponentStatus.IDLE, false],
            [ComponentStatus.ERROR, false]
        ])('should be %s -> %s', (state, expected) => {
            store.setScenario({ state, isReadOnly: false, isPermissionsSettled: true });

            expect(store.isBusy()).toBe(expected);
        });
    });

    describe('readOnlyReason', () => {
        it.each([
            // [isPermissionsSettled, isReadOnly, expected]
            [true, false, null],
            [true, true, 'no-permission'],
            [false, false, 'permissions-pending'],
            // Pending wins: until `_canlock` answers, "no permission" is not known yet.
            [false, true, 'permissions-pending']
        ])(
            'should be settled=%s readOnly=%s -> %s',
            (isPermissionsSettled, isReadOnly, expected) => {
                store.setScenario({
                    state: ComponentStatus.LOADED,
                    isReadOnly,
                    isPermissionsSettled
                });

                expect(store.readOnlyReason()).toBe(expected);
            }
        );
    });

    describe('isFormEditable', () => {
        it.each([
            // [state, isPermissionsSettled, isReadOnly, expected]
            [ComponentStatus.LOADED, true, false, true],
            [ComponentStatus.INIT, true, false, true],
            [ComponentStatus.ERROR, true, false, true],
            [ComponentStatus.LOADING, true, false, false],
            [ComponentStatus.SAVING, true, false, false],
            [ComponentStatus.LOADED, true, true, false],
            [ComponentStatus.LOADED, false, false, false],
            [ComponentStatus.SAVING, false, true, false]
        ])(
            'should be state=%s settled=%s readOnly=%s -> %s',
            (state, isPermissionsSettled, isReadOnly, expected) => {
                store.setScenario({ state, isReadOnly, isPermissionsSettled });

                expect(store.isFormEditable()).toBe(expected);
            }
        );

        it('should come back after a failed save (SAVING -> LOADED)', () => {
            store.setScenario({
                state: ComponentStatus.SAVING,
                isReadOnly: false,
                isPermissionsSettled: true
            });
            expect(store.isFormEditable()).toBe(false);

            store.setScenario({
                state: ComponentStatus.LOADED,
                isReadOnly: false,
                isPermissionsSettled: true
            });
            expect(store.isFormEditable()).toBe(true);
        });
    });
});
