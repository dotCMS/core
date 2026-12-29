import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods
} from '@ngrx/signals';

import { computed, effect, untracked } from '@angular/core';

import { rememberTab } from './remembered-tab';

import { isSectionHidden } from '../../../utils/content-type-overrides.util';
import {
    getStoredUIState,
    resolveSidebarOpen,
    saveStoreUIState,
    transformFormDataFn
} from '../../../utils/functions.util';
import { EditContentState } from '../../edit-content.store';

/** Index of the sidebar's Comments tab. */
const COMMENTS_TAB = 2;

/**
 * Feature that manages UI-related state for the content editor: the form's tabs, the sidebar,
 * and the preferences saved in sessionStorage (`uiState`).
 */
export function withUI() {
    return signalStoreFeature(
        { state: type<EditContentState>() },

        withComputed((store) => ({
            /**
             * The tabs of the current content type, built from its layout. The shown tab,
             * `activeTab`, is an index into them.
             */
            tabs: computed(() => transformFormDataFn(store.contentType())),
            /**
             * Whether the sidebar is open for the current item: a temporary override for this
             * item when set (see {@link openSidebarTemporarily}), otherwise the saved preference.
             */
            isSidebarOpen: computed(() =>
                resolveSidebarOpen(store.sidebarOpenOverride(), store.uiState().isSidebarOpen)
            ),
            /**
             * Computed property that returns the active sidebar tab. The first one (Actions) for
             * new content, and when the remembered one is Comments but the content type hides it;
             * the saved preference stays as it is.
             */
            activeSidebarTab: computed(() => {
                const initialState = store.initialContentletState();
                const { activeSidebarTab } = store.uiState();
                const isHidden =
                    activeSidebarTab === COMMENTS_TAB &&
                    isSectionHidden(store.contentType(), 'comments');

                return initialState === 'new' || isHidden ? 0 : activeSidebarTab;
            }),

            /**
             * Computed property that returns the beta message visibility state
             */
            isBetaMessageVisible: computed(() => store.uiState().isBetaMessageVisible),
            localeSelectorTab: computed(() => store.uiState().localeSelectorTab ?? 'all')
        })),
        withMethods((store) => ({
            /**
             * Shows a tab. For a saved contentlet (one with an identifier) the tab is also
             * remembered in sessionStorage, so reopening that contentlet opens on it (#38858).
             * New content has nothing to tie the tab to, so it only moves the tabs.
             *
             * @param index - The index of the tab to show.
             */
            setActiveTab(index: number): void {
                const identifier = store.contentlet()?.identifier;
                const lastTab = identifier ? rememberTab(store.tabs(), identifier, index) : null;

                patchState(store, {
                    activeTab: index,
                    ...(lastTab ? { uiState: { ...store.uiState(), lastTab } } : {})
                });
            },

            /**
             * Toggles the sidebar visibility. While the sidebar is open or closed only for this
             * item (an override), the toggle flips the override and saves nothing, so the user's
             * saved preference is untouched; otherwise it is saved to sessionStorage as before.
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
             * Toggles the beta message visibility and persists it to sessionStorage
             */
            toggleBetaMessage(): void {
                const newState = {
                    ...store.uiState(),
                    isBetaMessageVisible: !store.uiState().isBetaMessageVisible
                };
                patchState(store, { uiState: newState });
            },

            /**
             * Sets the active sidebar tab and persists it to sessionStorage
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
             * Sets the locale selector's tab and persists it to sessionStorage.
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
