import { patchState, signalStoreFeature, type, withComputed, withMethods } from '@ngrx/signals';

import { computed } from '@angular/core';

import { DOT_STORAGE, withStoredState } from '@dotcms/data-access';

import { rememberTab } from './remembered-tab';

import { transformFormDataFn } from '../../../utils/functions.util';
import { EditContentState } from '../../edit-content.store.model';

/**
 * Feature that manages UI-related state for the content editor: the form's tabs and the sidebar.
 * The user's choices that outlive the editor are kept in dot-storage (`DOT_STORAGE.editContent`,
 * in sessionStorage); `view`, `activeTab` and `sidebarOpenOverride` are never saved.
 */
export function withUI() {
    return signalStoreFeature(
        { state: type<EditContentState>() },
        withStoredState({
            isSidebarOpenSaved: DOT_STORAGE.editContent.sidebarOpen,
            lastTab: DOT_STORAGE.editContent.lastTab,
            sidebarTab: DOT_STORAGE.editContent.sidebarTab,
            localeSelectorTab: DOT_STORAGE.editContent.localeSelectorTab,
            isBetaMessageVisible: DOT_STORAGE.editContent.betaMessageVisible
        }),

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
            isSidebarOpen: computed(
                () => store.sidebarOpenOverride() ?? store.isSidebarOpenSaved()
            ),
            /** The sidebar tab shown: the first one for new content, otherwise the saved one. */
            activeSidebarTab: computed(() =>
                store.editMode() === 'create' ? 0 : store.sidebarTab()
            )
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

                patchState(store, { activeTab: index, ...(lastTab ? { lastTab } : {}) });
            },

            /**
             * Toggles the sidebar visibility. While the sidebar is open or closed only for this
             * item (an override), the toggle flips the override and saves nothing, so the user's
             * saved preference is untouched; otherwise the saved preference flips.
             */
            toggleSidebar(): void {
                if (store.sidebarOpenOverride() !== null) {
                    patchState(store, { sidebarOpenOverride: !store.sidebarOpenOverride() });

                    return;
                }

                patchState(store, { isSidebarOpenSaved: !store.isSidebarOpenSaved() });
            },

            /** Toggles the beta message visibility, which is saved. */
            toggleBetaMessage(): void {
                patchState(store, { isBetaMessageVisible: !store.isBetaMessageVisible() });
            },

            /**
             * Sets the active sidebar tab, which is saved.
             *
             * @param tab - The tab to set as active
             */
            setActiveSidebarTab(tab: number): void {
                patchState(store, { sidebarTab: tab });
            },

            /**
             * Opens the sidebar for the current item only, without saving it: content locked by
             * someone else shows its lock notice there (#38655). Does nothing when the user keeps
             * the sidebar open, or once this item already has an override, so a sidebar the user
             * closed stays closed. The active sidebar tab is left as saved.
             */
            openSidebarTemporarily(): void {
                if (store.sidebarOpenOverride() !== null || store.isSidebarOpenSaved()) {
                    return;
                }

                patchState(store, { sidebarOpenOverride: true });
            },

            /**
             * Sets the locale selector's tab, which is saved.
             *
             * @param tab The tab to show.
             */
            setLocaleSelectorTab(tab: 'all' | 'translated' | 'pending'): void {
                patchState(store, { localeSelectorTab: tab });
            }
        }))
    );
}
