import { Component, input, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';

import { DotMessagePipe } from '@dotcms/ui';

/**
 * Warns that the page has no version in the language it is shown in, and offers to create one.
 * dotCMS renders such a page through language fallback, so the editor shows the content that has
 * a version in that language; the page itself does not. It has no close button: it describes the
 * page's state, which goes away once that version exists.
 */
@Component({
    selector: 'dot-uve-missing-language-banner',
    imports: [ButtonModule, MessageModule, DotMessagePipe],
    templateUrl: './dot-uve-missing-language-banner.component.html'
})
export class DotUveMissingLanguageBannerComponent {
    /** The name of the language the page has no version in, as the user reads it. */
    readonly $language = input.required<string>({ alias: 'language' });

    /** The user asked to create the page's version in that language. */
    readonly createVersion = output<void>();
}
