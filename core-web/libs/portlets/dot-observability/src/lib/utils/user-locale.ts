/**
 * The locale tag for the signed-in user's language, as `LoginService.currentUserLanguageId`
 * holds it. That value is a Java locale string ("en", "en_US", "es_419", "en_US_POSIX",
 * "zh_TW_#Hant"), so only its language and country are kept. Undefined, which `Intl` reads as
 * the browser's default, when there is no language or `Intl` rejects the tag; never throws.
 */
export function userLocale(languageId?: string): string | undefined {
    const [language, country] = (languageId ?? '').split('#')[0].split('_');
    if (!language) {
        return undefined;
    }

    try {
        return Intl.getCanonicalLocales(country ? `${language}-${country}` : language)[0];
    } catch {
        return undefined;
    }
}
