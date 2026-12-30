import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotFieldLoadingOverlayComponent } from './dot-field-loading-overlay.component';

describe('DotFieldLoadingOverlayComponent', () => {
    let spectator: Spectator<DotFieldLoadingOverlayComponent>;

    const createComponent = createComponentFactory({
        component: DotFieldLoadingOverlayComponent,
        detectChanges: false
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('message', 'Loading editor…');
        spectator.detectChanges();
    });

    it('should show the message in a visible status pill', () => {
        const message = spectator.query(byTestId('field-loading-overlay-message'));

        expect(message).toHaveText('Loading editor…');
        expect(message?.getAttribute('role')).toBe('status');
        expect(message).not.toHaveClass('sr-only');
    });

    it('should show a new message when the input changes', () => {
        spectator.setInput('message', 'Loading custom field…');
        spectator.detectChanges();

        expect(spectator.query(byTestId('field-loading-overlay-message'))).toHaveText(
            'Loading custom field…'
        );
    });

    it('should show a spinner, hidden from assistive technology', () => {
        const spinner = spectator.query(byTestId('field-loading-overlay-spinner'));

        expect(spinner).toBeTruthy();
        expect(spinner?.getAttribute('aria-hidden')).toBe('true');
    });
});
