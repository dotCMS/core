import { patchState, signalStore, withState } from '@ngrx/signals';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { describe, expect, vi } from 'vitest';

import { ActivatedRoute, Router } from '@angular/router';

import {
    DotContentletLockerService,
    DotLanguagesService,
    DotPropertiesService,
    DotWorkflowsActionsService
} from '@dotcms/data-access';
import { DEFAULT_VARIANT_ID, DotExperimentStatus } from '@dotcms/dotcms-models';
import { withFlags } from '@dotcms/store';
import { DotCMSPageAsset, UVE_MODE } from '@dotcms/types';
import { WINDOW } from '@dotcms/utils';
import {
    DotLanguagesServiceMock,
    createFakeContentlet,
    getExperimentMock,
    mockWorkflowsActions
} from '@dotcms/utils-testing';

import { UVE_EDIT_PANEL_TABS } from './models';
import { withView } from './toolbar/withView';
import { withEditor } from './withEditor';

import {
    DotPageApiParams,
    DotPageApiService
} from '../../../services/dot-page-api/dot-page-api.service';
import { PERSONA_KEY } from '../../../shared/consts';
import { EDITOR_STATE, UVE_STATUS } from '../../../shared/enums';
import {
    ACTION_MOCK,
    ACTION_PAYLOAD_MOCK,
    EMA_DRAG_ITEM_CONTENTLET_MOCK,
    getBoundsMock,
    mockCurrentUser,
    MOCK_CONTENTLET_AREA,
    MOCK_RESPONSE_HEADLESS,
    MOCK_RESPONSE_VTL
} from '../../../shared/mocks';
import { ActionPayload, ContentletPayload, SelectedContentlet } from '../../../shared/models';
import { getPersonalization, mapContainerStructureToArrayOfContainers } from '../../../utils';
import { PageType, UVEState } from '../../models';
import { createInitialUVEState } from '../../testing/mocks';
import { withPage } from '../page/withPage';
import { withWorkflow } from '../workflow/withWorkflow';

const emptyParams = {} as DotPageApiParams;

const initialState = createInitialUVEState({
    pageParams: {
        ...emptyParams,
        url: 'test-url',
        language_id: '1',
        [PERSONA_KEY]: 'dot:persona',
        variantName: 'DEFAULT',
        clientHost: 'http://localhost:3000',
        mode: UVE_MODE.EDIT
    }
});

/** patchState type assertion - Spectator store type doesn't satisfy WritableStateSource but runtime works */
const patchStoreState = (store: unknown, state: Partial<UVEState>) => {
    patchState(store as Parameters<typeof patchState>[0], state);
};

/** Wrap an ActionPayload in the SelectedContentlet shape used by editorSelected. */
const toSelected = (payload: ActionPayload): SelectedContentlet => ({
    bounds: { x: 0, y: 0, width: 0, height: 0 },
    payload
});

export const uveStoreMock = signalStore(
    { protectedState: false },
    withState<UVEState>(initialState),
    withFlags([]),
    withPage(),
    withWorkflow(),
    withView(),
    withEditor()
);

describe('withEditor', () => {
    let spectator: SpectatorService<InstanceType<typeof uveStoreMock>>;
    let store: InstanceType<typeof uveStoreMock>;

    const createService = createServiceFactory({
        service: uveStoreMock,
        providers: [
            mockProvider(Router),
            mockProvider(ActivatedRoute),
            mockProvider(DotPropertiesService, {
                getFeatureFlags: vi.fn().mockReturnValue(of(false))
            }),
            {
                provide: DotPageApiService,
                useValue: {
                    get: () => of({}),
                    getClientPage: () => of({}),
                    getGraphQLPage: () => of({}),
                    save: vi.fn()
                }
            },
            {
                provide: DotWorkflowsActionsService,
                useValue: { getByInode: () => of(mockWorkflowsActions) }
            },
            {
                provide: DotContentletLockerService,
                useValue: { unlock: () => of({}), lock: () => of({}) }
            },
            { provide: DotLanguagesService, useValue: new DotLanguagesServiceMock() },
            { provide: WINDOW, useValue: window }
        ]
    });

    beforeEach(() => {
        spectator = createService();
        store = spectator.service;
        patchStoreState(store, initialState);
        store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
    });

    // Toolbar tests removed - toolbar functionality should be tested in withToolbar.spec.ts

    describe('withComputed', () => {
        describe('editorHasAccessToEditMode', () => {
            const lockedByAnotherUser = {
                ...MOCK_RESPONSE_HEADLESS,
                page: {
                    ...MOCK_RESPONSE_HEADLESS.page,
                    canEdit: true,
                    locked: true,
                    lockedBy: 'another-user',
                    lockedByName: 'Another User'
                }
            };

            const lockedByCurrentUser = {
                ...MOCK_RESPONSE_HEADLESS,
                page: {
                    ...MOCK_RESPONSE_HEADLESS.page,
                    canEdit: true,
                    locked: true,
                    lockedBy: mockCurrentUser.userId,
                    lockedByName: mockCurrentUser.givenName
                }
            };

            it('should return false when the user lacks edit permission', () => {
                patchStoreState(store, { uveCurrentUser: mockCurrentUser });
                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        page: { ...MOCK_RESPONSE_HEADLESS.page, canEdit: false }
                    }
                });

                expect(store.editorHasAccessToEditMode()).toBe(false);
            });

            it('should return true when the page is not locked', () => {
                patchStoreState(store, { uveCurrentUser: mockCurrentUser });
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

                expect(store.editorHasAccessToEditMode()).toBe(true);
            });

            it('should return true when the page is locked by the current user', () => {
                patchStoreState(store, { uveCurrentUser: mockCurrentUser });
                store.setPageAsset({ pageAsset: lockedByCurrentUser });

                expect(store.editorHasAccessToEditMode()).toBe(true);
            });

            it('should return false when the page is locked by another user', () => {
                patchStoreState(store, { uveCurrentUser: mockCurrentUser });
                store.setPageAsset({ pageAsset: lockedByAnotherUser });

                expect(store.editorHasAccessToEditMode()).toBe(false);
            });

            it('should return false when locked by another user even with the toggle-lock feature flag enabled', () => {
                patchStoreState(store, {
                    uveCurrentUser: mockCurrentUser,
                    flags: { FEATURE_FLAG_UVE_TOGGLE_LOCK: true }
                });
                store.setPageAsset({ pageAsset: lockedByAnotherUser });

                expect(store.editorHasAccessToEditMode()).toBe(false);
            });

            it('should return true when locked by the current user with the toggle-lock feature flag enabled', () => {
                patchStoreState(store, {
                    uveCurrentUser: mockCurrentUser,
                    flags: { FEATURE_FLAG_UVE_TOGGLE_LOCK: true }
                });
                store.setPageAsset({ pageAsset: lockedByCurrentUser });

                expect(store.editorHasAccessToEditMode()).toBe(true);
            });

            /**
             * #37308 — a live experiment no longer freezes the page.
             *
             * This computed refused edit mode whenever `pageExperiment` was RUNNING or SCHEDULED,
             * and nothing in this file ever asserted it: the guard shipped uncovered, so removing
             * it would have been invisible to the suite in either direction.
             *
             * The two "still" cases below are the point of the exercise. The condition being
             * dropped sat in an `if` beside the permission check and ahead of the lock check, so
             * the risk is not that the experiment term survives — it is that a neighbour leaves
             * with it and the page becomes editable for someone holding neither permission nor
             * the lock.
             */
            describe('with a live experiment on the page', () => {
                const experimentIn = (status: DotExperimentStatus) => ({
                    ...getExperimentMock(0),
                    status
                });

                it('should return true when the experiment is running', () => {
                    patchStoreState(store, {
                        uveCurrentUser: mockCurrentUser,
                        pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                    });
                    store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

                    expect(store.editorHasAccessToEditMode()).toBe(true);
                });

                it('should return true when the experiment is scheduled', () => {
                    patchStoreState(store, {
                        uveCurrentUser: mockCurrentUser,
                        pageExperiment: experimentIn(DotExperimentStatus.SCHEDULED)
                    });
                    store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

                    expect(store.editorHasAccessToEditMode()).toBe(true);
                });

                it('should still return false when the page is locked by another user', () => {
                    patchStoreState(store, {
                        uveCurrentUser: mockCurrentUser,
                        pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                    });
                    store.setPageAsset({ pageAsset: lockedByAnotherUser });

                    expect(store.editorHasAccessToEditMode()).toBe(false);
                });

                it('should still return false when the user lacks edit permission', () => {
                    patchStoreState(store, {
                        uveCurrentUser: mockCurrentUser,
                        pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                    });
                    store.setPageAsset({
                        pageAsset: {
                            ...MOCK_RESPONSE_HEADLESS,
                            page: { ...MOCK_RESPONSE_HEADLESS.page, canEdit: false }
                        }
                    });

                    expect(store.editorHasAccessToEditMode()).toBe(false);
                });
            });
        });

        /**
         * Layout editing during a live experiment (#37308, US4).
         *
         * The page behind the experiment — not one of its variants — is unblocked by the same
         * change. Asserted through `editorCanEditLayout`, the public capability that gates the
         * Layout screen and its nav item; the `hasPermissionToEditLayout` behind it is local to the
         * feature and not reachable from the store.
         *
         * This is the riskier of the two removals: `editorHasAccessToEditMode` drops a term
         * from an `if`, but this one drops a term from a four-way `&&`, and taking a neighbour with
         * it would hand layout editing to someone with no permission, a hand-coded template, or
         * someone else's lock. Hence the three "still" cases.
         */
        describe('editorCanEditLayout', () => {
            const experimentIn = (status: DotExperimentStatus) => ({
                ...getExperimentMock(0),
                status
            });

            const advancedTemplatePage = {
                ...MOCK_RESPONSE_HEADLESS,
                template: { ...MOCK_RESPONSE_HEADLESS.template, drawed: false }
            };

            const lockedByAnother = {
                ...MOCK_RESPONSE_HEADLESS,
                page: {
                    ...MOCK_RESPONSE_HEADLESS.page,
                    canEdit: true,
                    locked: true,
                    lockedBy: 'another-user',
                    lockedByName: 'Another User'
                }
            };

            it.each([DotExperimentStatus.RUNNING, DotExperimentStatus.SCHEDULED])(
                'should allow layout editing while the experiment is %s',
                (status) => {
                    patchStoreState(store, {
                        uveCurrentUser: mockCurrentUser,
                        pageExperiment: experimentIn(status)
                    });
                    store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });

                    expect(store.editorCanEditLayout()).toBe(true);
                }
            );

            it('should still refuse an advanced template, for the template and not the experiment', () => {
                patchStoreState(store, {
                    uveCurrentUser: mockCurrentUser,
                    pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                });
                store.setPageAsset({ pageAsset: advancedTemplatePage });

                expect(store.editorCanEditLayout()).toBe(false);
            });

            it('should still refuse a page locked by another user', () => {
                patchStoreState(store, {
                    uveCurrentUser: mockCurrentUser,
                    pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                });
                store.setPageAsset({ pageAsset: lockedByAnother });

                expect(store.editorCanEditLayout()).toBe(false);
            });

            it('should still refuse a user without edit permission', () => {
                patchStoreState(store, {
                    uveCurrentUser: mockCurrentUser,
                    pageExperiment: experimentIn(DotExperimentStatus.RUNNING)
                });
                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        page: { ...MOCK_RESPONSE_HEADLESS.page, canEdit: false }
                    }
                });

                expect(store.editorCanEditLayout()).toBe(false);
            });
        });

        describe('$areaContentType', () => {
            it('should return empty string when contentArea is null', () => {
                patchStoreState(store, {
                    editorContentArea: null
                });

                expect(store.$areaContentType()).toBe('');
            });

            it('should return the content type of the current contentArea', () => {
                patchStoreState(store, {
                    editorContentArea: MOCK_CONTENTLET_AREA
                });

                expect(store.$areaContentType()).toBe(
                    MOCK_CONTENTLET_AREA.payload.contentlet!.contentType
                );
            });
        });

        describe('$pageData', () => {
            it('should return the expected data', () => {
                expect(store.$pageData()).toEqual({
                    containers: mapContainerStructureToArrayOfContainers(
                        MOCK_RESPONSE_HEADLESS.containers
                    ),
                    id: MOCK_RESPONSE_HEADLESS.page.identifier,
                    personalization: getPersonalization(MOCK_RESPONSE_HEADLESS.viewAs!.persona),
                    languageId: MOCK_RESPONSE_HEADLESS.viewAs!.language.id,
                    personaTag: MOCK_RESPONSE_HEADLESS.viewAs!.persona!.keyTag
                });
            });
        });

        describe('$reloadEditorContent', () => {
            it('should return the expected data for Headless', () => {
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_HEADLESS });
                patchStoreState(store, {
                    pageType: PageType.HEADLESS
                });

                expect(store.$reloadEditorContent()).toEqual({
                    code: MOCK_RESPONSE_HEADLESS.page.rendered,
                    pageType: PageType.HEADLESS,
                    enableInlineEdit: true,
                    pageAssetRef: store.pageAsset()
                });
            });
            it('should return the expected data for VTL', () => {
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_VTL });
                patchStoreState(store, {
                    pageType: PageType.TRADITIONAL
                });
                expect(store.$reloadEditorContent()).toEqual({
                    code: MOCK_RESPONSE_VTL.page.rendered,
                    pageType: PageType.TRADITIONAL,
                    enableInlineEdit: true,
                    pageAssetRef: store.pageAsset()
                });
            });
        });

        // $editorProps tests removed : this computed was moved/removed during refactoring

        describe('$showContentletControls', () => {
            // Content too small to point at gets a place of its own from the tools
            it('should return true when nothing is hovered or selected', () => {
                patchStoreState(store, {
                    editorContentArea: null,
                    editorState: EDITOR_STATE.IDLE
                });

                expect(store.$showContentletControls()).toBe(true);
            });

            it('should return false when canEditPage is false', () => {
                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            canEdit: false
                        }
                    }
                });
                patchStoreState(store, {
                    editorContentArea: MOCK_CONTENTLET_AREA,
                    editorState: EDITOR_STATE.IDLE
                });

                expect(store.$showContentletControls()).toBe(false);
            });

            it('should return false when state is not IDLE', () => {
                patchStoreState(store, {
                    editorContentArea: MOCK_CONTENTLET_AREA,
                    editorState: EDITOR_STATE.DRAGGING
                });

                expect(store.$showContentletControls()).toBe(false);
            });

            it('should return true when contentArea exists, canEditPage is true, and state is IDLE', () => {
                patchStoreState(store, {
                    editorContentArea: MOCK_CONTENTLET_AREA,
                    editorState: EDITOR_STATE.IDLE
                });

                expect(store.$showContentletControls()).toBe(true);
            });

            it('should return false when scrolling', () => {
                patchStoreState(store, {
                    editorContentArea: MOCK_CONTENTLET_AREA,
                    editorState: EDITOR_STATE.SCROLLING
                });

                expect(store.$showContentletControls()).toBe(false);
            });
        });

        describe('$styleSchema', () => {
            it('should return undefined when no activeContentlet', () => {
                patchStoreState(store, {
                    editorSelected: null,
                    editorStyleSchemas: []
                });

                expect(store.$styleSchema()).toBeUndefined();
            });

            it('should return undefined when styleSchemas is empty', () => {
                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'testType'
                        }
                    }),
                    editorStyleSchemas: []
                });

                expect(store.$styleSchema()).toBeUndefined();
            });

            it('should return matching schema when contentType matches', () => {
                const mockSchema = {
                    contentType: 'testContentType',
                    sections: []
                };

                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'testContentType'
                        }
                    }),
                    editorStyleSchemas: [mockSchema]
                });

                expect(store.$styleSchema()).toEqual(mockSchema);
            });

            it('should return correct schema when multiple schemas exist', () => {
                const schema1 = { contentType: 'type1', sections: [] };
                const schema2 = { contentType: 'type2', sections: [] };
                const schema3 = { contentType: 'type3', sections: [] };

                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'type2'
                        }
                    }),
                    editorStyleSchemas: [schema1, schema2, schema3]
                });

                expect(store.$styleSchema()).toEqual(schema2);
            });

            it('should return undefined when contentType does not match any schema', () => {
                const mockSchema = {
                    contentType: 'differentType',
                    sections: []
                };

                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'testType'
                        }
                    }),
                    editorStyleSchemas: [mockSchema]
                });

                expect(store.$styleSchema()).toBeUndefined();
            });

            it('should use schemas seeded from page load (via setPageAsset)', () => {
                const mockSchema = { contentType: 'testContentType', sections: [] };

                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            styleEditorSchemas: [mockSchema]
                        }
                    }
                });

                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'testContentType'
                        }
                    })
                });

                expect(store.$styleSchema()).toEqual(mockSchema);
            });

            it('should prefer editorStyleSchemas over pageAsset schemas when both exist', () => {
                // pageSchema uses a different contentType than the active contentlet.
                // If editorStyleSchemas were bypassed in favour of pageAsset schemas,
                // nothing would match and the result would be undefined.
                const pageSchema = { contentType: 'pageOnlyType', sections: [] };
                const iframeSchema = { contentType: 'iframeType', sections: [] };

                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        page: {
                            ...MOCK_RESPONSE_HEADLESS.page,
                            styleEditorSchemas: [pageSchema]
                        }
                    }
                });

                patchStoreState(store, {
                    editorSelected: toSelected({
                        language_id: '1',
                        pageContainers: [],
                        pageId: '123',
                        container: {
                            identifier: 'test-container-id',
                            uuid: 'test-container-uuid',
                            acceptTypes: 'test',
                            maxContentlets: 1
                        },
                        contentlet: {
                            identifier: 'test-contentlet-id',
                            inode: 'test-inode',
                            title: 'Test Contentlet',
                            contentType: 'iframeType'
                        }
                    }),
                    editorStyleSchemas: [iframeSchema]
                });

                // editorStyleSchemas is non-empty so it is used exclusively;
                // the pageAsset schemas (which only have 'pageOnlyType') are ignored.
                expect(store.$styleSchema()).toEqual(iframeSchema);
            });
        });

        describe('$editorIsInDraggingState', () => {
            it("should return the editor's dragging state", () => {
                expect(store.$editorIsInDraggingState()).toBe(false);
            });

            it("should return the editor's dragging state after a change", () => {
                // This will trigger a change in the dragging state
                store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);

                expect(store.$editorIsInDraggingState()).toBe(true);
            });
        });

        describe('$editorContentletEditData', () => {
            const CONTAINER_ID = 'container-1';
            const CONTAINER_UUID = '1';
            const CONTENTLET_ID = 'contentlet-1';

            /** Selects the contentlet as the page rendered it, under the inode it had then. */
            const selectContentlet = (contentlet: Partial<ContentletPayload> = {}) => {
                store.setSelected(
                    toSelected({
                        ...ACTION_PAYLOAD_MOCK,
                        container: {
                            ...ACTION_PAYLOAD_MOCK.container,
                            identifier: CONTAINER_ID,
                            uuid: CONTAINER_UUID
                        },
                        contentlet: {
                            ...(ACTION_PAYLOAD_MOCK.contentlet as ContentletPayload),
                            identifier: CONTENTLET_ID,
                            inode: 'inode-before-save',
                            ...contentlet
                        }
                    })
                );
            };

            /** Loads the page asset as it is after a save: the same contentlet, a new inode. */
            const loadPageAssetAfterSave = () => {
                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        containers: {
                            [CONTAINER_ID]: {
                                container: { identifier: CONTAINER_ID },
                                containerStructures: [],
                                contentlets: {
                                    [`uuid-${CONTAINER_UUID}`]: [
                                        createFakeContentlet({
                                            identifier: CONTENTLET_ID,
                                            inode: 'inode-after-save'
                                        })
                                    ]
                                }
                            }
                        }
                    } as unknown as DotCMSPageAsset
                });
            };

            it('should hold no contentlet when nothing is selected', () => {
                expect(store.$editorContentletEditData()).toEqual({
                    container: undefined,
                    contentlet: undefined
                });
            });

            it('should give the selected contentlet and its container when the page asset does not hold it', () => {
                selectContentlet();

                const { container, contentlet } = store.$editorContentletEditData();

                expect(container?.identifier).toBe(CONTAINER_ID);
                expect(contentlet.inode).toBe('inode-before-save');
            });

            it("should give the contentlet's latest saved version from the page asset", () => {
                selectContentlet();
                loadPageAssetAfterSave();

                expect(store.$editorContentletEditData().contentlet.inode).toBe('inode-after-save');
            });

            it('should keep the permission from the selection on the saved version', () => {
                // The page asset carries no permission; only the selection does.
                selectContentlet({ canEdit: false });
                loadPageAssetAfterSave();

                const { contentlet } = store.$editorContentletEditData();

                expect(contentlet.inode).toBe('inode-after-save');
                expect(contentlet['canEdit']).toBe(false);
            });

            it('should leave the permission out when the selection has none', () => {
                selectContentlet();
                loadPageAssetAfterSave();

                expect(store.$editorContentletEditData().contentlet['canEdit']).toBeUndefined();
            });
        });

        describe('editorCanEditSelectedContentlet', () => {
            it.each([
                {
                    case: 'the user can edit the selected contentlet',
                    canEdit: true,
                    expected: true
                },
                {
                    case: 'the user cannot edit the selected contentlet',
                    canEdit: false,
                    expected: false
                },
                // Headless pages give no permission; the gate fails open.
                { case: 'the selection gives no permission', canEdit: undefined, expected: true }
            ])('should be $expected when $case', ({ canEdit, expected }) => {
                store.setSelected(
                    toSelected({
                        ...ACTION_PAYLOAD_MOCK,
                        contentlet: {
                            ...(ACTION_PAYLOAD_MOCK.contentlet as ContentletPayload),
                            ...(canEdit === undefined ? {} : { canEdit })
                        }
                    })
                );

                expect(store.editorCanEditSelectedContentlet()).toBe(expected);
            });

            it('should be true when nothing is selected', () => {
                store.resetSelected();

                expect(store.editorCanEditSelectedContentlet()).toBe(true);
            });
        });

        describe('$editorIsIframeLoading', () => {
            it('should be loading while a headless page in edit mode waits for its client', () => {
                store.setIsClientReady(false);

                expect(store.$editorIsIframeLoading()).toBe(true);
            });

            it('should stop loading once the headless client is ready', () => {
                store.setIsClientReady(true);

                expect(store.$editorIsIframeLoading()).toBe(false);
            });

            it('should not wait for a client on a traditional page', () => {
                store.setIsClientReady(false);
                patchStoreState(store, { pageType: PageType.TRADITIONAL });

                expect(store.$editorIsIframeLoading()).toBe(false);
            });

            it('should not wait for a client outside edit mode', () => {
                store.setIsClientReady(false);
                patchStoreState(store, {
                    pageParams: {
                        ...(initialState.pageParams as DotPageApiParams),
                        mode: UVE_MODE.PREVIEW
                    }
                });

                expect(store.$editorIsIframeLoading()).toBe(false);
            });

            it('should be loading while the page loads, even with the client ready', () => {
                store.setIsClientReady(true);
                patchStoreState(store, { uveStatus: UVE_STATUS.LOADING });

                expect(store.$editorIsIframeLoading()).toBe(true);
            });
        });

        describe('$iframeURL', () => {
            it("should return the iframe's URL", () => {
                expect(store.$iframeURL()).toBe(
                    'http://localhost:3000/test-url?language_id=1&variantName=DEFAULT&mode=EDIT_MODE&personaId=dot%3Apersona&dotCMSHost=http://localhost'
                );
            });

            // There is an issue with Signal Store when you try to spy on a signal called from a computed property
            // Unskip this when this discussion is resolved: https://github.com/ngrx/platform/discussions/4627
            describe.skip('page dependency', () => {
                it('should call page when it is a headless page', () => {
                    const spy = vi.spyOn(store, 'pageAsset');
                    patchStoreState(store, { pageType: PageType.HEADLESS });
                    store.$iframeURL();

                    expect(spy).toHaveBeenCalled();
                });

                it('should call page when it is a traditional page', () => {
                    const spy = vi.spyOn(store, 'pageAsset');

                    patchStoreState(store, { pageType: PageType.TRADITIONAL });

                    store.$iframeURL();

                    expect(spy).toHaveBeenCalled();
                });
            });

            it('should be an instance of String in src when the page is traditional', () => {
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_VTL });
                patchStoreState(store, {
                    pageType: PageType.TRADITIONAL
                });

                expect(store.$iframeURL()).toBeInstanceOf(String);
            });

            it('should be an empty string in src when the page is traditional', () => {
                store.setPageAsset({ pageAsset: MOCK_RESPONSE_VTL });
                patchStoreState(store, {
                    pageType: PageType.TRADITIONAL
                });

                expect(store.$iframeURL().toString()).toBe('');
            });

            it('should contain the right url when the page is a vanity url  ', () => {
                store.setPageAsset({
                    pageAsset: {
                        ...MOCK_RESPONSE_HEADLESS,
                        vanityUrl: {
                            ...MOCK_RESPONSE_HEADLESS.vanityUrl!,
                            url: 'first'
                        }
                    }
                });
                patchStoreState(store, {
                    pageParams: {
                        language_id: '1',
                        variantName: 'DEFAULT',
                        url: 'first',
                        [PERSONA_KEY]: 'dot:persona'
                    }
                });

                expect(store.$iframeURL()).toBe(
                    'http://localhost/first?language_id=1&variantName=DEFAULT&personaId=dot%3Apersona&dotCMSHost=http://localhost'
                );
            });

            it('should set the right iframe url when the clientHost is present', () => {
                patchStoreState(store, {
                    pageParams: {
                        ...emptyParams,
                        url: 'test-url',
                        clientHost: 'http://localhost:3000'
                    }
                });

                expect(store.$iframeURL()).toBe(
                    'http://localhost:3000/test-url&dotCMSHost=http://localhost'
                );
            });

            it('should set the right iframe url when the clientHost is present with a aditional path', () => {
                patchStoreState(store, {
                    pageParams: {
                        ...emptyParams,
                        url: 'test-url',
                        clientHost: 'http://localhost:3000/test'
                    }
                });

                expect(store.$iframeURL()).toBe(
                    'http://localhost:3000/test/test-url&dotCMSHost=http://localhost'
                );
            });
        });

        // $editorProps tests removed : this computed was moved/removed during refactoring
    });

    describe('withMethods', () => {
        describe('updateEditorScrollState', () => {
            it("should update the editor's scroll state and remove bounds when there is no drag item", () => {
                store.updateEditorScrollState();

                expect(store.editorState()).toEqual(EDITOR_STATE.SCROLLING);
                expect(store.editorBounds()).toEqual([]);
            });

            it("should update the editor's scroll drag state and remove bounds when there is drag item", () => {
                store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);
                store.setEditorBounds(getBoundsMock(ACTION_MOCK));

                store.updateEditorScrollState();

                expect(store.editorState()).toEqual(EDITOR_STATE.SCROLL_DRAG);
                expect(store.editorBounds()).toEqual([]);
            });

            it('should set the contentArea to null when we are scrolling', () => {
                store.setEditorState(EDITOR_STATE.SCROLLING);

                store.updateEditorScrollState();

                expect(store.editorContentArea()).toBe(null);
            });

            // #38575: a page on a newer SDK reports its scrollY with every scroll. During a drag
            // the editor keeps the drop targets and moves them with the page instead of hiding
            // them until the page settles.
            describe('when the page reports its scrollY', () => {
                /** The page reports a scroll, at `scrollY` when it says where it is. */
                const pageScrolled = (scrollY?: number) => store.updateEditorScrollState(scrollY);

                /** Container y in the bounds, as the SDK measured them: 10. */
                const BOUNDS = getBoundsMock(ACTION_MOCK);

                const containerYs = () => store.editorBounds().map((container) => container.y);

                describe('during a drag', () => {
                    beforeEach(() => {
                        store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);
                        store.setEditorBounds(BOUNDS);
                    });

                    it('should keep the editor dragging', () => {
                        pageScrolled(40);

                        expect(store.editorState()).toEqual(EDITOR_STATE.DRAGGING);
                    });

                    it('should move the containers up by how far the page scrolled down', () => {
                        pageScrolled(40);

                        expect(containerYs()).toEqual([-30]);
                    });

                    it('should leave the contentlets where they are within their container', () => {
                        pageScrolled(40);

                        expect(
                            store.editorBounds().map((container) => container.contentlets)
                        ).toEqual([BOUNDS[0].contentlets]);
                    });

                    it('should measure each scroll from where the page was when the bounds were taken, not add them up', () => {
                        pageScrolled(40);
                        pageScrolled(100);

                        expect(containerYs()).toEqual([-90]);
                    });

                    // The page reports each frame's scroll and again on the scroll event that
                    // follows it, with the same value: the second report moves nothing.
                    it('should not move the containers again when the page reports the same scrollY twice', () => {
                        pageScrolled(40);
                        pageScrolled(40);

                        expect(containerYs()).toEqual([-30]);
                    });

                    // New bounds make the dropzone read every payload and resolve its target
                    // again, twice a frame while the page auto-scrolls.
                    it('should keep the same bounds when the page reports the same scrollY twice', () => {
                        pageScrolled(40);
                        const bounds = store.editorBounds();

                        pageScrolled(40);

                        expect(store.editorBounds()).toBe(bounds);
                        expect(store.editorState()).toEqual(EDITOR_STATE.DRAGGING);
                        expect(store.editorContentArea()).toBe(null);
                    });

                    it('should take fresh bounds as they are and measure later scrolls from them', () => {
                        pageScrolled(40);

                        const fresh = getBoundsMock(ACTION_MOCK).map((container) => ({
                            ...container,
                            y: 200
                        }));
                        store.setEditorBounds(fresh);

                        expect(store.editorBounds()).toEqual(fresh);

                        pageScrolled(60);

                        expect(containerYs()).toEqual([180]);
                    });

                    it('should hide the drop targets until fresh bounds arrive when the page does not report its scrollY', () => {
                        pageScrolled();

                        expect(store.editorState()).toEqual(EDITOR_STATE.SCROLL_DRAG);
                        expect(store.editorBounds()).toEqual([]);
                    });
                });

                it('should measure from where the page was scrolled to before the drag started', () => {
                    // The user scrolled before picking up a contentlet; the bounds are taken there.
                    pageScrolled(100);
                    store.setEditorBounds(BOUNDS);
                    store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);

                    pageScrolled(130);

                    expect(store.editorState()).toEqual(EDITOR_STATE.DRAGGING);
                    expect(containerYs()).toEqual([-20]);
                });

                it.each([{ scrollY: 40 }, { scrollY: undefined }])(
                    'should hide the overlays as before when nothing is dragged (scrollY: $scrollY)',
                    ({ scrollY }) => {
                        store.setEditorBounds(BOUNDS);

                        pageScrolled(scrollY);

                        expect(store.editorState()).toEqual(EDITOR_STATE.SCROLLING);
                        expect(store.editorBounds()).toEqual([]);
                        expect(store.editorContentArea()).toBe(null);
                    }
                );
            });
        });

        describe('editorSetEditPanelTab', () => {
            it('should set the active tab of the edit panel', () => {
                store.editorSetEditPanelTab(UVE_EDIT_PANEL_TABS.STYLE_EDITOR);

                expect(store.editorEditPanelTab()).toBe(UVE_EDIT_PANEL_TABS.STYLE_EDITOR);

                store.editorSetEditPanelTab(UVE_EDIT_PANEL_TABS.QUICK_EDIT);

                expect(store.editorEditPanelTab()).toBe(UVE_EDIT_PANEL_TABS.QUICK_EDIT);
            });

            it('should leave the edit panel open or closed as it was', () => {
                store.setEditPanelOpen(false);

                store.editorSetEditPanelTab(UVE_EDIT_PANEL_TABS.STYLE_EDITOR);

                expect(store.editorEditPanelOpen()).toBe(false);
            });
        });

        describe('editorSetContentEditorPlaced', () => {
            it('should record whether the content editor is placed', () => {
                expect(store.editorContentEditorPlaced()).toBe(false);

                store.editorSetContentEditorPlaced(true);

                expect(store.editorContentEditorPlaced()).toBe(true);

                store.editorSetContentEditorPlaced(false);

                expect(store.editorContentEditorPlaced()).toBe(false);
            });
        });

        describe('setPaletteOpen', () => {
            it('should toggle the palette', () => {
                store.setPaletteOpen(true);

                expect(store.editorPaletteOpen()).toBe(true);
            });

            it('should toggle the palette', () => {
                store.setPaletteOpen(false);

                expect(store.editorPaletteOpen()).toBe(false);
            });
        });

        describe('updateEditorOnScrollEnd', () => {
            it("should update the editor's drag state when there is no drag item", () => {
                store.updateEditorOnScrollEnd();

                expect(store.editorState()).toEqual(EDITOR_STATE.IDLE);
            });

            it("should update the editor's drag state when there is drag item", () => {
                store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);

                store.updateEditorOnScrollEnd();

                expect(store.editorState()).toEqual(EDITOR_STATE.DRAGGING);
            });
        });

        describe('setEditorState', () => {
            it('should update the state correctly', () => {
                store.setEditorState(EDITOR_STATE.SCROLLING);

                expect(store.editorState()).toEqual(EDITOR_STATE.SCROLLING);
            });
        });

        describe('setEditorDragItem', () => {
            it('should update the store correctly', () => {
                store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);

                expect(store.editorDragItem()).toEqual(EMA_DRAG_ITEM_CONTENTLET_MOCK);
                expect(store.editorState()).toEqual(EDITOR_STATE.DRAGGING);
            });
        });

        describe('setContentletArea', () => {
            it("should update the store's contentlet area", () => {
                store.setContentletArea(MOCK_CONTENTLET_AREA);

                expect(store.editorContentArea()).toEqual(MOCK_CONTENTLET_AREA);
                expect(store.editorState()).toEqual(EDITOR_STATE.IDLE);
            });

            it('should not update contentArea if it is the same', () => {
                store.setContentletArea(MOCK_CONTENTLET_AREA);

                // We can have contentArea and state at the same time we are inline editing
                store.setEditorState(EDITOR_STATE.INLINE_EDITING);

                store.setContentletArea(MOCK_CONTENTLET_AREA);

                expect(store.editorContentArea()).toEqual(MOCK_CONTENTLET_AREA);
                // State should not change
                expect(store.editorState()).toEqual(EDITOR_STATE.INLINE_EDITING);
            });
        });

        describe('setSelected', () => {
            it('should set the selected contentlet', () => {
                const mockContentlet: ActionPayload = {
                    language_id: '1',
                    pageContainers: [],
                    pageId: '123',
                    container: {
                        identifier: 'test-container-id',
                        uuid: 'test-container-uuid',
                        acceptTypes: 'test',
                        maxContentlets: 1
                    },
                    contentlet: {
                        identifier: 'test-contentlet-id',
                        inode: 'test-inode',
                        title: 'Test Contentlet',
                        contentType: 'testType'
                    }
                };

                store.setSelected(toSelected(mockContentlet));

                expect(store.editorSelected()?.payload).toEqual(mockContentlet);
            });
        });

        describe('setEditorBounds', () => {
            const bounds = getBoundsMock(ACTION_MOCK);

            it('should update the store correcly', () => {
                store.setEditorBounds(bounds);

                expect(store.editorBounds()).toEqual(bounds);
            });
        });

        describe('resetEditorProperties', () => {
            it('should reset the editor props correctly', () => {
                store.setEditorDragItem(EMA_DRAG_ITEM_CONTENTLET_MOCK);
                store.setEditorState(EDITOR_STATE.SCROLLING);
                store.setContentletArea(MOCK_CONTENTLET_AREA);
                store.setEditorBounds(getBoundsMock(ACTION_MOCK));

                store.resetEditorProperties();

                expect(store.editorDragItem()).toBe(null);
                expect(store.editorState()).toEqual(EDITOR_STATE.IDLE);
                expect(store.editorContentArea()).toBe(null);
                expect(store.editorBounds()).toEqual([]);
            });
        });
        describe('getPageSavePayload', () => {
            it("should return the page's save payload", () => {
                expect(store.getPageSavePayload(ACTION_PAYLOAD_MOCK)).toEqual({
                    container: {
                        acceptTypes: 'test',
                        contentletsId: [],
                        identifier: 'container-identifier-123',
                        maxContentlets: 1,
                        uuid: 'uuid-123'
                    },
                    contentlet: {
                        contentType: 'test',
                        identifier: 'contentlet-identifier-123',
                        inode: 'contentlet-inode-123',
                        onNumberOfPages: 1,
                        title: 'Hello World'
                    },
                    language_id: '1',
                    pageContainers: [
                        {
                            contentletsId: ['123', '456'],
                            identifier: '5363c6c6-5ba0-4946-b7af-cf875188ac2e',
                            uuid: '123'
                        },
                        {
                            contentletsId: ['123'],
                            identifier: '5363c6c6-5ba0-4946-b7af-cf875188ac2e',
                            uuid: '456'
                        },
                        {
                            contentletsId: ['123', '456'],
                            identifier: '/container/path',
                            uuid: '123'
                        },
                        {
                            contentletsId: ['123'],
                            identifier: '/container/path',
                            uuid: '456'
                        }
                    ],
                    pageId: '123',
                    personaTag: 'dot:persona',
                    position: 'after'
                });
            });
        });

        describe('getCurrentTreeNode', () => {
            it('should return the current TreeNode with variantId from store.$variantId()', () => {
                const { container, contentlet } = ACTION_PAYLOAD_MOCK;

                // When variantId is not set in pageParams, $variantId() returns DEFAULT_VARIANT_ID
                expect(store.getCurrentTreeNode(container, contentlet!)).toEqual({
                    containerId: 'container-identifier-123',
                    contentId: 'contentlet-identifier-123',
                    pageId: '123',
                    personalization: 'dot:persona:dot:persona',
                    relationType: 'uuid-123',
                    treeOrder: '-1',
                    variantId: DEFAULT_VARIANT_ID
                });
            });

            it('should use variantId from store.$variantId() when variantId is set in pageParams', () => {
                const { container, contentlet } = ACTION_PAYLOAD_MOCK;
                const testVariantName = 'test-variant-name-123';

                // Set variantName in pageParams
                patchStoreState(store, {
                    pageParams: {
                        ...store.pageParams()!,
                        variantName: testVariantName
                    }
                });

                const result = store.getCurrentTreeNode(container, contentlet!);

                expect(result.variantId).toBe(testVariantName);
                expect(result).toEqual({
                    containerId: 'container-identifier-123',
                    contentId: 'contentlet-identifier-123',
                    pageId: '123',
                    personalization: 'dot:persona:dot:persona',
                    relationType: 'uuid-123',
                    treeOrder: '-1',
                    variantId: testVariantName
                });
            });
        });

        describe('setOgTags', () => {
            it('should set the ogTags correctly', () => {
                const ogTags = {
                    title: 'Title',
                    description: 'Description',
                    image: 'Image',
                    type: 'Type',
                    url: 'URL'
                };

                store.setOgTags(ogTags);

                expect(store.editorOgTags()).toEqual(ogTags);
            });
        });
    });
});
