import { userNumberFormat } from './user-number-format';

describe('userNumberFormat', () => {
    it.each([
        ['en', 'en'],
        ['en_US', 'en-US'],
        ['de_DE', 'de-DE'],
        ['es_419', 'es-419'],
        ['en_US_POSIX', 'en-US'],
        ['zh_TW_#Hant', 'zh-TW']
    ])('should format with the language and country of "%s"', (languageId, tag) => {
        expect(userNumberFormat(languageId).format(18342)).toBe(
            new Intl.NumberFormat(tag).format(18342)
        );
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
