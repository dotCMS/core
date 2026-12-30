import { Pipe, PipeTransform } from '@angular/core';

import { DotLanguage } from '@dotcms/dotcms-models';

/**
 * Pipe to format the language into a human-readable string.
 * Takes a DotLanguage object and returns a formatted string with language name and its full ISO
 * code — the same label the Add Relationships picker shows for the row.
 * Example: { language: 'English', languageCode: 'en', isoCode: 'en-us' } -> 'English (en-us)'
 * Falls back to languageCode if isoCode is empty, or to the language name alone if neither exists.
 */
@Pipe({
    name: 'language'
})
export class LanguagePipe implements PipeTransform {
    /**
     * Transform the language to a string.
     *
     * @param {DotLanguage} language - The language to transform.
     * @returns {string} The transformed language.
     */
    transform(language: DotLanguage): string {
        if (!language?.language) {
            return '';
        }

        const code = language.isoCode || language.languageCode || '';

        if (code) {
            return `${language.language} (${code})`;
        }

        return language.language;
    }
}
