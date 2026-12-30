import { tapResponse } from '@ngrx/operators';
import { injectDispatch } from '@ngrx/signals/events';
import { Observable, of } from 'rxjs';

import { inject, Injectable } from '@angular/core';

import { MessageService } from 'primeng/api';

import { switchMap, take, tap } from 'rxjs/operators';

import { DotMessageService, DotWorkflowActionsFireService } from '@dotcms/data-access';
import { DotCMSContentlet, DotTreeNode } from '@dotcms/dotcms-models';
import {
    DotCMSContentletGesture,
    DotCMSIframeScrollPayload,
    DotCMSInlineEditingPayload,
    DotCMSInlineEditingType,
    DotCMSUVEAction
} from '@dotcms/types';
import { __DOTCMS_UVE_EVENT__, StyleEditorFormSchema } from '@dotcms/types/internal';
import { DotCopyContentModalService } from '@dotcms/ui';

import { uveContentEditorEvents } from '../../edit-ema-editor/components/dot-uve-content-editor/dot-uve-content-editor.events';
import {
    ClientContentletArea,
    Container,
    InlineEditingContentletDataset,
    UpdatedContentlet
} from '../../edit-ema-editor/components/ema-page-dropzone/types';
import { DEFAULT_PERSONA, PERSONA_KEY } from '../../shared/consts';
import {
    canEditContentletByInode,
    notifyNoEditPermission
} from '../../shared/contentlet-permission';
import { EDITOR_STATE, UVE_STATUS } from '../../shared/enums';
import { PostMessage, ReorderMenuPayload, SetUrlPayload } from '../../shared/models';
import { UVEStoreInstance } from '../../store/dot-uve.store';
import { PageType } from '../../store/models';
import {
    compareUrlPaths,
    convertClientParamsToPageParams,
    isSamePageNavigation
} from '../../utils';
import { InlineEditService } from '../inline-edit/inline-edit.service';

export interface ActionsHandlerDependencies {
    uveStore: UVEStoreInstance;
    inlineEditingService: InlineEditService;
    contentWindow: Window | null;
    host: string;
    onCopyContent: (currentTreeNode: DotTreeNode) => Observable<DotCMSContentlet>;
    /** Does what the user asked of the selected contentlet with a gesture on the page. */
    onContentGesture?: (gesture: DotCMSContentletGesture) => void;
    /** Scrolls the canvas to a place on the page; returns false when the page scrolls itself. */
    scrollCanvasTo?: (top: number) => boolean;
}

/**
 * The page's `scrollY` from a `scroll` report, which comes from the page and is read as untrusted.
 * Older SDKs send no payload.
 *
 * @param payload what the page sent with the report
 * @returns the scroll offset, or undefined when the page sent none
 */
function scrollYOf(payload: unknown): DotCMSIframeScrollPayload['scrollY'] {
    if (typeof payload !== 'object' || payload === null || !('scrollY' in payload)) {
        return undefined;
    }

    return typeof payload.scrollY === 'number' ? payload.scrollY : undefined;
}

/**
 * What to do with each message of the page. Each handler declares the payload its message carries,
 * which TypeScript cannot check, since it comes from the page: hence the bivariant method type.
 */
type ClientActionHandlers = Record<
    DotCMSUVEAction,
    { bivariant(payload: unknown): void }['bivariant']
>;

@Injectable()
export class DotUveActionsHandlerService {
    private readonly dotMessageService = inject(DotMessageService);
    private readonly messageService = inject(MessageService);
    private readonly dotCopyContentModalService = inject(DotCopyContentModalService);
    private readonly dotWorkflowActionsFireService = inject(DotWorkflowActionsFireService);
    private readonly contentEditor = injectDispatch(uveContentEditorEvents);

    handleAction({ action, payload }: PostMessage, deps: ActionsHandlerDependencies): void {
        const { uveStore, inlineEditingService, contentWindow, host, onCopyContent } = deps;

        const CLIENT_ACTIONS_FUNC_MAP: ClientActionHandlers = {
            [DotCMSUVEAction.NAVIGATION_UPDATE]: (payload: SetUrlPayload) => {
                const currentPageUrl = uveStore.pageParams()?.url as string;
                const incomingUrl = payload.url;

                // Same pathname (any hash/query): let the client handle it; do not pageLoad
                if (isSamePageNavigation(incomingUrl, currentPageUrl)) {
                    return;
                }

                const isSameUrl = compareUrlPaths(currentPageUrl, incomingUrl);

                if (isSameUrl) {
                    uveStore.setEditorState(EDITOR_STATE.IDLE);
                } else {
                    uveStore.pageLoad({
                        url: payload.url,
                        [PERSONA_KEY]: DEFAULT_PERSONA.identifier
                    });
                }
            },
            [DotCMSUVEAction.SET_BOUNDS]: (payload: Container[]) => {
                // The store's `withSelectionAnchor` slice owns the
                // re-anchor logic: patches editorBounds, looks up the
                // selected contentlet by inode+container key, updates
                // editorSelected with fresh coords, and
                // releases the iframe-layout lock if it was held.
                uveStore.applyBoundsForSelection(payload);
            },
            [DotCMSUVEAction.SET_CONTENTLET]: (coords: ClientContentletArea | null) => {
                // SDK signals "no hover" with a null payload when the pointer
                // leaves the last hovered contentlet onto dead space (or out
                // of the document entirely). Clear the hover overlay so it
                // doesn't linger.
                if (!coords) {
                    uveStore.resetContentletArea();
                    return;
                }

                const actionPayload = uveStore.getPageSavePayload(coords.payload);

                uveStore.setContentletArea({
                    x: coords.x,
                    y: coords.y,
                    width: coords.width,
                    height: coords.height,
                    payload: actionPayload
                });
            },
            [DotCMSUVEAction.SET_SELECTED_CONTENTLET]: (coords: ClientContentletArea) => {
                // The user clicked a contentlet inside the iframe. Bounds
                // and payload travel together in the unified `editorSelected`
                // record — one write drives both the floating overlay and
                // the side panel's data binding.
                const actionPayload = uveStore.getPageSavePayload(coords.payload);
                uveStore.setSelected({
                    bounds: {
                        x: coords.x,
                        y: coords.y,
                        width: coords.width,
                        height: coords.height
                    },
                    payload: actionPayload
                });
            },
            [DotCMSUVEAction.CONTENTLET_GESTURE]: (payload: unknown) => {
                const gesture = payload as DotCMSContentletGesture;

                // A gesture with the pointer is also a click: it selects what it is on
                if (gesture.contentlet) {
                    this.handleAction(
                        {
                            action: DotCMSUVEAction.SET_SELECTED_CONTENTLET,
                            payload: gesture.contentlet
                        },
                        deps
                    );
                }

                deps.onContentGesture?.(gesture);
            },
            [DotCMSUVEAction.IFRAME_SCROLL]: (payload: unknown) => {
                // A newer SDK says where the page is, so a drag can keep its drop targets.
                uveStore.updateEditorScrollState(scrollYOf(payload));
            },
            [DotCMSUVEAction.IFRAME_SCROLL_END]: () => {
                // No-op on purpose. We used to flip IDLE here, but that
                // races SET_BOUNDS — the overlay would un-hide before the
                // re-anchored coords arrived, causing a visible jump from
                // stale-position to correct-position. Now SET_BOUNDS itself
                // flips IDLE once the new bounds are patched, guaranteeing
                // the overlay reappears at the right spot.
            },
            [DotCMSUVEAction.COPY_CONTENTLET_INLINE_EDITING]: (payload: {
                dataset: InlineEditingContentletDataset;
            }) => {
                const target = uveStore.editorContentArea() ?? uveStore.editorSelected();

                if (!target) {
                    return;
                }

                const { contentlet, container } = target.payload;

                // Move focus to an inline field that has already cleared (or does
                // not need) the copy/edit decision: headless via postMessage,
                // traditional via TinyMCE init.
                const focusInlineField = (data: {
                    oldInode: string;
                    inode: string;
                    fieldName: string;
                    mode: string;
                    language: string;
                }) => {
                    if (uveStore.pageType() === PageType.HEADLESS) {
                        contentWindow?.postMessage(
                            {
                                name: __DOTCMS_UVE_EVENT__.UVE_COPY_CONTENTLET_INLINE_EDITING_SUCCESS,
                                payload: data
                            },
                            host
                        );

                        return;
                    }

                    inlineEditingService.setTargetInlineMCEDataset(data);
                    inlineEditingService.initEditor();
                };

                if (uveStore.editorState() === EDITOR_STATE.INLINE_EDITING) {
                    // Already inline-editing. When the click targets another field
                    // on the SAME contentlet, the copy/edit decision was already
                    // made for it — just move focus to the new field instead of
                    // re-opening the dialog. Without this the guard silently drops
                    // the click and the user cannot edit any other field on a
                    // content that has many inline-editable fields.
                    if (contentlet?.inode === payload.dataset.inode) {
                        focusInlineField({
                            oldInode: payload.dataset.inode,
                            inode: payload.dataset.inode,
                            fieldName: payload.dataset.fieldName,
                            mode: payload.dataset.mode,
                            language: payload.dataset.language
                        });
                    }

                    return;
                }

                const currentTreeNode = uveStore.getCurrentTreeNode(container, contentlet!);

                this.dotCopyContentModalService
                    .open()
                    .pipe(
                        switchMap(({ shouldCopy }) => {
                            if (!shouldCopy) {
                                return of(null);
                            }

                            return onCopyContent(currentTreeNode);
                        }),
                        tap((res) => {
                            uveStore.setEditorState(EDITOR_STATE.INLINE_EDITING);

                            if (res) {
                                uveStore.pageReload();
                            }
                        })
                    )
                    .subscribe((res: DotCMSContentlet | null) => {
                        const data = {
                            oldInode: payload.dataset.inode,
                            inode: res?.inode || payload.dataset.inode,
                            fieldName: payload.dataset.fieldName,
                            mode: payload.dataset.mode,
                            language: payload.dataset.language
                        };

                        if (uveStore.pageType() === PageType.HEADLESS) {
                            const message = {
                                name: __DOTCMS_UVE_EVENT__.UVE_COPY_CONTENTLET_INLINE_EDITING_SUCCESS,
                                payload: data
                            };

                            contentWindow?.postMessage(message, host);
                            return;
                        }

                        inlineEditingService.setTargetInlineMCEDataset(data);

                        if (!res) {
                            inlineEditingService.initEditor();
                        }
                    });
            },
            [DotCMSUVEAction.UPDATE_CONTENTLET_INLINE_EDITING]: (payload: UpdatedContentlet) => {
                uveStore.setEditorState(EDITOR_STATE.IDLE);

                if (!payload) {
                    return;
                }

                const dataset = payload.dataset;

                const contentlet = {
                    inode: dataset['inode'],
                    [dataset.fieldName]: payload.content
                };

                uveStore.setUveStatus(UVE_STATUS.LOADING);
                this.dotWorkflowActionsFireService
                    .saveContentlet({
                        ...contentlet,
                        indexPolicy: 'WAIT_FOR',
                        variantName: uveStore.pageVariantId()
                    })
                    .pipe(
                        take(1),
                        tapResponse({
                            next: () => {
                                this.messageService.add({
                                    severity: 'success',
                                    summary: this.dotMessageService.get('message.content.saved'),
                                    detail: this.dotMessageService.get(
                                        'message.content.note.already.published'
                                    ),
                                    life: 2000
                                });
                            },
                            error: (e) => {
                                console.error(e);
                                this.messageService.add({
                                    severity: 'error',
                                    summary: this.dotMessageService.get(
                                        'editpage.content.update.contentlet.error'
                                    ),
                                    life: 2000
                                });
                            }
                        })
                    )
                    .subscribe(() => uveStore.pageReload());
            },
            [DotCMSUVEAction.CLIENT_READY]: (devConfig: {
                graphql: {
                    query: string;
                    variables: Record<string, unknown>;
                };
                params: Record<string, unknown>;
                query: string;
            }) => {
                const isClientReady = uveStore.isClientReady();

                // Each load of the page announces itself, and forgets what the last one was told
                contentWindow?.postMessage(
                    { name: __DOTCMS_UVE_EVENT__.UVE_ENABLE_GESTURES },
                    host
                );

                const { graphql, params } = devConfig || {};
                const { query, variables } = graphql || {};

                // Always refresh the stored client request — it is page-scoped.
                // When the app re-announces itself on a client-side route change,
                // the new page's CLIENT_READY arrives right before its
                // NAVIGATION_UPDATE; installing the config here lets the upcoming
                // pageLoad fetch the new page with its own query/variables instead
                // of the previous page's.
                if (query) {
                    uveStore.setCustomClient({
                        query,
                        variables: (variables ?? {}) as Record<string, string>
                    });
                }

                if (isClientReady) {
                    // Already initialized: don't reload. The navigation (if any)
                    // drives the fetch; a duplicate CLIENT_READY is a no-op.
                    return;
                }

                // A page dotCMS renders announces itself from the very answer the editor just
                // loaded, so asking again would only render the same page twice. An app may need
                // its own query, or other params.
                if (uveStore.pageType() !== PageType.TRADITIONAL || query || params) {
                    uveStore.pageReload(convertClientParamsToPageParams(params)!);
                }

                uveStore.setIsClientReady(true);
            },
            /**
             * Handles the `EDIT_CONTENTLET` postMessage action sent by the SDK's `editContentlet()`,
             * as every other edit: the content editor opens it in the side panel, in whichever
             * editor its content type uses (#38303). `fromSdk`: a save also asks the client to
             * reload, since a headless page renders its own content. Ignored outside edit mode or
             * without edit permission on the page, as before the split, because the SDK sends it
             * without checking.
             */
            [DotCMSUVEAction.EDIT_CONTENTLET]: (contentlet: DotCMSContentlet) => {
                if (!uveStore.editorCanEditContent()) {
                    return;
                }

                this.contentEditor.uveEditContentRequested({ contentlet, fromSdk: true });
            },
            /**
             * Handles the `CREATE_CONTENTLET` postMessage action sent by `window.dotUVE.createContentlet()`
             * (or `createContentlet()` from `@dotcms/uve` in headless setups).
             *
             * Asks the content editor to create a contentlet of the given content type variable,
             * as every other create: it opens in the side panel, in whichever editor the content
             * type uses (#38303). The request carries no container position, so the newly created
             * contentlet is saved to the system but is NOT inserted into the page layout — the
             * page simply reloads after save. This supports use cases like widgets that pull
             * content automatically (e.g. an events widget). Ignored outside edit mode or without
             * edit permission on the page, as before the split, because the SDK sends it without
             * checking.
             *
             * @param {string} contentType - The content type variable (e.g. `'Event'`)
             * @see {DotCMSUVEAction.CREATE_CONTENTLET}
             */
            [DotCMSUVEAction.CREATE_CONTENTLET]: ({ contentType }: { contentType: string }) => {
                if (!uveStore.editorCanEditContent()) {
                    return;
                }

                this.contentEditor.uveCreateContentRequested({
                    contentType: { variable: contentType, name: contentType }
                });
            },
            /**
             * Handles the `REORDER_MENU` postMessage action sent by the SDK's `reorderMenu()`: the
             * content editor opens the menu reorder screen for the page. Ignored outside edit mode
             * or without edit permission on the page, as before the split, because the SDK sends
             * it without checking.
             */
            [DotCMSUVEAction.REORDER_MENU]: ({ startLevel, depth }: ReorderMenuPayload) => {
                if (!uveStore.editorCanEditContent()) {
                    return;
                }

                this.contentEditor.uveReorderMenuRequested({ startLevel, depth });
            },
            [DotCMSUVEAction.INIT_INLINE_EDITING]: (payload: {
                type: DotCMSInlineEditingType;
                data?: DotCMSInlineEditingPayload;
            }) => {
                this.handleInlineEditingEvent(payload, deps);
            },
            [DotCMSUVEAction.REGISTER_STYLE_SCHEMAS]: (payload: {
                schemas: StyleEditorFormSchema[];
            }) => {
                const { schemas } = payload;
                uveStore.setStyleSchemas(schemas);
            },
            [DotCMSUVEAction.NOOP]: () => {
                /* Do Nothing because is not the origin we are expecting */
            },
            [DotCMSUVEAction.PING_EDITOR]: () => {
                /* Ping editor - no action needed */
            },
            [DotCMSUVEAction.GET_PAGE_DATA]: () => {
                /* Get page data - handled by bridge service */
            },
            [DotCMSUVEAction.IFRAME_HEIGHT]: () => {
                /* No-op. Iframe height is editor-controlled, not page-controlled. */
            },
            [DotCMSUVEAction.SECTION_OFFSET]: (payload: {
                sectionIndex: number;
                offsetTop: number;
            }) => {
                // The SDK's answer to the palette's scroll-to-section request. On the canvas the
                // page shows whole, so the canvas scrolls and not the iframe.
                if (deps.scrollCanvasTo?.(payload.offsetTop)) {
                    return;
                }

                // Otherwise the iframe scrolls internally, and offsetTop is already in its CSS
                // coordinate space, so no zoom math is needed.
                contentWindow?.scrollTo({
                    top: Math.max(0, payload.offsetTop),
                    left: 0,
                    behavior: 'smooth'
                });
            }
        };

        const actionToExecute = CLIENT_ACTIONS_FUNC_MAP[action];
        actionToExecute?.(payload);
    }

    private handleInlineEditingEvent(
        { type, data }: { type: DotCMSInlineEditingType; data?: DotCMSInlineEditingPayload },
        deps: ActionsHandlerDependencies
    ): void {
        const { uveStore, inlineEditingService, contentWindow } = deps;

        // The Block Editor inline flow arrives as a postMessage rather than a
        // DOM event, so the owning contentlet is resolved from the payload's
        // inode inside the iframe document. Same gate, same visible refusal as
        // the WYSIWYG path. The window is passed rather than its document:
        // reading `document` throws on cross-origin (headless) iframes.
        if (!canEditContentletByInode(contentWindow, data?.inode)) {
            notifyNoEditPermission(this.messageService, this.dotMessageService);

            return;
        }

        // Note: Enterprise check should be done by caller if needed
        switch (type) {
            case 'BLOCK_EDITOR':
                // The SDK always names the field; a message without one opens nothing.
                if (data) {
                    this.contentEditor.uveEditBlockEditorFieldRequested(data);
                }

                break;

            case 'WYSIWYG':
                inlineEditingService.initEditor();
                uveStore.setEditorState(EDITOR_STATE.INLINE_EDITING);
                break;

            default:
                console.warn('Unknown block editor type', type);
                break;
        }
    }
}
