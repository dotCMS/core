import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { DotObservabilityService } from './dot-observability.service';

import {
    createAvailableAudit,
    createDegradedHealth,
    createHealth,
    createMetrics
} from '../testing/observability.mocks';

describe('DotObservabilityService', () => {
    let spectator: SpectatorHttp<DotObservabilityService>;

    const createService = createHttpFactory(DotObservabilityService);

    beforeEach(() => {
        spectator = createService();
    });

    describe('getHealth', () => {
        it('should GET /api/v1/observability/health and unwrap the entity', () => {
            const entity = createDegradedHealth();
            let received: unknown;

            spectator.service.getHealth().subscribe((health: unknown) => (received = health));

            const req = spectator.expectOne('/api/v1/observability/health', HttpMethod.GET);
            req.flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });

        it('should pass a failure on to the caller', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .getHealth()
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator
                .expectOne('/api/v1/observability/health', HttpMethod.GET)
                .flush({ message: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });

            expect(error?.status).toBe(401);
        });
    });

    describe('rerunHealth', () => {
        it('should POST /api/v1/observability/health/rerun and unwrap the entity', () => {
            const entity = createHealth({
                rerun: { requestedAt: '2026-12-09T14:00:03Z', completed: true }
            });
            let received: unknown;

            spectator.service.rerunHealth().subscribe((health: unknown) => (received = health));

            const req = spectator.expectOne('/api/v1/observability/health/rerun', HttpMethod.POST);
            req.flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getAudit', () => {
        it('should GET /api/v1/observability/audit and unwrap the entity', () => {
            const entity = createAvailableAudit();
            let received: unknown;

            spectator.service.getAudit().subscribe((audit: unknown) => (received = audit));

            spectator
                .expectOne('/api/v1/observability/audit', HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });
    });

    describe('getMetrics', () => {
        it('should GET /api/v1/observability/metrics and unwrap the entity', () => {
            const entity = createMetrics();
            let received: unknown;

            spectator.service.getMetrics().subscribe((metrics: unknown) => (received = metrics));

            spectator
                .expectOne('/api/v1/observability/metrics', HttpMethod.GET)
                .flush({ entity, errors: [], messages: [] });

            expect(received).toEqual(entity);
        });

        it('should pass a failure on to the caller', () => {
            let error: HttpErrorResponse | undefined;

            spectator.service
                .getMetrics()
                .subscribe({ error: (e: HttpErrorResponse) => (error = e) });
            spectator
                .expectOne('/api/v1/observability/metrics', HttpMethod.GET)
                .flush({ message: 'Server error' }, { status: 500, statusText: 'Server Error' });

            expect(error?.status).toBe(500);
        });
    });
});
