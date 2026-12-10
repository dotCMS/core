import { userLocale } from './user-locale';

/**
 * A number format for the signed-in user's language, as `LoginService.currentUserLanguageId`
 * holds it. `userLocale` turns that value into a locale tag; without one, the browser's default
 * format is used rather than an error in the template.
 */
export function userNumberFormat(languageId?: string): Intl.NumberFormat {
    return new Intl.NumberFormat(userLocale(languageId));
}
