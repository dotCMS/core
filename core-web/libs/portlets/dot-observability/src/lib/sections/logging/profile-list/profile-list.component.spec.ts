import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityProfileListComponent } from './profile-list.component';

import { ObservabilityStore } from '../../../store/observability.store';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setActiveChanges,
    setLoadedProfiles
} from '../../../testing/observability-store.mock';
import {
    createIndexingProfile,
    createLoggingChange,
    createLogProfile
} from '../../../testing/observability.mocks';

describe('DotObservabilityProfileListComponent', () => {
    let spectator: Spectator<DotObservabilityProfileListComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityProfileListComponent,
        detectChanges: false,
        providers: [
            provideRouter([]),
            provideNoopAnimations(),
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
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    function item(id: string): HTMLElement | null {
        return spectator.query(byTestId(`profile-list-item-${id}`));
    }

    it('should load the profiles when shown', () => {
        spectator.detectChanges();

        expect(store.loadProfiles).toHaveBeenCalledTimes(1);
    });

    describe('states', () => {
        it('should show a labelled loading state', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-list-loading'))).toHaveAttribute(
                'aria-label',
                'Loading log profiles'
            );
        });

        it('should say when there are no profiles', () => {
            setLoadedProfiles(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-list-empty'))).toHaveText(
                'No log profiles are available.'
            );
        });

        it('should say when the profiles could not be loaded', () => {
            store.loggingProfilesStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-list-error'))).toHaveText(
                'Log profiles could not be loaded.'
            );
        });
    });

    describe('loaded', () => {
        beforeEach(() => {
            setLoadedProfiles(store, [createLogProfile(), createIndexingProfile()]);
            setActiveChanges(store, []);
            spectator.detectChanges();
        });

        it('should list every profile with its name and description', () => {
            expect(item('sign-in')).toContainText('Sign-in and authentication');
            expect(item('sign-in')).toContainText('Signing in, single sign-on');
            expect(item('indexing')).toContainText('Indexing and reindexing');
        });

        it('should show the number of loggers and the expected volume', () => {
            expect(item('sign-in')?.querySelector('[data-testid="profile-list-count"]')).toHaveText(
                '3 loggers'
            );
            expect(
                item('sign-in')?.querySelector('[data-testid="profile-list-volume"]')
            ).toHaveText('Moderate volume');
            expect(
                item('indexing')?.querySelector('[data-testid="profile-list-volume"]')
            ).toHaveText('High volume');
        });

        it('should name one logger in the singular', () => {
            setLoadedProfiles(store, [createLogProfile({ loggerCount: 1 })]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-list-count'))?.textContent?.trim()).toBe(
                '1 logger'
            );
        });

        it('should show a profile that is off as off, with a labelled turn-on action', () => {
            expect(item('sign-in')?.querySelector('[data-testid="profile-list-state"]')).toHaveText(
                'Off'
            );
            expect(
                item('sign-in')?.querySelector('[data-testid="profile-list-turn-on"]')
            ).toHaveAttribute('aria-label', 'Turn on Sign-in and authentication');
        });

        it('should open the profile dialog with that profile chosen', () => {
            spectator.click(
                item('indexing')?.querySelector(
                    '[data-testid="profile-list-turn-on"]'
                ) as HTMLElement
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog'), { root: true })).toExist();
            expect(
                spectator.query<HTMLInputElement>(byTestId('profile-dialog-radio-indexing'), {
                    root: true
                })?.checked
            ).toBe(true);
        });
    });

    describe('a profile that is on', () => {
        beforeEach(() => {
            setLoadedProfiles(store, [
                createLogProfile({ activeChangeId: 'c-7f3e' }),
                createIndexingProfile()
            ]);
            setActiveChanges(store, [createLoggingChange()]);
            spectator.detectChanges();
        });

        it('should show it as on with the time remaining', () => {
            const state = item('sign-in')?.querySelector('[data-testid="profile-list-state"]');

            expect(state).toContainText('On');
            expect(state).toContainText('29 minutes left');
        });

        it('should offer to extend it instead of turning it on', () => {
            expect(
                item('sign-in')?.querySelector('[data-testid="profile-list-turn-on"]')
            ).toBeNull();

            spectator.click(
                item('sign-in')?.querySelector('[data-testid="profile-list-extend"]') as HTMLElement
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('profile-dialog-submit'), { root: true })).toHaveText(
                'Extend by 30 minutes'
            );
        });

        it('should link to the Log viewer on its names since it was turned on', () => {
            const link = item('sign-in')?.querySelector(
                '[data-testid="profile-list-view-output"]'
            ) as HTMLAnchorElement;
            const url = new URL(link.href);

            expect(link).toHaveText('View output');
            expect(link).toHaveAttribute('aria-label', 'View output of Sign-in and authentication');
            expect(url.pathname).toBe('/observability-beta/logs');
            expect(url.searchParams.get('names')).toBe(
                'com.dotcms.auth,com.dotcms.cms.login,com.dotcms.rest.WebResource'
            );
            expect(url.searchParams.get('from')).toBe('2026-12-09T14:00:00Z');
        });

        it('should not link a profile that is off', () => {
            expect(
                item('indexing')?.querySelector('[data-testid="profile-list-view-output"]')
            ).toBeNull();
        });

        it('should take the active state from the active changes, not only the profile list', () => {
            setActiveChanges(store, []);
            spectator.detectChanges();

            expect(item('sign-in')?.querySelector('[data-testid="profile-list-state"]')).toHaveText(
                'Off'
            );
        });
    });
});
