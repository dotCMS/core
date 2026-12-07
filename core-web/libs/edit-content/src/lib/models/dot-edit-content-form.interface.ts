import {
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSWorkflowAction
} from '@dotcms/dotcms-models';

/**
 * Represents the payload for editing content.
 * @interface EditContentPayload
 */
export interface EditContentPayload {
    contentType: DotCMSContentType;
    actions: DotCMSWorkflowAction[];
    contentlet?: DotCMSContentlet;
}

/**
 * Represents the form structure for editing content.
 * @interface EditContentForm
 */
export interface ContentTypeAndContentlet {
    contentType: DotCMSContentType;
    contentlet?: DotCMSContentlet;
}

/**
 * Represents a tab in the edit content form.
 * @interface Tab
 */
export type Tab = {
    title: string;
    layout: {
        divider: DotCMSContentTypeField;
        columns: {
            columnDivider: DotCMSContentTypeField;
            fields: DotCMSContentTypeField[];
        }[];
    }[];
};

export interface DotFormData {
    contentType: DotCMSContentType;
    contentlet: DotCMSContentlet | null;
    tabs: Tab[];
}

/**
 * Represents the form field value.
 * @type FormFieldValue
 */
type FormFieldValue = string | string[] | Date | number;

/**
 * Represents the form values.
 * @interface FormValues
 */
export type FormValues = Record<string, FormFieldValue>;

/**
 * The editor's form state, kept in the store so dirty tracking does not depend on the FormGroup's
 * own `dirty` flag (which load-time CVA and bridge writes set). Dirty is value-based: the form is
 * dirty when `values` differs from `baseline`.
 */
export interface EditContentFormState {
    /** Processed values the form holds now (the form's `processFormValue` output). */
    values: FormValues;
    /** Values that count as "saved": the built form plus every load-time write. */
    baseline: FormValues;
    /** Fields the author has really edited (an interaction inside that field). */
    editedFields: Record<string, true>;
    /**
     * Identifier of the item the form was built for, `null` for new content. Lets a rebuild tell
     * "same item again" (keep `hasAttemptedSubmit`) from "another item" (reset it).
     */
    itemKey: string | null;
}

/**
 * Event a field dispatches (bubbling) on its own element for an interaction the edit-content form
 * can't see: events inside an iframe custom field never reach the form's host. The form treats it
 * like any other interaction inside that field. `detail` carries the original event's type and,
 * for a key, the key, so navigation keys can still be ignored.
 */
export const FIELD_INTERACTION_EVENT = 'dotFieldInteraction';

/** The `detail` of a {@link FIELD_INTERACTION_EVENT}. */
export interface FieldInteractionDetail {
    /** Type of the event inside the field, e.g. `input` or `keydown`. */
    type: string;
    /** The key, for a keyboard event. */
    key?: string;
}

/**
 * Events a person makes in a field that may change its value. Inside a `[data-field-variable]`,
 * any of them marks that field as edited (see the edit-content form's interaction listener); an
 * iframe custom field forwards the same events from its document as {@link FIELD_INTERACTION_EVENT}.
 */
export const FIELD_USER_EVENTS = [
    'pointerdown',
    'click',
    'keydown',
    'input',
    'change',
    'paste',
    'drop'
] as const;

/** Keys that move focus or the caret but never change a value. */
export const NAVIGATION_KEYS: ReadonlySet<string> = new Set([
    'Tab',
    'Shift',
    'Control',
    'Alt',
    'Meta',
    'Escape',
    'ArrowUp',
    'ArrowDown',
    'ArrowLeft',
    'ArrowRight',
    'Home',
    'End',
    'PageUp',
    'PageDown',
    'CapsLock'
]);
