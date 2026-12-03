/* eslint-disable @typescript-eslint/no-explicit-any */
import { patchState, signalStore, signalStoreFeature, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { fakeAsync } from '@angular/core/testing';

import { withUI } from './ui.feature';

import { DotContentletState } from '../../../models/dot-edit-content.model';
import { getStoredUIState, saveStoreUIState } from '../../../utils/functions.util';
import { initialRootState } from '../../edit-content.store';

// Only the storage helpers are stubbed; `resolveSidebarOpen` stays real.
vi.mock('../../../utils/functions.util', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../utils/functions.util')>()),
    getStoredUIState: vi.fn(() => ({
        activeTab: 0,
        isSidebarOpen: true,
        activeSidebarTab: 0,
        localeSelectorTab: 'all'
    })),
    saveStoreUIState: vi.fn()
}));

describe('UIFeature', () => {
    let spectator: SpectatorService<any>;
    let store: any;

    const withTest = () =>
        signalStoreFeature(
            withState({
                ...initialRootState,
                initialContentletState: 'edit' as DotContentletState
            })
        );

    const createStore = createServiceFactory({
        service: signalStore(withTest(), withUI())
    });

    beforeEach(() => {
        vi.clearAllMocks();
        spectator = createStore();
        store = spectator.service;
    });

    describe('Store Initialization', () => {
        it('should load initial state from localStorage', () => {
            expect(getStoredUIState).toHaveBeenCalled();
            expect(store.uiState()).toEqual({
                activeTab: 0,
                isSidebarOpen: true,
                activeSidebarTab: 0,
                localeSelectorTab: 'all'
            });
        });

        it('should save state changes to localStorage via effect', fakeAsync(() => {
            // Initial save from initialization
            spectator.flushEffects();
            expect(saveStoreUIState).toHaveBeenCalledWith(store.uiState());

            // Clear mock to test next state change
            vi.clearAllMocks();

            // Make a state change
            store.setActiveTab(2);
            spectator.flushEffects();

            // Verify effect triggered save
            expect(saveStoreUIState).toHaveBeenCalledWith({
                ...store.uiState(),
                activeTab: 2
            });
        }));
    });

    describe('Computed Properties', () => {
        it('should compute activeTab based on initialContentletState', () => {
            expect(store.activeTab()).toBe(0);

            store.setActiveTab(2);
            expect(store.activeTab()).toBe(2);
        });

        it('should compute isSidebarOpen', () => {
            expect(store.isSidebarOpen()).toBe(true);
        });

        it('should compute activeSidebarTab', () => {
            expect(store.activeSidebarTab()).toBe(0);
        });

        it('should compute localeSelectorTab from uiState', () => {
            expect(store.localeSelectorTab()).toBe('all');
        });
    });

    // Content locked by someone else opens a collapsed sidebar for that item only: a temporary
    // override that never reaches the saved preference (#38655).
    describe('temporary sidebar open', () => {
        const saveClosed = () =>
            patchState(store, { uiState: { ...store.uiState(), isSidebarOpen: false } });

        it('starts with no override', () => {
            expect(store.sidebarOpenOverride()).toBe(null);
        });

        it('opens a sidebar the user keeps closed, without saving it', fakeAsync(() => {
            saveClosed();
            spectator.flushEffects();
            vi.clearAllMocks();

            store.openSidebarTemporarily();
            spectator.flushEffects();

            expect(store.sidebarOpenOverride()).toBe(true);
            expect(store.isSidebarOpen()).toBe(true);
            expect(store.uiState().isSidebarOpen).toBe(false);
            expect(saveStoreUIState).not.toHaveBeenCalled();
        }));

        it('does nothing when the saved sidebar is already open', () => {
            store.openSidebarTemporarily();

            expect(store.sidebarOpenOverride()).toBe(null);
            expect(store.isSidebarOpen()).toBe(true);
        });

        it('does nothing when an override is already set', () => {
            saveClosed();
            patchState(store, { sidebarOpenOverride: false });

            store.openSidebarTemporarily();

            expect(store.sidebarOpenOverride()).toBe(false);
            expect(store.isSidebarOpen()).toBe(false);
        });

        it('closes the temporarily opened sidebar without saving, and it stays closed', fakeAsync(() => {
            saveClosed();
            store.openSidebarTemporarily();
            spectator.flushEffects();
            vi.clearAllMocks();

            store.toggleSidebar();
            spectator.flushEffects();

            expect(store.isSidebarOpen()).toBe(false);
            expect(store.sidebarOpenOverride()).toBe(false);
            expect(store.uiState().isSidebarOpen).toBe(false);
            expect(saveStoreUIState).not.toHaveBeenCalled();

            store.openSidebarTemporarily();
            expect(store.isSidebarOpen()).toBe(false);
        }));

        it('still saves a toggle when there is no override', fakeAsync(() => {
            spectator.flushEffects();
            vi.clearAllMocks();

            store.toggleSidebar();
            spectator.flushEffects();

            expect(store.uiState().isSidebarOpen).toBe(false);
            expect(saveStoreUIState).toHaveBeenCalledWith(
                expect.objectContaining({ isSidebarOpen: false })
            );
            expect(saveStoreUIState).not.toHaveBeenCalledWith(
                expect.objectContaining({ sidebarOpenOverride: expect.anything() })
            );
        }));

        it('does not change the saved sidebar tab', () => {
            store.setActiveSidebarTab(2);
            saveClosed();

            store.openSidebarTemporarily();

            expect(store.activeSidebarTab()).toBe(2);
        });
    });

    describe('Methods', () => {
        describe('setActiveTab', () => {
            it('should update active tab in state', () => {
                store.setActiveTab(2);
                expect(store.activeTab()).toBe(2);
            });
        });

        describe('toggleSidebar', () => {
            it('should toggle sidebar visibility in state', () => {
                const initialState = store.isSidebarOpen();
                store.toggleSidebar();
                expect(store.isSidebarOpen()).toBe(!initialState);
            });

            it('should toggle back to original state when called twice', () => {
                const initialState = store.isSidebarOpen();
                store.toggleSidebar();
                store.toggleSidebar();
                expect(store.isSidebarOpen()).toBe(initialState);
            });
        });

        describe('setActiveSidebarTab', () => {
            it('should update active sidebar tab in state', () => {
                store.setActiveSidebarTab(1);
                expect(store.activeSidebarTab()).toBe(1);
            });
        });

        describe('setLocaleSelectorTab', () => {
            it('should update locale selector tab to translated', () => {
                store.setLocaleSelectorTab('translated');
                expect(store.localeSelectorTab()).toBe('translated');
            });

            it('should update locale selector tab to pending', () => {
                store.setLocaleSelectorTab('pending');
                expect(store.localeSelectorTab()).toBe('pending');
            });

            it('should update locale selector tab back to all', () => {
                store.setLocaleSelectorTab('translated');
                store.setLocaleSelectorTab('all');
                expect(store.localeSelectorTab()).toBe('all');
            });
        });
    });
});
