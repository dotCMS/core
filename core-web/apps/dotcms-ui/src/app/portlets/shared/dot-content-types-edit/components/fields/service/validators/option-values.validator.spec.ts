import { UntypedFormControl } from '@angular/forms';

import {
    OPTION_VALUE_WITH_COMMA_ERROR,
    validateOptionValuesWithoutComma
} from './option-values.validator';

describe('validateOptionValuesWithoutComma', () => {
    const validate = (value: string | null, persistedValue?: string) =>
        validateOptionValuesWithoutComma(persistedValue)(new UntypedFormControl(value));

    it('should be valid when there are no options', () => {
        expect(validate('')).toBeNull();
        expect(validate(null)).toBeNull();
    });

    it('should be valid when no option value has a comma', () => {
        expect(validate('Science|science\r\nMath|math\r\nHistory')).toBeNull();
    });

    it('should be valid when the comma is only in the label', () => {
        expect(
            validate('Science, Math, and Computer Science|stem\nHealth, Nutrition|health')
        ).toBeNull();
    });

    it('should name the option when a value after the pipe has a comma', () => {
        expect(validate('Science|science\r\nMath|math, algebra')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Math|math, algebra'] }
        });
    });

    it('should treat a line without a pipe as the value', () => {
        expect(validate('Science, Math, and Computer Science\nHistory')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Science, Math, and Computer Science'] }
        });
    });

    it('should check the label when nothing follows the pipe, since the label is stored', () => {
        expect(validate('Science, Math|\r\nHealth, Nutrition|   \r\nArt|art')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Science, Math|', 'Health, Nutrition|'] }
        });
    });

    it('should be valid for a label without commas and nothing after the pipe', () => {
        expect(validate('Science|\r\nArt|art')).toBeNull();
    });

    it('should be valid for a bare pipe', () => {
        expect(validate('|\r\nArt|art')).toBeNull();
    });

    it('should only take the text after the first pipe as the value', () => {
        expect(validate('Label|value|with, comma')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Label|value|with, comma'] }
        });
    });

    it('should list every offending option, trimmed and in order, and skip blank lines', () => {
        expect(validate('  A|a,1  \r\n\r\nB|b\r\nC,2\n')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['A|a,1', 'C,2'] }
        });
    });

    it('should accept saved options that were not changed', () => {
        const saved = 'Science|science, math';

        expect(validate(saved, saved)).toBeNull();
    });

    it('should accept saved options that only differ in line endings', () => {
        expect(
            validate('Science|science, math\nArt|art', 'Science|science, math\r\nArt|art')
        ).toBeNull();
    });

    it('should split options on a lone carriage return', () => {
        expect(validate('Science|science\rMath|math, algebra')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Math|math, algebra'] }
        });
    });

    it('should reject saved options once they are changed', () => {
        expect(validate('Science|science, math\r\nArt|art', 'Science|science, math')).toEqual({
            [OPTION_VALUE_WITH_COMMA_ERROR]: { options: ['Science|science, math'] }
        });
    });
});
