import { Dispatcher } from '@ngrx/signals/events';
import { Spectator, SpyObject, byTestId, createComponentFactory } from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { Mock, beforeEach, describe, expect, it, vi } from 'vitest';

import { signal } from '@angular/core';

import { DotCMSContentlet } from '@dotcms/dotcms-models';
import { createFakeTextField } from '@dotcms/utils-testing';

import { DotUveContentCopyDecisionComponent } from './dot-uve-content-copy-decision/dot-uve-content-copy-decision.component';
import { DotUveContentletQuickEditComponent } from './dot-uve-contentlet-quick-edit.component';
import { DotUveQuickEditFormComponent } from './dot-uve-quick-edit-form/dot-uve-quick-edit-form.component';
import { TEMP_EMPTY_CONTENTLET_TYPE } from './types';

import { EDIT_ACTION_PAYLOAD_MOCK } from '../../../shared/mocks';
import { UVEStore } from '../../../store/dot-uve.store';
import { ContentletEditData } from '../../../store/features/editor/models';
import { uveContentEditorEvents } from '../dot-uve-content-editor/dot-uve-content-editor.events';

const makeContentlet = (overrides: Partial<DotCMSContentlet> = {}): DotCMSContentlet =>
    ({
        identifier: 'id-1',
        inode: 'inode-1',
        contentType: 'Blog',
        ...overrides
    }) as DotCMSContentlet;

const makeData = (overrides: Partial<DotCMSContentlet> = {}): ContentletEditData => ({
    container: undefined,
    contentlet: makeContentlet(overrides)
});

describe('DotUveContentletQuickEditComponent', () => {
    let spectator: Spectator<DotUveContentletQuickEditComponent>;
    let contentTypeCache: ReturnType<typeof signal<Record<string, unknown>>>;
    let loadContentType: Mock;
    let resetSelected: Mock;
    let setEditPanelOpen: Mock;

    const createComponent = createComponentFactory({
        component: DotUveContentletQuickEditComponent,
        overrideComponents: [
            [
                DotUveContentletQuickEditComponent,
                {
                    remove: {
                        imports: [DotUveContentCopyDecisionComponent, DotUveQuickEditFormComponent]
                    },
                    add: {
                        imports: [
                            MockComponent(DotUveContentCopyDecisionComponent),
                            MockComponent(DotUveQuickEditFormComponent)
                        ]
                    }
                }
            ]
        ],
        providers: [
            {
                provide: UVEStore,
                useFactory: () => ({
                    contentTypeCache,
                    loadContentType,
                    resetSelected,
                    setEditPanelOpen
                })
            }
        ],
        componentProviders: [Dispatcher],
        detectChanges: false
    });

    beforeEach(() => {
        contentTypeCache = signal<Record<string, unknown>>({});
        loadContentType = vi.fn();
        resetSelected = vi.fn();
        setEditPanelOpen = vi.fn();
    });

    describe('$mode', () => {
        it('returns "empty" for the TEMP_EMPTY_CONTENTLET_TYPE sentinel', () => {
            spectator = createComponent({
                props: {
                    data: makeData({ contentType: TEMP_EMPTY_CONTENTLET_TYPE })
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('empty');
            expect(spectator.query(byTestId('empty-container'))).toBeTruthy();
        });

        it('returns "decide" when the contentlet appears on >1 pages and no decision yet', () => {
            spectator = createComponent({
                props: {
                    data: makeData({ onNumberOfPages: 3 })
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('decide');
        });

        it('returns "loading" when content type cache has no entry yet', () => {
            spectator = createComponent({
                props: {
                    data: makeData({ contentType: 'Blog', onNumberOfPages: 1 })
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('loading');
            expect(spectator.query(byTestId('loading-content-type'))).toBeTruthy();
        });

        it('returns "no-fields" when the layout has no quick-edit fields', () => {
            contentTypeCache.set({ Blog: { layout: [] } });
            spectator = createComponent({
                props: {
                    data: makeData({ contentType: 'Blog', onNumberOfPages: 1 })
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('no-fields');
            expect(spectator.query(byTestId('empty-no-fields'))).toBeTruthy();
        });

        it('returns "no-selection" when there is no contentType nor identifier', () => {
            spectator = createComponent({
                props: {
                    data: { container: undefined, contentlet: {} as DotCMSContentlet }
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('no-selection');
            expect(spectator.query(byTestId('empty-no-selection'))).toBeTruthy();
        });
    });

    describe('decision flag', () => {
        it('switches from "decide" to "loading" once handleDecisionMade is called', () => {
            spectator = createComponent({
                props: {
                    data: makeData({ contentType: 'Blog', onNumberOfPages: 5 })
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('decide');

            // protected method — invoke through any-cast to flip the flag
            (spectator.component as unknown as { handleDecisionMade(): void }).handleDecisionMade();
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('loading');
        });

        it('resets the decision flag when the contentlet identifier changes', () => {
            spectator = createComponent({
                props: {
                    data: makeData({ identifier: 'id-1', onNumberOfPages: 3 })
                }
            });
            spectator.detectChanges();

            (spectator.component as unknown as { handleDecisionMade(): void }).handleDecisionMade();
            spectator.detectChanges();
            expect(spectator.component.$mode()).not.toBe('decide');

            spectator.setInput('data', makeData({ identifier: 'id-2', onNumberOfPages: 3 }));
            spectator.detectChanges();
            expect(spectator.component.$mode()).toBe('decide');
        });
    });

    describe('content-type loading effect', () => {
        it('calls loadContentType when contentType is set and not the sentinel', () => {
            spectator = createComponent({
                props: { data: makeData({ contentType: 'Blog' }) }
            });
            spectator.detectChanges();

            expect(loadContentType).toHaveBeenCalledWith('Blog');
        });

        it('does not call loadContentType for the empty-container sentinel', () => {
            spectator = createComponent({
                props: { data: makeData({ contentType: TEMP_EMPTY_CONTENTLET_TYPE }) }
            });
            spectator.detectChanges();

            expect(loadContentType).not.toHaveBeenCalled();
        });
    });

    describe('closePanel', () => {
        it('clears selection and closes the edit panel', () => {
            spectator = createComponent({
                props: { data: makeData({ contentType: TEMP_EMPTY_CONTENTLET_TYPE }) }
            });
            spectator.detectChanges();

            (spectator.component as unknown as { closePanel(): void }).closePanel();

            expect(resetSelected).toHaveBeenCalled();
            expect(setEditPanelOpen).toHaveBeenCalledWith(false);
        });
    });

    describe('full editor', () => {
        /**
         * Creates the panel on `data` and spies on what it asks for. The dispatcher is the
         * component's own, so the spy sees only this panel's requests.
         */
        const createWithDispatcher = (data: ContentletEditData) => {
            spectator = createComponent({ props: { data } });
            const dispatcher: SpyObject<Dispatcher> = spectator.inject(Dispatcher, true);
            vi.spyOn(dispatcher, 'dispatch');
            spectator.detectChanges();

            return dispatcher;
        };

        const clickNoFieldsButton = () => {
            const button = spectator
                .query(byTestId('empty-open-full-editor-button'))
                ?.querySelector('button');
            expect(button).toBeTruthy();
            spectator.click(button as HTMLElement);
        };

        it('asks to edit the shown contentlet when the no-fields button is clicked', () => {
            contentTypeCache.set({ Blog: { layout: [] } });
            const data = makeData({ contentType: 'Blog', onNumberOfPages: 1 });
            const dispatcher = createWithDispatcher(data);

            clickNoFieldsButton();

            expect(dispatcher.dispatch).toHaveBeenCalledWith(
                uveContentEditorEvents.uveEditContentRequested({ contentlet: data.contentlet }),
                { scope: 'self' }
            );
        });

        it('asks to edit the shown contentlet when the form asks for the full editor', () => {
            contentTypeCache.set({
                Blog: { layout: [{ columns: [{ fields: [createFakeTextField()] }] }] }
            });
            const data = makeData({ contentType: 'Blog', onNumberOfPages: 1 });
            const dispatcher = createWithDispatcher(data);
            expect(spectator.component.$mode()).toBe('form');

            spectator.triggerEventHandler(
                DotUveQuickEditFormComponent,
                'openFullEditor',
                undefined
            );

            expect(dispatcher.dispatch).toHaveBeenCalledWith(
                uveContentEditorEvents.uveEditContentRequested({ contentlet: data.contentlet }),
                { scope: 'self' }
            );
        });

        it('does not ask to fork the contentlet from its container', () => {
            // The panel has its own copy prompt; the full editor opens on what the panel shows.
            contentTypeCache.set({ Blog: { layout: [] } });
            const data: ContentletEditData = {
                container: EDIT_ACTION_PAYLOAD_MOCK.container,
                contentlet: makeContentlet({ contentType: 'Blog', onNumberOfPages: 1 })
            };
            const dispatcher = createWithDispatcher(data);

            clickNoFieldsButton();

            expect(dispatcher.dispatch).toHaveBeenCalledWith(
                uveContentEditorEvents.uveEditContentRequested({ contentlet: data.contentlet }),
                { scope: 'self' }
            );
        });

        it('asks nothing for a contentlet without an inode', () => {
            contentTypeCache.set({ Blog: { layout: [] } });
            const dispatcher = createWithDispatcher(
                makeData({ contentType: 'Blog', onNumberOfPages: 1, inode: undefined })
            );

            clickNoFieldsButton();

            expect(dispatcher.dispatch).not.toHaveBeenCalled();
        });
    });

    describe('contentlet edit permission (#37376)', () => {
        // The panel follows the current selection once open, so gating only the
        // toolbar's quick-edit button would leave a two-click bypass: open the
        // panel on an editable contentlet, then click a restricted one.
        it('returns "no-permission" when the selected contentlet cannot be edited', () => {
            spectator = createComponent({
                props: { data: makeData({ canEdit: false } as Partial<DotCMSContentlet>) }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('no-permission');
        });

        it('renders the permission notice instead of the form', () => {
            spectator = createComponent({
                props: { data: makeData({ canEdit: false } as Partial<DotCMSContentlet>) }
            });
            spectator.detectChanges();

            expect(spectator.query(byTestId('quick-edit-no-permission'))).toBeTruthy();
            expect(spectator.query(DotUveQuickEditFormComponent)).toBeFalsy();
        });

        it('outranks the copy decision for a denied multi-page contentlet', () => {
            // A user who cannot edit the original must not be offered the
            // copy-and-edit path from here either.
            spectator = createComponent({
                props: {
                    data: makeData({
                        canEdit: false,
                        onNumberOfPages: 2
                    } as unknown as Partial<DotCMSContentlet>)
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('no-permission');
        });

        it('still resolves the empty-container state before the permission gate', () => {
            spectator = createComponent({
                props: {
                    data: makeData({
                        contentType: TEMP_EMPTY_CONTENTLET_TYPE,
                        canEdit: false
                    } as unknown as Partial<DotCMSContentlet>)
                }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).toBe('empty');
        });

        it('renders the form normally when the user can edit', () => {
            contentTypeCache.set({
                Blog: { layout: [] }
            });
            spectator = createComponent({
                props: { data: makeData({ canEdit: true } as Partial<DotCMSContentlet>) }
            });
            spectator.detectChanges();

            expect(spectator.component.$mode()).not.toBe('no-permission');
            expect(spectator.query(byTestId('quick-edit-no-permission'))).toBeFalsy();
        });

        it('renders normally when the permission field is absent', () => {
            // Headless payloads carry no canEdit; fail open.
            contentTypeCache.set({
                Blog: { layout: [] }
            });
            spectator = createComponent({ props: { data: makeData() } });
            spectator.detectChanges();

            expect(spectator.component.$mode()).not.toBe('no-permission');
        });
    });
});
