import { of } from 'rxjs';
import { vi } from 'vitest';

import { Signal, computed, signal } from '@angular/core';

import { DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotIntegrityProcessStatus, DotPublishingEndpoint } from '@dotcms/dotcms-models';

import {
    DotEndpointStatusKind,
    DotEnvironmentsDialogStatus
} from '../dot-publishing-environments.constants';
import { DotWorkingEnvironment } from '../dot-publishing-environments.models';

type Service = DotPublishingEnvironmentsService;

/**
 * A saved endpoint named after its id: `a` is endpoint `A` at `a.example.com:80`, with a key.
 *
 * @param id       the endpoint id
 * @param protocol its type
 * @returns the endpoint
 */
export function createEndpoint(
    id: string,
    protocol: DotPublishingEndpoint['protocol'] = 'http'
): DotPublishingEndpoint {
    return {
        id,
        name: id.toUpperCase(),
        protocol,
        address: `${id}.example.com`,
        port: '80',
        enabled: true,
        hasKey: true,
        properties: null
    };
}

/**
 * Every call of `DotPublishingEnvironmentsService`, as mocks. The reads answer what an empty server
 * would; the writes answer nothing until a spec says what.
 *
 * @returns the mocks, to pass to `mockProvider` and to set per test
 */
export function createEnvironmentsServiceMock() {
    return {
        getEnvironments: vi.fn<Service['getEnvironments']>(),
        // A receiver that says nothing: shown as the plain "—", as if no status were asked.
        getEndpointStatus: vi.fn<Service['getEndpointStatus']>((_environmentId, endpointId) =>
            of({ endpointId, status: 'NOT_APPLICABLE', reason: null, checkedAt: null })
        ),
        createEnvironment: vi.fn<Service['createEnvironment']>(),
        updateEnvironment: vi.fn<Service['updateEnvironment']>(),
        deleteEnvironment: vi.fn<Service['deleteEnvironment']>(),
        createEndpoint: vi.fn<Service['createEndpoint']>(),
        updateEndpoint: vi.fn<Service['updateEndpoint']>(),
        deleteEndpoint: vi.fn<Service['deleteEndpoint']>(),
        searchWhoCanSend: vi.fn<Service['searchWhoCanSend']>(() => of([])),
        requestRemoteToken: vi.fn<Service['requestRemoteToken']>(),
        deletePushHistory: vi.fn<Service['deletePushHistory']>(),
        checkIntegrity: vi.fn<Service['checkIntegrity']>(),
        integrityStatus: vi.fn<Service['integrityStatus']>(() =>
            of({ status: DotIntegrityProcessStatus.NOT_PRESENT, message: '' })
        ),
        integrityResult: vi.fn<Service['integrityResult']>(() => of({})),
        fixConflicts: vi.fn<Service['fixConflicts']>(),
        discardConflicts: vi.fn<Service['discardConflicts']>()
    };
}

/**
 * A stand-in for `DotPublishingEnvironmentsStore` in the dialog's specs: a loaded dialog with
 * nothing pending, every action a mock. Pass the signals a spec drives, or mocks with their own
 * answers, to replace the defaults.
 *
 * @param overrides the members to replace
 * @returns the stub, to pass to `mockProvider`
 */
export function createEnvironmentsStoreStub<T extends object>(overrides: T = {} as T) {
    const defaults = {
        status: signal<DotEnvironmentsDialogStatus>(DotEnvironmentsDialogStatus.LOADED),
        errorMessage: signal<string | null>(null),
        environments: signal<DotWorkingEnvironment[]>([]),
        selectedId: signal<string | null>(null),
        canRequestToken: signal(true),
        platform: signal(false),
        saving: signal(false),
        saveResult: signal(null),
        failures: signal({}),
        failedRemovals: signal([]),
        hasPendingChanges: signal(false),
        pendingStates: signal({}),
        pendingChanges: computed(() => []),
        banner: signal(null),
        integrity: signal({}),
        conflicts: signal(null),
        conflictMessage: signal(null),
        canCheckIntegrity: vi.fn(() => false),
        canDeletePushHistory: vi.fn(() => false),
        endpointStatus: vi.fn(() => ({ kind: DotEndpointStatusKind.NONE })),
        load: vi.fn(),
        select: vi.fn(),
        addEnvironment: vi.fn(() => 'tmp-1'),
        updateEnvironment: vi.fn(),
        deleteEnvironment: vi.fn(),
        addEndpoint: vi.fn(() => 'tmp-2'),
        updateEndpoint: vi.fn(),
        setEndpointEnabled: vi.fn(),
        deleteEndpoint: vi.fn(),
        discard: vi.fn(),
        save: vi.fn(),
        checkIntegrity: vi.fn(),
        deletePushHistory: vi.fn(),
        fixConflicts: vi.fn(),
        discardConflicts: vi.fn(),
        dismissBanner: vi.fn(),
        closeConflicts: vi.fn()
    };
    const stub = { ...defaults, ...overrides };
    const environments = stub.environments as Signal<DotWorkingEnvironment[]>;
    const selectedId = stub.selectedId as Signal<string | null>;

    return {
        ...stub,
        selectedEnvironment: computed(
            () => environments().find((env) => env.id === selectedId()) ?? null
        )
    };
}
