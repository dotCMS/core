import { userNumberFormat } from './user-number-format';

// How a language id becomes a locale tag is covered by user-locale.spec.ts.
describe('userNumberFormat', () => {
    it('should format in the signed-in language', () => {
        expect(userNumberFormat('de_DE').format(18342)).toBe('18.342');
    });

    it.each([undefined, '', '_US', 'not a locale'])(
        'should fall back to the browser default for "%s"',
        (languageId) => {
            expect(userNumberFormat(languageId).format(18342)).toBe(
                new Intl.NumberFormat().format(18342)
            );
        }
    );
});
