import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { computed, signal } from '@angular/core';

import { DynamicDialogRef } from 'primeng/dynamicdialog';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingEnvironmentsDialogComponent } from './dot-publishing-environments-dialog.component';
import { DotEnvironmentsDialogStatus } from './dot-publishing-environments.constants';
import {
    DotEnvironmentsBanner,
    DotIntegrityState,
    DotOpenConflicts,
    DotWorkingEnvironment
} from './dot-publishing-environments.models';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

const MESSAGES = {
    'publishing-environments.integrity.checking': 'Checking integrity…',
    'publishing-environments.integrity.checking.body': 'Comparing {0} with this environment.',
    'publishing-environments.integrity.could-not-start': 'Integrity check could not start',
    'publishing-environments.integrity.in-sync': '{0} is in sync with this environment.',
    'publishing-environments.integrity.failed': 'Integrity check failed',
    'publishing-environments.push-history.deleted':
        'Push history deleted. The next push to this environment resends all content.',
    'publishing-environments.push-history.not-deleted': 'The push history could not be deleted.',
    'publishing-environments.confirm.delete-history': 'Delete push history for {0}?',
    'publishing-environments.status.checking': 'Checking…'
};

const ENV: DotWorkingEnvironment = {
    id: 'env-one',
    name: 'One',
    pushMode: 'PUSH_TO_ONE',
    whoCanSend: [],
    endpoints: [
        {
            id: 'a',
            name: 'A',
            protocol: 'http',
            address: 'a.example.com',
            port: '80',
            enabled: true,
            hasKey: true,
            properties: null,
            token: null,
            deleted: false
        }
    ]
};

describe('DotPublishingEnvironmentsDialogComponent — push history and integrity (US5)', () => {
    let spectator: Spectator<DotPublishingEnvironmentsDialogComponent>;

    const environments = signal<DotWorkingEnvironment[]>([ENV]);
    const selectedId = signal<string | null>('env-one');
    const banner = signal<DotEnvironmentsBanner | null>(null);
    const integrity = signal<Record<string, DotIntegrityState>>({});
    const conflicts = signal<DotOpenConflicts | null>(null);
    const conflictMessage = signal<{ kind: 'success' | 'error'; message: string } | null>(null);
    const canCheck = signal(true);
    const canDeleteHistory = signal(true);
    const storeStub = {
        status: signal<DotEnvironmentsDialogStatus>(DotEnvironmentsDialogStatus.LOADED),
        errorMessage: signal<string | null>(null),
        environments,
        selectedId,
        canRequestToken: signal(true),
        platform: signal(false),
        saving: signal(false),
        saveResult: signal(null),
        failures: signal({}),
        failedRemovals: signal([]),
        hasPendingChanges: signal(false),
        pendingStates: signal({}),
        pendingChanges: computed(() => []),
        selectedEnvironment: computed(
            () => environments().find((env) => env.id === selectedId()) ?? null
        ),
        banner,
        integrity,
        conflicts,
        conflictMessage,
        load: vi.fn(),
        select: vi.fn(),
        canCheckIntegrity: vi.fn(() => canCheck()),
        canDeletePushHistory: vi.fn(() => canDeleteHistory()),
        // The store reports an endpoint under an integrity check as Checking….
        endpointStatus: vi.fn((_env: string, id: string) =>
            integrity()[id]?.state === 'checking' ? { kind: 'checking' } : { kind: 'none' }
        ),
        checkIntegrity: vi.fn(),
        deletePushHistory: vi.fn(),
        fixConflicts: vi.fn(),
        discardConflicts: vi.fn(),
        dismissBanner: vi.fn(),
        closeConflicts: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotPublishingEnvironmentsDialogComponent,
        componentProviders: [mockProvider(DotPublishingEnvironmentsStore, storeStub)],
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotPublishingEnvironmentsService, {
                searchWhoCanSend: vi.fn(() => of([]))
            }),
            { provide: DynamicDialogRef, useValue: { close: vi.fn() } }
        ]
    });

    beforeEach(() => {
        banner.set(null);
        integrity.set({});
        conflicts.set(null);
        conflictMessage.set(null);
        canCheck.set(true);
        canDeleteHistory.set(true);
        Object.values(storeStub).forEach((value) => {
            if (typeof value === 'function' && 'mockClear' in value) {
                (value as ReturnType<typeof vi.fn>).mockClear();
            }
        });
        spectator = createComponent();
    });

    /**
     * An element by test id. A PrimeNG menu item carries it as its automation id, in a menu
     * appended to the body, outside the component.
     */
    const find = (testId: string): HTMLElement | null =>
        spectator.query<HTMLElement>(byTestId(testId)) ??
        document.querySelector<HTMLElement>(`[data-automationid="${testId}"]`);

    const button = (testId: string): HTMLElement => {
        const el = find(testId) as HTMLElement;
        return el.matches('button, a') ? el : (el.querySelector('button') ?? el);
    };

    const click = (testId: string) => spectator.click(button(testId));

    describe('menus', () => {
        it('offers Check Integrity where the rules allow it, and starts the check', () => {
            click('pe-endpoint-menu-btn');
            click('pe-endpoint-menu-integrity');

            expect(storeStub.checkIntegrity).toHaveBeenCalledWith('env-one', 'a');
        });

        it('does not offer Check Integrity where the rules do not allow it', () => {
            canCheck.set(false);
            spectator.detectChanges();
            click('pe-endpoint-menu-btn');

            expect(find('pe-endpoint-menu-integrity')).toBeFalsy();
        });

        it('deletes the push history after confirming', () => {
            click('pe-env-menu-btn');
            click('pe-env-menu-delete-history');

            expect(spectator.query(byTestId('pe-confirm'))).toContainText(
                'Delete push history for One?'
            );
            click('pe-confirm-accept');

            expect(storeStub.deletePushHistory).toHaveBeenCalledWith('env-one');
        });

        it('does not offer Delete Push History on an environment with unsaved changes', () => {
            canDeleteHistory.set(false);
            spectator.detectChanges();
            click('pe-env-menu-btn');

            expect(find('pe-env-menu-delete-history')).toBeFalsy();
        });
    });

    describe('banner (FR-031, FR-033)', () => {
        it('shows a running check, which can be dismissed', () => {
            banner.set({ kind: 'checking', environmentId: 'env-one', endpointName: 'A' });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'Checking integrity…'
            );
            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText('Comparing A');
            click('pe-integrity-banner-dismiss');
            expect(storeStub.dismissBanner).toHaveBeenCalled();
        });

        it("shows a check that could not start, with the server's message", () => {
            banner.set({
                kind: 'couldNotStart',
                environmentId: 'env-one',
                endpointName: 'A',
                message: 'Receiver unreachable'
            });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'Integrity check could not start'
            );
            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'Receiver unreachable'
            );
        });

        it('says the endpoint is in sync', () => {
            banner.set({ kind: 'inSync', environmentId: 'env-one', endpointName: 'A' });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'A is in sync with this environment.'
            );
        });

        it('says the next push resends everything after the push history is deleted', () => {
            banner.set({ kind: 'historyDeleted', environmentId: 'env-one' });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'The next push to this environment resends all content.'
            );
        });

        it("shows the server's message when the push history could not be deleted", () => {
            banner.set({
                kind: 'historyNotDeleted',
                environmentId: 'env-one',
                message: 'You do not have permission'
            });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'The push history could not be deleted.'
            );
            expect(spectator.query(byTestId('pe-integrity-banner'))).toContainText(
                'You do not have permission'
            );
        });

        it('only shows the banner of the selected environment', () => {
            banner.set({ kind: 'inSync', environmentId: 'env-other', endpointName: 'X' });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-banner'))).toBeFalsy();
        });

        it('shows Checking… as the status of an endpoint being checked', () => {
            integrity.set({ a: { state: 'checking' } });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-endpoint-status'))).toContainText('Checking…');
        });
    });

    describe('Integrity results (FR-034)', () => {
        beforeEach(() => {
            conflicts.set({
                endpointId: 'a',
                results: {
                    folders: {
                        title: 'Folders',
                        columns: ['folder'],
                        values: [{ folder: '/news' }]
                    }
                }
            });
            spectator.detectChanges();
        });

        it('lists the conflicts of each kind found', () => {
            const results = spectator.query(byTestId('pe-integrity-results'));

            expect(results).toContainText('Folders');
            expect(results).toContainText('/news');
            expect(spectator.queryAll(byTestId('pe-integrity-type')).length).toBe(1);
        });

        it('fixes a kind on this server or on the receiving one', () => {
            click('pe-integrity-fix-local');
            expect(storeStub.fixConflicts).toHaveBeenCalledWith('folders', 'local');

            click('pe-integrity-fix-remote');
            expect(storeStub.fixConflicts).toHaveBeenCalledWith('folders', 'remote');
        });

        it('discards a kind', () => {
            click('pe-integrity-discard');

            expect(storeStub.discardConflicts).toHaveBeenCalledWith('folders');
        });

        it('reports the outcome of a fix', () => {
            conflictMessage.set({ kind: 'success', message: 'Fixed' });
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-integrity-results'))).toContainText('Fixed');
        });

        it('closes the results', () => {
            click('pe-integrity-close');

            expect(storeStub.closeConflicts).toHaveBeenCalled();
        });

        it('returns focus to the menu button of the endpoint they belong to (FR-026)', () => {
            click('pe-integrity-close');

            expect(document.activeElement).toBe(button('pe-endpoint-menu-btn'));
        });
    });
});
