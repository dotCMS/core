import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotFormatDateService, DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityAuditComponent } from './audit.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedAudit
} from '../../testing/observability-store.mock';
import { createAudit, createAvailableAudit } from '../../testing/observability.mocks';

import type { ObservabilityAuditAvailability } from '../../models/observability.models';

/**
 * What `DotFormatDateService.localeOptions` holds after a page reload: the login form is the only
 * caller of `setLang`, so the getter returns undefined even though its type does not say so.
 */
const DATE_LOCALE_NEVER_SET = undefined as unknown as DotFormatDateService['localeOptions'];

describe('DotObservabilityAuditComponent', () => {
    let spectator: Spectator<DotObservabilityAuditComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityAuditComponent,
        detectChanges: false,
        providers: [
            mockProvider(DotFormatDateService, { localeOptions: { locale: { code: 'en-US' } } }),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    function count(name: 'written' | 'dropped' | 'failed'): HTMLElement | null {
        return spectator.query(byTestId(`audit-count-${name}`));
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-12-09T14:01:00Z'));
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('before the audit stream is part of the release', () => {
        beforeEach(() => {
            setLoadedAudit(store, createAudit());
            spectator.detectChanges();
        });

        it('should say the audit stream is not available in this version', () => {
            expect(spectator.query(byTestId('audit-not-in-this-version'))).toHaveText(
                'The audit stream is not available in this version.'
            );
        });

        it('should show no counts', () => {
            expect(count('written')).not.toExist();
            expect(count('dropped')).not.toExist();
            expect(count('failed')).not.toExist();
        });

        it('should name the node that answered', () => {
            expect(spectator.element).toContainText('Node dotcms-node-1');
        });
    });

    describe('counts', () => {
        it('should show the written, dropped and failed counts, formatted for the locale', () => {
            setLoadedAudit(store, createAvailableAudit());
            spectator.detectChanges();

            expect(count('written')).toContainText('Written');
            expect(count('written')).toContainText('18,342');
            expect(count('dropped')).toContainText('Dropped');
            expect(count('dropped')).toContainText('0');
            expect(count('failed')).toContainText('Failed');
            expect(count('failed')).toContainText('3');
        });

        it('should use the signed-in language that is set after the section was created', () => {
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedAudit(store, createAvailableAudit());
            spectator.detectChanges();

            expect(count('written')).toContainText('18.342');
        });

        it('should use the signed-in language after a page reload, when the date locale was never set', () => {
            spectator.inject(DotFormatDateService).localeOptions = DATE_LOCALE_NEVER_SET;
            spectator.inject(LoginService).currentUserLanguageId = 'de_DE';
            setLoadedAudit(store, createAvailableAudit());
            spectator.detectChanges();

            expect(count('written')).toContainText('18.342');
        });

        it.each(['', 'not a locale'])(
            'should fall back to the browser default for the signed-in language "%s"',
            (languageId) => {
                spectator.inject(DotFormatDateService).localeOptions = DATE_LOCALE_NEVER_SET;
                spectator.inject(LoginService).currentUserLanguageId = languageId;
                setLoadedAudit(store, createAvailableAudit());

                expect(() => spectator.detectChanges()).not.toThrow();
                expect(count('written')).toContainText(new Intl.NumberFormat().format(18342));
            }
        );

        it('should say since when the node has been counting', () => {
            setLoadedAudit(store, createAvailableAudit());
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-since'))).toContainText('Counting since');
        });

        it('should draw attention to a non-zero failed count, in words as well as style', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 3 }));
            spectator.detectChanges();

            expect(count('failed')).toHaveAttribute('data-attention', 'true');
            expect(count('dropped')).not.toHaveAttribute('data-attention', 'true');
            expect(spectator.query(byTestId('audit-attention'))).toHaveText(
                'Some audit events were dropped or could not be written, so your monitoring system may be missing them.'
            );
        });

        it('should draw attention to a non-zero dropped count', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 7, failed: 0 }));
            spectator.detectChanges();

            expect(count('dropped')).toHaveAttribute('data-attention', 'true');
            expect(count('failed')).not.toHaveAttribute('data-attention', 'true');
            expect(spectator.query(byTestId('audit-attention'))).toExist();
        });

        it('should draw no attention when nothing was dropped or failed', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-attention'))).not.toExist();
            expect(spectator.queryAll('[data-attention="true"]')).toHaveLength(0);
        });
    });

    describe('stream switched off', () => {
        it('should say the stream is switched off rather than show zero events as if all were well', () => {
            setLoadedAudit(
                store,
                createAvailableAudit({
                    availability: 'SWITCHED_OFF',
                    written: 0,
                    dropped: 0,
                    failed: 0
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-switched-off'))).toHaveText(
                'The audit stream is switched off on this node.'
            );
            expect(spectator.query(byTestId('audit-empty'))).not.toExist();
        });
    });

    describe('counts not reported', () => {
        it('should say the stream did not report its counts and show none', () => {
            setLoadedAudit(store, createAudit({ availability: 'NOT_REPORTED' }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-not-reported'))).toHaveText(
                'The audit stream did not report its counts.'
            );
            expect(count('written')).not.toExist();
        });
    });

    describe('a count the stream did not report', () => {
        it('should say the count was not reported rather than show it as 0', () => {
            setLoadedAudit(store, createAvailableAudit({ dropped: 0, failed: null }));
            spectator.detectChanges();

            expect(count('failed')).toContainText('Not reported');
            expect(count('failed')).not.toContainText('0');
            expect(count('dropped')).toContainText('0');
        });

        it('should not say nothing was written when the written count was not reported', () => {
            setLoadedAudit(store, createAvailableAudit({ written: null, dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-empty'))).not.toExist();
            expect(count('written')).toContainText('Not reported');
        });

        it('should treat an availability it does not know as not reported', () => {
            setLoadedAudit(
                store,
                createAvailableAudit({
                    availability: 'PAUSED' as unknown as ObservabilityAuditAvailability
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-not-reported'))).toHaveText(
                'The audit stream did not report its counts.'
            );
            expect(count('written')).not.toExist();
        });
    });

    describe('states', () => {
        it('should show a loading state before the first answer', () => {
            store.audit.set(null);
            store.auditStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            const loading = spectator.query(byTestId('audit-loading'));
            expect(loading).toExist();
            expect(loading).toHaveAttribute('role', 'status');
            expect(loading).toHaveAttribute('aria-label', 'Loading the audit stream');
        });

        it('should show an empty state when no event has been written yet', () => {
            setLoadedAudit(store, createAvailableAudit({ written: 0, dropped: 0, failed: 0 }));
            spectator.detectChanges();

            expect(spectator.query(byTestId('audit-empty'))).toHaveText(
                'No audit events have been written since the node started.'
            );
        });

        it('should show an error state when the audit stream could not be loaded', () => {
            store.audit.set(null);
            store.auditStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            const error = spectator.query(byTestId('audit-error'));
            expect(error).toHaveText('The audit stream could not be loaded.');
            expect(error).toHaveAttribute('role', 'alert');
        });

        it('should keep the counts and say they are out of date after a failed refresh', () => {
            setLoadedAudit(store, createAvailableAudit());
            store.auditStale.set(true);
            store.auditLastGoodAt.set(new Date('2026-12-09T14:00:00Z').getTime());
            spectator.detectChanges();

            expect(count('written')).toExist();
            expect(spectator.element).toContainText('This data is out of date');
        });
    });

    describe('refresh', () => {
        beforeEach(() => {
            setLoadedAudit(store, createAvailableAudit());
            spectator.detectChanges();
        });

        it('should offer a labelled Refresh action', () => {
            const button = spectator.query(byTestId('audit-refresh-button'));
            const name = button?.getAttribute('aria-label') ?? button?.textContent?.trim();

            expect(name).toBe('Refresh');
        });

        it('should make one read-only load and never re-run the health checks', () => {
            spectator.click(byTestId('audit-refresh-button'));

            expect(store.refresh).toHaveBeenCalledTimes(1);
            expect(store.rerunHealth).not.toHaveBeenCalled();
        });
    });
});
