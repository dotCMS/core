import { Spectator, byTestId, createComponentFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUveMissingLanguageBannerComponent } from './dot-uve-missing-language-banner.component';

const MESSAGES = new MockDotMessageService({
    'uve.editor.page.missing.language.title': 'No {0} version of this page.',
    'uve.editor.page.missing.language.description':
        'You are seeing the content that has a version in this language.',
    'uve.editor.page.missing.language.create': 'Create version'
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
        spectator.setInput('canCreate', true);
        spectator.detectChanges();
    });

    describe('for a user who cannot edit the page', () => {
        beforeEach(() => {
            spectator.setInput('canCreate', false);
            spectator.detectChanges();
        });

        it('should still say what the page shows', () => {
            expect(spectator.query(byTestId('missing-language-banner-title'))).toHaveText(
                'No Spanish version of this page.'
            );
            expect(spectator.query(byTestId('missing-language-banner-description'))).toHaveText(
                'You are seeing the content that has a version in this language.'
            );
        });

        it('should not offer to create the version', () => {
            expect(spectator.query(byTestId('missing-language-banner-create'))).toBeNull();
        });
    });

    it('should warn, in a bold title, that the page has no version in the language', () => {
        const banner = spectator.query(byTestId('missing-language-banner'));
        const title = spectator.query(byTestId('missing-language-banner-title'));

        expect(banner).toHaveAttribute('severity', 'warn');
        expect(title?.tagName).toBe('STRONG');
        expect(title).toHaveText('No Spanish version of this page.');
    });

    it('should explain what the page shows meanwhile', () => {
        expect(spectator.query(byTestId('missing-language-banner-description'))).toHaveText(
            'You are seeing the content that has a version in this language.'
        );
    });

    it('should name the language once, in the title', () => {
        const banner = spectator.query(byTestId('missing-language-banner'));

        expect(banner?.textContent?.match(/Spanish/g)).toHaveLength(1);
    });

    it('should offer to create the version', () => {
        expect(spectator.query(byTestId('missing-language-banner-create'))).toHaveText(
            'Create version'
        );
    });

    it('should follow the language it is given', () => {
        spectator.setInput('language', 'French');
        spectator.detectChanges();

        expect(spectator.query(byTestId('missing-language-banner-title'))).toHaveText(
            'No French version of this page.'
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
