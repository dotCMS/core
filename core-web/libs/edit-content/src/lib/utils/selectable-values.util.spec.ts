import { createFakeCheckboxField, createFakeMultiSelectField } from '@dotcms/utils-testing';

import { splitSelectedOptionValues } from './selectable-values.util';

const COMMA_OPTIONS = [
    'Science, Math, and Computer Science',
    'Health, Nutrition, and Exercise Science',
    'Arts'
].join('\r\n');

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
