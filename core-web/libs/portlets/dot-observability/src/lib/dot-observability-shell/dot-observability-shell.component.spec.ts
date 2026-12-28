import {
    byTestId,
    createRoutingFactory,
    mockProvider,
    SpectatorRouting
} from '@openng/spectator/vitest';
import { NEVER, Observable, of } from 'rxjs';
import { MockInstance, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { ConfirmationService } from 'primeng/api';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotPropertiesService
} from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { GlobalStore } from '@dotcms/store';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityShellComponent } from './dot-observability-shell.component';

import { dotObservabilityRoutes } from '../lib.routes';
import { ObservabilityStore } from '../store/observability.store';
import { OBSERVABILITY_TEST_MESSAGES } from '../testing/observability-messages.mock';
import {
    createAudit,
    createHealth,
    createLoggingChange,
    createMetrics
} from '../testing/observability.mocks';

const ACTIVE_URL = '/api/v1/observability/logging/changes/active';

@Component({ selector: 'dot-section-stub', template: '' })
class SectionStubComponent {}

const messages = {
    ...OBSERVABILITY_TEST_MESSAGES,
    'com.dotcms.repackage.javax.portlet.title.observability-beta': 'Observability (Beta)',
    close: 'Close',
    'observability.access.checking': 'Checking your access',
    'observability.access.denied': 'Observability needs the CMS Administrator role.',
    'observability.access.disabled':
        'Observability is turned off. To turn it on, set the DOT_FEATURE_FLAG_OBSERVABILITY_PORTLET environment variable to true (or FEATURE_FLAG_OBSERVABILITY_PORTLET=true in dotmarketing-config.properties) and restart dotCMS.',
    'observability.section.overview': 'Overview',
    'observability.section.health': 'Health',
    'observability.section.metrics': 'Metrics',
    'observability.section.logging': 'Logging',
    'observability.section.logs': 'Log viewer',
    'observability.section.audit': 'Audit stream'
};

/** The fixed order of FR-003. Only the sections built so far are shown. */
const FIXED_ORDER = ['overview', 'health', 'metrics', 'logging', 'logs', 'audit'];
const BUILT_SECTIONS = ['overview', 'health', 'metrics', 'logging', 'audit'];

describe('DotObservabilityShellComponent', () => {
    let spectator: SpectatorRouting<DotObservabilityShellComponent>;
    let httpTesting: HttpTestingController;
    let globalStore: InstanceType<typeof GlobalStore>;

    const createComponent = createRoutingFactory({
        component: DotObservabilityShellComponent,
        stubsEnabled: false,
        detectChanges: false,
        routes: [
            {
                path: 'observability-beta',
                children: [
                    { path: '', redirectTo: 'overview', pathMatch: 'full' },
                    { path: 'overview', component: SectionStubComponent },
                    { path: 'health', component: SectionStubComponent },
                    { path: 'metrics', component: SectionStubComponent },
                    { path: 'logging', component: SectionStubComponent }
                ]
            }
        ],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            provideNoopAnimations(),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useValue: new MockDotMessageService(messages) }
        ]
    });

    function setUp(
        admin: boolean,
        currentUser$: Observable<unknown> = of({ admin, userId: 'u1' }),
        featureFlag: string | boolean = true
    ): void {
        spectator = createComponent({
            providers: [
                mockProvider(DotPropertiesService, {
                    getKey: vi.fn().mockReturnValue(of(featureFlag))
                }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(currentUser$)
                }),
                // Signal-store methods are instance properties, so they must be listed to be
                // mocked; fresh per test so call counts do not carry over.
                mockProvider(GlobalStore, {
                    setBreadcrumbs: vi.fn(),
                    addNewBreadcrumb: vi.fn(),
                    appendCrumb: vi.fn(),
                    setLastBreadcrumb: vi.fn()
                })
            ]
        });
        httpTesting = spectator.inject(HttpTestingController);
        globalStore = spectator.inject(GlobalStore);
        spectator.detectChanges();
    }

    /** Answers every pending health, active-changes, audit and metrics read. */
    function flushReads(active: unknown[] = []): void {
        httpTesting
            .match('/api/v1/observability/health')
            .forEach((req) => req.flush({ entity: createHealth() }));
        httpTesting.match(ACTIVE_URL).forEach((req) => req.flush({ entity: active }));
        httpTesting
            .match('/api/v1/observability/audit')
            .forEach((req) => req.flush({ entity: createAudit() }));
        // Answered so the audit read's time limit is not left pending for whenStable().
        httpTesting
            .match('/api/v1/observability/metrics')
            .forEach((req) => req.flush({ entity: createMetrics() }));
    }

    beforeEach(() => {
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
    });

    describe('while the current user is being checked', () => {
        beforeEach(() => setUp(false, NEVER));

        it('should show that access is being checked, and no sections', () => {
            expect(spectator.query(byTestId('observability-access-checking'))).toHaveAttribute(
                'aria-label',
                'Checking your access'
            );
            expect(spectator.query(byTestId('observability-tabs'))).not.toExist();
            expect(spectator.query(byTestId('observability-access-denied'))).not.toExist();
        });
    });

    describe('when the feature is turned off', () => {
        beforeEach(() => setUp(true, of({ admin: true, userId: 'u1' }), false));

        it('should say the feature is turned off and name the property that turns it on', () => {
            const notice = spectator.query(byTestId('observability-feature-disabled'));

            expect(notice).toContainText('turned off');
            expect(notice).toContainText('FEATURE_FLAG_OBSERVABILITY_PORTLET');
        });

        it('should show no sections and make no request', async () => {
            await spectator.router.navigateByUrl('/observability-beta/health');
            spectator.detectChanges();

            expect(spectator.query(byTestId('observability-tabs'))).not.toExist();
            expect(spectator.query(byTestId('observability-access-denied'))).not.toExist();
            httpTesting.verify();
        });

        it('should not read the current user', () => {
            expect(spectator.inject(DotCurrentUserService).getCurrentUser).not.toHaveBeenCalled();
        });
    });

    describe('for a user who is not a CMS Administrator', () => {
        beforeEach(() => setUp(false));

        it('should say the portlet needs the CMS Administrator role', () => {
            expect(spectator.query(byTestId('observability-access-denied'))).toContainText(
                'needs the CMS Administrator role'
            );
        });

        it('should make no request at all', async () => {
            await spectator.router.navigateByUrl('/observability-beta/health');
            spectator.detectChanges();

            httpTesting.verify();
        });

        it('should show no sections', () => {
            expect(spectator.query(byTestId('observability-tabs'))).not.toExist();
            expect(spectator.query(byTestId('observability-outlet'))).not.toExist();
        });
    });

    describe('for a CMS Administrator', () => {
        beforeEach(async () => {
            setUp(true);
            await spectator.router.navigateByUrl('/observability-beta');
            spectator.detectChanges();
            flushReads();
        });

        afterEach(() => flushReads());

        it('should not show the access message', () => {
            expect(spectator.query(byTestId('observability-access-denied'))).not.toExist();
        });

        it('should show the built sections as tabs in the fixed order', () => {
            const tabs = spectator
                .queryAll('[data-testid^="observability-tab-"]')
                .map((tab) => tab.getAttribute('data-testid')?.replace('observability-tab-', ''));

            expect(tabs).toEqual(BUILT_SECTIONS);
            expect(FIXED_ORDER.filter((id) => tabs.includes(id))).toEqual(tabs);
        });

        it('should label each tab with its section name', () => {
            expect(spectator.query(byTestId('observability-tab-overview'))).toHaveText('Overview');
            expect(spectator.query(byTestId('observability-tab-health'))).toHaveText('Health');
            expect(spectator.query(byTestId('observability-tab-metrics'))).toHaveText('Metrics');
            expect(spectator.query(byTestId('observability-tab-audit'))).toHaveText('Audit stream');
        });

        it('should not show sections that are not built yet', () => {
            for (const id of ['logs']) {
                expect(spectator.query(byTestId(`observability-tab-${id}`))).not.toExist();
            }
        });

        it('should give each section its own address', async () => {
            spectator.click(byTestId('observability-tab-health'));
            await spectator.fixture.whenStable();

            expect(spectator.router.url).toBe('/observability-beta/health');
        });

        it('should open the Overview by default', () => {
            expect(spectator.router.url).toBe('/observability-beta/overview');
            expect(spectator.inject(ObservabilityStore, true).activeSection()).toBe('overview');
        });

        it('should follow the address to the active section', async () => {
            await spectator.router.navigateByUrl('/observability-beta/health');
            spectator.detectChanges();

            expect(spectator.inject(ObservabilityStore, true).activeSection()).toBe('health');
        });

        it('should set the breadcrumb once', () => {
            expect(globalStore.setBreadcrumbs).toHaveBeenCalledTimes(1);
            expect(globalStore.setBreadcrumbs).toHaveBeenCalledWith([
                {
                    id: 'observability-beta',
                    label: 'Observability (Beta)',
                    url: '/dotAdmin/#/observability-beta',
                    target: '_self'
                }
            ]);
        });

        it('should add nothing to the breadcrumb when switching sections', async () => {
            await spectator.router.navigateByUrl('/observability-beta/health');
            spectator.detectChanges();
            await spectator.router.navigateByUrl('/observability-beta/overview');
            spectator.detectChanges();

            expect(globalStore.setBreadcrumbs).toHaveBeenCalledTimes(1);
            expect(globalStore.addNewBreadcrumb).not.toHaveBeenCalled();
            expect(globalStore.appendCrumb).not.toHaveBeenCalled();
            expect(globalStore.setLastBreadcrumb).not.toHaveBeenCalled();
        });

        it('should hold a polite live region for announcements', () => {
            expect(spectator.query(byTestId('observability-live-region'))).toHaveAttribute(
                'aria-live',
                'polite'
            );
        });

        it('should point the selected tab at the panel that holds the section', async () => {
            await spectator.router.navigateByUrl('/observability-beta/health');
            spectator.detectChanges();

            const selected = spectator.query('[role="tab"][aria-selected="true"]');
            const panelId = selected?.getAttribute('aria-controls') ?? '';
            const panel = spectator.query(`[id="${panelId}"]`);

            expect(panelId).not.toBe('');
            expect(panel).toHaveAttribute('role', 'tabpanel');
            expect(panel?.querySelector('[data-testid="observability-outlet"]')).toExist();
        });

        it('should render the active section in the outlet', () => {
            expect(spectator.query(byTestId('observability-outlet'))).toExist();
            expect(spectator.query('dot-section-stub')).toExist();
        });
    });

    describe('notice slot', () => {
        beforeEach(async () => {
            setUp(true);
            await spectator.router.navigateByUrl('/observability-beta');
            spectator.detectChanges();
            flushReads([createLoggingChange()]);
            spectator.detectChanges();
        });

        afterEach(() => flushReads());

        it('should show the logging notice above the sections', () => {
            const slot = spectator.query(byTestId('observability-notice-slot'));
            const tabs = spectator.query(byTestId('observability-tabs'));

            expect(slot?.querySelector('[data-testid="logging-banner"]')).toExist();
            expect(
                (slot as HTMLElement).compareDocumentPosition(tabs as HTMLElement) &
                    Node.DOCUMENT_POSITION_FOLLOWING
            ).toBeTruthy();
        });

        it('should keep the notice on every section', async () => {
            for (const section of ['health', 'logging']) {
                await spectator.router.navigateByUrl(`/observability-beta/${section}`);
                spectator.detectChanges();
                flushReads([createLoggingChange()]);
                spectator.detectChanges();

                expect(spectator.query(byTestId('logging-banner'))).toExist();
            }
        });

        it('should show no notice when no change is in effect', async () => {
            spectator.inject(ObservabilityStore, true).loadActiveChanges();
            flushReads([]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logging-banner'))).not.toExist();
        });
    });

    describe('confirm-dialog host', () => {
        let windowConfirm: MockInstance<(message?: string) => boolean>;

        beforeEach(async () => {
            windowConfirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
            setUp(true);
            await spectator.router.navigateByUrl('/observability-beta');
            spectator.detectChanges();
            flushReads();
        });

        afterEach(() => {
            flushReads();
            vi.restoreAllMocks();
        });

        it('should hold the product confirm dialog for the sections and the notice', () => {
            const confirmation = spectator.inject(ConfirmationService, true);
            const accept = vi.fn();

            confirmation.confirm({
                header: 'Turn off a change someone else made',
                message: 'Second Admin turned this on. Turn it off for everyone?',
                acceptLabel: 'Turn off',
                rejectLabel: 'Cancel',
                accept
            });
            spectator.detectChanges();

            const host = spectator.query(byTestId('observability-confirm-dialog'), { root: true });
            expect(host).toContainText('Second Admin turned this on.');
            expect(windowConfirm).not.toHaveBeenCalled();
        });

        it('should give the confirm dialog’s close button an accessible name', () => {
            spectator.inject(ConfirmationService, true).confirm({
                header: 'Turn off a change someone else made',
                message: 'Second Admin turned this on. Turn it off for everyone?'
            });
            spectator.detectChanges();

            const close = spectator.query('.p-dialog-close-button', { root: true });
            expect(close).toHaveAttribute('aria-label', 'Close');
        });

        describe('focus return', () => {
            let opener: HTMLButtonElement;

            beforeEach(() => {
                opener = document.createElement('button');
                document.body.appendChild(opener);
                opener.focus();
                spectator.inject(ConfirmationService, true).confirm({
                    header: 'Turn off a change someone else made',
                    message: 'Second Admin turned this on. Turn it off for everyone?',
                    acceptLabel: 'Turn off',
                    rejectLabel: 'Cancel'
                });
                spectator.detectChanges();
                // Focus moves into the dialog while it is open.
                opener.blur();
            });

            afterEach(() => opener.remove());

            const pressed = (selector: string) => {
                const target = spectator.query(selector, { root: true }) as HTMLElement;
                spectator.click(target.querySelector('button') ?? target);
                spectator.detectChanges();
            };

            it.each([
                ['Cancel', '.p-confirmdialog-reject-button'],
                ['Turn off', '.p-confirmdialog-accept-button'],
                ['the close button', '.p-dialog-close-button']
            ])(
                'should give focus back to the opener when %s closes it',
                async (_name, selector) => {
                    pressed(selector);

                    await vi.waitFor(() => expect(document.activeElement).toBe(opener));
                }
            );

            it('should give focus back to the opener when Escape closes it', async () => {
                const dialog = spectator.query('.p-dialog', { root: true }) as HTMLElement;
                dialog.dispatchEvent(
                    new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })
                );
                document.dispatchEvent(
                    new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })
                );
                spectator.detectChanges();

                await vi.waitFor(() => expect(document.activeElement).toBe(opener));
            });

            it('should give focus back to the opener when the dialog is closed from code', async () => {
                const reject = spectator.query('.p-confirmdialog-reject-button', {
                    root: true
                }) as HTMLElement;
                (reject.querySelector('button') ?? reject).focus();

                spectator.inject(ConfirmationService, true).close();
                spectator.detectChanges();

                await vi.waitFor(() => expect(document.activeElement).toBe(opener));
            });
        });
    });

    describe('announcements', () => {
        const region = () =>
            spectator.query(byTestId('observability-live-region'))?.textContent?.trim() ?? '';

        /** Advances the clock one second at a time and records what the live region says. */
        function secondBySecond(seconds: number): string[] {
            const said: string[] = [];
            for (let i = 0; i < seconds; i++) {
                vi.advanceTimersByTime(1_000);
                flushReads([endsAtSixMinutes]);
                spectator.detectChanges();
                said.push(region());
            }

            return said;
        }

        const endsAtSixMinutes = createLoggingChange({
            createdAt: '2026-12-09T14:00:00Z',
            endsAt: '2026-12-09T14:30:00Z'
        });

        beforeEach(async () => {
            vi.useFakeTimers();
            vi.setSystemTime(new Date('2026-12-09T14:24:00Z'));
            setUp(true);
            await spectator.router.navigateByUrl('/observability-beta');
            spectator.detectChanges();
            flushReads([endsAtSixMinutes]);
            spectator.detectChanges();
        });

        afterEach(() => {
            flushReads();
            vi.useRealTimers();
        });

        it('should not announce the time remaining as it counts down', () => {
            const said = secondBySecond(50);

            expect(new Set(said)).toEqual(new Set(['']));
        });

        it('should announce once when five minutes remain, and not again every second', () => {
            const said = secondBySecond(90);
            const announced = said.filter((text) => text !== '');

            expect(announced[0]).toBe('Sign-in and authentication ends in 5 minutes');
            expect(new Set(announced)).toEqual(
                new Set(['Sign-in and authentication ends in 5 minutes'])
            );
            // Five minutes remain after 60 seconds; a countdown that ticks every 15 seconds may
            // say so up to one tick later.
            expect(said.indexOf(announced[0])).toBeGreaterThanOrEqual(59);
            expect(said.indexOf(announced[0])).toBeLessThanOrEqual(74);
        });

        it('should not announce a change someone else turned on that arrives with a refresh', () => {
            const store = spectator.inject(ObservabilityStore, true);

            store.loadActiveChanges();
            flushReads([
                endsAtSixMinutes,
                createLoggingChange({
                    changeId: 'c-new',
                    profileId: 'indexing',
                    createdBy: { userId: 'dotcms.org.2', name: 'Second Admin' },
                    endsAt: '2026-12-09T15:24:00Z'
                })
            ]);
            spectator.detectChanges();

            expect(region()).toBe('');
        });

        it('should announce turning a profile on', () => {
            const store = spectator.inject(ObservabilityStore, true);

            store.turnOnProfile({ profileId: 'indexing', durationMinutes: 30 });
            httpTesting
                .expectOne('/api/v1/observability/logging/changes')
                .flush(
                    { entity: createLoggingChange({ changeId: 'c-new', profileId: 'indexing' }) },
                    { status: 201, statusText: 'Created' }
                );
            spectator.detectChanges();

            expect(region()).toBe('Indexing and reindexing is on');
        });

        it('should announce turning a profile off', () => {
            const store = spectator.inject(ObservabilityStore, true);

            store.turnOffChange('c-7f3e');
            httpTesting
                .expectOne('/api/v1/observability/logging/changes/c-7f3e')
                .flush({ entity: { ...endsAtSixMinutes, state: 'TURNED_OFF' } });
            spectator.detectChanges();

            expect(region()).toBe('Sign-in and authentication is off');
        });
    });

    describe('routes', () => {
        const shellRoute = dotObservabilityRoutes.find((route) => route.path === '');
        const childPaths = (shellRoute?.children ?? []).map((route) => route.path);

        it('should mount the shell at the portlet root', () => {
            expect(shellRoute).toBeDefined();
        });

        it('should redirect the portlet root to the Overview', () => {
            const redirect = shellRoute?.children?.find((route) => route.path === '');

            expect(redirect?.redirectTo).toBe('overview');
            expect(redirect?.pathMatch).toBe('full');
        });

        it('should route the built sections only, in the fixed order', () => {
            expect(childPaths.filter((path) => path !== '')).toEqual(BUILT_SECTIONS);
        });
    });
});
