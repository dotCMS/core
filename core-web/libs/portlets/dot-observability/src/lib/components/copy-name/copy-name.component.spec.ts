import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';
import { DotCopyButtonComponent } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityCopyNameComponent } from './copy-name.component';

describe('DotObservabilityCopyNameComponent', () => {
    let spectator: Spectator<DotObservabilityCopyNameComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityCopyNameComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({ 'observability.copy-name.copy': 'Copy {0}' })
            }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('label', 'Search cluster');
        spectator.setInput('technicalName', 'elasticsearch');
        spectator.detectChanges();
    });

    it('should show the readable name first and the technical name beside it', () => {
        const label = spectator.query(byTestId('copy-name-label'));
        const technical = spectator.query(byTestId('copy-name-technical'));

        expect(label).toHaveText('Search cluster');
        expect(technical).toHaveText('elasticsearch');
        expect(
            label?.compareDocumentPosition(technical as Node) === Node.DOCUMENT_POSITION_FOLLOWING
        ).toBe(true);
    });

    it('should show a name once when the readable and the technical name are the same', () => {
        spectator.setInput('label', 'elasticsearch');
        spectator.detectChanges();

        expect(spectator.query(byTestId('copy-name-label'))).not.toExist();
        expect(spectator.query(byTestId('copy-name-technical'))).toHaveText('elasticsearch');
    });

    it('should give the copy button an accessible name that says what it copies', () => {
        const button = spectator.query('[data-testid="copy-name-button"] button');

        expect(button).toHaveAttribute('aria-label', 'Copy elasticsearch');
    });

    it('should not take focus when the page opens', () => {
        expect(spectator.query('[autofocus]')).not.toExist();
    });

    it('should copy the technical name', () => {
        expect(spectator.query(DotCopyButtonComponent)?.copy()).toBe('elasticsearch');
    });
});
