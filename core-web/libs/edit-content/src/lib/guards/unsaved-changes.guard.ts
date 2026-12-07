import { inject } from '@angular/core';
import { CanDeactivateFn } from '@angular/router';

import { DotMessageService } from '@dotcms/data-access';

import { DotEditContentLayoutComponent } from '../components/dot-edit-content-layout/dot-edit-content.layout.component';
import { unsavedChangesConfirmation } from '../utils/unsaved-changes-confirmation';

/**
 * Route guard that warns the user about unsaved changes before navigating
 * away from the new edit-content editor. When the form is dirty, prompts
 * with a confirmation dialog: "Keep editing" cancels navigation, "Discard
 * changes" allows it. Pristine forms navigate immediately.
 *
 * The guard talks to PrimeNG's `ConfirmationService` directly via the
 * layout component (instead of going through the global
 * `DotAlertConfirmService` wrapper). This:
 *
 * - Avoids any change to the shared global wrapper or its template.
 * - Guarantees the `<p-confirmDialog />` rendered inside
 *   `dot-edit-content.layout.component.html` and the request emitted from
 *   here resolve to the same `ConfirmationService` instance — the layout
 *   component provides it at component level, so both the dialog and this
 *   guard's payload travel through the same Subject.
 *
 * Post-save navigations (e.g. publish creates a new inode and the workflow
 * flow programmatically navigates to it) bypass the prompt: the user's
 * changes were just committed, so there is nothing to discard. We detect
 * this via `workflowActionSuccess`, which the workflow feature sets before
 * triggering the navigation and the post-save effect clears immediately
 * after.
 */
export const unsavedChangesGuard: CanDeactivateFn<DotEditContentLayoutComponent> = (component) => {
    const dotMessageService = inject(DotMessageService);

    if (component.$store.workflowActionSuccess()) {
        return true;
    }

    if (!component.hasUnsavedChanges()) {
        return true;
    }

    return new Promise<boolean>((resolve) => {
        component.confirmationService.confirm(
            unsavedChangesConfirmation(dotMessageService, {
                // Mark the form saved first, so a `beforeunload` on a hard navigation to the
                // destination does not prompt again with the browser's own dialog.
                onDiscard: () => {
                    component.markFormPristine();
                    resolve(true);
                },
                // "Keep editing", X or Escape: stay on the editor with the edits.
                onKeep: () => resolve(false)
            })
        );
    });
};
