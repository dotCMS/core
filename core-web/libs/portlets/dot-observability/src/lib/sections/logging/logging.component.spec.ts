import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';

import { ConfirmationService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';

import { DotObservabilityLoggingComponent } from './logging.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setActiveChanges,
    setLoadedProfiles
} from '../../testing/observability-store.mock';
import { createLoggingChange, createLogProfile } from '../../testing/observability.mocks';

describe('DotObservabilityLoggingComponent', () => {
    let spectator: Spectator<DotObservabilityLoggingComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityLoggingComponent,
        detectChanges: false,
        providers: [
            provideRouter([]),
            provideNoopAnimations(),
            ConfirmationService,
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    beforeEach(() => {
        vi.useFakeTimers({ toFake: ['Date'] });
        vi.setSystemTime(new Date('2026-12-09T14:01:00Z'));
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
        setLoadedProfiles(store, [createLogProfile()]);
        setActiveChanges(store, [createLoggingChange()]);
        store.loggingActiveUpdatedAt.set('2026-12-09T14:00:00Z');
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('should say nothing about age while the active changes are current', () => {
        spectator.detectChanges();

        expect(spectator.query(byTestId('logging-stale'))).not.toExist();
    });

    it('should say the active changes are out of date, and when they last loaded, after a failed refresh', () => {
        store.loggingActive.set([]);
        store.loggingActiveStale.set(true);
        spectator.detectChanges();

        const stale = spectator.query(byTestId('logging-stale'));
        expect(stale).toContainText('The active logging changes are out of date');
        expect(stale?.querySelector('time')).toExist();
        expect(spectator.query(byTestId('profile-list-item-sign-in'))).toExist();
    });

    it('should leave that to the notice above the sections while it lists the changes', () => {
        store.loggingActive.set([createLoggingChange()]);
        store.loggingActiveStale.set(true);
        spectator.detectChanges();

        expect(spectator.query(byTestId('logging-stale'))).not.toExist();
    });

    it('should hold the profiles, the logger levels and the record of changes, in that order', () => {
        spectator.detectChanges();

        const parts = Array.from(
            spectator.element.querySelectorAll(
                'dot-observability-profile-list, dot-observability-logger-table, dot-observability-change-history'
            )
        ).map((element) => element.tagName.toLowerCase());

        expect(parts).toEqual([
            'dot-observability-profile-list',
            'dot-observability-logger-table',
            'dot-observability-change-history'
        ]);
    });
});
