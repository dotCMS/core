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
    /** One pending answer per environment, answered by each test. */
    let answers: Record<string, Subject<DotEndpointStatus[]>>;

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

    /** Answers the pending status request of an environment. */
    function answer(environmentId: string, statuses: DotEndpointStatus[]): void {
        answers[environmentId].next(statuses);
        answers[environmentId].complete();
    }

    beforeEach(() => {
        answers = { 'env-a': new Subject(), 'env-b': new Subject() };
        service.getEnvironments.mockReset().mockReturnValue(of(structuredClone(LISTING)));
        service.getEndpointStatus
            .mockReset()
            .mockImplementation((id: string) => answers[id].asObservable());
        service.integrityStatus
            .mockReset()
            .mockReturnValue(of({ status: 'nopresent', message: '' }));
        service.checkIntegrity.mockReset().mockReturnValue(of({ success: true, message: '' }));

        spectator = createService();
        store = spectator.service;
        store.load();
    });

    it('asks once for the status of the environment selected when the dialog opens', () => {
        expect(service.getEndpointStatus).toHaveBeenCalledTimes(1);
        expect(service.getEndpointStatus).toHaveBeenCalledWith('env-a');
    });

    it('asks once when another environment is selected, and not again for the same one', () => {
        store.select('env-b');
        store.select('env-b');

        expect(service.getEndpointStatus).toHaveBeenCalledTimes(2);
        expect(service.getEndpointStatus).toHaveBeenLastCalledWith('env-b');
    });

    it('shows the neutral dash, not Checking…, for a static endpoint while the answer is pending', () => {
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('shows Checking… until the answer arrives, then each outcome', () => {
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });

        answer('env-a', [
            reported('a1', 'SUCCESS'),
            reported('a2', 'FAILED', 'TOKEN_EXPIRED'),
            reported('s3', 'NOT_APPLICABLE')
        ]);

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'success' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({
            kind: 'failed',
            reason: 'TOKEN_EXPIRED'
        });
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('reports a failed status request and shows its endpoints as not available', () => {
        const error = new HttpErrorResponse({ status: 500 });

        answers['env-a'].error(error);

        expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'notAvailable' });
        expect(store.endpointStatus('env-a', 'a2')).toEqual({ kind: 'notAvailable' });
        // A static endpoint has no receiver to ask: still a plain "—".
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('reports a receiver whose answer says nothing about the key as not available (FR-035b)', () => {
        answer('env-a', [reported('a1', 'NOT_AVAILABLE'), reported('s3', 'NOT_APPLICABLE')]);

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'notAvailable' });
        // A static endpoint has no receiver to ask: a plain "—".
        expect(store.endpointStatus('env-a', 's3')).toEqual({ kind: 'none' });
    });

    it('ignores an answer for an environment that is no longer selected', () => {
        store.select('env-b');
        answer('env-a', [reported('a1', 'SUCCESS')]);
        answers['env-a'] = new Subject();

        store.select('env-a');

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
    });

    it('shows Unsaved for a new endpoint, and for one whose address, port or key changed', () => {
        answer('env-a', [reported('a1', 'SUCCESS'), reported('a2', 'SUCCESS')]);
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

    it('keeps the status of an endpoint that was only switched off', () => {
        answer('env-a', [reported('a1', 'SUCCESS')]);

        store.setEndpointEnabled('env-a', 'a1', false);

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'success' });
    });

    it('does not ask for the status of an environment that is not saved yet', () => {
        const created = store.addEnvironment({
            name: 'New',
            pushMode: 'PUSH_TO_ONE',
            whoCanSend: []
        });

        expect(store.selectedId()).toBe(created);
        expect(service.getEndpointStatus).not.toHaveBeenCalledWith(created);
    });

    it('shows Checking… while an integrity check of the endpoint runs', () => {
        answer('env-a', [reported('a1', 'SUCCESS')]);

        store.checkIntegrity('env-a', 'a1');

        expect(store.endpointStatus('env-a', 'a1')).toEqual({ kind: 'checking' });
    });
});
