import { userLocale } from './user-locale';

describe('userLocale', () => {
    it.each([
        ['en', 'en'],
        ['en_US', 'en-US'],
        ['es_419', 'es-419'],
        ['en_US_POSIX', 'en-US'],
        ['zh_TW_#Hant', 'zh-TW'],
        ['de_DE', 'de-DE']
    ])('should turn the Java locale %s into the tag %s', (languageId, tag) => {
        expect(userLocale(languageId)).toBe(tag);
    });

    it.each([[''], ['_US'], [undefined]])(
        'should leave the browser default when there is no language (%s)',
        (languageId) => {
            expect(userLocale(languageId)).toBeUndefined();
        }
    );

    it('should leave the browser default, without throwing, for a tag Intl rejects', () => {
        expect(() => userLocale('not a locale_!!')).not.toThrow();
        expect(userLocale('not a locale_!!')).toBeUndefined();
    });
});
