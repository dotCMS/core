import {
    patchState,
    signalStoreFeature,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { Observable, of } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { map, switchMap, tap } from 'rxjs/operators';

import { DotCurrentUserService, DotPropertiesService } from '@dotcms/data-access';
import { FeaturedFlags } from '@dotcms/dotcms-models';

/**
 * `checking` until the feature flag and the current user are known; `disabled` when the
 * feature is turned off; `denied` for anyone who is not a CMS Administrator (including a 401 or
 * 403 while reading the user); `error` when the flag or the user could not be read for another
 * reason.
 */
export type ObservabilityAccessStatus = 'checking' | 'disabled' | 'allowed' | 'denied' | 'error';

/**
 * The portlet's access gate. The backend answers 404 to every observability endpoint while
 * FEATURE_FLAG_OBSERVABILITY_PORTLET is off, and refuses them to anyone but a CMS Administrator
 * when it is on; this gate keeps the portlet from asking at all until it knows the feature is on
 * and the user is an administrator, so otherwise the server sees no requests from it.
 *
 * Only an explicit `true` turns the feature on: an absent key (the shared reader's `NOT_FOUND`)
 * and any other value leave it off, as the backend does.
 */
export function withObservabilityAccess() {
    return signalStoreFeature(
        withState<{ accessStatus: ObservabilityAccessStatus; currentUserId: string | null }>({
            accessStatus: 'checking',
            currentUserId: null
        }),
        withComputed((store) => ({
            canLoad: computed(() => store.accessStatus() === 'allowed')
        })),
        withMethods((store) => ({
            setAccessStatus(accessStatus: ObservabilityAccessStatus): void {
                patchState(store, { accessStatus });
            }
        })),
        withHooks({
            onInit(store) {
                const currentUser = inject(DotCurrentUserService);

                inject(DotPropertiesService)
                    .getKey(FeaturedFlags.FEATURE_FLAG_OBSERVABILITY_PORTLET)
                    .pipe(
                        switchMap(
                            (flag): Observable<ObservabilityAccessStatus> =>
                                flag === true || flag === 'true'
                                    ? currentUser.getCurrentUser().pipe(
                                          tap((user) =>
                                              patchState(store, {
                                                  currentUserId: user.userId ?? null
                                              })
                                          ),
                                          map((user) => (user.admin ? 'allowed' : 'denied'))
                                      )
                                    : of('disabled')
                        ),
                        takeUntilDestroyed(inject(DestroyRef))
                    )
                    .subscribe({
                        next: (status) => store.setAccessStatus(status),
                        error: (error: HttpErrorResponse) =>
                            store.setAccessStatus(
                                error.status === 401 || error.status === 403 ? 'denied' : 'error'
                            )
                    });
            }
        })
    );
}
