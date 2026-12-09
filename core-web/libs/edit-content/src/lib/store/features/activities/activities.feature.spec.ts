/* eslint-disable @typescript-eslint/no-explicit-any */
import { patchState, signalStore, withComputed, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService, SpyObject } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { computed } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';

import { MessageService } from 'primeng/api';

import { delay } from 'rxjs/operators';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { HttpCode } from '@dotcms/dotcms-js';
import { ComponentStatus, DotCMSContentlet } from '@dotcms/dotcms-models';

import { withActivities } from './activities.feature';

import { Activity } from '../../../models/dot-edit-content.model';
import { DotEditContentService } from '../../../services/dot-edit-content.service';
import { initialRootState } from '../../edit-content.store';

describe('Activities Feature Store', () => {
    let spectator: SpectatorService<any>;
    let store: any;
    let errorManager: SpyObject<DotHttpErrorManagerService>;
    let dotEditContentService: SpyObject<DotEditContentService>;
    let messageService: SpyObject<MessageService>;
    let dotMessageService: SpyObject<DotMessageService>;

    const mockActivities: Activity[] = [
        {
            commentDescription: 'Test comment 1',
            createdDate: Date.now(),
            email: 'test@test.com',
            postedBy: 'Test User',
            roleId: '1',
            taskId: '1',
            type: 'comment'
        }
    ];

    const mockIdentifier = {
        id: '123',
        lang: 1
    };

    const createStore = createServiceFactory({
        service: signalStore(
            withState(initialRootState),
            // withUI's `isSidebarOpen`, which the feature reads: the item's override, else the saved one.
            withComputed(({ sidebarOpenOverride, uiState }) => ({
                isSidebarOpen: computed(() => sidebarOpenOverride() ?? uiState().isSidebarOpen)
            })),
            withActivities()
        ),
        mocks: [
            DotEditContentService,
            DotHttpErrorManagerService,
            MessageService,
            DotMessageService
        ]
    });

    beforeEach(() => {
        spectator = createStore();
        store = spectator.service;
        errorManager = spectator.inject(DotHttpErrorManagerService);
        dotEditContentService = spectator.inject(DotEditContentService);
        messageService = spectator.inject(MessageService);
        dotMessageService = spectator.inject(DotMessageService);
    });

    describe('loadActivities', () => {
        it('should set loading state when starting to load activities', fakeAsync(() => {
            // Arrange
            dotEditContentService.getActivities.mockReturnValue(
                of(mockActivities).pipe(delay(100))
            );

            // Act
            store.loadActivities(mockIdentifier);

            // Assert - Check loading state before tick
            expect(store.activitiesStatus()).toEqual({
                status: ComponentStatus.LOADING,
                error: null
            });

            // Complete the async operation
            tick(100);

            // Verify final state
            expect(store.activitiesStatus()).toEqual({
                status: ComponentStatus.LOADED,
                error: null
            });
        }));

        it('should update state with activities when load is successful', fakeAsync(() => {
            // Arrange
            dotEditContentService.getActivities.mockReturnValue(
                of(mockActivities).pipe(delay(100))
            );

            // Act
            store.loadActivities(mockIdentifier);
            tick(100);

            // Assert
            expect(store.activities()).toEqual(mockActivities);
            expect(store.activitiesStatus()).toEqual({
                status: ComponentStatus.LOADED,
                error: null
            });
        }));

        it('should call getActivities with correct identifier', fakeAsync(() => {
            // Arrange
            dotEditContentService.getActivities.mockReturnValue(
                of(mockActivities).pipe(delay(100))
            );

            // Act
            store.loadActivities(mockIdentifier);
            tick(100);

            // Assert
            expect(dotEditContentService.getActivities).toHaveBeenCalledWith(mockIdentifier);
        }));
    });

    describe('loadActivities error handling', () => {
        it('should handle error when loading activities fails', fakeAsync(() => {
            const handleErrorSpy = vi.spyOn(errorManager, 'handle');
            // Arrange
            const httpError = new HttpErrorResponse({
                status: HttpCode.SERVER_ERROR,
                statusText: 'Server Error',
                error: {
                    message: 'Backend error message'
                }
            });
            dotEditContentService.getActivities.mockReturnValue(throwError(() => httpError));

            // Act
            store.loadActivities(mockIdentifier);
            tick();

            // Assert
            expect(handleErrorSpy).toHaveBeenCalledTimes(1);
        }));
    });

    describe('addComment', () => {
        const mockComment = 'Test comment';
        const mockNewActivity: Activity = {
            commentDescription: mockComment,
            createdDate: Date.now(),
            email: 'test@test.com',
            postedBy: 'Test User',
            roleId: '1',
            taskId: '1',
            type: 'comment'
        };

        beforeEach(() => {
            dotMessageService.get.mockImplementation((key) => key);
        });

        it('should set saving state when starting to add comment', fakeAsync(() => {
            // Arrange
            dotEditContentService.createActivity.mockReturnValue(
                of(mockNewActivity).pipe(delay(100))
            );

            // Act
            store.addComment({ identifier: mockIdentifier, comment: mockComment });

            // Assert - Check saving state before tick
            expect(store.activitiesStatus()).toEqual({
                status: ComponentStatus.SAVING,
                error: null
            });

            tick(100);
        }));

        it('should update state and show success message when comment is added successfully', fakeAsync(() => {
            // Arrange
            dotEditContentService.createActivity.mockReturnValue(
                of(mockNewActivity).pipe(delay(100))
            );

            // Act
            store.addComment({ identifier: mockIdentifier, comment: mockComment });
            tick(100);

            // Assert
            expect(messageService.clear).toHaveBeenCalled();
            expect(messageService.add).toHaveBeenCalledWith({
                severity: 'success',
                summary: 'edit.content.sidebar.activities.comment.success.title',
                detail: 'edit.content.sidebar.activities.comment.success.message'
            });

            const activities = store.activities();
            expect(activities.some((activity) => activity.commentDescription === mockComment)).toBe(
                true
            );
            expect(store.activitiesStatus()).toEqual({
                status: ComponentStatus.IDLE,
                error: null
            });
        }));

        it('should call createActivity with correct parameters', fakeAsync(() => {
            // Arrange
            dotEditContentService.createActivity.mockReturnValue(
                of(mockNewActivity).pipe(delay(100))
            );

            // Act
            store.addComment({ identifier: mockIdentifier, comment: mockComment });
            tick(100);

            // Assert
            expect(dotEditContentService.createActivity).toHaveBeenCalledWith(
                mockIdentifier,
                mockComment
            );
        }));

        it('should handle error when adding comment fails', fakeAsync(() => {
            // Arrange
            const handleErrorSpy = vi.spyOn(errorManager, 'handle');
            const httpError = new HttpErrorResponse({
                status: HttpCode.SERVER_ERROR,
                statusText: 'Server Error',
                error: {
                    message: 'Backend error message'
                }
            });
            dotEditContentService.createActivity.mockReturnValue(throwError(() => httpError));

            // Act
            store.addComment({ identifier: mockIdentifier, comment: mockComment });
            tick();

            // Assert
            expect(handleErrorSpy).toHaveBeenCalledTimes(1);
        }));

        it('should append new activity to existing activities', fakeAsync(() => {
            // Arrange
            // First load existing activities
            dotEditContentService.getActivities.mockReturnValue(of(mockActivities));
            store.loadActivities(mockIdentifier);
            tick();

            // Setup for adding new comment
            dotEditContentService.createActivity.mockReturnValue(
                of(mockNewActivity).pipe(delay(100))
            );

            // Act
            store.addComment({ identifier: mockIdentifier, comment: mockComment });
            tick(100);

            // Assert
            expect(store.activities()).toEqual([...mockActivities, mockNewActivity]);
        }));
    });

    describe('Automatic Activities Loading Effect', () => {
        const mockContentlet = {
            identifier: 'test-identifier',
            inode: 'test-inode',
            languageId: 1
        } as DotCMSContentlet;

        beforeEach(() => {
            dotEditContentService.getActivities.mockReturnValue(of(mockActivities));
        });

        it('should automatically load activities when the contentlet is set', fakeAsync(() => {
            patchState(store, { contentlet: mockContentlet });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).toHaveBeenCalledWith('test-identifier');
            expect(store.activities()).toEqual(mockActivities);
        }));

        it('should automatically reload activities when a save mints a new inode under the same identifier', fakeAsync(() => {
            patchState(store, { contentlet: mockContentlet });
            spectator.flushEffects();
            tick();
            dotEditContentService.getActivities.mockClear();

            patchState(store, { contentlet: { ...mockContentlet, inode: 'new-inode-after-save' } });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).toHaveBeenCalledWith('test-identifier');
        }));

        it('should not load activities when the sidebar is closed', fakeAsync(() => {
            patchState(store, {
                contentlet: mockContentlet,
                uiState: { ...store.uiState(), isSidebarOpen: false }
            });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).not.toHaveBeenCalled();
        }));

        // Content locked by someone else opens the sidebar for that item without saving it (#38655).
        it('should load activities when the sidebar is open only for this item', fakeAsync(() => {
            patchState(store, {
                contentlet: mockContentlet,
                uiState: { ...store.uiState(), isSidebarOpen: false },
                sidebarOpenOverride: true
            });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).toHaveBeenCalledWith('test-identifier');
        }));

        it('should not load activities when there is no contentlet identifier', fakeAsync(() => {
            patchState(store, { contentlet: null });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).not.toHaveBeenCalled();
        }));

        it('should not reload activities on unrelated uiState changes', fakeAsync(() => {
            patchState(store, { contentlet: mockContentlet });
            spectator.flushEffects();
            tick();
            dotEditContentService.getActivities.mockClear();

            // Every uiState writer replaces the slice wholesale, so the effect must
            // depend on the isSidebarOpen leaf rather than the object.
            patchState(store, {
                uiState: { ...store.uiState(), activeSidebarTab: 2, view: 'form' }
            });
            spectator.flushEffects();
            tick();

            expect(dotEditContentService.getActivities).not.toHaveBeenCalled();
        }));
    });
});
