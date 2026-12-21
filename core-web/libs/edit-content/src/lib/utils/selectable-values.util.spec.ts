import { createFakeCheckboxField, createFakeMultiSelectField } from '@dotcms/utils-testing';

import { getOptionValuesWithComma, splitSelectedOptionValues } from './selectable-values.util';

const COMMA_OPTIONS = [
    'Science, Math, and Computer Science',
    'Health, Nutrition, and Exercise Science',
    'Arts'
].join('\r\n');

describe('getOptionValuesWithComma', () => {
    it('returns nothing when no option value has a comma', () => {
        const field = createFakeMultiSelectField({ values: 'Option A|a\r\nOption B|b' });

        expect(getOptionValuesWithComma(field)).toEqual([]);
    });

    it('ignores a comma that is only in the label', () => {
        const field = createFakeMultiSelectField({
            values: 'Science, Math, and Computer Science|stem\r\nArts|arts'
        });

        expect(getOptionValuesWithComma(field)).toEqual([]);
    });

    it('reports a comma in the value after the pipe', () => {
        const field = createFakeCheckboxField({ values: 'Science|science, math\r\nArts|arts' });

        expect(getOptionValuesWithComma(field)).toEqual(['science, math']);
    });

    it('treats a line without a pipe as its own value', () => {
        const field = createFakeMultiSelectField({ values: COMMA_OPTIONS });

        expect(getOptionValuesWithComma(field)).toEqual([
            'Science, Math, and Computer Science',
            'Health, Nutrition, and Exercise Science'
        ]);
    });

    it('reads options separated by a bare line feed', () => {
        const field = createFakeMultiSelectField({ values: 'A|a,b\nB|b' });

        expect(getOptionValuesWithComma(field)).toEqual(['a,b']);
    });

    it('returns nothing when the field has no options', () => {
        expect(getOptionValuesWithComma(createFakeMultiSelectField({ values: '' }))).toEqual([]);
    });
});

describe('splitSelectedOptionValues', () => {
    const field = createFakeMultiSelectField({ values: COMMA_OPTIONS });

    it('keeps an option whose value contains commas as one selection', () => {
        expect(
            splitSelectedOptionValues('Science, Math, and Computer Science,Arts', field)
        ).toEqual(['Science, Math, and Computer Science', 'Arts']);
    });

    it('matches several comma options next to each other', () => {
        expect(
            splitSelectedOptionValues(
                'Science, Math, and Computer Science,Health, Nutrition, and Exercise Science',
                field
            )
        ).toEqual([
            'Science, Math, and Computer Science',
            'Health, Nutrition, and Exercise Science'
        ]);
    });

    it('repairs a value an earlier save stored with the spaces trimmed', () => {
        expect(splitSelectedOptionValues('Science,Math,and Computer Science,Arts', field)).toEqual([
            'Science, Math, and Computer Science',
            'Arts'
        ]);
    });

    it('keeps pieces that match no option, trimmed, instead of dropping them', () => {
        expect(splitSelectedOptionValues('Arts, Biology', field)).toEqual(['Arts', 'Biology']);
    });

    it('prefers the longest option when a shorter one is also a match', () => {
        const overlapping = createFakeMultiSelectField({ values: 'A|a\r\nB|b\r\nA and B|a,b' });

        expect(splitSelectedOptionValues('a,b', overlapping)).toEqual(['a,b']);
    });

    it('splits plain values exactly as before', () => {
        const plain = createFakeCheckboxField({ values: 'Option A|a\r\nOption B|b' });

        expect(splitSelectedOptionValues('a, b', plain)).toEqual(['a', 'b']);
    });

    it('returns an empty selection for an empty or missing value', () => {
        expect(splitSelectedOptionValues('', field)).toEqual([]);
        expect(splitSelectedOptionValues(null, field)).toEqual([]);
        expect(splitSelectedOptionValues(undefined, field)).toEqual([]);
    });
});
