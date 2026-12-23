import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsStore } from './dot-publishing-environments.store';

import { DotEnvironmentsDialogStatus } from '../dot-publishing-environments.constants';
import { createEnvironmentsServiceMock } from '../testing/dot-publishing-environments.mocks';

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

    const service = createEnvironmentsServiceMock();
    const getEnvironments = service.getEnvironments;
    const isProfessional = vi.fn();
    const isPlatform = vi.fn();
    const httpErrorHandle = vi.fn();

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsStore,
        providers: [
            mockProvider(DotPublishingEnvironmentsService, service),
            mockProvider(DotMessageService),
            mockProvider(DotLicenseService, { isProfessional, isPlatform }),
            mockProvider(DotHttpErrorManagerService, { handle: httpErrorHandle })
        ]
    });

    beforeEach(() => {
        getEnvironments.mockReset().mockReturnValue(of(LISTING));
        isProfessional.mockReset().mockReturnValue(of(true));
        isPlatform.mockReset().mockReturnValue(of(false));
        httpErrorHandle.mockReset();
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
        expect(store.status()).toBe(DotEnvironmentsDialogStatus.LOADED);
        // The working copy adds what is pending to each endpoint.
        expect(store.environments()).toMatchObject(LISTING.environments);
        expect(store.canRequestToken()).toBe(true);
        expect(store.selectedId()).toBe('env-1');
        expect(store.selectedEnvironment()?.name).toBe('Production');
    });

    it('reports a failed license check instead of hiding the static endpoint types silently', () => {
        const error = new HttpErrorResponse({ status: 500 });
        isPlatform.mockReturnValue(throwError(() => error));

        createAndLoad();

        expect(httpErrorHandle).toHaveBeenCalledWith(error);
        expect(store.platform()).toBe(false);
        expect(store.status()).toBe(DotEnvironmentsDialogStatus.LOADED);
    });

    it('selects nothing when there are no environments', () => {
        getEnvironments.mockReturnValue(of({ canRequestToken: false, environments: [] }));

        createAndLoad();

        expect(store.status()).toBe(DotEnvironmentsDialogStatus.LOADED);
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

        expect(store.status()).toBe(DotEnvironmentsDialogStatus.ERROR);
        expect(store.errorMessage()).toBe('Environments are unavailable');
    });

    // FR-038: below Professional the dialog shows its unlicensed state, without asking for data.
    it('is unlicensed below Professional and does not request the listing', () => {
        isProfessional.mockReturnValue(of(false));

        createAndLoad();

        expect(store.status()).toBe(DotEnvironmentsDialogStatus.UNLICENSED);
        expect(getEnvironments).not.toHaveBeenCalled();
    });

    it('shows the selected environment in the detail pane', () => {
        createAndLoad();

        store.select('env-2');

        expect(store.selectedEnvironment()?.name).toBe('Staging');
    });

    it('starts loading', () => {
        spectator = createService();
        expect(spectator.service.status()).toBe(DotEnvironmentsDialogStatus.LOADING);
        expect(getEnvironments).not.toHaveBeenCalled();
    });
});
