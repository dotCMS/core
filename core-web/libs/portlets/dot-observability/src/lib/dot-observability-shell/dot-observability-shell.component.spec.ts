import {
    byTestId,
    createRoutingFactory,
    mockProvider,
    SpectatorRouting
} from '@openng/spectator/vitest';
import { NEVER, Observable, of } from 'rxjs';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotPropertiesService
} from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityShellComponent } from './dot-observability-shell.component';

import { dotObservabilityRoutes } from '../lib.routes';
import { ObservabilityStore } from '../store/observability.store';
import { createAudit, createHealth, createMetrics } from '../testing/observability.mocks';

@Component({ selector: 'dot-section-stub', template: '' })
class SectionStubComponent {}

const messages = {
    'com.dotcms.repackage.javax.portlet.title.observability-beta': 'Observability (Beta)',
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
const BUILT_SECTIONS = ['overview', 'health', 'metrics', 'audit'];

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
                    { path: 'metrics', component: SectionStubComponent }
                ]
            }
        ],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            mockProvider(DotHttpErrorManagerService),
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
            httpTesting
                .match('/api/v1/observability/health')
                .forEach((req) => req.flush({ entity: createHealth() }));
            // Answered so the audit read's time limit is not left pending for whenStable().
            httpTesting
                .match('/api/v1/observability/audit')
                .forEach((req) => req.flush({ entity: createAudit() }));
            httpTesting
                .match('/api/v1/observability/metrics')
                .forEach((req) => req.flush({ entity: createMetrics() }));
        });

        afterEach(() => {
            httpTesting.match(() => true).forEach((req) => req.flush({ entity: createHealth() }));
        });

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
            for (const id of ['logging', 'logs']) {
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
