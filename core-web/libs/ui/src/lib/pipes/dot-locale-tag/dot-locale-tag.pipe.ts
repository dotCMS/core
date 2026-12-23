import { Pipe, PipeTransform } from '@angular/core';

import { DotLanguage } from '@dotcms/dotcms-models';

/**
 * How {@link DotLocaleTagPipe} labels a language.
 * - `code`: the ISO code alone, e.g. `en-us`.
 * - `nameAndCode`: the language name followed by its ISO code, e.g. `English (en-us)`.
 */
export type DotLocaleTagFormat = 'code' | 'nameAndCode';

/**
 * Pipe to get the locale label for a language.
 * Takes a languageId and a map of languages, returns the isoCode — or, with the `nameAndCode`
 * format, the language name followed by the isoCode.
 * Example: transform(1, languagesMap) -> 'en-us'
 * Example: transform(1, languagesMap, 'nameAndCode') -> 'English (en-us)'
 * Returns '-' if languageId is invalid, languagesMap is not provided or the language is not found.
 * With the default format it also returns '-' when the isoCode is missing; with `nameAndCode` it
 * returns the language name alone.
 */
@Pipe({
    name: 'dotLocaleTag'
})
export class DotLocaleTagPipe implements PipeTransform {
    /**
     * Transform the language id to its locale label.
     *
     * @param {number} languageId - The language id to transform.
     * @param {Map<number, DotLanguage>} languagesMap - Map of language id to DotLanguage.
     * @param {DotLocaleTagFormat} format - How to label the language. Defaults to `code`.
     * @returns {string} The locale label or '-' if not found.
     */
    transform(
        languageId: number,
        languagesMap: Map<number, DotLanguage>,
        format: DotLocaleTagFormat = 'code'
    ): string {
        if (!languageId || !languagesMap) {
            return '-';
        }

        const language = languagesMap.get(languageId);

        if (!language) {
            return '-';
        }

        if (format === 'nameAndCode' && language.language) {
            return language.isoCode
                ? `${language.language} (${language.isoCode})`
                : language.language;
        }

        return language.isoCode || '-';
    }
}
