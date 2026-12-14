import { Spectator, byTestId, createComponentFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUveMissingLanguageBannerComponent } from './dot-uve-missing-language-banner.component';

const MESSAGES = new MockDotMessageService({
    'uve.shell.page.missing.language.title': 'No {0} version of this page',
    'uve.shell.page.missing.language.description':
        'You are seeing the content that has a {0} version. The page itself has not been created in {0}.',
    'uve.shell.page.missing.language.create': 'Create {0} version'
});

describe('DotUveMissingLanguageBannerComponent', () => {
    let spectator: Spectator<DotUveMissingLanguageBannerComponent>;

    const createComponent = createComponentFactory({
        component: DotUveMissingLanguageBannerComponent,
        providers: [{ provide: DotMessageService, useValue: MESSAGES }]
    });

    beforeEach(() => {
        // `setInput` with the public alias: Spectator's typed `props` keys off the field name.
        spectator = createComponent({ detectChanges: false });
        spectator.setInput('language', 'Spanish');
        spectator.detectChanges();
    });

    it('should warn that the page has no version in the language', () => {
        expect(spectator.query(byTestId('missing-language-banner'))).toHaveAttribute(
            'severity',
            'warn'
        );
        expect(spectator.query(byTestId('missing-language-banner-title'))).toHaveText(
            'No Spanish version of this page'
        );
        expect(spectator.query(byTestId('missing-language-banner-description'))).toHaveText(
            'You are seeing the content that has a Spanish version. The page itself has not been created in Spanish.'
        );
    });

    it('should name the language on the create button', () => {
        expect(spectator.query(byTestId('missing-language-banner-create'))).toHaveText(
            'Create Spanish version'
        );
    });

    it('should follow the language it is given', () => {
        spectator.setInput('language', 'French');
        spectator.detectChanges();

        expect(spectator.query(byTestId('missing-language-banner-title'))).toHaveText(
            'No French version of this page'
        );
    });

    it('should ask for the version when the create button is clicked', () => {
        const createVersion = vi.fn();
        spectator.output('createVersion').subscribe(createVersion);

        const button = spectator
            .query(byTestId('missing-language-banner-create'))
            ?.querySelector('button');
        spectator.click(button as HTMLButtonElement);

        expect(createVersion).toHaveBeenCalledTimes(1);
    });

    it('should offer no way to dismiss it', () => {
        // It describes the page's state, which a click does not change.
        expect(
            spectator
                .query(byTestId('missing-language-banner'))
                ?.querySelector('.p-message-close-button')
        ).toBeNull();
    });
});
