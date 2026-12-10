/* eslint-disable @typescript-eslint/no-explicit-any */
import { patchState, signalStore, signalStoreFeature, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { DOT_STORAGE, dotStorage } from '@dotcms/data-access';
import {
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeLayoutRow
} from '@dotcms/dotcms-models';

import { withUI } from './ui.feature';

import { EditMode } from '../../../models/dot-edit-content.model';
import { CONTENT_TYPE_MOCK, TAB_DIVIDER_MOCK, TAB_SINGLE_ROW_MOCK } from '../../../utils/mocks';
import { initialRootState } from '../../edit-content.store';

const { sidebarOpen, lastTab } = DOT_STORAGE.editContent;

/**
 * withUI over the editor's root state. The test setup gives dot-storage a known user and an
 * empty sessionStorage before each test, so what the feature saves is read back from it.
 */
describe('UIFeature', () => {
    let spectator: SpectatorService<any>;
    let store: any;

    const withTest = () =>
        signalStoreFeature(
            withState({
                ...initialRootState,
                editMode: 'edit' as EditMode
            })
        );

    const createStore = createServiceFactory({
        service: signalStore({ protectedState: false }, withTest(), withUI())
    });

    const start = () => {
        spectator = createStore();
        store = spectator.service;
        spectator.flushEffects();
    };

    describe('Store Initialization', () => {
        it('should start from the defaults when nothing is saved', () => {
            start();

            expect(store.isSidebarOpenSaved()).toBe(true);
            expect(store.lastTab()).toBe(null);
            expect(store.view()).toBe('form');
        });

        it('should load what is saved', () => {
            const remembered = { identifier: 'first-blog', title: 'SEO', index: 1 };
            dotStorage.set(sidebarOpen, false);
            dotStorage.set(lastTab, remembered);

            start();

            expect(store.isSidebarOpenSaved()).toBe(false);
            expect(store.isSidebarOpen()).toBe(false);
            expect(store.lastTab()).toEqual(remembered);
        });

        it('should save a sidebar toggle', () => {
            start();

            store.toggleSidebar();
            spectator.flushEffects();

            expect(dotStorage.get(sidebarOpen)).toBe(false);
        });

        // The view is a mode, not a preference: a reload always opens on the form.
        it('should never save the view', () => {
            start();

            patchState(store, { view: 'compare' });
            spectator.flushEffects();

            const saved = Array.from({ length: sessionStorage.length }, (_, index) =>
                sessionStorage.getItem(sessionStorage.key(index) ?? '')
            );

            expect(saved.join()).not.toContain('compare');
        });
    });

    describe('Computed Properties', () => {
        beforeEach(() => start());

        it('should compute isSidebarOpen', () => {
            expect(store.isSidebarOpen()).toBe(true);
        });
    });

    // Content locked by someone else opens a collapsed sidebar for that item only: a temporary
    // override that never reaches the saved preference (#38655).
    describe('temporary sidebar open', () => {
        beforeEach(() => start());

        const saveClosed = () => {
            patchState(store, { isSidebarOpenSaved: false });
            spectator.flushEffects();
        };

        it('starts with no override', () => {
            expect(store.sidebarOpenOverride()).toBe(null);
        });

        it('opens a sidebar the user keeps closed, without saving it', () => {
            saveClosed();

            store.openSidebarTemporarily();
            spectator.flushEffects();

            expect(store.sidebarOpenOverride()).toBe(true);
            expect(store.isSidebarOpen()).toBe(true);
            expect(store.isSidebarOpenSaved()).toBe(false);
            expect(dotStorage.get(sidebarOpen)).toBe(false);
        });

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

        it('closes the temporarily opened sidebar without saving, and it stays closed', () => {
            saveClosed();
            store.openSidebarTemporarily();
            spectator.flushEffects();

            store.toggleSidebar();
            spectator.flushEffects();

            expect(store.isSidebarOpen()).toBe(false);
            expect(store.sidebarOpenOverride()).toBe(false);
            expect(store.isSidebarOpenSaved()).toBe(false);
            expect(dotStorage.get(sidebarOpen)).toBe(false);

            store.openSidebarTemporarily();
            expect(store.isSidebarOpen()).toBe(false);
        });

        it('still saves a toggle when there is no override', () => {
            store.toggleSidebar();
            spectator.flushEffects();

            expect(store.isSidebarOpenSaved()).toBe(false);
            expect(store.sidebarOpenOverride()).toBe(null);
            expect(dotStorage.get(sidebarOpen)).toBe(false);
        });
    });

    describe('Methods', () => {
        beforeEach(() => start());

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
                spectator.flushEffects();

                const remembered = { identifier: 'first-blog', title: 'Advanced', index: 2 };

                expect(store.activeTab()).toBe(2);
                expect(store.lastTab()).toEqual(remembered);
                expect(dotStorage.get(lastTab)).toEqual(remembered);
            });

            it('should move the tabs of new content without remembering a tab', () => {
                patchState(store, {
                    editMode: 'create' as EditMode,
                    contentlet: null
                });

                store.setActiveTab(1);
                spectator.flushEffects();

                expect(store.activeTab()).toBe(1);
                expect(store.lastTab()).toBe(null);
                expect(dotStorage.get(lastTab)).toBe(null);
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
    });
});
