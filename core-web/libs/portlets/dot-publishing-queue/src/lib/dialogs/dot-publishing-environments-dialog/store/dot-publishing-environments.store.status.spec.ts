import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotEndpointStatus, DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

import {
    createEndpoint,
    createEnvironmentsServiceMock
} from '../testing/dot-publishing-environments.mocks';

const LISTING: DotPublishingEnvironmentsListing = {
    canRequestToken: true,
    environments: [
        {
            id: 'env-a',
            name: 'A',
            pushMode: 'PUSH_TO_ALL',
            whoCanSend: [],
            endpoints: [createEndpoint('a1'), createEndpoint('a2'), createEndpoint('s3', 'awss3')]
        },
        {
            id: 'env-b',
            name: 'B',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: [],
            endpoints: [createEndpoint('b1')]
        },
        {
            id: 'env-c',
            name: 'C',
            pushMode: 'PUSH_TO_ALL',
            whoCanSend: [],
            endpoints: [createEndpoint('c1'), { ...createEndpoint('off'), enabled: false }]
        }
    ]
};

/** A status the server reported. */
const reported = (
    endpointId: string,
    status: DotEndpointStatus['status'],
    reason: DotEndpointStatus['reason'] = null
): DotEndpointStatus => ({
    endpointId,
    status,
    reason,
    checkedAt: status === 'NOT_APPLICABLE' ? null : '2026-12-08T15:04:05Z'
});

describe('DotPublishingEnvironmentsStore — endpoint status (US7)', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingEnvironmentsStore>>;
    let store: InstanceType<typeof DotPublishingEnvironmentsStore>;
    /** One pending answer per endpoint, answered by each test. */
    let answers: Record<string, Subject<DotEndpointStatus>>;

    const service = createEnvironmentsServiceMock();

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsStore,
        providers: [
            mockProvider(DotPublishingEnvironmentsService, service),
            mockProvider(DotMessageService),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotLicenseService, {
                isProfessional: vi.fn(() => of(true)),
                isPlatform: vi.fn(() => of(true))
            })
        ]
    });

    /** Answers the pending status request of each endpoint the statuses name. */
    function answer(...statuses: DotEndpointStatus[]): void {
        for (const status of statuses) {
            answers[status.endpointId].next(status);
            answers[status.endpointId].complete();
        }
    }

    beforeEach(() => {
        answers = { a1: new Subject(), a2: new Subject(), b1: new Subject(), c1: new Subject() };
        service.getEnvironments.mockReset().mockReturnValue(of(structuredClone(LISTING)));
        service.getEndpointStatus
            .mockReset()
            .mockImplementation((_environmentId: string, endpointId: string) =>
                answers[endpointId].asObservable()
            );
        service.integrityStatus
            .mockReset()
            .mockReturnValue(of({ status: 'nopresent', message: '' }));
        service.checkIntegrity.mockReset().mockReturnValue(of({ success: true, message: '' }));

        spectator = createService();
        store = spectator.service;
        store.load();
    });

    it('asks once for each dotCMS receiver of the environment selected when the dialog opens', () => {
        expect(service.getEndpointStatus).toHaveBeenCalledTimes(2);
        expect(service.getEndpointStatus).toHaveBeenCalledWith('env-a', 'a1');
        expect(service.getEndpointStatus).toHaveBeenCalledWith('env-a', 'a2');
        // A static endpoint has no receiver to ask.
        expect(service.getEndpointStatus).not.toHaveBeenCalledWith('env-a', 's3');
    });

    it('asks once when another environment is selected, and not again for the same one', () => {
        store.select('env-b');
        store.select('env-b');

        expect(service.getEndpointStatus).toHaveBeenCalledTimes(3);
        expect(service.getEndpointStatus).toHaveBeenLastCalledWith('env-b', 'b1');
    });

    it('shows each answer as it arrives, so a slow receiver holds back only its own row', () => {
        answer(reported('a1', 'SUCCESS'));

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'success' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({ kind: 'checking' });
    });

    it('shows the neutral dash, not Checking…, for a static endpoint while the answer is pending', () => {
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('shows Checking… until the answer arrives, then each outcome', () => {
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });

        answer(reported('a1', 'SUCCESS'), reported('a2', 'FAILED', 'TOKEN_EXPIRED'));

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'success' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({
            kind: 'failed',
            reason: 'TOKEN_EXPIRED'
        });
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('reports a failed status request once and shows those endpoints as not available', () => {
        const error = new HttpErrorResponse({ status: 500 });

        answers['a1'].error(error);
        answers['a2'].error(error);

        // One report for the environment, not one per endpoint.
        expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledTimes(1);
        expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'notAvailable' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({ kind: 'notAvailable' });
        // A static endpoint has no receiver to ask: still a plain "—".
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('reports a receiver whose answer says nothing about the key as not available (FR-035b)', () => {
        answer(reported('a1', 'NOT_AVAILABLE'));

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'notAvailable' });
        // A static endpoint has no receiver to ask: a plain "—".
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('ignores an answer for an environment that is no longer selected', () => {
        store.select('env-b');
        answer(reported('a1', 'SUCCESS'));
        answers['a1'] = new Subject();

        store.select('env-a');

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
    });

    it('shows Unsaved for a new endpoint, and for one whose address, port or key changed', () => {
        answer(reported('a1', 'SUCCESS'), reported('a2', 'SUCCESS'));
        const created = store.addEndpoint('env-a', {
            name: 'New',
            protocol: 'http',
            address: 'new.example.com',
            port: '80',
            enabled: true,
            token: 't',
            properties: null
        });
        store.updateEndpoint('env-a', 'a1', {
            name: 'A1',
            protocol: 'http',
            address: 'moved.example.com',
            port: '80',
            enabled: true,
            token: null,
            properties: null
        });
        store.updateEndpoint('env-a', 'a2', {
            name: 'A2',
            protocol: 'http',
            address: 'a2.example.com',
            port: '80',
            enabled: true,
            token: 'a-new-key',
            properties: null
        });

        expect(store.endpointStatus('env-a', created)).toEqual({ kind: 'unsaved' });
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'unsaved' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({ kind: 'unsaved' });
    });

    // A push skips a disabled endpoint, so its receiver is not asked either (FR-035).
    it('does not ask for a disabled endpoint, and shows it as Disabled', () => {
        store.select('env-c');

        expect(service.getEndpointStatus).toHaveBeenCalledWith('env-c', 'c1');
        expect(service.getEndpointStatus).not.toHaveBeenCalledWith('env-c', 'off');
        expect(store.endpointStatus('env-c', 'off')).toEqual({ kind: 'disabled' });
    });

    it('shows Disabled as soon as an endpoint is switched off, before saving', () => {
        answer(reported('a1', 'SUCCESS'));

        store.setEndpointEnabled('env-a', 'a1', false);

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'disabled' });
    });

    // The server would still report the stored, disabled endpoint as Disabled.
    it('shows Unsaved for a disabled endpoint switched back on, until it is saved', () => {
        store.select('env-c');

        store.setEndpointEnabled('env-c', 'off', true);

        expect(store.endpointStatus('env-c', 'off')).toEqual({ kind: 'unsaved' });
    });

    it('does not ask for the status of an environment that is not saved yet', () => {
        const created = store.addEnvironment({
            name: 'New',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: []
        });

        expect(store.selectedId()).toBe(created);
        expect(service.getEndpointStatus).not.toHaveBeenCalledWith(created, expect.anything());
    });

    it('shows Checking… while an integrity check of the endpoint runs', () => {
        answer(reported('a1', 'SUCCESS'));

        store.checkIntegrity('env-a', 'a1');

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
    });
});
