import { vi } from 'vitest';

import { openFramedWorker, SANDBOX_FRAME_CSP, type FrameHost } from './frame-channel';

/** A stand-in for the page: one iframe, the window's message listeners, what reaches the frame. */
function fakePage() {
    const listeners = new Set<(event: MessageEvent) => void>();
    const toFrame: Array<{ message: unknown; targetOrigin: string }> = [];
    const frameWindow = {
        postMessage: (message: unknown, targetOrigin: string) =>
            toFrame.push({ message, targetOrigin })
    };
    const attributes = new Map<string, string>();
    const iframe = {
        srcdoc: '',
        style: {} as Record<string, string>,
        contentWindow: frameWindow,
        setAttribute: (name: string, value: string) => attributes.set(name, value),
        getAttribute: (name: string) => attributes.get(name) ?? null,
        remove: vi.fn()
    };
    const appended: unknown[] = [];
    const host = {
        document: {
            createElement: (tag: string) => {
                expect(tag).toBe('iframe');
                return iframe;
            },
            body: { appendChild: (node: unknown) => appended.push(node) }
        },
        addEventListener: (_type: string, listener: (event: MessageEvent) => void) =>
            listeners.add(listener),
        removeEventListener: (_type: string, listener: (event: MessageEvent) => void) =>
            listeners.delete(listener)
    } as unknown as FrameHost;

    /** Delivers a message to the page's listeners as if `source` had posted it. */
    const emit = (source: unknown, data: unknown) => {
        for (const listener of [...listeners]) {
            listener({ source, data } as MessageEvent);
        }
    };

    return { host, iframe, frameWindow, toFrame, appended, listeners, emit };
}

/** What the frame's bootstrap posts to the page. */
const fromFrame = (kind: string, data?: unknown) => ({ dotcmsSandbox: 1, kind, data });

describe('the sandbox frame', () => {
    const handlers = () => ({ onMessage: vi.fn(), onError: vi.fn() });

    it('runs scripts only: no allow-same-origin, so the frame has an opaque origin and no cookie', () => {
        const page = fakePage();

        openFramedWorker('/* harness */', handlers(), page.host);

        expect(page.iframe.getAttribute('sandbox')).toBe('allow-scripts');
        expect(page.appended).toEqual([page.iframe]);
    });

    it('gives the frame a CSP that denies every network request', () => {
        const page = fakePage();

        openFramedWorker('/* harness */', handlers(), page.host);

        expect(page.iframe.srcdoc).toContain(
            `<meta http-equiv="Content-Security-Policy" content="${SANDBOX_FRAME_CSP}">`
        );
        const directives = SANDBOX_FRAME_CSP.split(';').map((d) => d.trim());
        expect(directives).toContain("default-src 'none'");
        expect(directives).toContain("connect-src 'none'");
        // Scripts and workers only from inline code and blobs: nothing on any network origin.
        expect(SANDBOX_FRAME_CSP).not.toMatch(/https?:|'self'|\*/);
        // No string ever becomes code: `(0, eval)("imp" + "ort(url)")` is refused by the browser.
        expect(SANDBOX_FRAME_CSP).not.toContain("'unsafe-eval'");
    });

    it('boots the worker once the frame is ready, then delivers what was posted before', () => {
        const page = fakePage();
        const channel = openFramedWorker('/* harness */', handlers(), page.host);

        channel.post({ type: 'init' });
        expect(page.toFrame).toEqual([]);

        page.emit(page.frameWindow, fromFrame('ready'));

        expect(page.toFrame.map(({ message }) => message)).toEqual([
            { dotcmsSandbox: 1, kind: 'boot', data: '/* harness */' },
            { dotcmsSandbox: 1, kind: 'message', data: { type: 'init' } }
        ]);
    });

    it('passes the worker messages and errors the frame relays up to the sandbox', () => {
        const page = fakePage();
        const on = handlers();
        openFramedWorker('/* harness */', on, page.host);

        page.emit(page.frameWindow, fromFrame('message', { type: 'ready' }));
        page.emit(page.frameWindow, fromFrame('error', 'boom'));

        expect(on.onMessage).toHaveBeenCalledWith({ type: 'ready' });
        expect(on.onError).toHaveBeenCalledWith('boom');
    });

    it('ignores a message from any window but its own frame, however it is shaped', () => {
        const page = fakePage();
        const on = handlers();
        openFramedWorker('/* harness */', on, page.host);
        const otherWindow = { postMessage: vi.fn() };

        page.emit(otherWindow, fromFrame('ready'));
        page.emit(otherWindow, fromFrame('message', { type: 'result', success: true }));
        page.emit(otherWindow, fromFrame('error', 'forged'));
        page.emit(null, fromFrame('message', { type: 'result', success: true }));

        expect(page.toFrame).toEqual([]);
        expect(on.onMessage).not.toHaveBeenCalled();
        expect(on.onError).not.toHaveBeenCalled();
    });

    it('ignores a message from its frame that is not on the sandbox channel', () => {
        const page = fakePage();
        const on = handlers();
        openFramedWorker('/* harness */', on, page.host);

        page.emit(page.frameWindow, { type: 'result', success: true });
        page.emit(page.frameWindow, 'ready');
        page.emit(page.frameWindow, { dotcmsSandbox: 1, kind: 'other' });

        expect(on.onMessage).not.toHaveBeenCalled();
        expect(page.toFrame).toEqual([]);
    });

    it('removes the frame and stops listening when closed', () => {
        const page = fakePage();
        const on = handlers();
        const channel = openFramedWorker('/* harness */', on, page.host);
        page.emit(page.frameWindow, fromFrame('ready'));

        channel.close();
        page.emit(page.frameWindow, fromFrame('message', { type: 'result', success: true }));
        channel.post({ type: 'execute' });

        expect(page.iframe.remove).toHaveBeenCalledTimes(1);
        expect(page.listeners.size).toBe(0);
        expect(on.onMessage).not.toHaveBeenCalled();
        expect(page.toFrame.map(({ message }) => message)).toEqual([
            { dotcmsSandbox: 1, kind: 'boot', data: '/* harness */' }
        ]);
    });

    it('closes once, however often it is asked', () => {
        const page = fakePage();
        const channel = openFramedWorker('/* harness */', handlers(), page.host);

        channel.close();
        channel.close();

        expect(page.iframe.remove).toHaveBeenCalledTimes(1);
    });
});
