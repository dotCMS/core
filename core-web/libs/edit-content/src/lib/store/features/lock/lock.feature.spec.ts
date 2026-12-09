/* eslint-disable @typescript-eslint/no-explicit-any */
import {
    patchState,
    signalStore,
    signalStoreFeature,
    withComputed,
    withMethods,
    withState
} from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, signal } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';

import { DotContentletService, DotHttpErrorManagerService } from '@dotcms/data-access';
import {
    ComponentStatus,
    DotCMSContentlet,
    DotContentletCanLock,
    DotCurrentUser
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';

import { withLock } from './lock.feature';

import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { initialRootState } from '../../edit-content.store';
import { withUI } from '../ui/ui.feature';

describe('LockFeature', () => {
    let spectator: SpectatorService<any>;
    let store: any;
    let dotContentletService: SpyObject<DotContentletService>;
    let dotHttpErrorManagerService: SpyObject<DotHttpErrorManagerService>;
    const host = { reportLockChanged: vi.fn() };
    // The logged user comes from the app's GlobalStore.
    const loggedUser = signal<DotCurrentUser | null>(null);
    const setLoggedUser = (userId: string) => loggedUser.set({ userId } as DotCurrentUser);

    const withTest = () =>
        signalStoreFeature(
            withState({
                ...initialRootState
            }),
            // The content feature's `isLoaded` and `isLoadingOrSaving`, which the lock feature reads.
            withComputed((store) => ({
                isLoaded: computed(() => store.contentStatus() === ComponentStatus.LOADED),
                isLoadingOrSaving: computed(
                    () =>
                        store.contentStatus() === ComponentStatus.LOADING ||
                        store.contentStatus() === ComponentStatus.SAVING
                )
            })),
            withMethods((store) => ({
                updateContent: (contentlet: DotCMSContentlet) => {
                    patchState(store, { contentlet });
                },
                updateCanLock: (canLock: boolean) => {
                    patchState(store, { canLock });
                }
            }))
        );

    const createStore = createServiceFactory({
        service: signalStore(withTest(), withUI(), withLock()),
        mocks: [DotContentletService, DotHttpErrorManagerService],
        providers: [
            { provide: EDIT_CONTENT_HOST, useValue: host },
            { provide: GlobalStore, useValue: { loggedUser } }
        ]
    });

    beforeEach(() => {
        host.reportLockChanged.mockClear();
        loggedUser.set(null);
        spectator = createStore();
        store = spectator.service;
        dotContentletService = spectator.inject(DotContentletService);
        dotHttpErrorManagerService = spectator.inject(DotHttpErrorManagerService);
    });

    describe('computed properties', () => {
        it('should determine if content is locked', () => {
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            } as DotCMSContentlet);

            expect(store.isContentLocked()).toBe(true);

            store.updateContent({
                locked: false
            } as DotCMSContentlet);

            expect(store.isContentLocked()).toBe(false);
        });

        // #38858 typing: a boolean, never `undefined`, even with no contentlet or no lock flag.
        it('should answer false, not undefined, when there is no lock to read', () => {
            // A contentlet with an inode makes the lock effect ask `_canlock`.
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true, locked: false } as DotContentletCanLock)
            );

            store.updateContent(null);
            expect(store.isContentLocked()).toBe(false);

            store.updateContent({ inode: '123' } as DotCMSContentlet);
            expect(store.isContentLocked()).toBe(false);
        });

        it('should not apply the lock when locked by the current user', () => {
            // Set current user
            setLoggedUser('123');

            // Update with content locked by current user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            store.updateCanLock(true);

            expect(store.isLockedByAnotherUser()).toBe(false);
        });

        it('should name the locker when the user cannot release the lock', () => {
            // Set current user
            setLoggedUser('456');

            // Update with content locked by another user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            // The no-permission explanation is the release button's tooltip now (#38655): the
            // notice names the locker only.
            expect(store.lockedByName()).toBe('John Doe');
        });

        it('should name the locker when locked by another user', () => {
            // Set current user
            setLoggedUser('456');
            // When user has permission to unlock
            store.updateCanLock(true);

            // Update with content locked by another user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            expect(store.lockedByName()).toBe('John Doe');
        });

        it('should have no locker name when firstName and lastName are both missing', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: null, lastName: null }
            });

            // No display name: the sidebar says "Content locked", never "Content locked by .".
            expect(store.isLockedByAnotherUser()).toBe(true);
            expect(store.lockedByName()).toBe(null);
        });

        it('should handle missing lastName gracefully', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: null }
            });

            expect(store.lockedByName()).toBe('John');
        });

        it('should handle missing firstName gracefully', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: null, lastName: 'Doe' }
            });

            expect(store.lockedByName()).toBe('Doe');
        });

        it('should use lockedByName when lockedBy is a string (Page content type)', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.lockedByName()).toBe('Adrian Marquez');
        });

        it('should not apply the lock when lockedBy is a string matching the current user (Page locked by self)', () => {
            setLoggedUser('123');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.isLockedByAnotherUser()).toBe(false);
        });

        it('should have no locker name when lockedBy is a string and lockedByName is missing', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123'
            } as unknown as DotCMSContentlet);

            // PageViewStrategy.getLockedByUserName can return null on DotSecurityException —
            // without a name, the sidebar says "Content locked" instead of "Content locked by .".
            expect(store.isLockedByAnotherUser()).toBe(true);
            expect(store.lockedByName()).toBe(null);
        });

        it('should have no locker name when lockedBy is a string and lockedByName is blank/whitespace', () => {
            setLoggedUser('456');
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: '   '
            } as unknown as DotCMSContentlet);

            expect(store.isLockedByAnotherUser()).toBe(true);
            expect(store.lockedByName()).toBe(null);
        });

        it('should name the locker when lockedBy is a string and user cannot unlock', () => {
            setLoggedUser('456');
            // canLock stays false (default)

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.lockedByName()).toBe('Adrian Marquez');
        });

        it('should have no locker name when the user cannot unlock and the locker has no display name', () => {
            setLoggedUser('456');
            // canLock stays false (default)

            store.updateContent({
                locked: true,
                lockedBy: '123'
            } as unknown as DotCMSContentlet);

            expect(store.isLockedByAnotherUser()).toBe(true);
            expect(store.lockedByName()).toBe(null);
        });

        it('should not apply a lock when the content is not locked', () => {
            store.updateCanLock(true);
            store.updateContent({ locked: false });
            expect(store.isLockedByAnotherUser()).toBe(false);
        });

        // A translation copied from a locked source is not locked itself (isContentLocked).
        it('should not apply the lock while copying a locale from content locked by another user', () => {
            setLoggedUser('456');
            store.updateCanLock(true);
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });
            patchState(store, { editMode: 'translate' });

            expect(store.isLockedByAnotherUser()).toBe(false);
        });

        describe('isLockedByAnotherUser', () => {
            it('should be true when locked by a different user', () => {
                setLoggedUser('456');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.isLockedByAnotherUser()).toBe(true);
            });

            it('should be false when locked by the current user', () => {
                setLoggedUser('123');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });

            // Unknown owner: never treat the user's own lock as someone else's (that would open
            // the sidebar for it), so no logged user means no other user's lock applies.
            it('should be false while the logged user is not known', () => {
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });

            it('should react when the logged user arrives after the content', () => {
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });
                setLoggedUser('456');

                expect(store.isLockedByAnotherUser()).toBe(true);
                expect(store.lockedByName()).toBe('Anna García');
            });

            it('should be false when content is not locked', () => {
                setLoggedUser('456');
                store.updateContent({ locked: false });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });

            // The new translation is not locked itself, so the lock notice, the "Release Lock"
            // label and the sidebar opening all leave it alone (#38655).
            it('should be false while copying a locale from content another user locked', () => {
                setLoggedUser('456');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });
                patchState(store, { editMode: 'translate' });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });
        });

        describe('isReadOnly (R4, #38724)', () => {
            const ACTION = { id: 'publish', name: 'Publish' };

            /** A saved item the backend answered `canLock: false` and an empty action list for. */
            const readOnlyState = () => {
                // The onInit hook re-checks `_canlock` on every contentlet change.
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: false, locked: false } as DotContentletCanLock)
                );
                setLoggedUser('456');
                patchState(store, {
                    contentlet: { inode: 'inode-1', locked: false } as DotCMSContentlet,
                    editMode: 'edit',
                    hasWorkflowStep: true,
                    canLock: false,
                    actionsByScheme: {}
                });
            };

            it('should be true when the user cannot lock and has no workflow actions', () => {
                readOnlyState();

                expect(store.isReadOnly()).toBe(true);
            });

            it('should be false until the backend has answered the canLock check', () => {
                readOnlyState();
                patchState(store, { canLock: null });

                expect(store.isReadOnly()).toBe(false);
            });

            it('should be false when the user has workflow actions to run', () => {
                readOnlyState();
                patchState(store, { actionsByScheme: { scheme: [ACTION] } as any });

                expect(store.isReadOnly()).toBe(false);
            });

            it('should be true when the content is locked by another user', () => {
                // `_canlock` and the action list answer the same for a READ-only user and an
                // EDIT user blocked by someone else's lock: canLock false, no actions. Neither
                // can save, so both get the disabled form (#38724 review).
                readOnlyState();
                store.updateContent({
                    inode: 'inode-1',
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
                } as unknown as DotCMSContentlet);

                expect(store.isReadOnly()).toBe(true);
            });

            it('should be false for new content', () => {
                readOnlyState();
                patchState(store, { editMode: 'create' });

                expect(store.isReadOnly()).toBe(false);
            });
        });

        describe('isPermissionsSettled (no enabled-then-disabled flash, #38724 R4)', () => {
            it('should be false for an existing content until the backend answered _canlock', () => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: false, locked: false } as DotContentletCanLock)
                );
                patchState(store, {
                    contentlet: { inode: 'inode-1', identifier: 'id-1' } as DotCMSContentlet,
                    canLock: null
                });

                expect(store.isPermissionsSettled()).toBe(false);

                patchState(store, { canLock: false });

                expect(store.isPermissionsSettled()).toBe(true);
            });

            it('should be true for new content, which has no lock to check', () => {
                patchState(store, { contentlet: null, canLock: null });

                expect(store.isPermissionsSettled()).toBe(true);
            });
        });

        describe('isFormEditable', () => {
            /**
             * A saved item whose `_canlock` answer is `canLock` (null = not answered yet), with
             * workflow actions unless `hasActions` is false, and the content in `contentStatus`.
             */
            const setScenario = ({
                contentStatus = ComponentStatus.LOADED,
                canLock = true as boolean | null,
                hasActions = true
            } = {}) => {
                // The onInit hook re-checks `_canlock` on every contentlet change; never answers
                // here so the patched `canLock` is the one the computeds see.
                dotContentletService.canLock.mockReturnValue(new Subject<DotContentletCanLock>());
                patchState(store, {
                    contentlet: {
                        inode: 'inode-1',
                        identifier: 'id-1',
                        locked: false
                    } as DotCMSContentlet,
                    editMode: 'edit',
                    hasWorkflowStep: true,
                    contentStatus,
                    canLock,
                    actionsByScheme: hasActions
                        ? ({ scheme: [{ id: 'publish', name: 'Publish' }] } as any)
                        : {}
                });
            };

            it.each([
                ComponentStatus.LOADED,
                ComponentStatus.INIT,
                ComponentStatus.ERROR,
                ComponentStatus.IDLE
            ])('should be true when the user may edit and the content is %s', (state) => {
                setScenario({ contentStatus: state });

                expect(store.isFormEditable()).toBe(true);
            });

            it.each([ComponentStatus.LOADING, ComponentStatus.SAVING])(
                'should be false while the content is %s',
                (state) => {
                    setScenario({ contentStatus: state });

                    expect(store.isFormEditable()).toBe(false);
                }
            );

            it('should be false while the edit permission is pending', () => {
                setScenario({ canLock: null });

                expect(store.isPermissionsSettled()).toBe(false);
                expect(store.isFormEditable()).toBe(false);
            });

            it('should be false for a read-only user', () => {
                setScenario({ canLock: false, hasActions: false });

                expect(store.isReadOnly()).toBe(true);
                expect(store.isFormEditable()).toBe(false);
            });

            // #35754: toggling the lock must not disable and re-enable the whole form.
            it('should stay true while a lock or unlock request is in flight', () => {
                setScenario();
                patchState(store, { lockStatus: ComponentStatus.LOADING });

                expect(store.isLocking()).toBe(true);
                expect(store.isFormEditable()).toBe(true);
            });

            it('should come back after a failed save (SAVING -> LOADED)', () => {
                setScenario({ contentStatus: ComponentStatus.SAVING });
                expect(store.isFormEditable()).toBe(false);

                patchState(store, { contentStatus: ComponentStatus.LOADED });
                expect(store.isFormEditable()).toBe(true);
            });
        });

        describe('lockedByName', () => {
            it('should return the locker name when locked by another user', () => {
                setLoggedUser('456');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.lockedByName()).toBe('Anna García');
            });

            it('should return null when locked by the current user', () => {
                setLoggedUser('123');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.lockedByName()).toBeNull();
            });

            it('should return null while copying a locale from content another user locked', () => {
                setLoggedUser('456');
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });
                patchState(store, { editMode: 'translate' });

                expect(store.lockedByName()).toBeNull();
            });
        });
    });

    describe('methods', () => {
        describe('lockContent', () => {
            it('should lock content successfully', fakeAsync(() => {
                const mockContentlet = {
                    inode: '123',
                    locked: false
                } as DotCMSContentlet;

                const lockedContentlet = {
                    ...mockContentlet,
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
                };

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );

                store.updateContent(mockContentlet);
                dotContentletService.lockContent.mockReturnValue(of(lockedContentlet));

                store.lockContent();
                tick();

                expect(dotContentletService.lockContent).toHaveBeenCalledWith('123');
                expect(store.contentlet()).toEqual(lockedContentlet);
                expect(store.lockStatus()).toBe(ComponentStatus.LOADED);
                expect(store.isLocking()).toBe(false);
            }));

            // An opener listing this content (Content Drive) shows its lock, and a lock is not a
            // save, so it has to be told (#38379).
            it('should report the new lock to the host that opened the editor', fakeAsync(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );
                store.updateContent({ inode: '123', locked: false } as DotCMSContentlet);
                dotContentletService.lockContent.mockReturnValue(
                    of({ inode: '123', locked: true } as DotCMSContentlet)
                );

                store.lockContent();
                tick();

                expect(host.reportLockChanged).toHaveBeenCalledWith(
                    expect.objectContaining({ inode: '123', locked: true })
                );
            }));

            // The editor can move to another language while the request is pending; the answer is
            // still about the version it was asked for, so that is the one reported, and the
            // version now open keeps its own lock.
            it('should report the locked version, not the one open when it answers', fakeAsync(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: false } as DotContentletCanLock)
                );
                store.updateContent({ inode: '123', locked: false } as DotCMSContentlet);
                const pending = new Subject<DotCMSContentlet>();
                dotContentletService.lockContent.mockReturnValue(pending);

                store.lockContent();
                store.updateContent({ inode: '456', locked: false } as DotCMSContentlet);
                pending.next({ inode: '123', locked: true } as DotCMSContentlet);
                pending.complete();
                tick();

                expect(host.reportLockChanged).toHaveBeenCalledWith(
                    expect.objectContaining({ inode: '123', locked: true })
                );
                expect(store.contentlet()).toEqual(
                    expect.objectContaining({ inode: '456', locked: false })
                );
            }));

            it('should not report a lock that failed', fakeAsync(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: false } as DotContentletCanLock)
                );
                store.updateContent({ inode: '123', locked: false } as DotCMSContentlet);
                dotContentletService.lockContent.mockReturnValue(
                    throwError(() => new HttpErrorResponse({ status: 400 }))
                );

                store.lockContent();
                tick();

                expect(host.reportLockChanged).not.toHaveBeenCalled();
            }));

            it('should handle error when locking content', fakeAsync(() => {
                const mockContentlet = {
                    inode: '123',
                    locked: false
                } as DotCMSContentlet;

                const mockError = new HttpErrorResponse({
                    status: 400,
                    statusText: 'Bad Request'
                });

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: false } as DotContentletCanLock)
                );

                store.updateContent(mockContentlet);
                dotContentletService.lockContent.mockReturnValue(throwError(() => mockError));

                store.lockContent();
                tick();

                expect(dotHttpErrorManagerService.handle).toHaveBeenCalled();
                expect(store.lockStatus()).toBe(ComponentStatus.ERROR);
                expect(store.isLocking()).toBe(false);
            }));
        });

        describe('unlockContent', () => {
            it('should unlock content successfully', fakeAsync(() => {
                const mockContentlet = {
                    inode: '123',
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
                } as DotCMSContentlet;

                const unlockedContentlet = {
                    ...mockContentlet,
                    locked: false,
                    lockedBy: null
                };

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );

                store.updateContent(mockContentlet);
                dotContentletService.unlockContent.mockReturnValue(of(unlockedContentlet));

                store.unlockContent();
                tick();

                expect(dotContentletService.unlockContent).toHaveBeenCalledWith('123');
                expect(store.contentlet()).toEqual(unlockedContentlet);
                expect(store.lockStatus()).toBe(ComponentStatus.LOADED);
                expect(store.isLocking()).toBe(false);
            }));

            // The editor can move to another language while the request is pending; the answer is
            // still about the version it was asked for, so that is the one reported, and the
            // version now open keeps its own lock.
            it('should report the unlocked version, not the one open when it answers', fakeAsync(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );
                store.updateContent({ inode: '123', locked: true } as DotCMSContentlet);
                const pending = new Subject<DotCMSContentlet>();
                dotContentletService.unlockContent.mockReturnValue(pending);

                store.unlockContent();
                store.updateContent({ inode: '456', locked: true } as DotCMSContentlet);
                pending.next({ inode: '123', locked: false } as DotCMSContentlet);
                pending.complete();
                tick();

                expect(host.reportLockChanged).toHaveBeenCalledWith(
                    expect.objectContaining({ inode: '123', locked: false })
                );
                expect(store.contentlet()).toEqual(
                    expect.objectContaining({ inode: '456', locked: true })
                );
            }));

            it('should report the released lock to the host that opened the editor', fakeAsync(() => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );
                store.updateContent({ inode: '123', locked: true } as DotCMSContentlet);
                dotContentletService.unlockContent.mockReturnValue(
                    of({ inode: '123', locked: false } as DotCMSContentlet)
                );

                store.unlockContent();
                tick();

                expect(host.reportLockChanged).toHaveBeenCalledWith(
                    expect.objectContaining({ inode: '123', locked: false })
                );
            }));

            it('should handle error when unlocking content', fakeAsync(() => {
                const mockContentlet = {
                    inode: '123',
                    locked: true
                } as DotCMSContentlet;

                const mockError = new HttpErrorResponse({ status: 400, statusText: 'Bad Request' });

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );

                store.updateContent(mockContentlet);
                dotContentletService.unlockContent.mockReturnValue(throwError(() => mockError));

                store.unlockContent();
                tick();

                expect(dotHttpErrorManagerService.handle).toHaveBeenCalled();
                expect(store.lockStatus()).toBe(ComponentStatus.ERROR);
                expect(store.isLocking()).toBe(false);
            }));
        });

        describe('checkCanLock', () => {
            it('should update canLock state when content can be locked', fakeAsync(() => {
                const mockContentlet = { inode: '123' } as DotCMSContentlet;
                store.updateContent(mockContentlet);

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: false } as DotContentletCanLock)
                );

                store.checkCanLock();
                tick();

                expect(dotContentletService.canLock).toHaveBeenCalledWith('123');
                expect(store.canLock()).toBe(true);
            }));

            it('should update canLock state when content is already locked', fakeAsync(() => {
                const mockContentlet = { inode: '123' } as DotCMSContentlet;
                store.updateContent(mockContentlet);

                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: true, locked: true } as DotContentletCanLock)
                );

                store.checkCanLock();
                tick();

                expect(store.canLock()).toBe(true);
            }));

            it('should handle error when checking if content can be locked', fakeAsync(() => {
                const mockContentlet = { inode: '123' } as DotCMSContentlet;
                store.updateContent(mockContentlet);

                const mockError = new HttpErrorResponse({ status: 400, statusText: 'Bad Request' });
                dotContentletService.canLock.mockReturnValue(throwError(() => mockError));

                store.checkCanLock();
                tick();

                expect(dotHttpErrorManagerService.handle).toHaveBeenCalled();
                expect(store.canLock()).toBe(false);
            }));

            it('should ignore a reply that arrives after another contentlet replaced the one it asked about (#38724 review)', fakeAsync(() => {
                // Item A's slow `_canlock` must not settle item B's permission.
                const reply = new Subject<DotContentletCanLock>();
                dotContentletService.canLock.mockReturnValue(reply);
                patchState(store, { contentlet: { inode: 'inode-a' } as DotCMSContentlet });
                store.checkCanLock();

                patchState(store, {
                    contentlet: { inode: 'inode-b' } as DotCMSContentlet,
                    canLock: null
                });
                reply.next({ canLock: true, locked: false } as DotContentletCanLock);
                tick();

                expect(store.canLock()).toBeNull();
            }));

            it('should set canLock to false when no contentlet exists', fakeAsync(() => {
                store.updateContent(null);
                store.checkCanLock();
                tick();

                expect(dotContentletService.canLock).not.toHaveBeenCalled();
                expect(store.canLock()).toBe(false);
            }));
        });
    });

    describe('hooks', () => {
        it('should check if content can be locked when contentlet changes', fakeAsync(() => {
            const mockContentlet = { inode: '123' } as DotCMSContentlet;
            dotContentletService.canLock.mockReturnValue(
                of({ canLock: true, locked: false } as DotContentletCanLock)
            );

            // Trigger the effect by updating the contentlet
            store.updateContent(mockContentlet);

            spectator.flushEffects();

            expect(dotContentletService.canLock).toHaveBeenCalledWith('123');
            expect(store.canLock()).toBe(true);
        }));

        // The lock notice is in the sidebar, so a sidebar the author keeps closed opens for an
        // item someone else locked, once the release permission is known. The store does it
        // itself; no component has to relay it (#38655).
        describe('opening the sidebar for content another user locked', () => {
            const lockedByJohn = {
                inode: 'inode-1',
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            } as unknown as DotCMSContentlet;

            /** Content locked by John, seen by user 456, with the sidebar saved closed. */
            const openLockedContent = (state: ComponentStatus = ComponentStatus.LOADED) => {
                dotContentletService.canLock.mockReturnValue(
                    of({ canLock: false, locked: true } as DotContentletCanLock)
                );
                setLoggedUser('456');
                patchState(store, {
                    contentStatus: state,
                    uiState: { ...store.uiState(), isSidebarOpen: false }
                });
                store.updateContent(lockedByJohn);
            };

            it('opens it for this item once the release permission is known', () => {
                openLockedContent();
                spectator.flushEffects();

                expect(store.canLock()).toBe(false);
                expect(store.isSidebarOpen()).toBe(true);
                expect(store.uiState().isSidebarOpen).toBe(false);
            });

            it('waits for the release permission', () => {
                dotContentletService.canLock.mockReturnValue(new Subject<DotContentletCanLock>());
                setLoggedUser('456');
                patchState(store, {
                    contentStatus: ComponentStatus.LOADED,
                    uiState: { ...store.uiState(), isSidebarOpen: false }
                });
                store.updateContent(lockedByJohn);
                spectator.flushEffects();

                expect(store.canLock()).toBe(null);
                expect(store.isSidebarOpen()).toBe(false);
            });

            it('waits until the content has loaded', () => {
                openLockedContent(ComponentStatus.LOADING);
                spectator.flushEffects();

                expect(store.isSidebarOpen()).toBe(false);
            });

            it('leaves it closed while copying a locale', () => {
                patchState(store, { editMode: 'translate' });
                openLockedContent();
                spectator.flushEffects();

                expect(store.isSidebarOpen()).toBe(false);
            });
        });
    });
});
