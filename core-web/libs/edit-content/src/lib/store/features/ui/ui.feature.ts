import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods
} from '@ngrx/signals';

import { computed, effect, untracked } from '@angular/core';

import { getStoredUIState, saveStoreUIState } from '../../../utils/functions.util';
import { EditContentState } from '../../edit-content.store';

/**
 * Whether the sidebar is open for the current item: the override set for that item when there is
 * one, otherwise the user's saved preference (#38655).
 *
 * @param override The per-item override, or `null` when there is none.
 * @param saved The saved preference (`uiState.isSidebarOpen`).
 * @returns True when the sidebar is open.
 */
export function resolveSidebarOpen(override: boolean | null, saved: boolean): boolean {
    return override ?? saved;
}

/**
 * Feature that manages UI-related state for the content editor
 * This includes tab management and potentially other UI-specific state
 */
export function withUI() {
    return signalStoreFeature(
        { state: type<EditContentState>() },

        withComputed((store) => ({
            /**
             * Computed property that returns the currently active tab index.
             * Returns 0 if the initial content state is 'new'.
             */
            activeTab: computed(() => {
                const initialState = store.initialContentletState();
                const uiState = store.uiState();

                return initialState === 'new' ? 0 : uiState.activeTab;
            }),
            /**
             * Whether the sidebar is open for the current item: a temporary override for this
             * item when set (see {@link openSidebarTemporarily}), otherwise the saved preference.
             */
            isSidebarOpen: computed(() =>
                resolveSidebarOpen(store.sidebarOpenOverride(), store.uiState().isSidebarOpen)
            ),
            /**
             * Computed property that returns the active sidebar tab
             */
            activeSidebarTab: computed(() => {
                const initialState = store.initialContentletState();
                const uiState = store.uiState();

                return initialState === 'new' ? 0 : uiState.activeSidebarTab;
            }),

            /**
             * Computed property that returns the beta message visibility state
             */
            isBetaMessageVisible: computed(() => store.uiState().isBetaMessageVisible),
            localeSelectorTab: computed(() => store.uiState().localeSelectorTab ?? 'all')
        })),
        withMethods((store) => ({
            /**
             * Sets the active tab index in the store and persists it to localStorage
             * @param index - The index of the tab to set as active
             */
            setActiveTab(index: number): void {
                const newState = {
                    ...store.uiState(),
                    activeTab: index
                };
                patchState(store, { uiState: newState });
            },

            /**
             * Toggles the sidebar visibility. While the sidebar is open or closed only for this
             * item (an override), the toggle flips the override and saves nothing, so the user's
             * saved preference is untouched; otherwise it is saved to localStorage as before.
             */
            toggleSidebar(): void {
                if (store.sidebarOpenOverride() !== null) {
                    patchState(store, { sidebarOpenOverride: !store.sidebarOpenOverride() });

                    return;
                }

                const newState = {
                    ...store.uiState(),
                    isSidebarOpen: !store.uiState().isSidebarOpen
                };
                patchState(store, { uiState: newState });
            },

            /**
             * Toggles the beta message visibility and persists it to localStorage
             */
            toggleBetaMessage(): void {
                const newState = {
                    ...store.uiState(),
                    isBetaMessageVisible: !store.uiState().isBetaMessageVisible
                };
                patchState(store, { uiState: newState });
            },

            /**
             * Sets the active sidebar tab and persists it to localStorage
             * @param tab - The tab to set as active
             */
            setActiveSidebarTab(tab: number): void {
                const newState = {
                    ...store.uiState(),
                    activeSidebarTab: tab
                };
                patchState(store, { uiState: newState });
            },

            /**
             * Opens the sidebar for the current item only, without saving it: content locked by
             * someone else shows its lock notice there (#38655). Does nothing when the user keeps
             * the sidebar open, or once this item already has an override, so a sidebar the user
             * closed stays closed. The active sidebar tab is left as saved.
             */
            openSidebarTemporarily(): void {
                if (store.sidebarOpenOverride() !== null || store.uiState().isSidebarOpen) {
                    return;
                }

                patchState(store, { sidebarOpenOverride: true });
            },

            /**
             * Sets the locale selector's tab and persists it to localStorage.
             *
             * @param tab The tab to show.
             */
            setLocaleSelectorTab(tab: 'all' | 'translated' | 'pending'): void {
                patchState(store, {
                    uiState: { ...store.uiState(), localeSelectorTab: tab }
                });
            }
        })),
        withHooks({
            onInit(store) {
                const storedState = getStoredUIState();
                patchState(store, { uiState: storedState });

                effect(() => {
                    const uiState = store.uiState();
                    untracked(() => {
                        saveStoreUIState(uiState);
                    });
                });
            }
        })
    );
}
