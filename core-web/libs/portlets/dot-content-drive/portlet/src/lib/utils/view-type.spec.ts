import { describe, expect, it } from 'vitest';

import { parseViewType, resolveViewType, viewTypeScreen } from './view-type';

describe('view type (#37930, US4)', () => {
    describe('parseViewType', () => {
        it.each([
            ['list', 'list'],
            ['card', 'card'],
            ['Card', 'card'],
            [' LIST ', 'list']
        ])('should read %j as %j, whatever the letter case', (value, expected) => {
            expect(parseViewType(value)).toBe(expected);
        });

        it.each([undefined, null, '', 'grid', 'table', 42, ['card']])(
            'should not accept %j',
            (value) => {
                expect(parseViewType(value)).toBeNull();
            }
        );
    });

    describe('resolveViewType (FR-002a)', () => {
        it('should let the URL win over everything (US4 #3)', () => {
            expect(
                resolveViewType({
                    urlViewType: 'list',
                    storedViewType: 'card',
                    defaultViewType: 'card'
                })
            ).toBe('list');
        });

        it('should let the remembered view win over the tool default (US4 #1, #5)', () => {
            expect(
                resolveViewType({
                    urlViewType: undefined,
                    storedViewType: 'list',
                    defaultViewType: 'card'
                })
            ).toBe('list');
        });

        it('should use the tool default when nothing is remembered (US4 #5)', () => {
            expect(
                resolveViewType({
                    urlViewType: undefined,
                    storedViewType: null,
                    defaultViewType: 'CARD'
                })
            ).toBe('card');
        });

        it('should open the table when nothing says otherwise (US4 #6)', () => {
            expect(
                resolveViewType({
                    urlViewType: undefined,
                    storedViewType: null,
                    defaultViewType: undefined
                })
            ).toBe('list');
        });

        it('should skip a value it cannot read and ask the next one (US4 #8)', () => {
            expect(
                resolveViewType({
                    urlViewType: 'mosaic',
                    storedViewType: 'garbage',
                    defaultViewType: 'card'
                })
            ).toBe('card');
        });
    });

    describe('viewTypeScreen', () => {
        it('should keep one remembered view per screen (US4 #4)', () => {
            expect(viewTypeScreen('content-drive')).toBe('content-drive');
            expect(viewTypeScreen('c_blogs')).toBe('c_blogs');
        });

        it('should fall back to the Drive when the screen is unknown', () => {
            expect(viewTypeScreen('')).toBe('content-drive');
            expect(viewTypeScreen(undefined)).toBe('content-drive');
        });
    });
});
