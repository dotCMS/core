import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';

import { DotAgentApprovalComponent } from './dot-agent-approval.component';

describe('DotAgentApprovalComponent', () => {
    let spectator: Spectator<DotAgentApprovalComponent>;

    const createComponent = createComponentFactory({
        component: DotAgentApprovalComponent,
        providers: [mockProvider(DotMessageService, { get: (key: string) => key })],
        detectChanges: false
    });

    const clickButton = (testId: string) => {
        const button = spectator.query(byTestId(testId))?.querySelector('button');
        spectator.click(button);
    };

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('approval', { id: 3, method: 'POST', path: '/api/v2/tags' });
        spectator.detectChanges();
    });

    it('should show the method and path of the request', () => {
        expect(spectator.query(byTestId('dot-agent-approval-request'))).toHaveText(
            'POST /api/v2/tags'
        );
        expect(spectator.query(byTestId('dot-agent-approval'))).toHaveText(
            'dot-agent.approval.intro'
        );
    });

    it('should name the card for assistive technology', () => {
        const card = spectator.query(byTestId('dot-agent-approval'));

        expect(card).toHaveAttribute('role', 'group');
        expect(card).toHaveAttribute('aria-label', 'dot-agent.approval.aria');
    });

    it('should label the buttons from the language keys', () => {
        expect(spectator.query(byTestId('dot-agent-approval-allow'))).toHaveText(
            'dot-agent.approval.allow'
        );
        expect(spectator.query(byTestId('dot-agent-approval-deny'))).toHaveText(
            'dot-agent.approval.deny'
        );
    });

    it('should answer true when the user allows the request', () => {
        const answered = vi.spyOn(spectator.output('answered'), 'emit');

        clickButton('dot-agent-approval-allow');

        expect(answered).toHaveBeenCalledWith(true);
    });

    it('should answer false when the user denies the request', () => {
        const answered = vi.spyOn(spectator.output('answered'), 'emit');

        clickButton('dot-agent-approval-deny');

        expect(answered).toHaveBeenCalledWith(false);
    });

    it('should show a new request when the input changes', () => {
        spectator.setInput('approval', { id: 4, method: 'DELETE', path: '/api/v1/tags/news' });
        spectator.detectChanges();

        expect(spectator.query(byTestId('dot-agent-approval-request'))).toHaveText(
            'DELETE /api/v1/tags/news'
        );
    });
});
