import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotFieldLoadingStatusComponent } from './dot-field-loading-status.component';

describe('DotFieldLoadingStatusComponent', () => {
    let spectator: Spectator<DotFieldLoadingStatusComponent>;

    const createComponent = createComponentFactory({
        component: DotFieldLoadingStatusComponent,
        detectChanges: false
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('message', 'Loading related content…');
        spectator.detectChanges();
    });

    it('should announce the message as a status', () => {
        const status = spectator.query(byTestId('field-loading-status'));

        expect(status).toHaveText('Loading related content…');
        expect(status?.getAttribute('role')).toBe('status');
    });

    it('should keep the message visually hidden: the skeleton is the visual cue', () => {
        expect(spectator.query(byTestId('field-loading-status'))).toHaveClass('sr-only');
    });
});
