import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { EMPTY } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, inject } from '@angular/core';

import { catchError, switchMap, take } from 'rxjs/operators';

import { DotLicenseService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotPublishingEnvironment } from '@dotcms/dotcms-models';

/** Where the dialog is: loading the listing, showing it, failed, or below the license level. */
export type DotPublishingEnvironmentsStatus = 'loading' | 'ready' | 'error' | 'unlicensed';

export interface DotPublishingEnvironmentsState {
    status: DotPublishingEnvironmentsStatus;
    /** The server's message when the listing could not be loaded. */
    errorMessage: string | null;
    environments: DotPublishingEnvironment[];
    selectedId: string | null;
    /** Whether the current user may request a token from a receiving server (Get Token). */
    canRequestToken: boolean;
}

const initialState: DotPublishingEnvironmentsState = {
    status: 'loading',
    errorMessage: null,
    environments: [],
    selectedId: null,
    canRequestToken: false
};

/**
 * The message to show for a failed request: the server's own message when it sent one.
 *
 * @param error what the request failed with
 * @returns the message
 */
function serverMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
        const body = error.error as { message?: string; errors?: { message?: string }[] } | null;

        return body?.message ?? body?.errors?.[0]?.message ?? error.message;
    }

    return error instanceof Error ? error.message : String(error);
}

/**
 * State of the Publishing Environments dialog. Provided by the dialog component, so it lives as
 * long as the dialog is open.
 */
export const DotPublishingEnvironmentsStore = signalStore(
    withState<DotPublishingEnvironmentsState>(initialState),
    withComputed((store) => ({
        /** The environment shown in the detail pane. */
        selectedEnvironment: computed(
            () => store.environments().find((env) => env.id === store.selectedId()) ?? null
        )
    })),
    withMethods((store) => {
        const service = inject(DotPublishingEnvironmentsService);
        const license = inject(DotLicenseService);

        return {
            /**
             * Loads every environment and selects the first one. Below the Professional license
             * level the dialog shows its unlicensed state instead, without asking for the listing
             * (FR-038).
             */
            load(): void {
                patchState(store, { status: 'loading', errorMessage: null });
                license
                    .isProfessional()
                    .pipe(
                        take(1),
                        switchMap((licensed) => {
                            if (!licensed) {
                                patchState(store, { status: 'unlicensed' });

                                return EMPTY;
                            }

                            return service.getEnvironments().pipe(take(1));
                        }),
                        catchError((error: unknown) => {
                            patchState(store, {
                                status: 'error',
                                errorMessage: serverMessage(error)
                            });

                            return EMPTY;
                        })
                    )
                    .subscribe((listing) => {
                        patchState(store, {
                            status: 'ready',
                            environments: listing.environments,
                            canRequestToken: listing.canRequestToken,
                            selectedId: listing.environments[0]?.id ?? null
                        });
                    });
            },

            /**
             * Shows the given environment in the detail pane.
             *
             * @param id the environment id
             */
            select(id: string): void {
                patchState(store, { selectedId: id });
            }
        };
    })
);
