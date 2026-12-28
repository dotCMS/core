/* eslint-disable @typescript-eslint/no-explicit-any */
import {
    createComponentFactory,
    mockProvider,
    Spectator,
    byTestId
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { Mock, vi } from 'vitest';

import { signal, WritableSignal } from '@angular/core';

import { DotSeoMetaTagsService, DotSeoMetaTagsUtilService } from '@dotcms/data-access';
import { SeoMetaTagsResult, SeoMetaTags } from '@dotcms/dotcms-models';

import { DotUveIframeComponent } from './dot-uve-iframe.component';

import { InlineEditService } from '../../../services/inline-edit/inline-edit.service';
import { UVEStore } from '../../../store/dot-uve.store';
import { PageType } from '../../../store/models';

describe('DotUveIframeComponent', () => {
    let spectator: Spectator<DotUveIframeComponent>;
    let component: DotUveIframeComponent;
    let mockUVEStore: InstanceType<typeof UVEStore>;
    let mockDotSeoMetaTagsService: DotSeoMetaTagsService;
    let mockDotSeoMetaTagsUtilService: DotSeoMetaTagsUtilService;
    let mockInlineEditService: InlineEditService;

    let pageTypeSignal: WritableSignal<PageType>;
    let pageRenderSignal: WritableSignal<string>;
    let editorEnableInlineEditSignal: WritableSignal<boolean>;
    let pageAssetSignal: WritableSignal<{ page: { identifier: string } }>;

    const mockPageRender = '<html><head></head><body>Test Content</body></html>';
    const mockSeoResults: SeoMetaTagsResult[] = [
        {
            key: 'og:title',
            title: 'title',
            keyIcon: 'icon',
            keyColor: 'color',
            items: [],
            sort: 1
        }
    ];

    const mockOgTags: SeoMetaTags = {
        'og:title': 'Test OG Title',
        'og:description': 'Test OG Description',
        'og:image': 'https://example.com/image.jpg'
    };

    let $viewIsCanvas: WritableSignal<boolean>;

    const createComponent = createComponentFactory({
        component: DotUveIframeComponent,
        providers: [
            mockProvider(DotSeoMetaTagsService, {
                getMetaTagsResults: vi.fn().mockReturnValue(of(mockSeoResults))
            }),
            mockProvider(DotSeoMetaTagsUtilService, {
                getMetaTags: vi.fn().mockReturnValue(mockOgTags)
            }),
            mockProvider(InlineEditService, {
                injectInlineEdit: vi.fn(),
                removeInlineEdit: vi.fn()
            }),
            {
                provide: UVEStore,
                useFactory: () => ({
                    $pageRender: pageRenderSignal,
                    editorEnableInlineEdit: editorEnableInlineEditSignal,
                    pageType: pageTypeSignal,
                    pageAsset: pageAssetSignal,
                    setSeoData: vi.fn(),
                    $viewIsCanvas,
                    $viewPageSize: signal({ width: 1280, height: 900 }),
                    $viewScreenHeight: signal(900),
                    viewSetPageHeight: vi.fn()
                })
            }
        ]
    });

    beforeEach(() => {
        pageTypeSignal = signal(PageType.HEADLESS);
        $viewIsCanvas = signal(false);
        pageRenderSignal = signal(mockPageRender);
        editorEnableInlineEditSignal = signal(false);
        pageAssetSignal = signal({ page: { identifier: 'page-a' } });

        spectator = createComponent({
            props: {
                src: 'https://example.com/test',
                title: 'Test Iframe',
                pointerEvents: 'auto',
                opacity: 1,
                host: '*'
            }
        });
        component = spectator.component;

        mockUVEStore = spectator.inject(UVEStore, true);
        mockDotSeoMetaTagsService = spectator.inject(DotSeoMetaTagsService, true);
        mockDotSeoMetaTagsUtilService = spectator.inject(DotSeoMetaTagsUtilService, true);
        mockInlineEditService = spectator.inject(InlineEditService, true);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('Component Creation', () => {
        it('should create', () => {
            expect(component).toBeTruthy();
        });

        it('should set inputs correctly', () => {
            expect(component.src()).toBe('https://example.com/test');
            expect(component.title()).toBe('Test Iframe');
            expect(component.pointerEvents()).toBe('auto');
            expect(component.opacity()).toBe(1);
            expect(component.host()).toBe('*');
        });
    });

    describe('Iframe Element', () => {
        it('should render iframe with correct attributes', () => {
            const iframe = spectator.query(byTestId('iframe')) as HTMLIFrameElement;
            expect(iframe).toBeTruthy();
            expect(iframe.getAttribute('title')).toBe('Test Iframe');
            expect(iframe.getAttribute('sandbox')).toBe(
                'allow-scripts allow-same-origin allow-forms'
            );
        });

        it('should apply ngStyle correctly', () => {
            const iframe = spectator.query(byTestId('iframe')) as HTMLIFrameElement;
            expect(iframe.style.pointerEvents).toBe('auto');
            expect(iframe.style.opacity).toBe('1');
        });

        it('should update styles when inputs change', () => {
            spectator.setInput('pointerEvents', 'none');
            spectator.setInput('opacity', 0.5);
            spectator.detectChanges();

            const iframe = spectator.query(byTestId('iframe')) as HTMLIFrameElement;
            expect(iframe.style.pointerEvents).toBe('none');
            expect(iframe.style.opacity).toBe('0.5');
        });

        it('should have contentWindow getter', () => {
            const iframe = spectator.query(byTestId('iframe')) as HTMLIFrameElement;
            // Mock contentWindow
            Object.defineProperty(iframe, 'contentWindow', {
                value: window,
                writable: true
            });

            expect(component.contentWindow).toBeTruthy();
        });

        it('should return null if iframe is not available', () => {
            component.iframe = undefined as any;
            expect(component.contentWindow).toBeNull();
            expect(component.iframeElement).toBeNull();
        });

        it('should have iframeElement getter', () => {
            const iframe = spectator.query(byTestId('iframe')) as HTMLIFrameElement;
            expect(component.iframeElement).toBe(iframe);
        });
    });

    describe('onIframeLoad - HEADLESS page type', () => {
        beforeEach(() => {
            pageTypeSignal.set(PageType.HEADLESS);
        });

        it('should emit load event for HEADLESS page type', () => {
            const loadSpy = vi.spyOn(component.load, 'emit');
            component.onIframeLoad();
            expect(loadSpy).toHaveBeenCalledTimes(1);
        });

        it('should not insert page content for HEADLESS page type', () => {
            const insertSpy = vi.spyOn(component as any, 'insertPageContent');
            component.onIframeLoad();
            expect(insertSpy).not.toHaveBeenCalled();
        });
    });

    describe('onIframeLoad - TRADITIONAL page type', () => {
        let mockIframe: HTMLIFrameElement;
        let mockDoc: Document;
        let mockWindow: Window;

        beforeEach(() => {
            pageTypeSignal.set(PageType.TRADITIONAL);

            // Create mock iframe with contentDocument and contentWindow
            mockIframe = document.createElement('iframe');
            mockDoc = document.implementation.createHTMLDocument();
            mockWindow = {
                addEventListener: vi.fn(),
                removeEventListener: vi.fn()
            } as unknown as Window;

            Object.defineProperty(mockIframe, 'contentDocument', {
                value: mockDoc,
                writable: true
            });
            Object.defineProperty(mockIframe, 'contentWindow', {
                value: mockWindow,
                writable: true
            });

            component.iframe = { nativeElement: mockIframe } as any;
        });

        it('should emit load event for TRADITIONAL page type', () => {
            const loadSpy = vi.spyOn(component.load, 'emit');
            component.onIframeLoad();
            expect(loadSpy).toHaveBeenCalledTimes(1);
        });

        it('should insert page content for TRADITIONAL page type', () => {
            const insertSpy = vi.spyOn(component as any, 'insertPageContent');
            component.onIframeLoad();
            expect(insertSpy).toHaveBeenCalledWith(mockPageRender, false);
        });

        it('should set SEO data for TRADITIONAL page type', () => {
            const setSeoSpy = vi.spyOn(component as any, 'setSeoData');
            component.onIframeLoad();
            expect(setSeoSpy).toHaveBeenCalledTimes(1);
        });

        it('should set srcdoc to page content on iframe load', () => {
            component.onIframeLoad();
            expect(mockIframe.srcdoc).toBe(mockPageRender);
        });

        it('should not set srcdoc if iframe element is not available', () => {
            component.iframe = undefined as any;
            component.onIframeLoad();
            expect(mockIframe.srcdoc).toBe('');
        });
    });

    describe('scroll position across re-renders', () => {
        let mockWindow: EventTarget & { scrollY: number; scrollTo: Mock };
        let currentDocument: Document;

        // Scroll the page the way a user would: move it, then let it report the scroll.
        const scrollPageTo = (y: number) => {
            mockWindow.scrollY = y;
            mockWindow.dispatchEvent(new Event('scroll'));
        };

        beforeEach(() => {
            pageTypeSignal.set(PageType.TRADITIONAL);

            const mockIframe = document.createElement('iframe');
            mockWindow = Object.assign(new EventTarget(), { scrollY: 0, scrollTo: vi.fn() });

            currentDocument = document.implementation.createHTMLDocument();

            Object.defineProperty(mockIframe, 'contentDocument', { get: () => currentDocument });
            Object.defineProperty(mockIframe, 'contentWindow', { value: mockWindow });

            component.iframe = { nativeElement: mockIframe } as any;
            component.onIframeLoad();
        });

        afterEach(() => vi.restoreAllMocks());

        it('should scroll a re-rendered page back to where the user left it', () => {
            scrollPageTo(640);
            mockWindow.scrollTo.mockClear();

            component.onIframeLoad();

            expect(mockWindow.scrollTo).toHaveBeenCalledWith({
                top: 640,
                left: 0,
                behavior: 'instant'
            });
        });

        describe('while the new document is parsed', () => {
            let frames: FrameRequestCallback[];
            const runFrame = () => frames.shift()?.(0);

            beforeEach(() => {
                frames = [];
                vi.spyOn(window, 'requestAnimationFrame').mockImplementation((callback) =>
                    frames.push(callback)
                );
            });

            it('should scroll the new document into place before it paints, then stop', () => {
                scrollPageTo(640);
                pageRenderSignal.set('<html><body>After the move</body></html>');
                component.onIframeLoad();

                // The iframe still shows the replaced document: wait.
                runFrame();
                expect(frames).toHaveLength(1);

                const parsing = {
                    body: {},
                    readyState: 'loading',
                    defaultView: { scrollY: 0, scrollTo: vi.fn() }
                };
                currentDocument = parsing as unknown as Document;
                runFrame();

                expect(parsing.defaultView.scrollTo).toHaveBeenCalledWith({
                    top: 640,
                    left: 0,
                    behavior: 'instant'
                });

                parsing.readyState = 'interactive';
                parsing.defaultView.scrollY = 640;
                runFrame();

                expect(frames).toHaveLength(0);
            });

            it('should not wait on a different page', () => {
                scrollPageTo(640);
                pageAssetSignal.set({ page: { identifier: 'page-b' } });
                pageRenderSignal.set('<html><body>Page B</body></html>');

                component.onIframeLoad();

                expect(frames).toHaveLength(0);
            });
        });

        it('should open a different page at the top', () => {
            scrollPageTo(640);
            mockWindow.scrollTo.mockClear();
            pageAssetSignal.set({ page: { identifier: 'page-b' } });

            component.onIframeLoad();

            expect(mockWindow.scrollTo).not.toHaveBeenCalled();
        });

        it('should not carry an offset back to a page after visiting another', () => {
            scrollPageTo(640);
            pageAssetSignal.set({ page: { identifier: 'page-b' } });
            component.onIframeLoad();
            pageAssetSignal.set({ page: { identifier: 'page-a' } });
            mockWindow.scrollTo.mockClear();

            component.onIframeLoad();

            expect(mockWindow.scrollTo).not.toHaveBeenCalled();
        });
    });

    describe('handleInlineScripts', () => {
        afterEach(() => vi.useRealTimers());

        let mockIframe: HTMLIFrameElement;
        let mockWindow: Window;
        let captureClickHandler: ((e: MouseEvent) => void) | undefined;
        let bubbleClickHandler: ((e: MouseEvent) => void) | undefined;
        /** Everything that listens to a double-click in the page. */
        let doubleClickHandlers: Set<(e: MouseEvent) => void>;

        const doubleClick = (target: HTMLElement): MouseEvent => {
            const event = createClickWithTarget(target);
            [...doubleClickHandlers].forEach((handler) => handler(event));

            return event;
        };

        beforeEach(() => {
            mockIframe = document.createElement('iframe');
            captureClickHandler = undefined;
            bubbleClickHandler = undefined;
            doubleClickHandlers = new Set();

            mockWindow = {
                addEventListener: vi
                    .fn()
                    .mockImplementation(
                        (
                            event: string,
                            handler: (e: MouseEvent) => void,
                            options?: boolean | AddEventListenerOptions
                        ) => {
                            if (event === 'dblclick') {
                                doubleClickHandlers.add(handler);
                            }

                            if (event !== 'click') return;

                            const isCapture =
                                typeof options === 'object' && options?.capture === true;

                            if (isCapture) {
                                captureClickHandler = handler;
                            } else {
                                bubbleClickHandler = handler;
                            }
                        }
                    ),
                removeEventListener: vi.fn((event: string, handler: (e: MouseEvent) => void) => {
                    if (event === 'dblclick') {
                        doubleClickHandlers.delete(handler);
                    }
                })
            } as unknown as Window;

            Object.defineProperty(mockIframe, 'contentWindow', {
                value: mockWindow,
                writable: true
            });

            component.iframe = { nativeElement: mockIframe } as any;
        });

        function createClickWithTarget(element: HTMLElement): MouseEvent {
            const ev = new MouseEvent('click', { bubbles: true });
            Object.defineProperty(ev, 'target', { value: element, writable: false });
            return ev;
        }

        it('should subscribe to click events on iframe window', () => {
            (mockWindow.addEventListener as Mock).mockClear();
            (component as any).handleInlineScripts(false);
            expect(mockWindow.addEventListener).toHaveBeenCalled();
            expect((mockWindow.addEventListener as Mock).mock.calls[0][0]).toBe('click');
            expect(typeof (mockWindow.addEventListener as Mock).mock.calls[0][1]).toBe('function');
        });

        it('should subscribe on the capture phase, not the bubble phase', () => {
            // Capture traverses window -> document -> ... -> target, so a
            // listener on `window` always runs first. Bubble traverses the
            // reverse, letting a page-owned listener on a node closer to the
            // target (e.g. `document`) run before this one regardless of
            // registration order — the exact gap that let a page's own
            // click-delegation script win the race and navigate the iframe
            // natively, bypassing the SPA (dotCMS/core#37961).
            (mockWindow.addEventListener as Mock).mockClear();
            (component as any).handleInlineScripts(false);
            const options = (mockWindow.addEventListener as Mock).mock.calls[0][2];
            expect(options).toEqual(expect.objectContaining({ capture: true }));
        });

        it('should stop propagation for a click that resolves to a link', () => {
            // Confirms the narrowed condition (QA regression fix, see below)
            // still protects the original scenario (dotCMS/core#37961): a
            // click that resolves to a real link — including via
            // resolveClickedAnchor's pointer-events:none descendant fallback,
            // e.g. a delegate wrapper around a link a page's own router
            // treats as "this click means navigate" — must never reach the
            // page's own bubble-phase handlers, or that handler could
            // perform its own `location.href` navigation and bypass the SPA.
            (component as any).handleInlineScripts(false);

            const linkTarget = document.createElement('a');
            linkTarget.setAttribute('href', '/some-page');
            const clickEvent = createClickWithTarget(linkTarget);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).toHaveBeenCalled();
        });

        it('should not stop propagation for a click that does not resolve to a link or an editable target', () => {
            // Regression test: QA verification on dotCMS/core#37961 failed
            // the first version of this fix — stopping every unrecognized
            // click, not just link clicks, silenced page-owned, non-navigating
            // UI in the editor preview. Repro'd with a real Usercentrics
            // cookie-consent dialog: its Accept/Reject buttons stopped
            // responding, because neither is a link nor one of this iframe's
            // own four target types. Only a click that resolves to a link
            // needs stopping.
            (component as any).handleInlineScripts(false);

            const plainDiv = document.createElement('div');
            const clickEvent = createClickWithTarget(plainDiv);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should not stop propagation for a click on a hash-only anchor', () => {
            // Regression test: a second QA verification round on
            // dotCMS/core#37961 failed the link-scoped fix above — `#…`
            // anchors never navigate anywhere, but still counted as
            // `hasLink`, so a page's own link-shaped toggle (an inline
            // `onclick` accordion, a Bootstrap-style `data-toggle="collapse"`
            // delegate on `document`) never got the click.
            // The hash branch (below the stopPropagation check) still runs
            // and scrolls the iframe, hence the document/scrollTo stubs.
            Object.assign(mockWindow, {
                document: document.implementation.createHTMLDocument(),
                scrollTo: vi.fn()
            });
            (component as any).handleInlineScripts(false);

            const hashLink = document.createElement('a');
            hashLink.setAttribute('href', '#panel');
            const clickEvent = createClickWithTarget(hashLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should not stop propagation for a click on a javascript:-href anchor', () => {
            // Same QA regression as the hash-only case above: `javascript:…`
            // is a page's own click handler invoked via the href itself
            // (instead of a real `onclick`/listener), not a navigation —
            // e.g. `<a href="javascript:void(0)" onclick="toggle()">`.
            (component as any).handleInlineScripts(false);

            const jsVoidLink = document.createElement('a');
            jsVoidLink.setAttribute('href', 'javascript:void(0)');
            const clickEvent = createClickWithTarget(jsVoidLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should not stop propagation for a link click inside a block-editor inline-edit target', () => {
            // Regression test for the block-editor inline-editing regression
            // introduced while fixing dotCMS/core#37961: the `@dotcms/uve` SDK
            // wires block-editor fields with its own bubble-phase `click`
            // listener directly on the [data-block-editor-content] node. Since
            // this listener runs on `window` during the capture phase — before
            // the event ever reaches that node — stopping propagation here
            // (even for a click that resolves to a link, e.g. one embedded in
            // the block's rich content) would prevent the SDK's handler from
            // ever firing, silently breaking block-editor inline editing.
            (component as any).handleInlineScripts(false);

            const blockEditorWrapper = document.createElement('div');
            blockEditorWrapper.setAttribute('data-block-editor-content', '');
            const embeddedLink = document.createElement('a');
            embeddedLink.setAttribute('href', '/page');
            blockEditorWrapper.appendChild(embeddedLink);
            const clickEvent = createClickWithTarget(embeddedLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should not stop propagation for a link click inside a WYSIWYG [data-mode] inline-edit target', () => {
            // Regression test: TinyMCE (configured `inline: true` in
            // inline-edit.service.ts) binds its content click dispatch
            // directly on the editable [data-mode] node itself
            // (`editor.getBody()`). Stopping propagation here — even for a
            // click that resolves to a link embedded in the field's rich
            // text — would prevent that native click from ever reaching the
            // editable element, breaking selection/click-reactive behavior
            // inside the WYSIWYG field.
            (component as any).handleInlineScripts(false);

            const wysiwygWrapper = document.createElement('div');
            wysiwygWrapper.setAttribute('data-mode', 'edit');
            const embeddedLink = document.createElement('a');
            embeddedLink.setAttribute('href', '/page');
            wysiwygWrapper.appendChild(embeddedLink);
            const clickEvent = createClickWithTarget(embeddedLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it("should not stop propagation for a link click on TinyMCE's own floating toolbar UI", () => {
            // Regression test: TinyMCE's UI framework (modern skin,
            // classPrefix "mce-") renders every control — toolbar, buttons,
            // menus — with an id prefixed "mceu_", and that floating toolbar
            // is appended to <body> as a SIBLING of the editable [data-mode]
            // node, not a descendant of it. Its buttons wire native click
            // listeners directly on themselves, so stopping propagation at
            // the window capture phase would silently break every toolbar
            // button (Bold, Italic, Link, etc.) even though the click never
            // lands inside [data-mode].
            (component as any).handleInlineScripts(false);

            const toolbarButton = document.createElement('button');
            toolbarButton.setAttribute('id', 'mceu_42');
            const embeddedLink = document.createElement('a');
            embeddedLink.setAttribute('href', '/page');
            toolbarButton.appendChild(embeddedLink);
            const clickEvent = createClickWithTarget(embeddedLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should not stop propagation for a link click on a dotCMS contentlet selection target', () => {
            // Regression test (CRITICAL): the `@dotcms/uve` SDK's
            // onContentletClicked() binds its own capture-phase click listener
            // on `document.documentElement`, not `window`, to drive contentlet
            // selection (libs/sdk/uve/src/internal/events.ts). Since capture
            // traverses window -> document -> documentElement -> ... -> target,
            // this component's window-level listener runs first; stopping
            // propagation there — even for a click that resolves to a link —
            // would prevent the SDK's listener from ever seeing the click,
            // breaking contentlet selection on every traditional (VTL) page.
            (component as any).handleInlineScripts(false);

            const contentletWrapper = document.createElement('div');
            contentletWrapper.setAttribute('data-dot-object', 'contentlet');
            const embeddedLink = document.createElement('a');
            embeddedLink.setAttribute('href', '/page');
            contentletWrapper.appendChild(embeddedLink);
            const clickEvent = createClickWithTarget(embeddedLink);
            const stopPropagationSpy = vi.spyOn(clickEvent, 'stopPropagation');

            captureClickHandler?.(clickEvent);

            expect(stopPropagationSpy).not.toHaveBeenCalled();
        });

        it('should defer internalNav for a link inside a contentlet to the bubble-phase listener', () => {
            vi.useFakeTimers();
            // Regression test (HIGH): onContentletClicked() (events.ts) selects
            // a contentlet on the first click — calling its own
            // preventDefault()+stopPropagation() on document.documentElement —
            // and only lets a second click on the already-selected contentlet
            // continue. Emitting internalNav from the capture-phase listener
            // unconditionally for a link inside a contentlet would race ahead
            // of that decision and navigate on the first click instead of
            // letting the SDK select. The capture listener must stay silent for
            // this exact case; the plain bubble-phase listener (which only
            // ever runs after the SDK's capture listener has acted) is the one
            // that should emit.
            (component as any).handleInlineScripts(false);

            const contentletLink = document.createElement('a');
            contentletLink.setAttribute('href', '/blog/some-post');
            const contentletWrapper = document.createElement('div');
            contentletWrapper.setAttribute('data-dot-object', 'contentlet');
            contentletWrapper.appendChild(contentletLink);

            const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
            const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

            captureClickHandler?.(createClickWithTarget(contentletLink));
            expect(internalNavSpy).not.toHaveBeenCalled();
            expect(inlineEditingSpy).not.toHaveBeenCalled();

            bubbleClickHandler?.(createClickWithTarget(contentletLink));
            vi.advanceTimersByTime(300);
            expect(internalNavSpy).toHaveBeenCalledTimes(1);
            expect(inlineEditingSpy).not.toHaveBeenCalled();
        });

        it('should defer to the bubble-phase listener for a pointer-events-disabled link inside a contentlet, resolving the descendant anchor', () => {
            vi.useFakeTimers();
            // Combines both fixes: a `.nav-row`-style wrapper (the click's
            // real target, since a `pointer-events: none` anchor always
            // hit-tests to its wrapper) nested inside a contentlet. Same
            // defer-to-bubble timing as the plain-link case above, but the
            // href must be resolved from the descendant anchor, not an
            // ancestor one.
            (component as any).handleInlineScripts(false);

            const contentletLink = document.createElement('a');
            contentletLink.setAttribute('href', '/qa-a');
            contentletLink.style.pointerEvents = 'none';
            const navRow = document.createElement('div');
            navRow.className = 'nav-row';
            navRow.appendChild(contentletLink);
            const contentletWrapper = document.createElement('div');
            contentletWrapper.setAttribute('data-dot-object', 'contentlet');
            contentletWrapper.appendChild(navRow);

            const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
            const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

            captureClickHandler?.(createClickWithTarget(navRow));
            expect(internalNavSpy).not.toHaveBeenCalled();
            expect(inlineEditingSpy).not.toHaveBeenCalled();

            bubbleClickHandler?.(createClickWithTarget(navRow));
            vi.advanceTimersByTime(300);
            expect(internalNavSpy).toHaveBeenCalledTimes(1);
            expect(inlineEditingSpy).not.toHaveBeenCalled();
        });

        it('should not defer a javascript:-href anchor inside a contentlet to the bubble-phase listener', () => {
            // The bubble-phase listener applies the same navigability check as
            // the capture-phase one above — a `javascript:…` href inside a
            // contentlet is page-owned UI, not a second click confirming
            // navigation, so neither listener should ever emit for it.
            (component as any).handleInlineScripts(false);

            const contentletLink = document.createElement('a');
            contentletLink.setAttribute('href', 'javascript:void(0)');
            const contentletWrapper = document.createElement('div');
            contentletWrapper.setAttribute('data-dot-object', 'contentlet');
            contentletWrapper.appendChild(contentletLink);

            const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
            const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

            bubbleClickHandler?.(createClickWithTarget(contentletLink));

            expect(internalNavSpy).not.toHaveBeenCalled();
            expect(inlineEditingSpy).not.toHaveBeenCalled();
        });

        it('should emit internalNav on click', () => {
            const internalNavSpy = vi.spyOn(component.internalNav, 'emit');

            (component as any).handleInlineScripts(false);

            const linkTarget = document.createElement('a');
            linkTarget.setAttribute('href', '/test');
            const clickEvent = createClickWithTarget(linkTarget);
            captureClickHandler?.(clickEvent);

            expect(internalNavSpy).toHaveBeenCalledWith(clickEvent);
        });

        describe('double-click', () => {
            /** A link in text that is edited in place, in a contentlet that is already selected. */
            const buildEditableLink = () => {
                const contentlet = document.createElement('div');
                contentlet.dataset['dotObject'] = 'contentlet';
                contentlet.innerHTML = '<p data-mode="full"><a href="/blog">Blog</a></p>';

                return contentlet.querySelector('a') as HTMLElement;
            };

            it('should edit the text in place', () => {
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');
                (component as any).handleInlineScripts(false);

                const event = doubleClick(buildEditableLink());

                expect(inlineEditingSpy).toHaveBeenCalledWith(event);
            });

            it('should do nothing on content without a field to edit in place', () => {
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');
                (component as any).handleInlineScripts(false);

                doubleClick(document.createElement('p'));

                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not follow the link that its first click is on', () => {
                vi.useFakeTimers();
                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                (component as any).handleInlineScripts(false);
                const link = buildEditableLink();
                const click = createClickWithTarget(link);
                const preventDefaultSpy = vi.spyOn(click, 'preventDefault');

                bubbleClickHandler?.(click);
                doubleClick(link);
                vi.advanceTimersByTime(1000);

                expect(preventDefaultSpy).toHaveBeenCalled();
                expect(internalNavSpy).not.toHaveBeenCalled();
            });
        });

        it('should inject inline edit when enabled', () => {
            (component as any).handleInlineScripts(true);
            expect(mockInlineEditService.injectInlineEdit).toHaveBeenCalledWith(component.iframe);
        });

        it('should remove inline edit when disabled', () => {
            (component as any).handleInlineScripts(false);
            expect(mockInlineEditService.removeInlineEdit).toHaveBeenCalledWith(component.iframe);
        });

        it('should not handle scripts if contentWindow is not available', () => {
            (mockInlineEditService.injectInlineEdit as Mock).mockClear();
            component.iframe = undefined as any;
            (component as any).handleInlineScripts(true);
            expect(mockInlineEditService.injectInlineEdit).not.toHaveBeenCalled();
        });

        describe('click filter', () => {
            let doc: Document;

            beforeEach(() => {
                doc = document.implementation.createHTMLDocument();
                Object.assign(mockWindow, { document: doc, scrollTo: vi.fn(), scrollY: 0 });
                (component as any).handleInlineScripts(false);
            });

            it('should emit internalNav, and not inlineEditing, when click target is inside an anchor with href', () => {
                const a = doc.createElement('a');
                a.setAttribute('href', '/some-page');
                const span = doc.createElement('span');
                a.appendChild(span);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(span));

                expect(internalNavSpy).toHaveBeenCalledTimes(1);
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should emit internalNav, and not inlineEditing, when click target is an anchor with href', () => {
                const a = doc.createElement('a');
                a.setAttribute('href', '/page');

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(a));

                expect(internalNavSpy).toHaveBeenCalledTimes(1);
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should emit internalNav, and not inlineEditing, when the click lands on a wrapper around a single pointer-events-none descendant anchor', () => {
                // Mirrors a real pattern: an anchor styled `pointer-events: none`,
                // with a page-authored wrapper div making it clickable instead
                // (confirmed live in dotCMS/core#37962's follow-up: hit-testing
                // such an anchor always resolves to the wrapper, never the
                // anchor itself, however precisely the click lands).
                const wrapper = doc.createElement('div');
                const a = doc.createElement('a');
                a.setAttribute('href', '/page');
                a.style.pointerEvents = 'none';
                wrapper.appendChild(a);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(wrapper));

                expect(internalNavSpy).toHaveBeenCalledTimes(1);
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when the click lands on a large container that merely happens to contain one normal, clickable link', () => {
                // Regression test (MEDIUM, review feedback on #37962): without
                // the pointer-events check, clicking padding/whitespace inside
                // any container with exactly one descendant anchor — a card, a
                // section, a footer — would wrongly resolve to that anchor and
                // navigate, even though the click landed nowhere near it and
                // the anchor was always perfectly clickable on its own.
                const wrapper = doc.createElement('div');
                const a = doc.createElement('a');
                a.setAttribute('href', '/unrelated-page');
                wrapper.appendChild(a);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(wrapper));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when the click lands on a wrapper with more than one descendant anchor', () => {
                const wrapper = doc.createElement('div');
                const a1 = doc.createElement('a');
                a1.setAttribute('href', '/page-1');
                const a2 = doc.createElement('a');
                a2.setAttribute('href', '/page-2');
                wrapper.append(a1, a2);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(wrapper));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when a single click is on a field with data-mode', () => {
                const div = doc.createElement('div');
                div.dataset['mode'] = 'edit';

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(div));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when a single click is inside [data-mode]', () => {
                const wrapper = doc.createElement('div');
                wrapper.setAttribute('data-mode', 'edit');
                const inner = doc.createElement('span');
                wrapper.appendChild(inner);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(inner));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when click target is a plain element (no link, no data-mode)', () => {
                const div = doc.createElement('div');

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(div));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit when click target is inside an anchor without href', () => {
                const a = doc.createElement('a');
                const span = doc.createElement('span');
                a.appendChild(span);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(span));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit for hash-only anchors', () => {
                const a = doc.createElement('a');
                a.setAttribute('href', '#page-section');

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(a));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            // The srcdoc's base URL is the admin's, so a browser-handled
            // "#section" would load the admin inside the canvas.
            it('should cancel a hash-only anchor and scroll the iframe to its target', () => {
                const target = doc.createElement('div');
                target.id = 'page-section';
                target.getBoundingClientRect = () => ({ top: 320 }) as DOMRect;
                doc.body.appendChild(target);
                const a = doc.createElement('a');
                a.setAttribute('href', '#page-section');
                const click = createClickWithTarget(a);
                const preventDefaultSpy = vi.spyOn(click, 'preventDefault');

                captureClickHandler?.(click);

                expect(preventDefaultSpy).toHaveBeenCalled();
                expect(mockWindow.scrollTo).toHaveBeenCalledWith({ top: 320, left: 0 });
            });

            // Anchor links are commonly placed inside an editable contentlet area
            // (`[data-mode]`). Without this guard the OR check below would still
            // emit inlineEditing for the click and trigger a TinyMCE init.
            it('should not emit for hash-only anchors nested inside [data-mode]', () => {
                const wrapper = doc.createElement('div');
                wrapper.setAttribute('data-mode', 'edit');
                const a = doc.createElement('a');
                a.setAttribute('href', '#page-section');
                wrapper.appendChild(a);

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(a));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });

            it('should not emit for javascript:-href anchors', () => {
                // Regression test: a `javascript:…` href never navigates —
                // it's a page's own click handler invoked via the href itself
                // — so, unlike a real link, a click on one should neither
                // stop propagation (covered above) nor be treated as
                // navigation here.
                const a = doc.createElement('a');
                a.setAttribute('href', 'javascript:void(0)');

                const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
                const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');

                captureClickHandler?.(createClickWithTarget(a));

                expect(internalNavSpy).not.toHaveBeenCalled();
                expect(inlineEditingSpy).not.toHaveBeenCalled();
            });
        });
    });

    describe('setSeoData', () => {
        let mockIframe: HTMLIFrameElement;
        let mockDoc: Document;

        beforeEach(() => {
            mockIframe = document.createElement('iframe');
            mockDoc = document.implementation.createHTMLDocument();

            Object.defineProperty(mockIframe, 'contentDocument', {
                value: mockDoc,
                writable: true
            });

            component.iframe = { nativeElement: mockIframe } as any;
        });

        it('should get meta tags results', () => {
            (component as any).setSeoData();
            expect(mockDotSeoMetaTagsService.getMetaTagsResults).toHaveBeenCalledWith(mockDoc);
        });

        it('should get OG tags', () => {
            (component as any).setSeoData();
            expect(mockDotSeoMetaTagsUtilService.getMetaTags).toHaveBeenCalledWith(mockDoc);
        });

        it('should set OG tags and results in store in a single update', () => {
            (component as any).setSeoData();
            expect(mockUVEStore.setSeoData).toHaveBeenCalledTimes(1);
            expect(mockUVEStore.setSeoData).toHaveBeenCalledWith({
                ogTags: mockOgTags,
                ogTagsResults: mockSeoResults
            });
        });

        it('should not set SEO data if iframe element is not available', () => {
            (mockDotSeoMetaTagsService.getMetaTagsResults as Mock).mockClear();
            component.iframe = undefined as any;
            (component as any).setSeoData();
            expect(mockDotSeoMetaTagsService.getMetaTagsResults).not.toHaveBeenCalled();
        });

        it('should not set SEO data if contentDocument is not available', () => {
            (mockDotSeoMetaTagsService.getMetaTagsResults as Mock).mockClear();
            Object.defineProperty(mockIframe, 'contentDocument', {
                value: null,
                writable: true
            });
            (component as any).setSeoData();
            expect(mockDotSeoMetaTagsService.getMetaTagsResults).not.toHaveBeenCalled();
        });
    });

    describe('insertPageContent – de-duplicate writes', () => {
        let mockIframe: HTMLIFrameElement;
        let mockWindow: Window;

        beforeEach(() => {
            pageTypeSignal.set(PageType.TRADITIONAL);

            mockIframe = document.createElement('iframe');
            mockWindow = {
                addEventListener: vi.fn(),
                removeEventListener: vi.fn()
            } as unknown as Window;

            Object.defineProperty(mockIframe, 'contentWindow', {
                value: mockWindow,
                writable: true
            });

            component.iframe = { nativeElement: mockIframe } as any;
        });

        it('should leave the iframe empty until the page arrives', () => {
            pageRenderSignal.set(undefined as unknown as string);

            component.onIframeLoad();

            expect(mockIframe.hasAttribute('srcdoc')).toBe(false);
        });

        it('should set srcdoc to content on the first call', () => {
            component.onIframeLoad();
            expect(mockIframe.srcdoc).toBe(mockPageRender);
        });

        it('should skip srcdoc assignment on re-entrant calls with the same src and content', () => {
            component.onIframeLoad(); // first write — srcdoc = mockPageRender
            mockIframe.srcdoc = 'SENTINEL'; // manually change to detect re-assignment
            component.onIframeLoad(); // same key — should not overwrite

            expect(mockIframe.srcdoc).toBe('SENTINEL');
        });

        it('should re-write srcdoc when content changes (real-time canvas update)', () => {
            const updatedRender = '<html><body>Updated Content</body></html>';
            component.onIframeLoad();
            pageRenderSignal.set(updatedRender);
            component.onIframeLoad();

            expect(mockIframe.srcdoc).toBe(updatedRender);
        });

        it('should re-write srcdoc when src changes (page navigation)', () => {
            component.onIframeLoad();
            spectator.setInput('src', 'https://example.com/new-page');
            component.onIframeLoad();

            // Content is the same but the key changed (different src) — re-write
            expect(mockIframe.srcdoc).toBe(mockPageRender);
        });

        it('should re-write srcdoc when src is a new object reference with the same stringified value (traditional-page reset)', () => {
            // Mirrors withEditor.ts's $iframeURL: TRADITIONAL pages always feed a
            // brand-new `String('')` object on every load — even a re-navigation to
            // the same page with byte-identical content — to force a native iframe
            // reset. The dedup guard must not be fooled by two distinct String
            // objects that stringify to the same value; otherwise the native reset
            // wipes the iframe and the srcdoc write is wrongly skipped, leaving the
            // canvas permanently blank (issue #37327).
            spectator.setInput('src', new String('') as unknown as string);
            component.onIframeLoad();
            expect(mockIframe.srcdoc).toBe(mockPageRender);

            mockIframe.srcdoc = 'SENTINEL';
            spectator.setInput('src', new String('') as unknown as string);
            component.onIframeLoad();

            expect(mockIframe.srcdoc).toBe(mockPageRender);
        });

        it('should still call handleInlineScripts on de-duplicated calls', () => {
            const handleSpy = vi.spyOn(component as any, 'handleInlineScripts');
            component.onIframeLoad();
            component.onIframeLoad();

            // handleInlineScripts must run on every call, not just srcdoc writes
            expect(handleSpy).toHaveBeenCalledTimes(2);
        });
    });

    describe('Effect - $isTraditionalPageEffect', () => {
        let mockIframe: HTMLIFrameElement;
        let mockDoc: Document;

        beforeEach(() => {
            mockIframe = document.createElement('iframe');
            mockDoc = document.implementation.createHTMLDocument();

            Object.defineProperty(mockIframe, 'contentDocument', {
                value: mockDoc,
                writable: true
            });

            component.iframe = { nativeElement: mockIframe } as any;
        });

        it('should insert page content when pageType changes to TRADITIONAL', () => {
            const insertSpy = vi.spyOn(component as any, 'insertPageContent');
            pageTypeSignal.set(PageType.TRADITIONAL);
            spectator.detectChanges();
            expect(insertSpy).toHaveBeenCalled();
        });

        it('should not insert page content when pageType is HEADLESS', () => {
            const insertSpy = vi.spyOn(component as any, 'insertPageContent');
            spectator.detectChanges();
            expect(insertSpy).not.toHaveBeenCalled();
        });
    });

    describe('height of the page on the canvas', () => {
        it('should follow it on a page the editor can read, and only there', () => {
            const page = document.implementation.createHTMLDocument();
            const frame = component['iframe']?.nativeElement as HTMLIFrameElement;
            Object.defineProperty(frame, 'contentDocument', { value: page });
            const observe = vi.spyOn(ResizeObserver.prototype, 'observe');
            $viewIsCanvas.set(true);
            component.onIframeLoad();
            expect(observe).not.toHaveBeenCalled();

            pageTypeSignal.set(PageType.TRADITIONAL);
            component.onIframeLoad();
            expect(observe).toHaveBeenCalledWith(page.body);

            observe.mockClear();
            $viewIsCanvas.set(false);
            component.onIframeLoad();
            expect(observe).not.toHaveBeenCalled();
        });

        it('should stop following a page when another one replaces it', () => {
            const page = document.implementation.createHTMLDocument();
            const pageWindow = new EventTarget();
            Object.defineProperty(page, 'defaultView', { value: pageWindow });
            const frame = component['iframe']?.nativeElement as HTMLIFrameElement;
            Object.defineProperty(frame, 'contentDocument', { value: page });
            pageTypeSignal.set(PageType.TRADITIONAL);
            $viewIsCanvas.set(true);
            component.onIframeLoad();
            const disconnect = vi.spyOn(ResizeObserver.prototype, 'disconnect');

            pageWindow.dispatchEvent(new Event('pagehide'));

            expect(disconnect).toHaveBeenCalledTimes(1);
        });
    });

    describe('Output Events', () => {
        it('should emit load event', () => {
            const loadSpy = vi.spyOn(component.load, 'emit');
            component.onIframeLoad();
            expect(loadSpy).toHaveBeenCalledTimes(1);
        });

        it('should emit internalNav event', () => {
            const mockEvent = new MouseEvent('click');
            const internalNavSpy = vi.spyOn(component.internalNav, 'emit');
            component.internalNav.emit(mockEvent);
            expect(internalNavSpy).toHaveBeenCalledWith(mockEvent);
        });

        it('should emit inlineEditing event', () => {
            const mockEvent = new MouseEvent('click');
            const inlineEditingSpy = vi.spyOn(component.inlineEditing, 'emit');
            component.inlineEditing.emit(mockEvent);
            expect(inlineEditingSpy).toHaveBeenCalledWith(mockEvent);
        });
    });
});
