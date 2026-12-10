import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';

import { DotLogEntryDetailComponent } from './log-entry-detail.component';

import { createLogEntry, LOG_T0 } from '../../../testing/log-viewer.mocks';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';

describe('DotLogEntryDetailComponent', () => {
    let spectator: Spectator<DotLogEntryDetailComponent>;

    const createComponent = createComponentFactory({
        component: DotLogEntryDetailComponent,
        detectChanges: false,
        providers: [{ provide: DotMessageService, useFactory: createObservabilityMessageService }]
    });

    const ENTRY = createLogEntry({
        seq: 9,
        level: 'ERROR',
        logger: 'com.example.Auth',
        thread: 'http-nio-8080-exec-7',
        message: 'Assertion rejected\nsecond line <i>not markup</i>',
        thrown: 'java.lang.IllegalStateException: boom\n\tat com.example.Auth.check(Auth.java:42)'
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('entry', ENTRY);
        spectator.detectChanges();
    });

    it('should show the whole message, every line, as text', () => {
        const message = spectator.query(byTestId('log-entry-detail-message'));

        expect(message?.textContent).toBe('Assertion rejected\nsecond line <i>not markup</i>');
        expect(message?.querySelector('i')).toBeNull();
    });

    it('should keep the whole stack trace with its entry', () => {
        expect(spectator.query(byTestId('log-entry-detail-thrown'))?.textContent).toBe(
            'java.lang.IllegalStateException: boom\n\tat com.example.Auth.check(Auth.java:42)'
        );
    });

    it('should show the time with milliseconds, the level, logger and thread', () => {
        expect(
            spectator.query(byTestId('log-entry-detail-time'))?.querySelector('time')
        ).toHaveAttribute('datetime', new Date(LOG_T0).toISOString());
        expect(spectator.query(byTestId('log-entry-detail-time'))?.textContent).toContain(
            `.${`${new Date(LOG_T0).getMilliseconds()}`.padStart(3, '0')}`
        );
        expect(spectator.query(byTestId('log-entry-detail-level'))).toHaveText('ERROR');
        expect(spectator.query(byTestId('log-entry-detail-logger'))).toHaveText('com.example.Auth');
        expect(spectator.query(byTestId('log-entry-detail-thread'))).toHaveText(
            'http-nio-8080-exec-7'
        );
    });

    it('should leave out the stack trace block when there is none', () => {
        spectator.setInput('entry', createLogEntry({ thrown: null }));
        spectator.detectChanges();

        expect(spectator.query(byTestId('log-entry-detail-thrown'))).toBeNull();
    });

    it('should say when the message or the stack trace was shortened', () => {
        expect(spectator.query(byTestId('log-entry-detail-truncated'))).toBeNull();

        spectator.setInput(
            'entry',
            createLogEntry({ messageTruncated: true, thrown: 't', thrownTruncated: true })
        );
        spectator.detectChanges();

        expect(spectator.query(byTestId('log-entry-detail-truncated'))).toHaveText(
            'shortened to 10,000 characters'
        );
    });

    it('should take focus when it opens, so Escape closes it straight away', () => {
        const detail = spectator.query(byTestId('log-entry-detail')) as HTMLElement;
        let closed = false;
        spectator.output('closed').subscribe(() => (closed = true));

        expect(detail.contains(document.activeElement)).toBe(true);

        spectator.dispatchKeyboardEvent(document.activeElement as HTMLElement, 'keydown', 'Escape');

        expect(closed).toBe(true);
    });

    it('should take focus again when another entry is shown while it is open', () => {
        const outside = document.createElement('button');
        document.body.appendChild(outside);
        outside.focus();

        spectator.setInput('entry', createLogEntry({ seq: 10, message: 'another' }));
        spectator.detectChanges();

        const detail = spectator.query(byTestId('log-entry-detail')) as HTMLElement;
        expect(detail.contains(document.activeElement)).toBe(true);
        outside.remove();
    });

    it('should close with Escape', () => {
        let closed = 0;
        spectator.output('closed').subscribe(() => closed++);

        spectator.dispatchKeyboardEvent(
            spectator.query(byTestId('log-entry-detail')) as HTMLElement,
            'keydown',
            'Escape'
        );

        expect(closed).toBe(1);
    });

    it('should close with its close button', () => {
        let closed = 0;
        spectator.output('closed').subscribe(() => closed++);

        const button = spectator.query(byTestId('log-entry-detail-close'));
        spectator.click(button?.querySelector('button') ?? (button as HTMLElement));

        expect(closed).toBe(1);
    });

    it('should name the panel for assistive technology', () => {
        const panel = spectator.query(byTestId('log-entry-detail'));

        expect(panel).toHaveAttribute('role', 'region');
        expect(panel?.getAttribute('aria-labelledby')).toBeTruthy();
    });
});
