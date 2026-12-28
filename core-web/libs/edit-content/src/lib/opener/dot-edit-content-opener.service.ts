import { Observable, of } from 'rxjs';

import { HttpErrorResponse, HttpStatusCode } from '@angular/common/http';
import {
    Injectable,
    Injector,
    Signal,
    Type,
    computed,
    inject,
    isSignal,
    signal,
    untracked
} from '@angular/core';

import { map, switchMap, takeUntil, tap } from 'rxjs/operators';

import {
    DOT_CONTENT_EDITOR,
    DotActionUrlService,
    DotContentChangeKind,
    DotContentChangeService,
    DotContentEditor,
    DotContentEditorChoice,
    DotContentletEditUrlService,
    DotContentletService,
    DotContentSearchService,
    DotHttpErrorManagerService
} from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentType } from '@dotcms/dotcms-models';
import { DotSidePanelRef, DotSidePanelService } from '@dotcms/ui';
import { DOT_PANEL_URL_PARAM, isDotIdentifier } from '@dotcms/utils';

import { DotPanelUrlStateService } from './url/dot-panel-url-state.service';

import { loadDotEditContentSidePanel } from '../components/dot-edit-content-side-panel/load-dot-edit-content-side-panel';
import { DotEditContentSkeletonComponent } from '../components/dot-edit-content-skeleton/dot-edit-content-skeleton.component';
import { loadDotLegacyEditorSidePanel } from '../components/dot-legacy-editor-side-panel/load-dot-legacy-editor-side-panel';
import { DotEditContentPanelHandlers } from '../models/dot-edit-content-panel-events.model';
import {
    DOT_EDIT_CONTENT_MODE,
    DotEditContentRequest
} from '../models/dot-edit-content-request.model';
import { DotOpenContentEvent } from '../models/dot-open-content-event.model';
import { contentHeading } from '../utils/content-heading.util';

/** How to open a panel: the opener's injector, and handlers for any of the panel events. */
export interface DotEditContentOpenOptions extends DotEditContentPanelHandlers {
    /**
     * The opener's injector. The panel resolves its dependencies through it (MessageService for
     * toasts, route-level providers) and closes when it is destroyed. Required.
     */
    injector: Injector;

    /**
     * Shows the legacy editor whatever the content type says, without asking which editor it uses.
     * Only for "switch to the old editor", which reopens content whose type was just set back to
     * the legacy editor while the type's old choice is still remembered. Every other caller leaves
     * the choice to the content type. Remove with the legacy editor.
     */
    editor?: 'legacy';

    /**
     * Called once with the editor the panel shows, as soon as it is known and before it loads.
     * Never called for a request the server refuses. The UVE reloads the page on close only for
     * the legacy editor, whose workflow actions report nothing.
     */
    editorResolved?: (editor: DotContentEditor) => void;

    /**
     * The editor choice the caller already looked up for the request's content type, so the opener
     * does not ask the server again: the UVE's translate decides which request to open from it.
     */
    resolved?: DotContentEditorChoice;

    /**
     * The create screen a legacy create opens on, when the caller has its own rather than the
     * type's: the UVE's translate screen, the page's create form pre-filled from the page. The
     * opener then does not ask the server for one.
     */
    createUrl?: string;

    /**
     * Writes the open panel to the surface's URL, so it can be shared, survives a refresh and
     * closes with browser Back (#38303, FR-044). Every surface except the page editor sets it.
     */
    url?: DotEditContentUrlOption;
}

/**
 * How a panel is written to the surface's URL. Every surface but the page editor passes one, most
 * of them empty (`url: {}`): the panel's params go beside the surface's own, whatever its route.
 */
export interface DotEditContentUrlOption {
    /**
     * Params written beside the panel's own and cleared with them. Not passed on to the panels
     * stacked from inside this one.
     */
    extraParams?: Record<string, string>;
    /**
     * Writes the panel into the current history entry instead of adding one: for a panel that
     * takes the place of one the surface has just closed, such as Content Drive's reopen in the
     * legacy editor, so Back still leaves it in one step. Not passed on to the panels stacked from
     * inside this one. Remove with the legacy editor.
     */
    inPlace?: boolean;
}

/** What the server said about a request before any editor shows. */
interface DotResolvedRequest {
    editor: DotContentEditor;
    /** The content type the editor decision was read from; `null` when the lookup failed. */
    contentType: DotCMSContentType | null;
    /** The contentlet fetched for an edit that named no content type. */
    contentlet: DotCMSContentlet | null;
    /** The create screen for a legacy create. */
    createUrl: string | null;
}

/** The panel events a surface can handle, by the output name both panels use for each. */
const HANDLED_OUTPUTS = ['saved', 'languageChanged', 'pageEditorRequested', 'deleted'] as const;

/** Shape of the `/api/content/_search` answer the working version is read from. */
interface DotContentSearchEntity {
    jsonObjectView: { contentlets: DotCMSContentlet[] };
}

/**
 * Opens content in the side panel, in whichever editor its content type uses (#38303). Every
 * surface that edits or creates content goes through here, with one request shape, and hears back
 * through the same five events whichever editor showed. Surfaces that keep a panel open for as long
 * as a request is set use {@link injectEditContentPanel} on top of it.
 */
@Injectable({ providedIn: 'root' })
export class DotEditContentOpenerService {
    readonly #sidePanels = inject(DotSidePanelService);
    readonly #editUrl = inject(DotContentletEditUrlService);
    readonly #actionUrl = inject(DotActionUrlService);
    readonly #contentlets = inject(DotContentletService);
    readonly #contentSearch = inject(DotContentSearchService);
    readonly #httpErrorManager = inject(DotHttpErrorManagerService);
    readonly #urlState = inject(DotPanelUrlStateService);
    readonly #changes = inject(DotContentChangeService);

    /**
     * Opens the side panel for a request. Everything server-side is resolved first (the content type
     * of an edit that named none, the editor, the create screen of a legacy create), while the
     * panel's skeleton shows; a refused request shows the standard error and no editor. An invalid
     * request opens nothing.
     *
     * Pass a signal to keep the heading and the panel's request following it while the panel stays
     * open; the editor itself is chosen once, from the request as it is now. `options.editor` skips
     * that choice and shows the legacy editor.
     *
     * An edit may name its content by `identifier` and `languageId` instead of `inode`, as a URL
     * does: the opener finds the working version in that language, or in any language when there is
     * none in that one, and that version is what opens.
     *
     * With `options.url` the panel is written to the surface's URL: a create at once, an edit as soon
     * as its identifier and language are known, which may take fetching the contentlet; the URL
     * follows a language switch and a create's first save, and panels stacked from inside this one
     * are written too.
     *
     * @param request What to open, or a signal of it.
     * @param options The opener's injector and the events it handles.
     * @returns The panel, so the caller can route browser Back through `requestClose()`. Already
     * closed for an invalid request.
     */
    open(
        request: DotEditContentRequest | Signal<DotEditContentRequest>,
        options: DotEditContentOpenOptions
    ): DotSidePanelRef {
        return this.#open(request, options, 0);
    }

    /**
     * {@link open}, at a depth: 0 for a panel a surface opened, one more for each panel stacked from
     * inside another. The depth goes on the content change notification of the panel's saves and
     * deletes.
     *
     * @param request What to open, or a signal of it.
     * @param options The opener's injector and the events it handles.
     * @param depth How many panels this one is stacked over.
     * @returns The panel.
     */
    #open(
        request: DotEditContentRequest | Signal<DotEditContentRequest>,
        options: DotEditContentOpenOptions,
        depth: number
    ): DotSidePanelRef {
        const $source = isSignal(request) ? request : signal(request).asReadonly();
        const initial = untracked($source);

        if (!isOpenable(initial)) {
            return this.#refuse(options);
        }

        const $contentlet = signal<DotCMSContentlet | null>(null);
        const $typeName = signal<string | null>(null);
        // An edit named by identifier keeps the language it asked for, which the new editor
        // offers as a translation when the version found is in another. The legacy editor offers
        // none, so once it is the editor the request names the version it shows.
        const $keepAskedLanguage = signal(true);
        const $request = computed(() =>
            withContentlet($source(), $contentlet(), $keepAskedLanguage())
        );

        // Read by the outlet only once the content has loaded, so the inputs a given editor takes
        // are added below, before its component is handed over.
        const inputs: Record<string, unknown> = { request: $request };

        let showEditor: (component: Promise<Type<unknown>>) => void = () => undefined;
        const component = new Promise<Type<unknown>>((resolve) => (showEditor = resolve));

        const url = options.url
            ? new DotPanelUrlTracker(this.#urlState, options.url, initial.mode)
            : null;

        const ref = this.#sidePanels.open(component, {
            heading: computed(() =>
                contentHeading($request(), $typeName() || $request().contentType || '')
            ),
            // While the editor is resolved and its chunk loads: the skeleton the new editor keeps
            // showing until its content loads, so opening the panel reads as one loading (#38965).
            placeholder: DotEditContentSkeletonComponent,
            inputs,
            outputs: this.#outputs(options, url, depth, initial.mode, () =>
                untracked(() => $contentlet() ?? asContentlet($request()))
            ),
            injector: options.injector
        });

        ref.closed.subscribe(() => options.closed?.());

        // An edit named only by identifier is looked up. An edit with no title is fetched for its
        // heading: the legacy JSP events and the Publishing Queue name the type and no title. The
        // URL needs the identifier of an edit, so with the option a request that lacks it is fetched
        // even when it names its content type.
        const fetch =
            initial.mode === DOT_EDIT_CONTENT_MODE.EDIT &&
            (!initial.inode ||
                !initial.contentType ||
                !initial.title ||
                (!!url && !initial.identifier));

        // An edit that names its identifier is in the URL before any lookup, in the language it asked
        // for: a link to content that cannot be opened then closes a panel the URL names, and that
        // close takes the params out of the URL.
        if (initial.mode === DOT_EDIT_CONTENT_MODE.EDIT && initial.identifier) {
            url?.register(ref, initial);
        }

        this.#fetchContentlet(initial, fetch)
            .pipe(
                tap((contentlet) => url?.found(ref, withContentlet(initial, contentlet, true))),
                switchMap((contentlet) => this.#resolve(initial, contentlet, options)),
                takeUntil(ref.closed)
            )
            .subscribe({
                next: ({ editor, contentType, contentlet, createUrl }) => {
                    $contentlet.set(contentlet);
                    $typeName.set(contentType?.name ?? null);
                    options.editorResolved?.(editor);

                    if (editor === DOT_CONTENT_EDITOR.LEGACY) {
                        $keepAskedLanguage.set(false);
                        url?.found(ref, withContentlet(initial, contentlet, false));
                    }

                    if (editor === DOT_CONTENT_EDITOR.NEW) {
                        showEditor(loadDotEditContentSidePanel());

                        return;
                    }

                    inputs['createUrl'] = signal(createUrl).asReadonly();
                    showEditor(loadDotLegacyEditorSidePanel());
                },
                // The component never resolves: the outlet would skip it on a closed panel anyway.
                error: (error: HttpErrorResponse) => {
                    this.#httpErrorManager.handle(error);
                    ref.close();
                }
            });

        return ref;
    }

    /**
     * Turns down a request that names nothing to open: the standard error, and a panel that is
     * already closed, so the caller's `closed` still fires once.
     *
     * @param options The caller's handlers.
     * @returns A closed panel ref.
     */
    #refuse(options: DotEditContentOpenOptions): DotSidePanelRef {
        this.#httpErrorManager.handle(new HttpErrorResponse({ status: HttpStatusCode.BadRequest }));

        const ref = new DotSidePanelRef(() => undefined);
        ref.closed.subscribe(() => options.closed?.());
        ref.close();

        return ref;
    }

    /**
     * The contentlet an edit needs fetched before anything else: when it names no inode, no content
     * type, no title for the heading, or no identifier for the URL.
     *
     * @param request A request that passed {@link isOpenable}.
     * @param fetch Whether to fetch it.
     * @returns The contentlet, or `null` when none was needed; errors when the fetch is refused or
     * finds nothing.
     */
    #fetchContentlet(
        request: DotEditContentRequest,
        fetch: boolean
    ): Observable<DotCMSContentlet | null> {
        if (!fetch) {
            return of(null);
        }

        return request.inode
            ? this.#contentlets.getContentletByInode(request.inode)
            : this.#workingVersion(request.identifier as string, request.languageId);
    }

    /**
     * The working version of content named by identifier: in `languageId`, or in any language when
     * it has none in that one, so a link to a language the content lacks still opens. Content
     * Drive's lookup, moved here so every surface opening from a URL shares it (#38303, FR-049).
     *
     * @param identifier An identifier-shaped value: it reaches a Lucene query, trimmed, as
     * `isDotIdentifier` tested it.
     * @param languageId The language asked for, when one was.
     * @returns The version; errors with a 404 when the content has no working version.
     */
    #workingVersion(identifier: string, languageId?: number): Observable<DotCMSContentlet> {
        const anyLanguage = `+identifier:${identifier.trim()} +working:true`;
        const search = (query: string): Observable<DotCMSContentlet | null> =>
            this.#contentSearch
                .get<DotContentSearchEntity>({ query, limit: 1 })
                .pipe(map((entity) => entity?.jsonObjectView?.contentlets?.[0] ?? null));

        const found$ = languageId
            ? search(`${anyLanguage} +languageId:${languageId}`).pipe(
                  switchMap((version) => (version ? of(version) : search(anyLanguage)))
              )
            : search(anyLanguage);

        return found$.pipe(
            map((version) => {
                if (!version) {
                    throw new HttpErrorResponse({ status: HttpStatusCode.NotFound });
                }

                return version;
            })
        );
    }

    /**
     * Asks the server the rest of what the request needs before an editor shows: the content type,
     * for its name and for which editor it uses, unless the caller forced the legacy one; and the
     * create screen for a legacy create. What the caller already knows is not asked again.
     *
     * @param request A request that passed {@link isOpenable}.
     * @param contentlet The contentlet fetched for it, if one was.
     * @param options `editor`: the editor the caller forced, if any. `resolved`: the editor choice
     * the caller already has. `createUrl`: the create screen the caller already has.
     * @returns The answers, once; errors when the create screen is refused.
     */
    #resolve(
        request: DotEditContentRequest,
        contentlet: DotCMSContentlet | null,
        {
            editor: forced,
            resolved,
            createUrl: givenCreateUrl
        }: Pick<DotEditContentOpenOptions, 'editor' | 'resolved' | 'createUrl'>
    ): Observable<DotResolvedRequest> {
        const variable = (request.contentType || contentlet?.contentType) as string;
        // A forced editor still resolves the type, for the heading's name; only the choice is
        // overridden.
        const choice$: Observable<DotContentEditorChoice> = (
            resolved ? of(resolved) : this.#editUrl.resolveEditor(variable)
        ).pipe(
            map((choice) =>
                forced === DOT_CONTENT_EDITOR.LEGACY
                    ? { ...choice, editor: DOT_CONTENT_EDITOR.LEGACY }
                    : choice
            )
        );

        return choice$.pipe(
            switchMap(({ editor, contentType }) => {
                const legacyCreate =
                    editor === DOT_CONTENT_EDITOR.LEGACY &&
                    request.mode === DOT_EDIT_CONTENT_MODE.NEW;
                const createUrl$: Observable<string | null> = !legacyCreate
                    ? of(null)
                    : givenCreateUrl
                      ? of(givenCreateUrl)
                      : this.#actionUrl.getCreateContentletUrl(variable, request.languageId);

                return createUrl$.pipe(
                    map((createUrl) => ({ editor, contentType, contentlet, createUrl }))
                );
            })
        );
    }

    /**
     * The panel's output handlers: the caller's, by the output name of each event, and
     * `openContent`, which stacks a panel for the content a panel asked for, routing that panel's
     * saves to the asker's reply. The stacked panel opens under the asking panel's own injector,
     * which the panel puts on the event, so it belongs to that panel and closes with it
     * (open-content-from-fields.md); an event without one stacks under the caller's. `closed` is
     * not an output here: it is taken from the panel ref, so it fires even when no editor loaded.
     *
     * With the URL option a language switch and a save also go to the URL, and the stacked panel is
     * written to the URL too, with an entry of its own and without this panel's extra params.
     *
     * Every save and delete is then announced on {@link DotContentChangeService}, after the caller's
     * handler, with the panel's depth: that is how a listing learns its content changed, whichever
     * panel changed it (#38303, T174). The first save of a create is marked as the one that
     * created the content (#38089). A delete carries the content as it was last saved, or as the
     * panel opened it.
     *
     * @param options The caller's injector and handlers.
     * @param url The panel's name in the URL, when it is written there.
     * @param depth How many panels this one is stacked over.
     * @param mode Whether the panel creates content or edits it: the first save of a create is
     * announced as the one that created it.
     * @param opened The content the panel opened, as far as it is known.
     * @returns The handlers, by output name.
     */
    #outputs(
        options: DotEditContentOpenOptions,
        url: DotPanelUrlTracker | null,
        depth: number,
        mode: DotEditContentRequest['mode'],
        opened: () => DotCMSContentlet
    ): Record<string, (value: never) => void> {
        let lastSaved: DotCMSContentlet | null = null;
        // Until the first save of a create, which is the save that made the content (#38089).
        let creating = mode === DOT_EDIT_CONTENT_MODE.NEW;

        const outputs: Record<string, (value: never) => void> = {
            openContent: (event: DotOpenContentEvent) =>
                this.#open(
                    event.request,
                    {
                        injector: event.injector ?? options.injector,
                        saved: event.onSaved,
                        resolved: event.resolved,
                        url: options.url && {}
                    },
                    depth + 1
                )
        };

        for (const name of HANDLED_OUTPUTS) {
            const handler = options[name];

            if (handler) {
                outputs[name] = handler;
            }
        }

        if (url) {
            outputs['languageChanged'] = (languageId: number) => {
                url.languageChanged(languageId);
                options.languageChanged?.(languageId);
            };
            // URL only: the editor shows no version in this language yet, so the surface is not
            // told (UVE would reload its page in a language the content lacks) (#38655).
            outputs['urlLanguageChanged'] = (languageId: number) => url.languageChanged(languageId);
        }

        outputs['saved'] = (contentlet: DotCMSContentlet) => {
            lastSaved = contentlet;
            url?.saved(contentlet);
            options.saved?.(contentlet);
            this.#changes.notify({
                kind: creating ? DotContentChangeKind.CREATED : DotContentChangeKind.SAVED,
                contentlet,
                depth
            });
            creating = false;
        };
        outputs['deleted'] = () => {
            options.deleted?.();
            this.#changes.notify({
                kind: DotContentChangeKind.DELETED,
                contentlet: lastSaved ?? opened(),
                depth
            });
        };
        // Only the new editor locks from the panel; the legacy one never emits it.
        outputs['lockChanged'] = (contentlet: DotCMSContentlet) =>
            this.#changes.notify({ kind: DotContentChangeKind.LOCKED, contentlet, depth });

        return outputs;
    }
}

/**
 * One panel's name in the surface's URL, kept in step with the panel through
 * {@link DotPanelUrlStateService}: `editContent` and `editContentLang` for an edit, `createContent`
 * for a create, with the surface's extra params beside them. The service forgets the panel when it
 * closes.
 */
class DotPanelUrlTracker {
    readonly #urlState: DotPanelUrlStateService;
    readonly #extraParams: Record<string, string>;
    readonly #inPlace: boolean;
    readonly #mode: DotEditContentRequest['mode'];
    #ref: DotSidePanelRef | null = null;
    /** The content the URL names: an edit's from the start, a create's from its first save. */
    #identifier: string | null = null;
    /** The language the URL names for that content, when it names one. */
    #languageId: number | undefined;

    constructor(
        urlState: DotPanelUrlStateService,
        option: DotEditContentUrlOption,
        mode: DotEditContentRequest['mode']
    ) {
        this.#urlState = urlState;
        this.#extraParams = option.extraParams ?? {};
        this.#inPlace = !!option.inPlace;
        this.#mode = mode;
    }

    /**
     * What the request names is known, after any lookup: names it. A panel registered before the
     * lookup (an edit that named its identifier) is renamed in place when the version found is in
     * another language than the one asked for; any other panel is registered now.
     *
     * @param ref The panel.
     * @param request The request, completed from the contentlet fetched for it.
     */
    found(ref: DotSidePanelRef, request: DotEditContentRequest): void {
        if (!this.#ref) {
            this.register(ref, request);

            return;
        }

        if (
            request.mode === DOT_EDIT_CONTENT_MODE.EDIT &&
            request.identifier &&
            (request.identifier !== this.#identifier || request.languageId !== this.#languageId)
        ) {
            this.#rename(request.identifier, request.languageId);
        }
    }

    /**
     * Writes the panel to the URL. An edit whose identifier is still unknown is not written.
     *
     * @param ref The panel.
     * @param request The request, as far as it is known.
     */
    register(ref: DotSidePanelRef, request: DotEditContentRequest): void {
        if (request.mode === DOT_EDIT_CONTENT_MODE.NEW) {
            this.#ref = ref;
            this.#registerWith(ref, {
                [DOT_PANEL_URL_PARAM.CREATE_CONTENT]: request.contentType as string,
                ...this.#extraParams
            });

            return;
        }

        if (!request.identifier) {
            return;
        }

        this.#ref = ref;
        this.#identifier = request.identifier;
        this.#languageId = request.languageId;
        this.#registerWith(ref, this.#editParams(request.identifier, request.languageId));
    }

    /**
     * The author switched language, to a version the content has or to a new translation: the URL
     * names that language, in place.
     *
     * @param languageId The language to name.
     */
    languageChanged(languageId: number): void {
        if (this.#ref && this.#identifier) {
            this.#rename(this.#identifier, languageId);
        }
    }

    /**
     * A save. A create's first save makes it an edit: the URL names the new content, in place. A
     * save of the content the URL names, in another language, is a new translation's first save:
     * the new editor already named that language when the author confirmed the translation
     * (`urlLanguageChanged`, #38655), so this only renames when nothing did, as with the legacy
     * editor. A save of other content, such as related content opened in place, leaves the URL
     * alone.
     *
     * @param contentlet The saved content.
     */
    saved(contentlet: DotCMSContentlet): void {
        if (!this.#ref || !contentlet.identifier) {
            return;
        }

        if (!this.#identifier) {
            if (this.#mode === DOT_EDIT_CONTENT_MODE.NEW) {
                this.#rename(contentlet.identifier, contentlet.languageId);
            }

            return;
        }

        if (
            contentlet.identifier === this.#identifier &&
            contentlet.languageId &&
            contentlet.languageId !== this.#languageId
        ) {
            this.#rename(contentlet.identifier, contentlet.languageId);
        }
    }

    /** Names the panel's content and language in place. */
    #rename(identifier: string, languageId: number | undefined): void {
        this.#identifier = identifier;
        this.#languageId = languageId;
        this.#urlState.update(
            this.#ref as DotSidePanelRef,
            this.#editParams(identifier, languageId)
        );
    }

    /** Registers the panel, in place when the surface asked for it. */
    #registerWith(ref: DotSidePanelRef, params: Record<string, string>): void {
        if (this.#inPlace) {
            this.#urlState.register(ref, params, { inPlace: true });

            return;
        }

        this.#urlState.register(ref, params);
    }

    #editParams(identifier: string, languageId: number | undefined): Record<string, string> {
        return {
            [DOT_PANEL_URL_PARAM.EDIT_CONTENT]: identifier,
            ...(languageId ? { [DOT_PANEL_URL_PARAM.EDIT_CONTENT_LANG]: String(languageId) } : {}),
            ...this.#extraParams
        };
    }
}

/**
 * Whether a request names something to open: an inode to edit, or an identifier to look the
 * working version up by, or a content type to create. The identifier reaches a Lucene query, so
 * only an identifier-shaped value counts.
 *
 * @param request The request.
 */
function isOpenable(request: DotEditContentRequest): boolean {
    if (request.mode !== DOT_EDIT_CONTENT_MODE.EDIT) {
        return !!request.contentType;
    }

    return !!request.inode || isDotIdentifier(request.identifier);
}

/**
 * Fills what an edit request left out from the contentlet fetched for it, keeping everything the
 * request did say. An edit named only by identifier opens the version that was found, so its inode
 * is that version's. Its language is the one the request asked for, when it asked for one and
 * `keepAskedLanguage` is set (the new editor then offers that translation); otherwise the found
 * version's.
 *
 * @param request The request.
 * @param contentlet The contentlet fetched for it, if one was.
 * @param keepAskedLanguage Whether an edit named by identifier keeps the language it asked for.
 * @returns The request, completed.
 */
function withContentlet(
    request: DotEditContentRequest,
    contentlet: DotCMSContentlet | null,
    keepAskedLanguage: boolean
): DotEditContentRequest {
    if (!contentlet) {
        return request;
    }

    const found = !request.inode && !(keepAskedLanguage && request.languageId);

    return {
        ...request,
        inode: request.inode ?? contentlet.inode,
        contentType: request.contentType ?? contentlet.contentType,
        identifier: request.identifier ?? contentlet.identifier,
        // `||`, as the fetch rule reads it: an empty title is no heading.
        title: request.title || contentlet.title,
        languageId: found ? contentlet.languageId : (request.languageId ?? contentlet.languageId)
    };
}

/**
 * The content a request names, as a contentlet, for a delete announced before the panel fetched or
 * saved anything: only what the request said is set.
 *
 * @param request The request, completed from any contentlet fetched for it.
 * @returns A partial contentlet.
 */
function asContentlet(request: DotEditContentRequest): DotCMSContentlet {
    const { inode, identifier, contentType, title, languageId } = request;

    return { inode, identifier, contentType, title, languageId } as DotCMSContentlet;
}
