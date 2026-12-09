import { signalStoreFeature, type, withComputed } from '@ngrx/signals';

import { computed, Signal } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import { EditContentState } from '../../edit-content.store.model';

/**
 * Why the form is read-only regardless of what the editor is doing:
 * - `no-permission`: the backend says the user may only read this content (`isReadOnly`).
 * - `permissions-pending`: `_canlock` has not answered yet, so edit permission is unknown.
 */
export type FormReadOnlyReason = 'no-permission' | 'permissions-pending';

/**
 * The single permission model for the edit-content form. Every reader that decides whether a
 * field may be edited (the form's enable/disable, `BaseWrapperField`) reads `isFormEditable`
 * instead of combining loading and permission flags on its own.
 *
 * Needs `isReadOnly` and `isPermissionsSettled` from `withLock`, so it goes after it.
 */
export function withFormEditability() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            props: type<{
                isReadOnly: Signal<boolean>;
                isPermissionsSettled: Signal<boolean>;
            }>()
        },
        withComputed((store) => {
            const isBusy = computed(
                () =>
                    store.state() === ComponentStatus.LOADING ||
                    store.state() === ComponentStatus.SAVING
            );

            const readOnlyReason = computed((): FormReadOnlyReason | null => {
                if (!store.isPermissionsSettled()) {
                    return 'permissions-pending';
                }

                return store.isReadOnly() ? 'no-permission' : null;
            });

            return {
                /**
                 * Whether the editor is loading or saving the content, so the form must not take
                 * edits that the response would overwrite.
                 *
                 * A lock or unlock (`isLocking`) and the workflow-actions refetch
                 * (`isLoadingActions`) are left out on purpose: they don't change field values,
                 * and counting them would disable and re-enable the whole form on every lock
                 * toggle, which makes async field CVAs re-emit and mark the form dirty (#35754).
                 * The lock button and the workflow buttons have their own guards.
                 *
                 * @returns True while the store state is LOADING or SAVING.
                 */
                isBusy,

                /**
                 * Why the form is read-only for this user, independent of loading.
                 * `permissions-pending` wins over `no-permission`: until `_canlock` answers,
                 * the lack of permission isn't known.
                 *
                 * @returns The reason, or null when the user may edit.
                 */
                readOnlyReason,

                /**
                 * Whether the fields that are not read-only on the content type may be edited
                 * right now: the user has permission and the editor is not busy.
                 *
                 * Viewing a historical version (`isViewingHistoricalVersion`) is not part of it
                 * yet: not every field has a disabled state, so disabling the form for it would
                 * leave some fields editable and others not. It will be added once they all do.
                 *
                 * @returns True when the form must be enabled.
                 */
                isFormEditable: computed(() => readOnlyReason() === null && !isBusy())
            };
        })
    );
}
