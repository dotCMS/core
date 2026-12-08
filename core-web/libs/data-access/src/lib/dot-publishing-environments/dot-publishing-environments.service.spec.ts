import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { DotPublishingEnvironmentsListing } from '@dotcms/dotcms-models';

import { DotPublishingEnvironmentsService } from './dot-publishing-environments.service';

describe('DotPublishingEnvironmentsService', () => {
    let spectator: SpectatorService<DotPublishingEnvironmentsService>;
    let httpMock: HttpTestingController;

    const createService = createServiceFactory({
        service: DotPublishingEnvironmentsService,
        providers: [provideHttpClient(), provideHttpClientTesting()]
    });

    beforeEach(() => {
        spectator = createService();
        httpMock = spectator.inject(HttpTestingController);
    });

    afterEach(() => {
        httpMock.verify();
    });

    describe('getEnvironments', () => {
        it('reads every environment from GET /api/v1/environments', () => {
            const listing: DotPublishingEnvironmentsListing = {
                canRequestToken: true,
                environments: [
                    {
                        id: 'env-1',
                        name: 'Production',
                        pushMode: 'PUSH_TO_ONE',
                        whoCanSend: [{ id: 'role-1', name: 'Publishers', type: 'ROLE' }],
                        endpoints: []
                    }
                ]
            };
            let result: DotPublishingEnvironmentsListing | undefined;

            spectator.service.getEnvironments().subscribe((value) => (result = value));

            const req = httpMock.expectOne('/api/v1/environments');
            expect(req.request.method).toBe('GET');
            req.flush({ entity: listing });

            expect(result).toEqual(listing);
        });
    });
});
