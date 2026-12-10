import {
    patchState,
    signalStoreFeature,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { DotCurrentUserService } from '@dotcms/data-access';

/**
 * `checking` until the current user is known; `denied` for anyone who is not a CMS
 * Administrator (including a 401 or 403 while reading the user); `error` when the user could
 * not be read for another reason.
 */
export type ObservabilityAccessStatus = 'checking' | 'allowed' | 'denied' | 'error';

/**
 * The portlet's access gate. The backend refuses every observability endpoint to anyone but a
 * CMS Administrator; this gate keeps the portlet from asking at all until it knows the user is
 * one, so other users see the access message and the server sees no requests from them.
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
                inject(DotCurrentUserService)
                    .getCurrentUser()
                    .pipe(takeUntilDestroyed(inject(DestroyRef)))
                    .subscribe({
                        next: (user) => {
                            patchState(store, { currentUserId: user.userId ?? null });
                            store.setAccessStatus(user.admin ? 'allowed' : 'denied');
                        },
                        error: (error: HttpErrorResponse) =>
                            store.setAccessStatus(
                                error.status === 401 || error.status === 403 ? 'denied' : 'error'
                            )
                    });
            }
        })
    );
}
