import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, type, withHooks, withMethods } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { effect, inject, untracked } from '@angular/core';

import { distinctUntilChanged, exhaustMap, switchMap } from 'rxjs/operators';

import {
    DotContentTypeService,
    DotCurrentUserService,
    DotHttpErrorManagerService
} from '@dotcms/data-access';

import { getContentTypeOverrides } from '../../../utils/content-type-overrides.util';
import { EditContentState } from '../../edit-content.store';

/** The id of the Rules portlet; without access to it the user cannot see any rules. */
const RULES_PORTLET_ID = 'rules';

/** Logged when the Rules portlet access check fails; the rules option is then hidden. */
const RULES_ACCESS_CHECK_FAILED =
    '[edit-content] The access check for the rules portlet failed; the rules option is hidden.';

/** Logged when the publish check for new content fails; the server then decides on save. */
const PUBLISH_CHECK_FAILED =
    '[edit-content] The publish permission check failed; the save actions are still offered.';

/**
 * Feature that manages the current user state
 * Used to determine if the current user is the one who locked the content, and whether they can
 * see the rules of a content type that has them, and whether they can publish new content of a
 * type with its own actions
 */
export function withUser() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withMethods(
            (
                store,
                dotCurrentUserService = inject(DotCurrentUserService),
                dotContentTypeService = inject(DotContentTypeService),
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
                ),

                /**
                 * Asks whether the user may publish new content of a type, once per type. A failed
                 * check counts as allowed, with no error toast, because the server still decides
                 * on save. It is logged to the console.
                 *
                 * @param variable The content type's variable.
                 */
                loadNewContentPublishPermission: rxMethod<string>(
                    pipe(
                        distinctUntilChanged(),
                        switchMap((variable) => {
                            patchState(store, { canPublishNew: null });

                            return dotContentTypeService
                                .getContentTypeWithPermissions(variable)
                                .pipe(
                                    tapResponse({
                                        next: ({ permissions }) =>
                                            patchState(store, {
                                                canPublishNew: permissions.includes('PUBLISH')
                                            }),
                                        error: (error: unknown) => {
                                            console.warn(PUBLISH_CHECK_FAILED, error);
                                            patchState(store, { canPublishNew: true });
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

                // Saved content answers for itself, through `_canlock`.
                effect(() => {
                    const contentType = store.contentType();
                    const isNew = !store.contentlet()?.inode;

                    if (contentType && isNew && getContentTypeOverrides(contentType)) {
                        untracked(() =>
                            store.loadNewContentPublishPermission(contentType.variable)
                        );
                    }
                });
            }
        })
    );
}
