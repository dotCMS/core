import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityStatusTagComponent } from './status-tag.component';

import type { ObservabilityCheckStatus } from '../../models/observability.models';

const STATUS_WORDS: Record<ObservabilityCheckStatus, string> = {
    UP: 'Up',
    DEGRADED: 'Degraded',
    DOWN: 'Down',
    UNKNOWN: 'Unknown',
    SWITCHED_OFF: 'Switched off'
};

const messages = Object.fromEntries(
    Object.entries(STATUS_WORDS).map(([status, word]) => [`observability.status.${status}`, word])
);

describe('DotObservabilityStatusTagComponent', () => {
    let spectator: Spectator<DotObservabilityStatusTagComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityStatusTagComponent,
        providers: [{ provide: DotMessageService, useValue: new MockDotMessageService(messages) }]
    });

    function render(
        status: ObservabilityCheckStatus
    ): Spectator<DotObservabilityStatusTagComponent> {
        spectator = createComponent({ detectChanges: false });
        spectator.setInput('status', status);
        spectator.detectChanges();

        return spectator;
    }

    it.each(Object.entries(STATUS_WORDS))('should say %s in words', (status, word) => {
        render(status as ObservabilityCheckStatus);

        expect(spectator.query(byTestId('status-tag'))).toHaveText(word);
    });

    it('should show an icon whose shape differs for every status, so colour is never the only cue', () => {
        const iconClasses = (Object.keys(STATUS_WORDS) as ObservabilityCheckStatus[]).map(
            (status) => {
                render(status);
                const icon = spectator.query(byTestId('status-tag-icon'));
                expect(icon).toExist();

                return icon?.className ?? '';
            }
        );

        expect(new Set(iconClasses).size).toBe(iconClasses.length);
    });

    it('should hide the icon from screen readers because the word carries the meaning', () => {
        render('DOWN');

        expect(spectator.query(byTestId('status-tag-icon'))).toHaveAttribute('aria-hidden', 'true');
    });
});
