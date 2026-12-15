import { Confirmation } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';

/**
 * What the unsaved-changes prompt runs for each of the author's choices.
 */
export interface UnsavedChangesChoices {
    /** "Discard changes": drop the edits and go on. */
    onDiscard: () => void;
    /** "Keep editing", or the prompt dismissed (X, Escape): stay with the edits. */
    onKeep: () => void;
}

/**
 * The one unsaved-changes prompt of the editor and its side panels, for
 * `ConfirmationService.confirm`.
 *
 * "Keep editing" is the **reject** button on purpose. PrimeNG 21 ignores `defaultFocus` and
 * focuses the first button in the footer, which is always the reject button, so a person
 * pressing Enter keeps editing instead of losing their work. The accept button is "Discard
 * changes" (outlined, on the right). PrimeNG also reports the X and Escape as a reject, so every
 * reject keeps editing.
 *
 * @param messages Translates the prompt's texts
 * @param choices What to run when the author discards or keeps editing
 * @returns The confirmation to pass to `ConfirmationService.confirm`
 */
export function unsavedChangesConfirmation(
    messages: DotMessageService,
    { onDiscard, onKeep }: UnsavedChangesChoices
): Confirmation {
    return {
        header: messages.get('edit.content.unsaved.changes.title'),
        message: messages.get('edit.content.unsaved.changes.message'),
        rejectLabel: messages.get('edit.content.unsaved.changes.keep'),
        acceptLabel: messages.get('edit.content.unsaved.changes.discard'),
        // The prompt is text-only: hide PrimeNG's check and cancel icons.
        acceptIcon: 'hidden',
        rejectIcon: 'hidden',
        acceptButtonStyleClass: 'p-button-outlined',
        accept: () => onDiscard(),
        reject: () => onKeep()
    };
}
