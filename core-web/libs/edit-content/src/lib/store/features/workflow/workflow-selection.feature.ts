import { signalStoreFeature, type, withComputed } from '@ngrx/signals';

import { computed, Signal } from '@angular/core';

import { SelectItem } from 'primeng/api';

import { DotRenderMode } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { WorkflowAreaStatus } from '../../../models/dot-edit-content.model';
import { EditContentState } from '../../edit-content.store.model';

/**
 * What the workflow area of the sidebar Actions tab shows (#38648): the selected scheme's
 * actions, the reset action, the schemes to pick from and the area's status.
 *
 * Registered after `withLock()`, because the state depends on the read-only and lock-permission
 * computeds defined there.
 *
 * @returns The feature.
 */
export function withWorkflowSelection() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            props: type<{
                isReadOnly: Signal<boolean>;
                isPermissionsSettled: Signal<boolean>;
            }>()
        },
        withComputed((store) => {
            /** The allowed actions of the selected scheme: the sidebar's action buttons. */
            const schemeActions = computed(
                () => store.actionsByScheme()[store.schemeId() ?? ''] ?? []
            );

            /**
             * The selected scheme's reset action: one of its allowed actions, with a reset
             * actionlet and shown on EDITING. The Workflow card shows it as the reset button, and
             * it keeps the author from switching schemes.
             */
            const resetAction = computed(() =>
                schemeActions().find(
                    (action) =>
                        action.hasResetActionlet && action.showOn?.includes(DotRenderMode.EDITING)
                )
            );

            return {
                schemeActions,
                resetAction,

                /** The schemes to pick from, sorted by name (#38648). */
                schemeOptions: computed<SelectItem[]>(() =>
                    Object.entries(store.schemesById())
                        .map(([id, data]) => ({ value: id, label: data.scheme.name }))
                        .sort((a, b) => a.label.localeCompare(b.label))
                ),

                /**
                 * What the workflow area of the Actions tab shows. First match wins:
                 *
                 * 1. `loading` while the editor loads, or while the lock permission of existing
                 *    content is unknown, so a read-only user never sees a message flash before it
                 *    goes away.
                 * 2. `ok` when the current scheme has actions. Checked before read-only so a
                 *    historical version keeps showing the actions it shows today.
                 * 3. `none` for read-only content, a historical version or no content type.
                 * 4. `no-scheme` when the content type has no scheme (the schemes come with the
                 *    content type, from the render endpoint).
                 * 5. `select` with no current scheme and two or more usable ones.
                 * 6. `no-actions` otherwise: schemes are assigned but none offers an action here.
                 */
                workflowAreaStatus: computed<WorkflowAreaStatus>(() => {
                    if (
                        store.state() === ComponentStatus.LOADING ||
                        !store.isPermissionsSettled()
                    ) {
                        return 'loading';
                    }

                    if (schemeActions().length) {
                        return 'ok';
                    }

                    const contentType = store.contentType();

                    if (!contentType || store.isReadOnly() || store.isViewingHistoricalVersion()) {
                        return 'none';
                    }

                    if (!contentType.workflows?.length) {
                        return 'no-scheme';
                    }

                    if (!store.schemeId() && Object.keys(store.schemesById()).length >= 2) {
                        return 'select';
                    }

                    return 'no-actions';
                }),

                /**
                 * Whether the author may switch the current scheme from the select above the
                 * action buttons: the rule of the old pencil, plus translation copies. The type has
                 * two or more usable schemes, one is current, the content is new, a translation
                 * copy or reset (not in a workflow step), the scheme has no reset action, and the
                 * content is editable.
                 */
                canSwitchScheme: computed(
                    () =>
                        !!store.schemeId() &&
                        Object.keys(store.schemesById()).length >= 2 &&
                        ['new', 'copy', 'reset'].includes(store.contentletMode()) &&
                        !resetAction() &&
                        !store.isReadOnly() &&
                        !store.isViewingHistoricalVersion()
                ),

                /** Whether the allowed actions are being re-fetched; they are disabled meanwhile. */
                isLoadingActions: computed(() => store.actionsStatus() === ComponentStatus.LOADING)
            };
        })
    );
}
