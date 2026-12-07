import { patchState, signalStoreFeature, type, withComputed, withMethods } from '@ngrx/signals';

import { computed } from '@angular/core';

import { FormValues } from '../../../models/dot-edit-content-form.interface';
import { EditContentState } from '../../edit-content.store';

/**
 * Deep equality for form values: primitives, dates (by time), arrays and plain objects.
 * Form values are compared by value so a CVA re-emitting the same content is not a change.
 *
 * @param a First value
 * @param b Second value
 * @returns True when both values hold the same content
 */
export function areFormValuesEqual(a: unknown, b: unknown): boolean {
    if (Object.is(a, b)) {
        return true;
    }

    if (a instanceof Date || b instanceof Date) {
        return a instanceof Date && b instanceof Date && a.getTime() === b.getTime();
    }

    if (Array.isArray(a) || Array.isArray(b)) {
        return (
            Array.isArray(a) &&
            Array.isArray(b) &&
            a.length === b.length &&
            a.every((item, index) => areFormValuesEqual(item, b[index]))
        );
    }

    if (a && b && typeof a === 'object' && typeof b === 'object') {
        const aRecord = a as Record<string, unknown>;
        const bRecord = b as Record<string, unknown>;
        const keys = new Set([...Object.keys(aRecord), ...Object.keys(bRecord)]);

        return [...keys].every((key) => areFormValuesEqual(aRecord[key], bRecord[key]));
    }

    return false;
}

/**
 * Copy of a record without one key.
 *
 * @param record The record to copy
 * @param key The key to leave out
 * @returns A new record holding every other entry
 */
function withoutKey<T>(record: Record<string, T>, key: string): Record<string, T> {
    const copy = { ...record };
    delete copy[key];

    return copy;
}

/**
 * Feature that owns the form's state: the values the form holds, the values that count as saved
 * (the baseline) and the fields the author has really edited. Dirty is decided from these values,
 * never from the FormGroup's `dirty` flag, which load-time writes (async CVAs, the custom-field
 * bridge) set without any edit.
 *
 * @returns {SignalStoreFeature} The feature object.
 */
export function withForm() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withComputed(({ form }) => ({
            /**
             * True when any field's current value differs from its baseline.
             */
            isFormDirty: computed((): boolean => {
                const { values, baseline } = form();
                const keys = new Set([...Object.keys(values), ...Object.keys(baseline)]);

                return [...keys].some((key) => !areFormValuesEqual(values[key], baseline[key]));
            })
        })),
        withMethods((store) => ({
            /**
             * Starts the form state from the values the form was just built or re-applied with:
             * they are both the current values and the baseline, and no field is edited.
             *
             * `hasAttemptedSubmit` is reset when the form is for another item (a different
             * identifier, or new content) and kept when the same item is rebuilt (after a save).
             *
             * @param {FormValues} values The processed values of the built form
             * @param {string | null} itemKey Identifier of the item, `null` for new content
             * @memberof withForm
             */
            initFormState: (values: FormValues, itemKey: string | null): void => {
                const isSameItem = itemKey !== null && itemKey === store.form().itemKey;

                patchState(store, {
                    form: { values, baseline: values, editedFields: {}, itemKey },
                    ...(isSameItem ? {} : { hasAttemptedSubmit: false })
                });
            },
            /**
             * Records that the author interacted with a field, so its later value changes are
             * edits instead of load-time writes. Ignored while the field is still loading: it takes
             * no input then, so an interaction cannot be an edit (#38884).
             *
             * @param {string} variable The field's variable
             * @memberof withForm
             */
            markFieldEdited: (variable: string): void => {
                const form = store.form();
                if (form.editedFields[variable] || store.loadingFields()[variable]) {
                    return;
                }

                patchState(store, {
                    form: { ...form, editedFields: { ...form.editedFields, [variable]: true } }
                });
            },
            /**
             * Takes the form's new values. A changed field the author has edited only updates the
             * current value, so the form becomes dirty. A changed field nobody edited is a load-time
             * write (an async CVA, a custom field script, a relationship or site load), however late
             * it lands: it updates the baseline too, so it never makes the form dirty. A field that
             * is still loading always takes its value into the baseline, even during a user event
             * or after an interaction, since its value can only come from the load (#38884).
             *
             * @param {FormValues} values The processed form values
             * @param {boolean} isUserEvent True when the change happens while a user event is being
             * handled (a custom field script writing to another field); every changed field then
             * counts as edited
             * @memberof withForm
             */
            onFormChange: (values: FormValues, isUserEvent = false): void => {
                const form = store.form();
                const loadingFields = store.loadingFields();
                const baseline = { ...form.baseline };
                const editedFields = { ...form.editedFields };

                for (const key of Object.keys(values)) {
                    if (areFormValuesEqual(values[key], form.values[key])) {
                        continue;
                    }

                    if (loadingFields[key]) {
                        delete editedFields[key];
                        baseline[key] = values[key];
                        continue;
                    }

                    if (isUserEvent) {
                        editedFields[key] = true;
                    }

                    if (!editedFields[key]) {
                        baseline[key] = values[key];
                    }
                }

                patchState(store, { form: { ...form, values, baseline, editedFields } });
            },
            /**
             * Records that a field started or stopped loading its stored data. While it is loading,
             * every value the field takes is a load-time write (see `onFormChange`) and
             * interactions with it are not edits (see `markFieldEdited`); an edited mark it already
             * had is dropped when it starts, because the author cannot edit a field that takes no
             * input. Reports are counted per variable: every `true` must be matched by one `false`.
             *
             * @param {string} variable The field's variable
             * @param {boolean} loading True when the field starts loading, false once it is ready
             * or has failed
             * @memberof withForm
             */
            setFieldLoading: (variable: string, loading: boolean): void => {
                const loadingFields = store.loadingFields();
                const count = (loadingFields[variable] ?? 0) + (loading ? 1 : -1);

                if (count <= 0) {
                    patchState(store, { loadingFields: withoutKey(loadingFields, variable) });

                    return;
                }

                const form = store.form();

                patchState(store, {
                    loadingFields: { ...loadingFields, [variable]: count },
                    form: { ...form, editedFields: withoutKey(form.editedFields, variable) }
                });
            },
            /**
             * Makes the current values the saved ones: after a save lands, or when the author
             * discards the changes.
             *
             * @memberof withForm
             */
            markFormSaved: (): void => {
                const form = store.form();

                patchState(store, { form: { ...form, baseline: form.values, editedFields: {} } });
            },
            /**
             * Records that a save or publish has been attempted, which is what allows required
             * errors to surface. Reset only when the form is built for another item (see
             * `initFormState`).
             *
             * @memberof withForm
             */
            markSubmitAttempted: () => {
                patchState(store, { hasAttemptedSubmit: true });
            }
        }))
    );
}
