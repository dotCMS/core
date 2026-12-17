import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';

import { Clipboard } from '@angular/cdk/clipboard';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityCopyNameComponent } from './copy-name.component';

describe('DotObservabilityCopyNameComponent', () => {
    let spectator: Spectator<DotObservabilityCopyNameComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityCopyNameComponent,
        providers: [
            mockProvider(Clipboard),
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

    it('should give the copy button an accessible name that says what it copies', () => {
        const button = spectator.query(byTestId('copy-name-button'));

        expect(button).toHaveAttribute('aria-label', 'Copy elasticsearch');
    });

    it('should copy the technical name', () => {
        spectator.click(byTestId('copy-name-button'));

        expect(spectator.inject(Clipboard).copy).toHaveBeenCalledWith('elasticsearch');
    });
});
