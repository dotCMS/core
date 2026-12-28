import { fromEvent, Subject, timer } from 'rxjs';

import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    effect,
    ElementRef,
    inject,
    input,
    output,
    ViewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { filter, map, switchMap, take, takeUntil, tap } from 'rxjs/operators';

import { DotSeoMetaTagsService, DotSeoMetaTagsUtilService } from '@dotcms/data-access';
import { SafeUrlPipe } from '@dotcms/ui';

import { InlineEditService } from '../../../services/inline-edit/inline-edit.service';
import { UVEStore } from '../../../store/dot-uve.store';
import { PageType } from '../../../store/models';
import { isNavigableHref, resolveClickedAnchor, scrollIframeToFragment } from '../../../utils';
import { measurePageHeight } from '../../../utils/page-height';

/** How long a click on a link waits for a second one, which makes it a double-click to edit. */
const DOUBLE_CLICK_MS = 300;

/**
 * Renders the UVE (Universal Visual Editor) page preview inside an iframe.
 *
 * Handles both traditional (VTL) and headless page types: injects rendered content,
 * SEO meta tags, inline-edit scripts, and filters click events for internal navigation
 * and inline editing targets.
 */
@Component({
    selector: 'dot-uve-iframe',
    standalone: true,
    templateUrl: './dot-uve-iframe.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [SafeUrlPipe],
    host: { class: 'block relative w-full h-full' }
})
export class DotUveIframeComponent {
    /**
     * Reference to the iframe element.
     * @type {ElementRef<HTMLIFrameElement>}
     */
    @ViewChild('iframe') iframe!: ElementRef<HTMLIFrameElement>;

    /** URL to load in the iframe. */
    src = input.required<string>();
    /** Accessible title for the iframe. */
    title = input.required<string>();
    /** CSS pointer-events value for the iframe overlay. */
    pointerEvents = input.required<string | null>();
    /** Opacity of the iframe overlay (0–1). */
    opacity = input.required<number | null>();
    /** Host origin for postMessage communication. */
    host = input<string>('*');

    /** Emitted when the iframe has finished loading. */
    load = output<void>();
    /** Emitted when a click follows a link. */
    internalNav = output<MouseEvent>();
    /** Emitted when a double-click targets an inline-edit element. A single click only selects. */
    inlineEditing = output<MouseEvent>();
    /** Emitted when the wheel turns over a page the editor can read; others keep it to themselves. */
    pageWheel = output<WheelEvent>();

    protected readonly uveStore = inject(UVEStore);
    private readonly dotSeoMetaTagsService = inject(DotSeoMetaTagsService);
    private readonly dotSeoMetaTagsUtilService = inject(DotSeoMetaTagsUtilService);
    private readonly inlineEditingService = inject(InlineEditService);
    private readonly destroyRef = inject(DestroyRef);

    /**
     * Emits on every iframe load to cancel the previous click listener subscription.
     */
    private readonly iframeClickListener$ = new Subject<void>();

    /**
     * Tracks the last content + src reference written into the iframe. Prevents
     * destructive re-writes when the reactive effect, the (load) handler, and the
     * synthetic load fired by doc.close() all converge on insertPageContent for
     * the same render — which re-executes customer top-level const/let and throws
     * "Identifier '…' has already been declared".
     *
     * `src` must be compared by reference, not by its stringified value: for
     * traditional pages `$iframeURL` (withEditor.ts) deliberately returns a new
     * `String('')` object on every load — including a re-navigation to the same
     * page with byte-identical rendered HTML — to force the native iframe `src`
     * to reset the browsing context. That reset silently discards whatever
     * `srcdoc` previously held. Comparing `src` by its stringified value (always
     * `''`) hid this: content-only dedup skipped rewriting `srcdoc` into the
     * freshly reset, now-empty document, leaving the canvas permanently blank.
     * Comparing the `src` signal's own reference re-triggers the write exactly
     * when (and only when) that native reset has actually happened.
     */
    private lastWrittenContent: string | null = null;
    private lastWrittenSrcRef: unknown = null;

    /**
     * Where the user last scrolled a traditional page. Every save re-renders the page into a
     * fresh document at the top, so the next load of the same page scrolls back here.
     */
    #lastScroll: { pageId: string | undefined; y: number } = { pageId: undefined, y: 0 };

    /** The pending frame of `restoreScrollWhileParsing`, cancelled by a newer render. */
    #scrollFrame = 0;

    /** Follows the height of a page the editor can read. */
    #sizeObserver: ResizeObserver | null = null;

    /**
     * Rendered HTML for traditional pages.
     * @type {Signal<string>}
     */
    readonly $pageRender = this.uveStore.$pageRender;
    /**
     * Whether inline editing is enabled in the editor.
     * @type {Signal<boolean>}
     */
    readonly $enableInlineEdit = this.uveStore.editorEnableInlineEdit;
    /**
     * Effect that injects rendered content into traditional pages when ready.
     * @type {EffectRef}
     */
    readonly $isTraditionalPageEffect = effect(() => {
        const isTraditional = this.uveStore.pageType() === PageType.TRADITIONAL;
        const pageRender = this.$pageRender();
        const enableInlineEdit = this.$enableInlineEdit();

        if (isTraditional && pageRender && this.iframe?.nativeElement?.contentDocument) {
            this.insertPageContent(pageRender, enableInlineEdit);
        }
    });

    constructor() {
        this.destroyRef.onDestroy(() => {
            cancelAnimationFrame(this.#scrollFrame);
            this.#sizeObserver?.disconnect();
        });

        // The canvas asks for the height again when it is a new one or the page gets another width
        effect(() => {
            const { width } = this.uveStore.$viewPageSize();

            if (width && this.uveStore.$viewIsCanvas()) {
                this.#watchPageHeight();
            }
        });
    }

    /**
     * The content window of the iframe, or null if not available.
     * @returns {Window | null}
     */
    get contentWindow(): Window | null {
        return this.iframe?.nativeElement?.contentWindow || null;
    }

    /**
     * The underlying iframe DOM element, or null if not available.
     * @returns {HTMLIFrameElement | null}
     */
    get iframeElement(): HTMLIFrameElement | null {
        return this.iframe?.nativeElement || null;
    }

    /**
     * Handles the iframe load event.
     *
     * For headless pages, emits load without rewriting the document. For traditional
     * pages, injects content and SEO data before emitting load. Local iframe height
     * tracking is started for any locally accessible iframe regardless of page type.
     * @returns {void}
     */
    onIframeLoad(): void {
        if (this.uveStore.pageType() !== PageType.HEADLESS) {
            const pageRender = this.$pageRender();

            // The empty iframe loads too, before the page arrives. The effect writes the page.
            if (pageRender !== undefined) {
                this.insertPageContent(pageRender, this.$enableInlineEdit());
            }

            this.setSeoData();
            this.restoreScroll();
        }

        this.#watchPageHeight();
        this.load.emit();
    }

    /**
     * Keeps the store up to date with the height of a page the editor can read, as images load and
     * content changes. It only reads the page, and measures on the next frame, after its layout.
     */
    #watchPageHeight(): void {
        this.#sizeObserver?.disconnect();
        this.#sizeObserver = null;

        const iframe = this.iframe?.nativeElement;
        const doc = iframe?.contentDocument;

        if (
            !iframe ||
            !doc?.body ||
            !this.uveStore.$viewIsCanvas() ||
            this.uveStore.pageType() === PageType.HEADLESS
        ) {
            return;
        }

        const measure = () => {
            if (iframe.contentDocument === doc) {
                this.uveStore.viewSetPageHeight(
                    measurePageHeight(iframe, this.uveStore.$viewScreenHeight())
                );
            }
        };

        const observer = new ResizeObserver(() => requestAnimationFrame(measure));
        observer.observe(doc.documentElement);
        observer.observe(doc.body);
        this.#sizeObserver = observer;

        // The browser can't report the size of a page that is gone, and logs an error on every
        // frame until the next page loads.
        doc.defaultView?.addEventListener('pagehide', () => observer.disconnect(), { once: true });
    }

    /**
     * Scrolls a re-rendered page back to where the user left it, as after adding or moving a
     * contentlet. A different page starts at the top, and forgets the previous page's offset.
     * @returns {void}
     */
    private restoreScroll(): void {
        const pageId = this.uveStore.pageAsset()?.page?.identifier;

        if (this.#lastScroll.pageId !== pageId) {
            this.#lastScroll = { pageId, y: 0 };

            return;
        }

        // A fresh document already sits at the top.
        if (this.#lastScroll.y > 0) {
            this.contentWindow?.scrollTo({ top: this.#lastScroll.y, left: 0, behavior: 'instant' });
        }
    }

    /**
     * Scrolls a re-rendered page back to where the user left it while it is still being
     * parsed, once a frame, so it is already in place when the browser first paints it.
     * `load` waits for images, so restoring only there paints the page at the top first.
     * Stops once the document is parsed; `restoreScroll` on load covers images that grow the
     * page after that.
     * @returns {void}
     */
    private restoreScrollWhileParsing(): void {
        cancelAnimationFrame(this.#scrollFrame);

        const { pageId, y } = this.#lastScroll;
        const iframeElement = this.iframe?.nativeElement;

        if (!iframeElement || y <= 0 || pageId !== this.uveStore.pageAsset()?.page?.identifier) {
            return;
        }

        // The document showing now is the one being replaced.
        const replacedDocument = iframeElement.contentDocument;

        const step = () => {
            const doc = iframeElement.contentDocument;

            if (doc && doc !== replacedDocument && doc.body) {
                if (doc.defaultView && doc.defaultView.scrollY !== y) {
                    doc.defaultView.scrollTo({ top: y, left: 0, behavior: 'instant' });
                }

                if (doc.readyState !== 'loading') {
                    return;
                }
            }

            this.#scrollFrame = requestAnimationFrame(step);
        };

        this.#scrollFrame = requestAnimationFrame(step);
    }

    /**
     * Injects rendered HTML into the iframe document and wires up inline scripts.
     * @param {string} pageRender - Rendered HTML to inject.
     * @param {boolean} enableInlineEdit - Whether to enable inline edit scripts.
     * @returns {void}
     */
    private insertPageContent(pageRender: string, enableInlineEdit: boolean): void {
        const iframeElement = this.iframe?.nativeElement;

        if (!iframeElement) {
            return;
        }

        const srcRef = this.src();

        if (pageRender !== this.lastWrittenContent || srcRef !== this.lastWrittenSrcRef) {
            this.lastWrittenContent = pageRender;
            this.lastWrittenSrcRef = srcRef;
            // srcdoc navigates the iframe to a fresh browsing context on every
            // unique render, clearing the window's global lexical scope.
            // document.open()/write()/close() reuses the same window object, so
            // top-level let/const from any prior render remain in scope and throw
            // "Identifier '…' has already been declared" when the same scripts
            // run again — even across legitimate re-renders (e.g. preview → edit
            // mode returns different server-rendered HTML that still contains the
            // same let/const declarations).
            this.restoreScrollWhileParsing();
            iframeElement.srcdoc = pageRender;
        }

        this.handleInlineScripts(enableInlineEdit);
    }

    /**
     * Classifies a click target against the markers dotCMS's own in-iframe
     * editing machinery relies on. Shared by both click listeners in
     * {@link handleInlineScripts} so the two stay in agreement about which
     * clicks belong to that machinery.
     * @param {HTMLElement} target - The click event's target element.
     * @returns Classification flags for the target.
     */
    private classifyUveClickTarget(target: HTMLElement): {
        isInlineEditTarget: boolean;
        isTinyMceUiTarget: boolean;
        isBlockEditorTarget: boolean;
        isContentSelectionTarget: boolean;
    } {
        // [data-mode] (WYSIWYG inline edit): TinyMCE (configured `inline: true`
        // in inline-edit.service.ts) binds its content click dispatch directly
        // on this node — it's `editor.getBody()` — to drive selection/
        // image-select and other click-reactive behavior.
        const isInlineEditTarget = !!target.closest('[data-mode]') || !!target.dataset?.['mode'];

        // [id^="mceu_"]: every control TinyMCE's UI framework renders
        // (toolbar, buttons, menus) gets this id prefix. Its floating toolbar
        // is appended to <body> as a *sibling* of the editable node, not a
        // descendant of it, and wires its own native click listener directly
        // on each control's element.
        const isTinyMceUiTarget = !!target.closest('[id^="mceu_"]');

        // The `@dotcms/uve` SDK script injected into every rendered page
        // (dot-uve.js) wires block-editor inline editing with a plain
        // bubble-phase `click` listener registered directly on the
        // [data-block-editor-content] node (see libs/sdk/uve/src/script/utils.ts).
        const isBlockEditorTarget = !!target.closest('[data-block-editor-content]');

        // The same SDK script also wires contentlet *selection* —
        // onContentletClicked() binds its own capture-phase listener on
        // `document.documentElement` (libs/sdk/uve/src/internal/events.ts),
        // not on `window`. findDotCMSElement() (dom.utils.ts) walks ancestors
        // for the nearest `data-dot-object`, so any element carrying it is a
        // target that selection logic needs to see — matching broadly here
        // (vs. replicating that function's contentlet/empty-container
        // nuance) only widens what's let through, never narrows it.
        const isContentSelectionTarget = !!target.closest('[data-dot-object]');

        return {
            isInlineEditTarget,
            isTinyMceUiTarget,
            isBlockEditorTarget,
            isContentSelectionTarget
        };
    }

    /**
     * Subscribes to filtered click events and injects or removes inline-edit scripts.
     * @param {boolean} enableInlineEdit - Whether to inject inline-edit scripts.
     * @returns {void}
     */
    private handleInlineScripts(enableInlineEdit: boolean): void {
        const win = this.contentWindow;

        if (!win) {
            return;
        }

        this.iframeClickListener$.next();

        // Bound on the capture phase so this fires before ANY bubble-phase
        // listener the page's own content registered (e.g. a docs-theme's
        // client-side router delegating clicks on `document`), and before any
        // capture-phase listener on a node closer to the click target. Capture
        // traverses window → document → … → target, so a listener on `window`
        // is always first; bubble traverses the reverse, so a page-owned
        // listener on `document` would otherwise fire *before* a same-phase
        // listener on `window` ever could, regardless of registration order.
        // That ordering alone — not stopPropagation() — is what closes the
        // original gap (dotCMS/core#37961): a page's own unrelated bubble-phase
        // code (e.g. a sidebar's `onclick="event.stopPropagation()"`, confirmed
        // in QA's repro) could stop a click from ever reaching the OLD
        // bubble-phase listener on `window`, so preventDefault() never ran and
        // the anchor's native navigation went through unimpeded. Running on
        // capture means preventDefault() (below, via handleInternalNav) always
        // fires before any later node gets a chance to interfere, regardless of
        // what that node does with the event afterward.
        fromEvent<MouseEvent>(win, 'click', { capture: true })
            .pipe(
                filter((e) => {
                    const target = e.target as HTMLElement;
                    const {
                        isInlineEditTarget,
                        isTinyMceUiTarget,
                        isBlockEditorTarget,
                        isContentSelectionTarget
                    } = this.classifyUveClickTarget(target);

                    const linkElement = resolveClickedAnchor(target);
                    const href = linkElement?.getAttribute('href');
                    const isNavigatingLink = isNavigableHref(href);

                    // stopPropagation() is scoped to clicks that resolve to a
                    // link that actually navigates somewhere — the only kind of
                    // click a page's own code could still react to in a way
                    // that bypasses the SPA (e.g. a delegate router on a padded
                    // wrapper around a `pointer-events: none` anchor,
                    // resolveClickedAnchor's fallback above already covers that
                    // case). Stopping every click regardless of whether it
                    // resolves to a link was tried first and failed QA
                    // (dotCMS/core#37961): it also silenced page-owned,
                    // non-navigating UI — a Usercentrics cookie-consent
                    // dialog's Accept/Reject buttons stopped responding,
                    // along with any other accordion/tab/carousel control —
                    // because none of those clicks are links and none of this
                    // iframe's own four target types. Narrowing to `hasLink`
                    // still failed a second QA round: `#…` and `javascript:…`
                    // anchors never navigate either, yet are a common
                    // link-shaped toggle pattern (Bootstrap collapses, inline
                    // `onclick` accordions) — `isNavigableHref` excludes both.
                    if (
                        isNavigatingLink &&
                        !isInlineEditTarget &&
                        !isTinyMceUiTarget &&
                        !isBlockEditorTarget &&
                        !isContentSelectionTarget
                    ) {
                        e.stopPropagation();
                    }

                    // Hash-only anchors (#section) are same-page scrolls. The
                    // browser can't do it here: the srcdoc's base URL is the
                    // admin's, so it would load the admin inside the canvas.
                    // Scroll the iframe ourselves, and skip both internalNav and
                    // inlineEditing emits even when the anchor is nested inside
                    // an editable [data-mode] region.
                    if (href?.startsWith('#')) {
                        e.preventDefault();
                        scrollIframeToFragment(win, href);

                        return false;
                    }

                    // A link inside a contentlet, also in text that is edited in
                    // place, is the SDK's to decide first: its
                    // document.documentElement capture listener (events.ts)
                    // selects the contentlet on the first click — calling its
                    // own preventDefault()+stopPropagation() — and only lets a
                    // second click on the already-selected contentlet continue.
                    // That listener runs right after this one (window is its
                    // ancestor), so emitting internalNav here unconditionally
                    // would navigate on the first click instead of letting the
                    // SDK select. Defer entirely to the bubble-phase listener
                    // below, which — being bubble-phase on `window` — only ever
                    // runs once the SDK has already made that call, exactly as
                    // it did before this listener moved to the capture phase.
                    if (isNavigatingLink && isContentSelectionTarget && !isBlockEditorTarget) {
                        return false;
                    }

                    return isNavigatingLink;
                }),
                takeUntil(this.iframeClickListener$),
                takeUntilDestroyed(this.destroyRef)
            )
            .subscribe((e) => this.internalNav.emit(e));

        // Bubble phase (default, no capture): the last listener to run in the
        // whole dispatch. For a contentlet-wrapped link, this only fires once
        // the SDK's document.documentElement capture listener has already
        // decided the click isn't selecting a (new) contentlet — i.e. a
        // second click on the already-selected one, the same "let the page
        // handle it natively" case events.ts hands off, converted here into a
        // proper SPA navigation instead of a real iframe navigation. See the
        // capture-phase filter above for why this is deferred instead of
        // handled there directly.
        //
        // Residual gap: `window` is the LAST node in the bubble path, so a
        // page-owned router bound on `document` (bubble, no capture) — the
        // exact pattern #37961 is about — still runs before this listener on
        // that second click, and could still navigate the iframe natively
        // first. This isn't new: the single pre-PR bubble listener had the
        // same ordering for every link, contentlet-wrapped or not; the
        // capture-phase fix above closes it everywhere except here, because
        // this listener can only safely emit *after* the SDK's own capture
        // listener has decided to let the click through, and that decision
        // can't be observed any earlier than bubble without assuming
        // something about the SDK's listener registration order.
        //
        // The click waits a moment: a second one makes it a double-click, which edits the
        // contentlet and must not leave the page.
        const doubleClick$ = fromEvent<MouseEvent>(win, 'dblclick', { capture: true });

        fromEvent<MouseEvent>(win, 'click')
            .pipe(
                filter((e) => {
                    const target = e.target as HTMLElement;
                    const { isBlockEditorTarget, isContentSelectionTarget } =
                        this.classifyUveClickTarget(target);
                    const href = resolveClickedAnchor(target)?.getAttribute('href');

                    return (
                        isNavigableHref(href) && isContentSelectionTarget && !isBlockEditorTarget
                    );
                }),
                tap((e) => e.preventDefault()),
                switchMap((e) =>
                    timer(DOUBLE_CLICK_MS).pipe(
                        map(() => e),
                        takeUntil(doubleClick$)
                    )
                ),
                takeUntil(this.iframeClickListener$),
                takeUntilDestroyed(this.destroyRef)
            )
            .subscribe((e) => this.internalNav.emit(e));

        doubleClick$
            .pipe(
                filter(
                    ({ target }) =>
                        this.classifyUveClickTarget(target as HTMLElement).isInlineEditTarget
                ),
                takeUntil(this.iframeClickListener$),
                takeUntilDestroyed(this.destroyRef)
            )
            .subscribe((e) => this.inlineEditing.emit(e));

        fromEvent<WheelEvent>(win, 'wheel', { passive: false })
            .pipe(takeUntil(this.iframeClickListener$), takeUntilDestroyed(this.destroyRef))
            .subscribe((event) => this.pageWheel.emit(event));

        const pageId = this.uveStore.pageAsset()?.page?.identifier;

        fromEvent(win, 'scroll')
            .pipe(takeUntil(this.iframeClickListener$), takeUntilDestroyed(this.destroyRef))
            .subscribe(() => (this.#lastScroll = { pageId, y: win.scrollY }));

        if (enableInlineEdit) {
            this.inlineEditingService.injectInlineEdit(this.iframe);
        } else {
            this.inlineEditingService.removeInlineEdit(this.iframe);
        }
    }

    /**
     * Fetches SEO meta tags from the iframe document and updates the store.
     * @returns {void}
     */
    private setSeoData(): void {
        const iframeElement = this.iframe?.nativeElement;

        if (!iframeElement) {
            return;
        }

        const doc = iframeElement.contentDocument;

        if (!doc) {
            return;
        }

        this.dotSeoMetaTagsService
            .getMetaTagsResults(doc)
            .pipe(take(1))
            .subscribe((results) => {
                const ogTags = this.dotSeoMetaTagsUtilService.getMetaTags(doc);
                this.uveStore.setSeoData({ ogTags, ogTagsResults: results });
            });
    }
}
