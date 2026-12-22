import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { getSingleSelectableFieldOptions } from '@dotcms/ui';

/**
 * Normalizes a value for comparison only: the whitespace around each comma is dropped, so a
 * value that an earlier save trimmed (`Science,Math`) still matches its option (`Science, Math`).
 */
const normalize = (value: string): string =>
    value
        .split(',')
        .map((piece) => piece.trim())
        .join(',');

/**
 * Splits a Multi-Select or Checkbox field's stored value into the values of the selected options.
 *
 * A plain `split(',')` breaks any option whose value contains a comma into pieces that match no
 * option. Instead, the pieces are walked left to right and, at each position, the longest run of
 * pieces that re-joins into a real option value is taken. Pieces that match no option are kept
 * as they are, trimmed, so the user still sees them and saving does not drop them.
 *
 * Matched pieces come back as the option's exact value, which also repairs a value that an
 * earlier save stored with the spaces after its commas trimmed.
 *
 * @param value The stored value, for example `Science, Math, and Computer Science,Arts`.
 * @param field The field whose options the pieces are matched against.
 * @returns The selected values; an empty array for an empty or missing value.
 */
export const splitSelectedOptionValues = (
    value: string | null | undefined,
    field: DotCMSContentTypeField
): string[] => {
    if (!value) {
        return [];
    }

    const pieces = value.split(',');
    const optionValues = new Map<string, string>(
        getSingleSelectableFieldOptions(field.values || '', field.dataType).map((option) => {
            const optionValue = String(option.value);

            return [normalize(optionValue), optionValue];
        })
    );

    const selected: string[] = [];
    let start = 0;

    while (start < pieces.length) {
        let matchedEnd = -1;
        let matchedValue = '';

        for (let end = pieces.length; end > start; end--) {
            const candidate = optionValues.get(normalize(pieces.slice(start, end).join(',')));

            if (candidate !== undefined) {
                matchedEnd = end;
                matchedValue = candidate;
                break;
            }
        }

        if (matchedEnd === -1) {
            selected.push(pieces[start].trim());
            start++;
        } else {
            selected.push(matchedValue);
            start = matchedEnd;
        }
    }

    return selected.filter((item) => item !== '');
};
