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
import { Tag } from 'primeng/tag';
import { Tooltip } from 'primeng/tooltip';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingEnvironmentsDialogComponent } from './dot-publishing-environments-dialog.component';
import { DotEnvironmentsDialogStatus } from './dot-publishing-environments.constants';
import {
    DotEndpointStatusDisplay,
    DotWorkingEndpoint,
    DotWorkingEnvironment
} from './dot-publishing-environments.models';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

const MESSAGES = {
    'publishing-environments.status.checking': 'Checking…',
    'publishing-environments.status.success': 'Success',
    'publishing-environments.status.failed': 'Failed',
    'publishing-environments.status.unsaved': 'Unsaved',
    'publishing-environments.status.reason.TOKEN_EXPIRED': 'The token has expired.',
    'publishing-environments.status.reason.NO_KEY': 'This endpoint has no key.',
    'publishing-environments.status.not-available': 'Status not available for this receiver'
};

const working = (id: string): DotWorkingEndpoint => ({
    id,
    name: id.toUpperCase(),
    protocol: 'http',
    address: `${id}.example.com`,
    port: '80',
    enabled: true,
    hasKey: true,
    properties: null,
    token: null,
    deleted: false
});

const ENV: DotWorkingEnvironment = {
    id: 'env-a',
    name: 'A',
    pushMode: 'PUSH_TO_ALL',
    whoCanSend: [],
    endpoints: [working('a1')]
};

describe('DotPublishingEnvironmentsDialogComponent — endpoint status (US7)', () => {
    let spectator: Spectator<DotPublishingEnvironmentsDialogComponent>;

    const environments = signal<DotWorkingEnvironment[]>([ENV]);
    const selectedId = signal<string | null>('env-a');
    const display = signal<DotEndpointStatusDisplay>({ kind: 'none' });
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
        banner: signal(null),
        integrity: signal({}),
        conflicts: signal(null),
        conflictMessage: signal(null),
        canCheckIntegrity: vi.fn(() => false),
        canDeletePushHistory: vi.fn(() => false),
        endpointStatus: vi.fn(() => display()),
        load: vi.fn(),
        select: vi.fn()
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
        display.set({ kind: 'none' });
        storeStub.endpointStatus.mockClear();
        spectator = createComponent();
    });

    /** Shows the given status and returns the status cell. */
    const cellFor = (status: DotEndpointStatusDisplay): HTMLElement => {
        display.set(status);
        spectator.detectChanges();

        return spectator.query(byTestId('pe-endpoint-status')) as HTMLElement;
    };

    it('asks the store for the status of each endpoint of the selected environment', () => {
        expect(storeStub.endpointStatus).toHaveBeenCalledWith('env-a', 'a1');
    });

    it('shows Checking… while the status is being checked', () => {
        expect(cellFor({ kind: 'checking' })).toContainText('Checking…');
    });

    it('shows Success', () => {
        expect(cellFor({ kind: 'success' })).toContainText('Success');
    });

    it('shows Failed, with the reason in a tooltip', () => {
        expect(cellFor({ kind: 'failed', reason: 'TOKEN_EXPIRED' })).toContainText('Failed');

        const tooltip = spectator.query('[data-testid="pe-endpoint-status-failed"]', {
            read: Tooltip
        });
        expect(tooltip?.content).toBe('The token has expired.');
    });

    it('shows — when there is nothing to report', () => {
        expect(cellFor({ kind: 'none' }).textContent?.trim()).toBe('—');
    });

    it('shows — with Unsaved for an endpoint that is new or changed (FR-035)', () => {
        const cell = cellFor({ kind: 'unsaved' });

        expect(cell).toContainText('—');
        expect(cell).toContainText('Unsaved');
    });

    it('shows — with "Status not available for this receiver" when its answer said nothing (FR-035b)', () => {
        expect(cellFor({ kind: 'notAvailable' }).textContent?.trim()).toBe('—');

        const tooltip = spectator.query('[data-testid="pe-endpoint-status-not-available"]', {
            read: Tooltip
        });
        expect(tooltip?.content).toBe('Status not available for this receiver');
    });

    // Statuses are read-only state: tags with a severity (Styling Standards → Tags vs Chips).
    it('shows Success in a success tag', () => {
        cellFor({ kind: 'success' });

        expect(
            spectator.query('[data-testid="pe-endpoint-status"] p-tag', { read: Tag })?.severity
        ).toBe('success');
    });

    it('shows Failed in a danger tag that carries the reason', () => {
        cellFor({ kind: 'failed', reason: 'TOKEN_EXPIRED' });

        const tag = spectator.query('[data-testid="pe-endpoint-status-failed"]', { read: Tag });
        expect(tag?.severity).toBe('danger');
        expect(tag?.value).toBe('Failed');
    });
});
