/**
 * A number format for the signed-in user's language, as `LoginService.currentUserLanguageId`
 * holds it. That value is a Java locale string ("en", "en_US", "en_US_POSIX", "zh_TW_#Hant"),
 * so only its language and country are passed to `Intl`. An empty value, or one `Intl`
 * rejects, gives the browser's default format rather than an error in the template.
 */
export function userNumberFormat(languageId?: string): Intl.NumberFormat {
    const [language, country] = (languageId ?? '').split('#')[0].split('_');
    if (!language) {
        return new Intl.NumberFormat();
    }

    try {
        return new Intl.NumberFormat(country ? `${language}-${country}` : language);
    } catch {
        return new Intl.NumberFormat();
    }
}
