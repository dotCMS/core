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
import { computed } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';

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

import { withLock } from './lock.feature';

import { EDIT_CONTENT_HOST } from '../../../services/host/edit-content-host.model';
import { attachContentPermissions } from '../../../utils/content-permissions.util';
import { initialRootState } from '../../edit-content.store';
import { withUI } from '../ui/ui.feature';

describe('LockFeature', () => {
    let spectator: SpectatorService<any>;
    let store: any;
    let dotContentletService: SpyObject<DotContentletService>;
    let dotHttpErrorManagerService: SpyObject<DotHttpErrorManagerService>;
    let dotMessageService: SpyObject<DotMessageService>;
    const host = { reportLockChanged: vi.fn() };

    const withTest = () =>
        signalStoreFeature(
            withState({
                ...initialRootState
            }),
            // The content feature's `isLoaded`, which the lock feature waits for.
            withComputed((store) => ({
                isLoaded: computed(() => store.state() === ComponentStatus.LOADED)
            })),
            withMethods((store) => ({
                updateContent: (contentlet: DotCMSContentlet) => {
                    patchState(store, { contentlet });
                },
                updateCurrentUser: (currentUser: DotCurrentUser) => {
                    patchState(store, { currentUser });
                },
                updateCanLock: (canLock: boolean) => {
                    patchState(store, { canLock });
                }
            }))
        );

    const createStore = createServiceFactory({
        service: signalStore(withTest(), withUI(), withLock()),
        mocks: [DotContentletService, DotHttpErrorManagerService, DotMessageService],
        providers: [{ provide: EDIT_CONTENT_HOST, useValue: host }]
    });

    beforeEach(() => {
        host.reportLockChanged.mockClear();
        spectator = createStore();
        store = spectator.service;
        dotContentletService = spectator.inject(DotContentletService);
        dotHttpErrorManagerService = spectator.inject(DotHttpErrorManagerService);
        dotMessageService = spectator.inject(DotMessageService);

        dotMessageService.get.mockImplementation((key, ...args) => {
            if (key === 'edit.content.locked.by.you') return 'You';
            if (key === 'edit.content.locked.by.user') return `Content is locked by ${args[0]}`;
            if (key === 'edit.content.locked.no.permission')
                return "You don't have permissions to unlock this content.";
            if (key === 'message.content.locked') return 'Content locked';

            return key;
        });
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

        it('should return no lock notice when locked by current user', () => {
            // Set current user
            store.updateCurrentUser({ userId: '123' });

            // Update with content locked by current user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            store.updateCanLock(true);

            expect(store.lockNoticeMessage()).toBe(null);
        });

        it('should name the locker in the lock notice when the user cannot release the lock', () => {
            // Set current user
            store.updateCurrentUser({ userId: '456' });

            // Update with content locked by another user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            // The no-permission explanation is the release button's tooltip now (#38655): the
            // notice names the locker only.
            expect(store.lockNoticeMessage()).toBe('Content is locked by John Doe');
        });

        it('should name the locker in the lock notice when locked by other user', () => {
            // Set current user
            store.updateCurrentUser({ userId: '456' });
            // When user has permission to unlock
            store.updateCanLock(true);

            // Update with content locked by another user
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });

            expect(store.lockNoticeMessage()).toBe('Content is locked by John Doe');
        });

        it('should say the content is locked when firstName and lastName are both missing', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: null, lastName: null }
            });

            // No display name: "Content locked", never a misleading "Content locked by .".
            expect(store.lockNoticeMessage()).toBe('Content locked');
        });

        it('should handle missing lastName gracefully', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: null }
            });

            expect(store.lockNoticeMessage()).toBe('Content is locked by John');
        });

        it('should handle missing firstName gracefully', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: null, lastName: 'Doe' }
            });

            expect(store.lockNoticeMessage()).toBe('Content is locked by Doe');
        });

        it('should use lockedByName when lockedBy is a string (Page content type)', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.lockNoticeMessage()).toBe('Content is locked by Adrian Marquez');
        });

        it('should return null when lockedBy is a string matching the current user (Page locked by self)', () => {
            store.updateCurrentUser({ userId: '123' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.lockNoticeMessage()).toBe(null);
        });

        it('should say the content is locked when lockedBy is a string and lockedByName is missing', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123'
            } as unknown as DotCMSContentlet);

            // PageViewStrategy.getLockedByUserName can return null on DotSecurityException —
            // without a name, say "Content locked" instead of rendering "Content locked by .".
            expect(store.lockNoticeMessage()).toBe('Content locked');
        });

        it('should say the content is locked when lockedBy is a string and lockedByName is blank/whitespace', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: '   '
            } as unknown as DotCMSContentlet);

            expect(store.lockNoticeMessage()).toBe('Content locked');
        });

        it('should name the locker when lockedBy is a string and user cannot unlock', () => {
            store.updateCurrentUser({ userId: '456' });
            // canLock stays false (default)

            store.updateContent({
                locked: true,
                lockedBy: '123',
                lockedByName: 'Adrian Marquez'
            } as unknown as DotCMSContentlet);

            expect(store.lockNoticeMessage()).toBe('Content is locked by Adrian Marquez');
        });

        it('should say the content is locked when the user cannot unlock and the locker has no display name', () => {
            store.updateCurrentUser({ userId: '456' });
            // canLock stays false (default)

            store.updateContent({
                locked: true,
                lockedBy: '123'
            } as unknown as DotCMSContentlet);

            expect(store.lockNoticeMessage()).toBe('Content locked');
        });

        it('should return empty message when content is not locked', () => {
            store.updateCanLock(true);
            store.updateContent({ locked: false });
            expect(store.lockNoticeMessage()).toBe(null);
        });

        // A translation copied from a locked source is not locked itself (isContentLocked).
        it('should return no notice while copying a locale from content locked by another user', () => {
            store.updateCurrentUser({ userId: '456' });
            store.updateCanLock(true);
            store.updateContent({
                locked: true,
                lockedBy: { userId: '123', firstName: 'John', lastName: 'Doe' }
            });
            patchState(store, { initialContentletState: 'copy' });

            expect(store.lockNoticeMessage()).toBe(null);
        });

        describe('isLockedByAnotherUser', () => {
            it('should be true when locked by a different user', () => {
                store.updateCurrentUser({ userId: '456' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.isLockedByAnotherUser()).toBe(true);
            });

            it('should be false when locked by the current user', () => {
                store.updateCurrentUser({ userId: '123' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });

            it('should be false when content is not locked', () => {
                store.updateCurrentUser({ userId: '456' });
                store.updateContent({ locked: false });

                expect(store.isLockedByAnotherUser()).toBe(false);
            });

            // The new translation is not locked itself, so the lock notice, the "Release Lock"
            // label and the sidebar opening all leave it alone (#38655).
            it('should be false while copying a locale from content another user locked', () => {
                store.updateCurrentUser({ userId: '456' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });
                patchState(store, { initialContentletState: 'copy' });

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
                store.updateCurrentUser({ userId: '456' });
                patchState(store, {
                    contentlet: { inode: 'inode-1', locked: false } as DotCMSContentlet,
                    initialContentletState: 'existing',
                    canLock: false,
                    currentContentActions: {}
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
                patchState(store, { currentContentActions: { scheme: [ACTION] } as any });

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
                patchState(store, { initialContentletState: 'new' });

                expect(store.isReadOnly()).toBe(false);
            });

            describe("with the user's permissions on the content (#39178)", () => {
                /**
                 * Content the user may lock and has actions for, which is what edit on the
                 * content type alone gives, with the given permissions on the content itself.
                 */
                const lockableState = (permissions: string[], extra: object = {}) => {
                    dotContentletService.canLock.mockReturnValue(
                        of({ canLock: true, locked: false } as DotContentletCanLock)
                    );
                    patchState(store, {
                        contentlet: attachContentPermissions(
                            { inode: 'inode-1', locked: false } as DotCMSContentlet,
                            permissions
                        ),
                        initialContentletState: 'existing',
                        canLock: true,
                        currentContentActions: { scheme: [ACTION] } as any,
                        ...extra
                    });
                };

                it('should be true without WRITE, even if the user can lock and has actions', () => {
                    lockableState(['READ']);

                    expect(store.isReadOnly()).toBe(true);
                });

                it('should be false with WRITE', () => {
                    lockableState(['READ', 'WRITE']);

                    expect(store.isReadOnly()).toBe(false);
                });

                it("should still be true with WRITE when someone else's lock blocks the user", () => {
                    lockableState(['READ', 'WRITE'], { canLock: false, currentContentActions: {} });

                    expect(store.isReadOnly()).toBe(true);
                });

                it('should be false for new content', () => {
                    lockableState(['READ'], { initialContentletState: 'new' });

                    expect(store.isReadOnly()).toBe(false);
                });

                it('should stay true after the content is locked', () => {
                    lockableState(['READ']);
                    dotContentletService.lockContent.mockReturnValue(
                        of({ inode: 'inode-1', locked: true } as DotCMSContentlet)
                    );

                    store.lockContent();

                    expect(store.contentlet().locked).toBe(true);
                    expect(store.isReadOnly()).toBe(true);
                });

                it('should stay true on an older version, which is loaded without permissions', () => {
                    lockableState(['READ']);
                    patchState(store, {
                        originalContentlet: store.contentlet(),
                        contentlet: { inode: 'inode-0' } as DotCMSContentlet
                    });

                    expect(store.isReadOnly()).toBe(true);
                });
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

        describe('lockedByName', () => {
            it('should return the locker name when locked by another user', () => {
                store.updateCurrentUser({ userId: '456' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.lockedByName()).toBe('Anna García');
            });

            it('should return null when locked by the current user', () => {
                store.updateCurrentUser({ userId: '123' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });

                expect(store.lockedByName()).toBeNull();
            });

            it('should return null while copying a locale from content another user locked', () => {
                store.updateCurrentUser({ userId: '456' });
                store.updateContent({
                    locked: true,
                    lockedBy: { userId: '123', firstName: 'Anna', lastName: 'García' }
                });
                patchState(store, { initialContentletState: 'copy' });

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
                store.updateCurrentUser({ userId: '456' });
                patchState(store, {
                    state,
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
                store.updateCurrentUser({ userId: '456' });
                patchState(store, {
                    state: ComponentStatus.LOADED,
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
                patchState(store, { initialContentletState: 'copy' });
                openLockedContent();
                spectator.flushEffects();

                expect(store.isSidebarOpen()).toBe(false);
            });
        });
    });
});
