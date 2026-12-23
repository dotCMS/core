import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, type, withHooks, withMethods } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { effect, inject, untracked } from '@angular/core';

import { exhaustMap, switchMap } from 'rxjs/operators';

import { DotCurrentUserService, DotHttpErrorManagerService } from '@dotcms/data-access';

import { getContentTypeOverrides } from '../../../utils/content-type-overrides.util';
import { EditContentState } from '../../edit-content.store';

/** The id of the Rules portlet; without access to it the user cannot see any rules. */
const RULES_PORTLET_ID = 'rules';

/** Logged when the Rules portlet access check fails; the rules option is then hidden. */
const RULES_ACCESS_CHECK_FAILED =
    '[edit-content] The access check for the rules portlet failed; the rules option is hidden.';

/**
 * Feature that manages the current user state
 * Used to determine if the current user is the one who locked the content, and whether they can
 * see the rules of a content type that has them
 */
export function withUser() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withMethods(
            (
                store,
                dotCurrentUserService = inject(DotCurrentUserService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService)
            ) => ({
                /**
                 * Loads the current user data
                 */
                loadCurrentUser: rxMethod<void>(
                    pipe(
                        switchMap(() =>
                            dotCurrentUserService.getCurrentUser().pipe(
                                tapResponse({
                                    next: (currentUser) => {
                                        patchState(store, {
                                            currentUser
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        patchState(store, {
                                            currentUser: null
                                        });
                                        dotHttpErrorManagerService.handle(error);
                                    }
                                })
                            )
                        )
                    )
                ),

                /**
                 * Asks once whether the user can open the Rules portlet. A failed check counts as
                 * no access, with no error toast, and is logged to the console.
                 */
                loadRulesAccess: rxMethod<void>(
                    pipe(
                        exhaustMap(() => {
                            if (store.canAccessRules() !== null) {
                                return EMPTY;
                            }

                            return dotCurrentUserService.hasAccessToPortlet(RULES_PORTLET_ID).pipe(
                                tapResponse({
                                    next: (canAccessRules) => patchState(store, { canAccessRules }),
                                    error: (error: unknown) => {
                                        console.warn(RULES_ACCESS_CHECK_FAILED, error);
                                        patchState(store, { canAccessRules: false });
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
                effect(() => {
                    const hasRules = getContentTypeOverrides(store.contentType())?.hasRules;

                    if (hasRules) {
                        untracked(() => store.loadRulesAccess());
                    }
                });
            }
        })
    );
}
