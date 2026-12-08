import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { Mock, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotLicenseService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

const LISTING: DotPublishingEnvironmentsListing = {
    canRequestToken: true,
    environments: [
        { id: 'env-1', name: 'Production', pushMode: 'PUSH_TO_ONE', whoCanSend: [], endpoints: [] },
        { id: 'env-2', name: 'Staging', pushMode: 'PUSH_TO_ALL', whoCanSend: [], endpoints: [] }
    ]
};

describe('DotPublishingEnvironmentsStore', () => {
    let spectator: SpectatorService<InstanceType<typeof DotPublishingEnvironmentsStore>>;
    let store: InstanceType<typeof DotPublishingEnvironmentsStore>;

    const getEnvironments = vi.fn();
    const isProfessional = vi.fn();

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsStore,
        providers: [
            mockProvider(DotPublishingEnvironmentsService, {
                getEnvironments,
                getEndpointStatus: vi.fn(() => of([])),
                integrityStatus: vi.fn(() => of({ status: 'nopresent', message: '' }))
            }),
            mockProvider(DotLicenseService, { isProfessional, isPlatform: vi.fn(() => of(false)) })
        ]
    });

    beforeEach(() => {
        getEnvironments.mockReset().mockReturnValue(of(LISTING));
        isProfessional.mockReset().mockReturnValue(of(true));
    });

    /** Creates the store and loads it, as the dialog does when it opens. */
    function createAndLoad(): void {
        spectator = createService();
        store = spectator.service;
        store.load();
    }

    it('loads the listing and selects the first environment', () => {
        createAndLoad();

        expect(getEnvironments).toHaveBeenCalledTimes(1);
        expect(store.status()).toBe('ready');
        // The working copy adds what is pending to each endpoint.
        expect(store.environments()).toMatchObject(LISTING.environments);
        expect(store.canRequestToken()).toBe(true);
        expect(store.selectedId()).toBe('env-1');
        expect(store.selectedEnvironment()?.name).toBe('Production');
    });

    it('selects nothing when there are no environments', () => {
        getEnvironments.mockReturnValue(of({ canRequestToken: false, environments: [] }));

        createAndLoad();

        expect(store.status()).toBe('ready');
        expect(store.selectedId()).toBeNull();
    });

    it('shows the server message when the listing cannot be loaded', () => {
        getEnvironments.mockReturnValue(
            throwError(
                () =>
                    new HttpErrorResponse({
                        status: 500,
                        error: { message: 'Environments are unavailable' }
                    })
            )
        );

        createAndLoad();

        expect(store.status()).toBe('error');
        expect(store.errorMessage()).toBe('Environments are unavailable');
    });

    // FR-038: below Professional the dialog shows its unlicensed state, without asking for data.
    it('is unlicensed below Professional and does not request the listing', () => {
        isProfessional.mockReturnValue(of(false));

        createAndLoad();

        expect(store.status()).toBe('unlicensed');
        expect(getEnvironments).not.toHaveBeenCalled();
    });

    it('shows the selected environment in the detail pane', () => {
        createAndLoad();

        store.select('env-2');

        expect(store.selectedEnvironment()?.name).toBe('Staging');
    });

    it('starts loading', () => {
        spectator = createService();
        expect(spectator.service.status()).toBe('loading');
        expect((getEnvironments as Mock).mock.calls.length).toBe(0);
    });
});
