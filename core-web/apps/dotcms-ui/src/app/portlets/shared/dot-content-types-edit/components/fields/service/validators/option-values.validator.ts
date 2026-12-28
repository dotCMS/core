import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

import { DotCMSClazzes } from '@dotcms/dotcms-models';

/** Name of the field property that holds a field's options, one per line. */
export const VALUES_PROPERTY = 'values' as const;

/** Line breaks an options text may use, the same set the Edit Content option parser accepts. */
const LINE_BREAKS = /\r\n|\n|\r/;

/**
 * Field types that store their selected options as one comma-separated string, so their option
 * values cannot contain a comma.
 */
export const COMMA_SEPARATED_OPTION_CLAZZES: string[] = [
    DotCMSClazzes.MULTI_SELECT,
    DotCMSClazzes.CHECKBOX
];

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
 * stored value (the label, when nothing follows the `|`), and a line without `|` is a value on its
 * own. A comma in the label is fine.
 *
 * @param persistedValue the options as currently saved for an existing field. When the control
 * still holds that text, line endings aside, the check is skipped, so fields created before this rule can
 * still be edited without forcing their options to change (the backend applies the same rule).
 * @returns a validator that sets `{ optionValueWithComma: { options } }` when any option value
 * contains a comma, or `null` otherwise
 */
export function validateOptionValuesWithoutComma(persistedValue?: string): ValidatorFn {
    return (control: AbstractControl): ValidationErrors | null => {
        const value: unknown = control.value;

        if (
            typeof value !== 'string' ||
            !value ||
            normalizeLineEndings(value) === normalizeLineEndings(persistedValue)
        ) {
            return null;
        }

        const options = getOptionLinesWithComma(value);

        return options.length
            ? { [OPTION_VALUE_WITH_COMMA_ERROR]: { options } satisfies OptionValueWithCommaError }
            : null;
    };
}

/**
 * Returns the option lines whose stored value contains a comma, trimmed and in the order they
 * were written. Options are one per line as `label|value`; a line without `|` is its own value.
 *
 * @param value the options text of a field
 * @returns the offending lines, or an empty array when there are none
 */
export function getOptionLinesWithComma(value: string | null | undefined): string[] {
    return (value ?? '')
        .split(LINE_BREAKS)
        .map((line) => line.trim())
        .filter((line) => !!line && getStoredValue(line).includes(','));
}

/**
 * Returns the value an option line is stored as. When nothing but blanks follows the `|`
 * (`Science, Math|`), every reader (Edit Content, the legacy editor and Velocity) stores the
 * label instead, so the label is returned. A bare `|` returns an empty string.
 *
 * @param line one trimmed option line
 * @returns the stored value of the option
 */
function getStoredValue(line: string): string {
    const separatorIndex = line.indexOf('|');

    if (separatorIndex < 0) {
        return line;
    }

    const suffix = line.substring(separatorIndex + 1);

    return suffix.trim() ? suffix : line.substring(0, separatorIndex);
}

/**
 * Returns the options text with every line break turned into `\n`, so two option lists that
 * differ only in line endings compare as equal (a textarea can hand back other line endings than
 * the ones saved).
 *
 * @param value an options text, possibly missing
 * @returns the text with `\n` line breaks, or an empty string when there is none
 */
function normalizeLineEndings(value: string | null | undefined): string {
    return (value ?? '').split(LINE_BREAKS).join('\n');
}
