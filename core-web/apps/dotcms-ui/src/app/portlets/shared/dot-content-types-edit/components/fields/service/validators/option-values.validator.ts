import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

/** Key of the error set on the `values` control when an option value contains a comma. */
export const OPTION_VALUE_WITH_COMMA_ERROR = 'optionValueWithComma';

/**
 * Error payload of {@link OPTION_VALUE_WITH_COMMA_ERROR}: the option lines whose stored value
 * contains a comma, trimmed and in the order they were written.
 */
export interface OptionValueWithCommaError {
    options: string[];
}

/**
 * Builds a validator for the options of a Multi-Select or Checkbox field.
 *
 * Both field types store the selected options of a contentlet as one comma-separated string, so
 * an option whose stored value contains a comma is split in two when the content is read back.
 * Options are written one per line as `label|value`; only the part after the first `|` is the
 * stored value, and a line without `|` is a value on its own. A comma in the label is fine.
 *
 * @param persistedValue the options as currently saved for an existing field. When the control
 * still holds exactly that text the check is skipped, so fields created before this rule can
 * still be edited without forcing their options to change (the backend applies the same rule).
 * @returns a validator that sets `{ optionValueWithComma: { options } }` when any option value
 * contains a comma, or `null` otherwise
 */
export function validateOptionValuesWithoutComma(persistedValue?: string): ValidatorFn {
    return (control: AbstractControl): ValidationErrors | null => {
        const value: unknown = control.value;

        if (typeof value !== 'string' || !value || value === persistedValue) {
            return null;
        }

        const options = value
            .split(/\r?\n/)
            .map((line) => line.trim())
            .filter((line) => !!line && getStoredValue(line).includes(','));

        return options.length
            ? { [OPTION_VALUE_WITH_COMMA_ERROR]: { options } satisfies OptionValueWithCommaError }
            : null;
    };
}

function getStoredValue(line: string): string {
    const separatorIndex = line.indexOf('|');

    return separatorIndex >= 0 ? line.substring(separatorIndex + 1) : line;
}
