import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { computed, signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { DotPublishingEnvironment } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingEnvironmentsDialogComponent } from './dot-publishing-environments-dialog.component';
import { DotEnvironmentsDialogStatus } from './dot-publishing-environments.constants';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

const MESSAGES = {
    'publishing-environments.title': 'Publishing Environments',
    'publishing-environments.endpoint-count.none': 'No endpoints',
    'publishing-environments.endpoint-count.one': '1 endpoint',
    'publishing-environments.endpoint-count.many': '{0} endpoints',
    'publishing-environments.push-mode.PUSH_TO_ONE': 'Push to One Endpoint',
    'publishing-environments.push-mode.PUSH_TO_ALL': 'Push to All Endpoints',
    'publishing-environments.who-can-send': 'Who can send: {0}',
    'publishing-environments.who-can-send.none': 'No users or roles assigned',
    'publishing-environments.empty.title': 'No environments configured',
    'publishing-environments.endpoints.empty': 'No endpoints in this environment',
    'publishing-environments.unlicensed': 'Publishing Environments needs a Professional license'
};

const PRODUCTION: DotPublishingEnvironment = {
    id: 'env-1',
    name: 'Production',
    pushMode: 'PUSH_TO_ONE',
    whoCanSend: [
        { id: 'r1', name: 'Publishers', type: 'ROLE' },
        { id: 'r2', name: 'Jane Doe', type: 'USER' }
    ],
    endpoints: [
        {
            id: 'p1',
            name: 'prod-1',
            protocol: 'https',
            address: 'prod.example.com',
            port: '443',
            enabled: true,
            hasKey: true,
            properties: null
        },
        {
            id: 'p2',
            name: 'prod-2',
            protocol: 'http',
            address: 'prod2.example.com',
            port: '80',
            enabled: false,
            hasKey: true,
            properties: null
        }
    ]
};

const STAGING: DotPublishingEnvironment = {
    id: 'env-2',
    name: 'Staging',
    pushMode: 'PUSH_TO_ALL',
    whoCanSend: [],
    endpoints: []
};

describe('DotPublishingEnvironmentsDialogComponent', () => {
    let spectator: Spectator<DotPublishingEnvironmentsDialogComponent>;

    const status = signal<DotEnvironmentsDialogStatus>(DotEnvironmentsDialogStatus.LOADED);
    const errorMessage = signal<string | null>(null);
    const environments = signal<DotPublishingEnvironment[]>([PRODUCTION, STAGING]);
    const selectedId = signal<string | null>('env-1');
    const storeStub = {
        status,
        errorMessage,
        environments,
        selectedId,
        canRequestToken: signal(true),
        platform: signal(false),
        saving: signal(false),
        saveResult: signal(null),
        hasPendingChanges: signal(false),
        pendingStates: signal({}),
        failures: signal({}),
        failedRemovals: signal([]),
        selectedEnvironment: computed(
            () => environments().find((env) => env.id === selectedId()) ?? null
        ),
        banner: signal(null),
        integrity: signal({}),
        conflicts: signal(null),
        conflictMessage: signal(null),
        canCheckIntegrity: vi.fn(() => false),
        canDeletePushHistory: vi.fn(() => false),
        endpointStatus: vi.fn(() => ({ kind: 'none' })),
        load: vi.fn(),
        select: vi.fn((id: string) => selectedId.set(id))
    };

    const createComponent = createComponentFactory({
        component: DotPublishingEnvironmentsDialogComponent,
        componentProviders: [mockProvider(DotPublishingEnvironmentsStore, storeStub)],
        providers: [{ provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) }]
    });

    beforeEach(() => {
        status.set(DotEnvironmentsDialogStatus.LOADED);
        errorMessage.set(null);
        environments.set([PRODUCTION, STAGING]);
        selectedId.set('env-1');
        storeStub.load.mockClear();
        storeStub.select.mockClear();
        spectator = createComponent();
    });

    /** Text of every element with the test id, trimmed. */
    const texts = (testId: string) =>
        spectator
            .queryAll(byTestId(testId))
            .map((el) => el.textContent?.replace(/\s+/g, ' ').trim());

    it('loads the environments when it opens', () => {
        expect(storeStub.load).toHaveBeenCalledTimes(1);
    });

    describe('environment list', () => {
        it('shows each environment with its endpoint count and push mode', () => {
            const items = texts('pe-env-item');

            expect(items.length).toBe(2);
            expect(items[0]).toContain('Production');
            expect(items[0]).toContain('2 endpoints');
            expect(items[0]).toContain('Push to One Endpoint');
            expect(items[1]).toContain('Staging');
            expect(items[1]).toContain('No endpoints');
            expect(items[1]).toContain('Push to All Endpoints');
        });

        it('says "1 endpoint" for a single endpoint', () => {
            environments.set([{ ...PRODUCTION, endpoints: [PRODUCTION.endpoints[0]] }]);
            spectator.detectChanges();

            expect(texts('pe-env-item')[0]).toContain('1 endpoint');
        });

        it('shows the clicked environment in the detail pane', () => {
            spectator.click(spectator.queryAll(byTestId('pe-env-item'))[1]);

            expect(storeStub.select).toHaveBeenCalledWith('env-2');
        });
    });

    describe('environment detail', () => {
        it('shows the push mode and who can send', () => {
            expect(spectator.query(byTestId('pe-env-detail'))).toContainText(
                'Push to One Endpoint'
            );
            expect(spectator.query(byTestId('pe-env-who'))).toHaveText(
                'Who can send: Publishers, Jane Doe'
            );
        });

        it('says when nobody is allowed to send', () => {
            selectedId.set('env-2');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-who'))).toHaveText(
                'No users or roles assigned'
            );
        });

        it('offers Add Endpoint and the environment actions menu', () => {
            expect(spectator.query(byTestId('pe-endpoint-add-btn'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-env-menu-btn'))).toBeTruthy();
        });

        it('lists the endpoints with their address', () => {
            const rows = texts('pe-endpoint-row');

            expect(rows.length).toBe(2);
            expect(rows[0]).toContain('prod-1');
            expect(rows[0]).toContain('https://prod.example.com:443');
        });

        it('says when the environment has no endpoints', () => {
            selectedId.set('env-2');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-endpoint-row'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-endpoints-empty'))).toContainText(
                'No endpoints in this environment'
            );
        });
    });

    describe('states', () => {
        it('shows the empty state with Add Environment when there are no environments', () => {
            environments.set([]);
            selectedId.set(null);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-env-item'))).toBeFalsy();
            expect(spectator.query(byTestId('pe-env-empty'))).toContainText(
                'No environments configured'
            );
            expect(spectator.query(byTestId('pe-env-empty-add-btn'))).toBeTruthy();
        });

        it('shows the server message when the listing failed to load', () => {
            status.set(DotEnvironmentsDialogStatus.ERROR);
            errorMessage.set('Environments are unavailable');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-load-error'))).toContainText(
                'Environments are unavailable'
            );
            expect(spectator.query(byTestId('pe-env-empty'))).toBeFalsy();
        });

        it('shows the unlicensed state below Professional', () => {
            status.set(DotEnvironmentsDialogStatus.UNLICENSED);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pe-unlicensed'))).toBeTruthy();
            expect(spectator.query(byTestId('pe-env-item'))).toBeFalsy();
        });
    });
});
