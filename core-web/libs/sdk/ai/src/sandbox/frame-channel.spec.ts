import { vi } from 'vitest';

import vm from 'node:vm';

import {
    openFramedWorker,
    SANDBOX_FRAME_CSP,
    SANDBOX_FRAME_DOCUMENT,
    type FrameHost
} from './frame-channel';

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

/**
 * The script inside {@link SANDBOX_FRAME_DOCUMENT}, run in `node:vm` with a fake `parent`,
 * `Worker`, `Blob` and `URL.createObjectURL`: what the frame itself does with the messages it
 * gets. The page side is covered above.
 */
describe('the sandbox frame document', () => {
    const script = () => {
        const match = /<script>([\s\S]*)<\/script>/.exec(SANDBOX_FRAME_DOCUMENT);
        if (!match) {
            throw new Error('SANDBOX_FRAME_DOCUMENT has no script');
        }

        return match[1];
    };

    class FakeWorker {
        static started: FakeWorker[] = [];
        static failWith: Error | null = null;
        readonly posted: unknown[] = [];
        onmessage: ((event: { data: unknown }) => void) | null = null;
        onerror: ((event: { message?: string; preventDefault: () => void }) => void) | null = null;

        constructor(readonly url: string) {
            if (FakeWorker.failWith) {
                throw FakeWorker.failWith;
            }
            FakeWorker.started.push(this);
        }

        postMessage(data: unknown) {
            this.posted.push(data);
        }
    }

    /** Runs the frame script; returns what it sent its parent and a way to message it. */
    const runFrame = () => {
        FakeWorker.started = [];
        const sent: Array<{ kind: string; data?: unknown }> = [];
        const blobs: string[] = [];
        let listener: ((event: { source: unknown; data: unknown }) => void) | undefined;
        const parent = {
            postMessage: (message: { dotcmsSandbox: number; kind: string; data?: unknown }) =>
                sent.push({ kind: message.kind, data: message.data })
        };

        vm.runInNewContext(script(), {
            parent,
            addEventListener: (_type: string, fn: typeof listener) => (listener = fn),
            Blob: class {
                constructor(parts: string[]) {
                    blobs.push(parts.join(''));
                }
            },
            URL: { createObjectURL: () => `blob:frame/${blobs.length}` },
            Worker: FakeWorker
        });

        const fromParent = (kind: string, data?: unknown, source: unknown = parent) =>
            listener?.({ source, data: { dotcmsSandbox: 1, kind, data } });

        return {
            sent,
            blobs,
            fromParent,
            emit: (source: unknown, data: unknown) => listener?.({ source, data })
        };
    };

    afterEach(() => {
        FakeWorker.failWith = null;
    });

    it('tells its parent it is ready, and boots the worker from the code it is given', () => {
        const frame = runFrame();

        frame.fromParent('boot', '/* harness */');

        expect(frame.sent).toEqual([{ kind: 'ready', data: undefined }]);
        expect(frame.blobs).toEqual(['/* harness */']);
        expect(FakeWorker.started.map((worker) => worker.url)).toEqual(['blob:frame/1']);
    });

    it('takes messages from its parent window only, on the sandbox channel only', () => {
        const frame = runFrame();
        const otherWindow = {};

        frame.fromParent('boot', '/* forged */', otherWindow);
        frame.emit(otherWindow, { dotcmsSandbox: 1, kind: 'boot', data: '/* forged */' });
        frame.emit({}, 'boot');
        frame.fromParent('message', { type: 'execute' });

        expect(FakeWorker.started).toEqual([]);

        frame.fromParent('boot', '/* harness */');
        frame.fromParent('message', { type: 'execute' }, otherWindow);
        frame.fromParent('message', { type: 'execute' });

        expect(FakeWorker.started).toHaveLength(1);
        expect(FakeWorker.started[0].posted).toEqual([{ type: 'execute' }]);
    });

    it('starts one worker, however often it is told to boot', () => {
        const frame = runFrame();

        frame.fromParent('boot', '/* harness */');
        frame.fromParent('boot', '/* another harness */');

        expect(FakeWorker.started).toHaveLength(1);
        expect(frame.blobs).toEqual(['/* harness */']);
    });

    it('relays what the worker posts, and its errors, to its parent', () => {
        const frame = runFrame();
        frame.fromParent('boot', '/* harness */');
        const [worker] = FakeWorker.started;
        const preventDefault = vi.fn();

        worker.onmessage?.({ data: { type: 'result', success: true } });
        worker.onerror?.({ message: 'Uncaught SyntaxError', preventDefault });
        worker.onerror?.({ preventDefault });

        expect(frame.sent.slice(1)).toEqual([
            { kind: 'message', data: { type: 'result', success: true } },
            { kind: 'error', data: 'Uncaught SyntaxError' },
            { kind: 'error', data: 'Unknown worker error' }
        ]);
        expect(preventDefault).toHaveBeenCalledTimes(2);
    });

    it('reports a worker that cannot start, and runs nothing', () => {
        FakeWorker.failWith = new Error('Workers are blocked');
        const frame = runFrame();

        frame.fromParent('boot', '/* harness */');
        frame.fromParent('message', { type: 'execute' });

        expect(frame.sent.slice(1)).toEqual([
            {
                kind: 'error',
                data: 'The sandbox could not start a worker in its frame: Workers are blocked'
            }
        ]);
        expect(FakeWorker.started).toEqual([]);
    });
});
