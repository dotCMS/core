import { tapResponse } from '@ngrx/operators';
import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { Signal, computed, effect, inject, untracked } from '@angular/core';

import { switchMap, tap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { EditContentState } from '../../edit-content.store.model';

/**
 * Signal store feature that manages the information component state in the edit content sidebar
 * Handles loading states, error handling, and related content count for the current contentlet
 */
export function withInformation() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            // From withUI: whether the sidebar is open for this item, saved or temporarily.
            props: type<{ isSidebarOpen: Signal<boolean> }>()
        },
        withComputed(({ information }) => ({
            isLoadingInformation: computed(() => information().status === ComponentStatus.LOADING)
        })),

        withMethods(
            (
                store,
                dotEditContentService = inject(DotEditContentService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService)
            ) => ({
                /**
                 * Fetches the number of reference pages for the current contentlet and updates the application state.
                 */
                getReferencePages: rxMethod<string>(
                    pipe(
                        tap(() =>
                            patchState(store, {
                                information: {
                                    ...store.information(),
                                    status: ComponentStatus.LOADING,
                                    error: null
                                }
                            })
                        ),
                        switchMap((identifier: string) => {
                            return dotEditContentService.getReferencePages(identifier).pipe(
                                tapResponse({
                                    next: (value) =>
                                        patchState(store, {
                                            information: {
                                                ...store.information(),
                                                relatedContent: value.toString(),
                                                status: ComponentStatus.LOADED
                                            }
                                        }),

                                    error: (error: HttpErrorResponse) => {
                                        patchState(store, {
                                            information: {
                                                ...store.information(),
                                                status: ComponentStatus.ERROR,
                                                error: error.message
                                            }
                                        });
                                        dotHttpErrorManagerService.handle(error);
                                    }
                                })
                            );
                        })
                    )
                )
            })
        ),
        withHooks({
            onInit(store) {
                /**
                 * Reloads reference pages whenever the contentlet changes, store-owned
                 * so it works regardless of which component (or host — dialog vs
                 * full-screen route) happens to be mounted at the time. Depends on the
                 * whole contentlet (not just the identifier) so it also refreshes after
                 * a save/publish, which mints a NEW inode under the SAME identifier.
                 * Gated on `isSidebarOpen` to avoid firing on every edit-content load
                 * when the user never opens the sidebar.
                 *
                 * Reads the `isSidebarOpen` computed rather than `uiState()`: every writer
                 * replaces that slice wholesale, but a computed boolean only notifies when its
                 * value changes, so unrelated UI changes — including the `view` flip that
                 * `loadVersions` itself performs — do not refetch. A sidebar opened only for
                 * this item (content locked by someone else) counts as open (#38655).
                 */
                effect(() => {
                    const contentlet = store.contentlet();
                    const identifier = contentlet?.identifier;
                    const isSidebarOpen = store.isSidebarOpen();

                    untracked(() => {
                        if (identifier && isSidebarOpen) {
                            store.getReferencePages(identifier);
                        }
                    });
                });
            }
        })
    );
}
