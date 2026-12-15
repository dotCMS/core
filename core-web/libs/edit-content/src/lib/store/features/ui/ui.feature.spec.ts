/* eslint-disable @typescript-eslint/no-explicit-any */
import { patchState, signalStore, signalStoreFeature, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { fakeAsync } from '@angular/core/testing';

import {
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeLayoutRow
} from '@dotcms/dotcms-models';

import { withUI } from './ui.feature';

import { DotContentletState } from '../../../models/dot-edit-content.model';
import { getStoredUIState, saveStoreUIState } from '../../../utils/functions.util';
import { CONTENT_TYPE_MOCK, TAB_DIVIDER_MOCK, TAB_SINGLE_ROW_MOCK } from '../../../utils/mocks';
import { initialRootState } from '../../edit-content.store';

// Only the storage helpers are stubbed; `resolveSidebarOpen` stays real.
vi.mock('../../../utils/functions.util', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../utils/functions.util')>()),
    getStoredUIState: vi.fn(() => ({
        lastTab: null,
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
                lastTab: null,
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
            store.toggleBetaMessage();
            spectator.flushEffects();

            // Verify effect triggered save
            expect(saveStoreUIState).toHaveBeenCalledWith(store.uiState());
        }));
    });

    describe('Computed Properties', () => {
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
        // #38858 defect 6: the shown tab lives in the store only; the tab remembered for
        // reopening is tied to the contentlet's identifier and saved in sessionStorage.
        describe('setActiveTab', () => {
            const tabDivider = (name: string): DotCMSContentTypeLayoutRow => ({
                ...TAB_DIVIDER_MOCK,
                divider: { ...TAB_DIVIDER_MOCK.divider, id: `tab-${name}`, name }
            });
            // Tabs: Content (0), SEO (1), Advanced (2).
            const THREE_TABS_TYPE: DotCMSContentType = {
                ...CONTENT_TYPE_MOCK,
                layout: [TAB_SINGLE_ROW_MOCK, tabDivider('SEO'), tabDivider('Advanced')]
            };

            beforeEach(() => {
                patchState(store, { contentType: THREE_TABS_TYPE });
            });

            it('should show the tab and remember it for the saved contentlet', () => {
                patchState(store, {
                    contentlet: { inode: 'inode-1', identifier: 'first-blog' } as DotCMSContentlet
                });

                store.setActiveTab(2);

                expect(store.activeTab()).toBe(2);
                expect(store.uiState().lastTab).toEqual({
                    identifier: 'first-blog',
                    title: 'Advanced',
                    index: 2
                });
            });

            it('should move the tabs of new content without remembering a tab', () => {
                patchState(store, {
                    initialContentletState: 'new' as DotContentletState,
                    contentlet: null
                });

                store.setActiveTab(1);

                expect(store.activeTab()).toBe(1);
                expect(store.uiState().lastTab).toBe(null);
            });

            it('should never save the shown tab itself to sessionStorage', fakeAsync(() => {
                patchState(store, {
                    contentlet: { inode: 'inode-1', identifier: 'first-blog' } as DotCMSContentlet
                });
                spectator.flushEffects();
                vi.clearAllMocks();

                store.setActiveTab(1);
                spectator.flushEffects();

                expect(saveStoreUIState).toHaveBeenCalledWith(
                    expect.not.objectContaining({ activeTab: expect.anything() })
                );
            }));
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
