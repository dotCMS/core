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

    it('should cover its positioned parent below the sticky header', () => {
        // `z-1`: a higher z-index paints the glass over the editor's sticky header (`z-10`).
        expect(spectator.element).toHaveClass(['absolute', 'inset-0', 'z-1', 'rounded-[inherit]'], {
            strict: false
        });
        expect(spectator.element.getAttribute('data-testid')).toBe('field-loading-overlay');
    });

    it('should hide the spinner from assistive technology', () => {
        const spinner = spectator.query('.material-symbols-outlined');

        expect(spinner?.getAttribute('aria-hidden')).toBe('true');
    });
});
