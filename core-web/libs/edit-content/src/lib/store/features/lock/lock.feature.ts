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

import { DotContentletService, DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus, DotCMSContentlet, DotContentletCanLock } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { LockedContentlet } from '../../../models/dot-edit-content.model';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { resolveLocker } from '../../../utils/functions.util';
import { EditContentState } from '../../edit-content.store.model';

/**
 * The current contentlet with the lock fields of a lock or unlock response. Only those fields
 * change: the rest of the response is not the form's copy and must not replace it.
 *
 * @param current The contentlet in the store.
 * @param updated The contentlet the lock or unlock endpoint returned.
 * @returns A new contentlet carrying the new lock state.
 */
function withLockFields(current: DotCMSContentlet, updated: LockedContentlet): LockedContentlet {
    return {
        ...current,
        locked: updated.locked,
        lockedBy: updated.lockedBy,
        lockedByName: updated.lockedByName,
        lockedOn: updated.lockedOn
    };
}

export function withLock() {
    return signalStoreFeature(
        {
            state: type<EditContentState>(),
            // From withContent and withUI: the lock opens the sidebar once the content is loaded,
            // and the form is not editable while the content loads or saves.
            props: type<{ isLoaded: Signal<boolean>; isLoadingOrSaving: Signal<boolean> }>(),
            methods: type<{ openSidebarTemporarily(): void }>()
        },

        withComputed((store, globalStore = inject(GlobalStore)) => {
            /**
             * The user holding the lock, when that is someone other than the logged user
             * (`GlobalStore`) and the lock applies: a locale being copied is a new translation,
             * not locked itself (#38655). Null when no other user's lock applies.
             */
            const otherLocker = computed(() => {
                const contentlet = store.contentlet();
                const locker = resolveLocker(contentlet);
                const loggedUser = globalStore.loggedUser();

                if (
                    !contentlet?.locked ||
                    store.contentletMode() === 'copy' ||
                    !locker ||
                    !loggedUser ||
                    loggedUser.userId === locker.userId
                ) {
                    return null;
                }

                return locker;
            });

            return {
                /**
                 * Determines if the content is currently locked
                 *
                 * @returns boolean - True if content is locked and not in copy locale mode
                 */
                isContentLocked: computed((): boolean => {
                    const contentlet = store.contentlet();
                    const isCopyingLocale = store.contentletMode() === 'copy';

                    return !!contentlet?.locked && !isCopyingLocale;
                }),

                /**
                 * Whether the current user may only read this content.
                 *
                 * Driven by the backend, not by a frontend permission guess: `_canlock` answers
                 * false and the EDITING action list is empty. That is the answer for a user with
                 * READ but no EDIT, and also for an EDIT user blocked by someone else's lock: the
                 * backend gives both the same response, and neither can save, so both get the
                 * disabled form. When someone else holds the lock, the sidebar's lock notice says
                 * why and the layout leaves out the no-permission message. New content and an
                 * unanswered `_canlock` (`null`) are never read-only.
                 *
                 * @returns boolean - True when the form must render disabled.
                 */
                isReadOnly: computed(() => {
                    const contentlet = store.contentlet();

                    if (!contentlet?.inode || store.contentletMode() === 'new') {
                        return false;
                    }

                    if (store.canLock() !== false) {
                        return false;
                    }

                    return !Object.values(store.actionsByScheme()).some(
                        (actions) => actions.length > 0
                    );
                }),

                /**
                 * Whether the user's edit permission on the current content is known, i.e. the
                 * backend has answered `_canlock` (`canLock` is `null` until then). New content has
                 * no lock to check, so it counts as settled. The layout keeps its loading screen
                 * until this is true, so the form is never rendered enabled and then flipped to
                 * read-only on a slow network (#38724 R4).
                 *
                 * @returns boolean - True when the form can be rendered in its final state.
                 */
                isPermissionsSettled: computed(
                    () => !store.contentlet()?.identifier || store.canLock() !== null
                ),

                /**
                 * Determines if a lock/unlock request is currently in flight
                 *
                 * @returns boolean - True while the lock or unlock API call is pending
                 */
                isLocking: computed(() => store.lockStatus() === ComponentStatus.LOADING),

                /**
                 * Whether someone other than the current user holds the lock on the content being
                 * edited. Ignores the lock while copying a locale (see {@link isContentLocked}): the
                 * new translation is not locked itself. Gates the sidebar's lock notice, the
                 * "Release Lock" button and the sidebar opening on its own (#38655).
                 *
                 * @returns boolean - True when another user's lock applies to this content.
                 */
                isLockedByAnotherUser: computed((): boolean => otherLocker() !== null),

                /**
                 * Display name of the user who locked the content, when that lock applies and is
                 * someone else's (see {@link isLockedByAnotherUser}). Used in the release-lock
                 * confirmation dialog and the sidebar's lock notice.
                 *
                 * @returns string | null - The locker's display name, or null when not applicable.
                 */
                lockedByName: computed((): string | null => otherLocker()?.displayName || null)
            };
        }),

        withComputed((store) => ({
            /**
             * The single permission model for the edit-content form: whether the fields that are
             * not read-only on the content type may be edited right now. Every reader that
             * decides whether a field may be edited (the form's enable/disable,
             * `BaseWrapperField`) reads this instead of combining loading and permission flags on
             * its own. True when the edit permission is known (`isPermissionsSettled`), the user
             * has it (`isReadOnly` is false) and the content is not loading or saving
             * (`isLoadingOrSaving`), since the response would overwrite any edit.
             *
             * A lock or unlock (`isLocking`) and the workflow-actions refetch
             * (`isLoadingActions`) are left out on purpose: they don't change field values, and
             * counting them would disable and re-enable the whole form on every lock toggle,
             * which makes async field CVAs re-emit and mark the form dirty (#35754). The lock
             * button and the workflow buttons have their own guards.
             *
             * Viewing a historical version (`isViewingHistoricalVersion`) is not part of it yet:
             * not every field has a disabled state, so disabling the form for it would leave some
             * fields editable and others not. It will be added once they all do.
             *
             * @returns boolean - True when the form must be enabled.
             */
            isFormEditable: computed(
                (): boolean =>
                    store.isPermissionsSettled() &&
                    !store.isReadOnly() &&
                    !store.isLoadingOrSaving()
            )
        })),

        withMethods(
            (
                store,
                dotContentletService = inject(DotContentletService),
                dotHttpErrorManagerService = inject(DotHttpErrorManagerService),
                host = inject(EDIT_CONTENT_HOST)
            ) => ({
                /**
                 * Locks the current content
                 *
                 * Makes an API call to lock the content and updates the store with the returned contentlet
                 */
                lockContent: rxMethod<void>(
                    pipe(
                        tap(() =>
                            patchState(store, {
                                lockStatus: ComponentStatus.LOADING
                            })
                        ),
                        switchMap(() =>
                            dotContentletService.lockContent(store.contentlet()?.inode).pipe(
                                tapResponse({
                                    next: (updated: LockedContentlet) => {
                                        // Not a save, but an opener listing it shows the lock.
                                        // The answer is about the version asked for, which the
                                        // editor may have left (another language) meanwhile.
                                        host.reportLockChanged(updated);

                                        const current = store.contentlet();
                                        if (!current || current.inode !== updated.inode) {
                                            patchState(store, {
                                                lockStatus: ComponentStatus.LOADED
                                            });

                                            return;
                                        }
                                        patchState(store, {
                                            lockStatus: ComponentStatus.LOADED,
                                            contentlet: withLockFields(current, updated)
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        dotHttpErrorManagerService.handle(error);
                                        patchState(store, {
                                            lockStatus: ComponentStatus.ERROR
                                        });
                                    }
                                })
                            )
                        )
                    )
                ),

                /**
                 * Unlocks the current content
                 *
                 * Makes an API call to unlock the content and updates the store with the returned contentlet
                 */
                unlockContent: rxMethod<void>(
                    pipe(
                        tap(() =>
                            patchState(store, {
                                lockStatus: ComponentStatus.LOADING
                            })
                        ),
                        switchMap(() =>
                            dotContentletService.unlockContent(store.contentlet()?.inode).pipe(
                                tapResponse({
                                    next: (updated: LockedContentlet) => {
                                        // Not a save, but an opener listing it shows the lock.
                                        // The answer is about the version asked for, which the
                                        // editor may have left (another language) meanwhile.
                                        host.reportLockChanged(updated);

                                        const current = store.contentlet();
                                        if (!current || current.inode !== updated.inode) {
                                            patchState(store, {
                                                lockStatus: ComponentStatus.LOADED
                                            });

                                            return;
                                        }
                                        patchState(store, {
                                            lockStatus: ComponentStatus.LOADED,
                                            contentlet: withLockFields(current, updated)
                                        });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        dotHttpErrorManagerService.handle(error);
                                        patchState(store, {
                                            lockStatus: ComponentStatus.ERROR
                                        });
                                    }
                                })
                            )
                        )
                    )
                ),

                /**
                 * Checks if the current content can be locked by the user
                 *
                 * Makes an API call to determine if the user has permission to lock the content
                 * Updates the store with whether the user may lock it
                 */
                checkCanLock: rxMethod<void>(
                    pipe(
                        switchMap(() => {
                            const contentlet = store.contentlet();
                            if (!contentlet?.inode) {
                                patchState(store, { canLock: false });

                                return [];
                            }

                            return dotContentletService.canLock(contentlet.inode).pipe(
                                tapResponse({
                                    next: (response: DotContentletCanLock) => {
                                        // A reply for a contentlet that has since been
                                        // replaced (navigation to another item) must not
                                        // settle the new one's permission; its own check
                                        // follows.
                                        if (store.contentlet()?.inode !== contentlet.inode) {
                                            return;
                                        }

                                        patchState(store, { canLock: response.canLock });
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        dotHttpErrorManagerService.handle(error);
                                        if (store.contentlet()?.inode !== contentlet.inode) {
                                            return;
                                        }

                                        patchState(store, { canLock: false });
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
                 * Effect that automatically checks if content can be locked whenever the contentlet changes
                 *
                 * Uses untracked to prevent circular dependencies in the effect
                 */
                effect(() => {
                    const contentlet = store.contentlet();

                    untracked(() => {
                        if (contentlet) {
                            store.checkCanLock();
                        }
                    });
                });

                /**
                 * Content locked by someone else explains the lock in the sidebar (above the lock
                 * button), so a sidebar the user keeps closed opens for that item, once the
                 * release permission is known. Temporary and once per item: the saved preference
                 * is untouched, and a sidebar the user then closes stays closed (#38655).
                 */
                effect(() => {
                    if (
                        store.isLoaded() &&
                        store.canLock() !== null &&
                        store.isLockedByAnotherUser()
                    ) {
                        untracked(() => store.openSidebarTemporarily());
                    }
                });
            }
        })
    );
}
