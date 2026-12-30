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

    /** Clicks the native button inside the PrimeNG `p-button` carrying this test id. */
    const clickButton = (testId: string) => spectator.click(`[data-testid="${testId}"] button`);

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
        const answered = vi.spyOn(spectator.output('$answered'), 'emit');

        clickButton('dot-agent-approval-allow');

        expect(answered).toHaveBeenCalledWith(true);
    });

    it('should answer false when the user denies the request', () => {
        const answered = vi.spyOn(spectator.output('$answered'), 'emit');

        clickButton('dot-agent-approval-deny');

        expect(answered).toHaveBeenCalledWith(false);
    });

    it('should offer no details when the request sends neither a query nor a body', () => {
        expect(spectator.query(byTestId('dot-agent-approval-toggle'))).toBeNull();
        expect(spectator.query(byTestId('dot-agent-approval-details'))).toBeNull();
    });

    describe('details', () => {
        const WRITE = {
            id: 5,
            method: 'PUT',
            path: '/api/v1/workflow/actions/default/fire/PUBLISH',
            query: { indexPolicy: 'WAIT_FOR' },
            body: { type: 'json' as const, value: { contentlet: { title: 'Hi' } } }
        };

        const toggle = () =>
            spectator.query<HTMLButtonElement>(byTestId('dot-agent-approval-toggle'));
        const details = () => spectator.query<HTMLElement>(byTestId('dot-agent-approval-details'));

        beforeEach(() => {
            spectator.setInput('approval', WRITE);
            spectator.detectChanges();
        });

        it('should start collapsed, behind a real button that says what it controls', () => {
            expect(toggle()?.tagName).toBe('BUTTON');
            expect(toggle()).toHaveAttribute('type', 'button');
            expect(toggle()).toHaveText('dot-agent.approval.details.show');
            expect(toggle()).toHaveAttribute('aria-expanded', 'false');
            expect(toggle()?.getAttribute('aria-controls')).toBe(details()?.id);
            expect(details()?.id).toBeTruthy();
            expect(details()).toHaveAttribute('hidden');
        });

        it('should expand to the query and the pretty-printed body, and collapse again', () => {
            spectator.click(byTestId('dot-agent-approval-toggle'));

            expect(toggle()).toHaveAttribute('aria-expanded', 'true');
            expect(toggle()).toHaveText('dot-agent.approval.details.hide');
            expect(details()).not.toHaveAttribute('hidden');
            expect(spectator.query(byTestId('dot-agent-approval-query'))?.textContent).toBe(
                JSON.stringify({ indexPolicy: 'WAIT_FOR' }, null, 2)
            );
            expect(spectator.query(byTestId('dot-agent-approval-body'))?.textContent).toBe(
                JSON.stringify({ contentlet: { title: 'Hi' } }, null, 2)
            );
            expect(details()).toHaveText('dot-agent.approval.query');
            expect(details()).toHaveText('dot-agent.approval.body');

            spectator.click(byTestId('dot-agent-approval-toggle'));

            expect(toggle()).toHaveAttribute('aria-expanded', 'false');
            expect(details()).toHaveAttribute('hidden');
        });

        it('should show a multipart body as its fields, and only what is sent', () => {
            spectator.setInput('approval', {
                id: 6,
                method: 'POST',
                path: '/api/v1/workflow/actions/default/fire/NEW',
                body: {
                    type: 'multipart',
                    fields: { file: { file: 'logo.png', type: 'image/png', size: 7 } }
                }
            });
            spectator.detectChanges();
            spectator.click(byTestId('dot-agent-approval-toggle'));

            expect(spectator.query(byTestId('dot-agent-approval-body'))?.textContent).toBe(
                JSON.stringify({ file: { file: 'logo.png', type: 'image/png', size: 7 } }, null, 2)
            );
            expect(spectator.query(byTestId('dot-agent-approval-query'))).toBeNull();
        });

        it('should render a body as text, never as markup', () => {
            const script = '<script>alert(1)</script><img src=x onerror=alert(2)>';
            spectator.setInput('approval', {
                ...WRITE,
                body: { type: 'json', value: { title: script } }
            });
            spectator.detectChanges();
            spectator.click(byTestId('dot-agent-approval-toggle'));

            const body = spectator.query(byTestId('dot-agent-approval-body'));
            expect(body?.textContent).toContain(script);
            expect(body?.querySelector('script, img')).toBeNull();
        });

        it('should collapse again for the next request', () => {
            spectator.click(byTestId('dot-agent-approval-toggle'));

            spectator.setInput('approval', { ...WRITE, id: 7 });
            spectator.detectChanges();

            expect(toggle()).toHaveAttribute('aria-expanded', 'false');
            expect(details()).toHaveAttribute('hidden');
        });
    });

    it('should show a new request when the input changes', () => {
        spectator.setInput('approval', { id: 4, method: 'DELETE', path: '/api/v1/tags/news' });
        spectator.detectChanges();

        expect(spectator.query(byTestId('dot-agent-approval-request'))).toHaveText(
            'DELETE /api/v1/tags/news'
        );
    });
});
