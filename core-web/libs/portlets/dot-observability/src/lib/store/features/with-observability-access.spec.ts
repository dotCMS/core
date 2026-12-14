import { signalStore } from '@ngrx/signals';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';

import {
    DotCurrentUserService,
    DotHttpErrorManagerService,
    DotPropertiesService
} from '@dotcms/data-access';
import { DotCurrentUser, FeaturedFlags } from '@dotcms/dotcms-models';

import { withObservabilityAccess } from './with-observability-access';

@Injectable()
class AccessTestStore extends signalStore(withObservabilityAccess()) {}

function createUser(admin: boolean): DotCurrentUser {
    return {
        admin,
        email: 'someone@dotcms.com',
        givenName: 'Some',
        surname: 'One',
        roleId: 'role-id',
        userId: 'user-id',
        loginAs: false
    };
}

describe('withObservabilityAccess', () => {
    let spectator: SpectatorService<AccessTestStore>;

    const createService = createServiceFactory({
        service: AccessTestStore,
        providers: [mockProvider(DotHttpErrorManagerService)]
    });

    function setUp(
        currentUser: ReturnType<DotCurrentUserService['getCurrentUser']>,
        flag: Observable<string | boolean> = of(true)
    ) {
        spectator = createService({
            providers: [
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(flag) }),
                mockProvider(DotCurrentUserService, {
                    getCurrentUser: vi.fn().mockReturnValue(currentUser)
                })
            ]
        });
        spectator.flushEffects();
    }

    it('should read the logged-in user once when the store starts', () => {
        setUp(of(createUser(true)));

        expect(spectator.inject(DotCurrentUserService).getCurrentUser).toHaveBeenCalledTimes(1);
    });

    it('should allow loading for a CMS Administrator', () => {
        setUp(of(createUser(true)));

        expect(spectator.service.accessStatus()).toBe('allowed');
        expect(spectator.service.canLoad()).toBe(true);
    });

    it('should deny loading for a user who is not a CMS Administrator', () => {
        setUp(of(createUser(false)));

        expect(spectator.service.accessStatus()).toBe('denied');
        expect(spectator.service.canLoad()).toBe(false);
    });

    it('should not allow loading while the user is still being read', () => {
        spectator = createService({
            providers: [
                mockProvider(DotPropertiesService, { getKey: vi.fn().mockReturnValue(of(true)) }),
                mockProvider(DotCurrentUserService, {
                    // Never answers: the gate must stay closed until it knows.
                    getCurrentUser: vi.fn().mockReturnValue(of())
                })
            ]
        });
        spectator.flushEffects();

        expect(spectator.service.accessStatus()).toBe('checking');
        expect(spectator.service.canLoad()).toBe(false);
    });

    it.each([401, 403])(
        'should show the access message when reading the user answers %i',
        (status) => {
            setUp(throwError(() => new HttpErrorResponse({ status })));

            expect(spectator.service.accessStatus()).toBe('denied');
            expect(spectator.service.canLoad()).toBe(false);
            // Not a known administrator: no sign-in redirect and no dialog.
            expect(spectator.inject(DotHttpErrorManagerService).handle).not.toHaveBeenCalled();
        }
    );

    it('should report an error, not a refusal, when reading the user fails otherwise', () => {
        setUp(throwError(() => new HttpErrorResponse({ status: 500 })));

        expect(spectator.service.accessStatus()).toBe('error');
        expect(spectator.service.canLoad()).toBe(false);
    });

    describe('the feature flag', () => {
        it('should read FEATURE_FLAG_OBSERVABILITY_PORTLET once when the store starts', () => {
            setUp(of(createUser(true)));

            expect(spectator.inject(DotPropertiesService).getKey).toHaveBeenCalledTimes(1);
            expect(spectator.inject(DotPropertiesService).getKey).toHaveBeenCalledWith(
                FeaturedFlags.FEATURE_FLAG_OBSERVABILITY_PORTLET
            );
        });

        it.each([false, 'false', 'NOT_FOUND', 'yes'])(
            'should report the feature as disabled, and not read the user, when the flag is %s',
            (value) => {
                setUp(of(createUser(true)), of(value));

                expect(spectator.service.accessStatus()).toBe('disabled');
                expect(spectator.service.canLoad()).toBe(false);
                expect(
                    spectator.inject(DotCurrentUserService).getCurrentUser
                ).not.toHaveBeenCalled();
            }
        );

        it.each([true, 'true'])('should go on to check the user when the flag is %s', (value) => {
            setUp(of(createUser(true)), of(value));

            expect(spectator.service.accessStatus()).toBe('allowed');
        });

        it('should report an error, not a disabled feature, when the flag cannot be read', () => {
            setUp(
                of(createUser(true)),
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );

            expect(spectator.service.accessStatus()).toBe('error');
            expect(spectator.service.canLoad()).toBe(false);
        });
    });
});
