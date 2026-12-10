import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotContentCompareComponent } from '@dotcms/portlets/dot-ema/ui';
import { DotMessagePipe, DotRelativeDatePipe } from '@dotcms/ui';

import { DotEditContentStore } from '../../store/edit-content.store';

/**
 * Version-map key of the system default locale, used as compare fallback
 * before the current locale is loaded.
 */
export const DEFAULT_LOCALE_ISO_KEY = 'en-us';

/**
 * Compare view of the edit content editor: shows the version picked in the History tab
 * (`compareContentlet`) side by side with the working version.
 */
@Component({
    selector: 'dot-edit-content-compare',
    imports: [ButtonModule, DotContentCompareComponent, DotMessagePipe, DotRelativeDatePipe],
    templateUrl: './dot-edit-content-compare.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotEditContentCompareComponent {
    readonly $store = inject(DotEditContentStore);

    /**
     * Input of `dot-content-compare`: the inode and identifier of the version being compared,
     * plus the version-map key of the selected locale, so the "current" side of the diff
     * reflects the active locale rather than the default one.
     *
     * The key matches the backend `Language.getIsoCode()`: lowercase `languageCode-countryCode`,
     * or just `languageCode` when there is no country code. Falls back to
     * {@link DEFAULT_LOCALE_ISO_KEY} while no locale is loaded.
     */
    readonly $compareData = computed(() => {
        const compareContentlet = this.$store.compareContentlet();
        const locale = this.$store.currentLocale();
        const language = locale
            ? (
                  locale.isoCode ||
                  (locale.countryCode
                      ? `${locale.languageCode}-${locale.countryCode}`
                      : locale.languageCode)
              ).toLowerCase()
            : DEFAULT_LOCALE_ISO_KEY;

        return {
            inode: compareContentlet?.inode,
            identifier: compareContentlet?.identifier,
            language
        };
    });
}
