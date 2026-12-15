import { Component, input, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';

import { DotMessagePipe } from '@dotcms/ui';

/**
 * Warns that the page shows in a language it has no version in (dotCMS rendered it through
 * language fallback), and offers to create that version to a user who can edit the page. It
 * describes the page's state, so it cannot be dismissed; it goes away once the version exists.
 */
@Component({
    selector: 'dot-uve-missing-language-banner',
    imports: [ButtonModule, MessageModule, DotMessagePipe],
    templateUrl: './dot-uve-missing-language-banner.component.html'
})
export class DotUveMissingLanguageBannerComponent {
    /** The name of the language the page has no version in. */
    readonly $language = input.required<string>({ alias: 'language' });

    /**
     * Whether the user can create that version: they can edit the page. Without it the banner
     * still says what the page shows, with no link.
     */
    readonly $canCreate = input(false, { alias: 'canCreate' });

    /** Asks for the page's version in that language. */
    readonly createVersion = output<void>();

    /**
     * A one-line strip: the small message, with the sentence and its action set closer. It sits
     * on top of the page, so only its top corners are round.
     */
    protected readonly messageTokens = {
        root: { borderRadius: '{content.border.radius} {content.border.radius} 0 0' },
        content: { gap: '0.375rem', sm: { padding: '0.25rem 0.5rem' } }
    };

    /** The action reads as a link inside the sentence, so it drops the button's own padding. */
    protected readonly buttonTokens = {
        root: { sm: { paddingX: '0', paddingY: '0' } }
    };
}
