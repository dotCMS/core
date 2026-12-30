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

import {
    DotContentletService,
    DotHttpErrorManagerService,
    DotMessageService
} from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotContentletCanLock,
    DotCurrentUser
} from '@dotcms/dotcms-models';

import { DotContentletState, LockedContentlet } from '../../../models/dot-edit-content.model';
import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { lacksWritePermission } from '../../../utils/content-permissions.util';
import { escapeHtml, resolveLocker } from '../../../utils/functions.util';
import { EditContentState } from '../../edit-content.store';

/**
 * The user holding the lock on the content being edited, when that is someone other than the
 * current user and the lock applies: a locale being copied is a new translation, not locked
 * itself (#38655).
 *
 * @param contentlet The content on screen.
 * @param contentletState How the editor holds it (`copy` while translating).
 * @param currentUser The signed-in user.
 * @returns The locker, or null when no other user's lock applies.
 */
function resolveOtherLocker(
    contentlet: DotCMSContentlet | null,
    contentletState: DotContentletState,
    currentUser: DotCurrentUser | null
): { userId: string; displayName: string } | null {
    const locker = resolveLocker(contentlet);

    if (
        !contentlet?.locked ||
        contentletState === 'copy' ||
        !locker ||
        !currentUser ||
        currentUser.userId === locker.userId
    ) {
        return null;
    }

    return locker;
}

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
            // From withContent and withUI: the lock opens the sidebar once the content is loaded.
            props: type<{ isLoaded: Signal<boolean> }>(),
            methods: type<{ openSidebarTemporarily(): void }>()
        },

        withComputed((store, dotMessageService = inject(DotMessageService)) => ({
            /**
             * Determines if the content is currently locked
             *
             * @returns boolean - True if content is locked and not in copy locale mode
             */
            isContentLocked: computed((): boolean => {
                const contentlet = store.contentlet();
                const isCopyingLocale = store.initialContentletState() === 'copy';

                return !!contentlet?.locked && !isCopyingLocale;
            }),

            /**
             * Whether the current user may only read this content.
             *
             * Driven by the backend, not by a frontend permission guess. Either is enough:
             * - The user's permissions on the content don't include `WRITE`. The lock can't tell:
             *   edit on the content type is enough to lock the content, but not to save it
             *   (#39178). An older version is loaded without permissions, so the ones of the
             *   content it belongs to are used.
             * - `_canlock` answers false and the EDITING action list is empty, as when someone
             *   else's lock blocks a user who can edit. The sidebar's lock notice then says why
             *   and the layout leaves out the no-permission message.
             *
             * New content is never read-only, and an unanswered `_canlock` (`null`) doesn't make
             * the content read-only by itself.
             *
             * @returns boolean - True when the form must render disabled.
             */
            isReadOnly: computed(() => {
                const contentlet = store.contentlet();

                if (!contentlet?.inode || store.initialContentletState() === 'new') {
                    return false;
                }

                if (lacksWritePermission(store.originalContentlet() ?? contentlet)) {
                    return true;
                }

                if (store.canLock() !== false) {
                    return false;
                }

                return !Object.values(store.currentContentActions()).some(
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
             * The sidebar's lock notice, shown above the lock button when someone else holds the
             * lock (#38655): "Content locked by <b>{name}.</b>", or "Content locked" when the
             * locker's name is unknown. Whether the user may release the lock is not part of it;
             * the release button's tooltip says so.
             *
             * @returns string | null - The localized notice (HTML), or null when the content is not
             * locked, is a translation being copied, or is locked by the current user.
             */
            lockNoticeMessage: computed((): string | null => {
                const locker = resolveOtherLocker(
                    store.contentlet(),
                    store.initialContentletState(),
                    store.currentUser()
                );

                if (!locker) {
                    return null;
                }

                // The message key already bolds {0} (`<b>{0}.</b>`) and the notice renders via
                // [innerHTML], so escape the API-provided name before interpolating it. Without a
                // name the template would read "Content locked by ." — say "Content locked".
                const safeName = escapeHtml(locker.displayName);

                return safeName
                    ? dotMessageService.get('edit.content.locked.by.user', safeName)
                    : dotMessageService.get('message.content.locked');
            }),

            /**
             * Whether someone other than the current user holds the lock on the content being
             * edited. Ignores the lock while copying a locale (see {@link isContentLocked}): the
             * new translation is not locked itself. Gates the sidebar's lock notice, the
             * "Release Lock" button and the sidebar opening on its own (#38655).
             *
             * @returns boolean - True when another user's lock applies to this content.
             */
            isLockedByAnotherUser: computed(
                (): boolean =>
                    resolveOtherLocker(
                        store.contentlet(),
                        store.initialContentletState(),
                        store.currentUser()
                    ) !== null
            ),

            /**
             * Display name of the user who locked the content, when that lock applies and is
             * someone else's (see {@link isLockedByAnotherUser}). Used in the release-lock
             * confirmation dialog.
             *
             * @returns string | null - The locker's display name, or null when not applicable.
             */
            lockedByName: computed(
                (): string | null =>
                    resolveOtherLocker(
                        store.contentlet(),
                        store.initialContentletState(),
                        store.currentUser()
                    )?.displayName || null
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
                 * Updates the store with whether the user may lock it, and publish it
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

                                        patchState(store, {
                                            canLock: response.canLock,
                                            canPublish: response.canPublish ?? null
                                        });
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
