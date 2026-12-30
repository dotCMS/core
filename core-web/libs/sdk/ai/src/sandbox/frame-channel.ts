import type { OpenWorkerChannel, WorkerChannel, WorkerChannelHandlers } from './worker-channel';

/**
 * The browser sandbox's boundary: model code runs where it has no credentials and no network.
 *
 * Blocking globals one by one inside a worker on the page's own origin did not hold. A nested
 * `new Worker(blobURL)` starts with clean globals and the page's origin, so its `fetch` carried
 * the session cookie to any endpoint, with any method, past the whitelist, the approval and the
 * budget; `caches.open().add(url)` did the same, and `(0, eval)("imp" + "ort(...)")` passed the
 * source check for `import(`.
 *
 * So the worker is started inside a hidden `<iframe sandbox="allow-scripts">`. Without
 * `allow-same-origin` the frame has an opaque origin: no cookie, no storage, nothing of the
 * page's to send. Its document carries {@link SANDBOX_FRAME_CSP}, which denies every network
 * request; a worker started from a blob inherits its creator's policy, and so does any worker it
 * starts. The frame's only script is the relay below: it starts the harness worker from a blob
 * and passes messages between it and the page. The only way out stays the adapter calls the page
 * answers.
 *
 * The worker stays a worker, so a runaway loop does not freeze dotAdmin, and removing the frame
 * ends it: closing the channel on completion, timeout or abort is how the sandbox stops the code.
 */

/**
 * The policy of the frame's document, which its workers inherit. Scripts only inline (the relay)
 * or from blobs (the harness worker, with the model's code compiled into it); nothing on any
 * network origin, no network requests of any kind, no images, media, fonts, styles, frames,
 * objects or forms. No `'unsafe-eval'`: no string becomes code, so `(0, eval)("imp" + "ort(url)")`
 * is refused by the browser, which matters where an engine does not hold `import()` in a worker to
 * `script-src` (WebKit 17 fetched such a module, without a cookie, with `'unsafe-eval'` allowed).
 */
export const SANDBOX_FRAME_CSP = [
    "default-src 'none'",
    "script-src 'unsafe-inline' blob:",
    'worker-src blob:',
    'child-src blob:',
    "connect-src 'none'",
    "img-src 'none'",
    "media-src 'none'",
    "font-src 'none'",
    "style-src 'none'",
    "frame-src 'none'",
    "object-src 'none'",
    "form-action 'none'",
    "base-uri 'none'"
].join('; ');

/** Tags every message on the page↔frame channel, so nothing else posted to the page is read. */
const CHANNEL_TAG = 1;

/**
 * The frame's whole document: the policy, then the relay. It answers only its parent, starts one
 * worker from the code the page sends with `boot`, forwards `message`s to it, and reports the
 * worker's messages and errors back. If a worker cannot be started here (a browser that refuses
 * workers in an opaque-origin frame), it says so and runs nothing.
 */
export const SANDBOX_FRAME_DOCUMENT = `<!doctype html>
<html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${SANDBOX_FRAME_CSP}">
</head><body><script>
(() => {
  'use strict';
  const TAG = ${CHANNEL_TAG};
  let worker = null;
  const send = (kind, data) => parent.postMessage({ dotcmsSandbox: TAG, kind, data }, '*');
  addEventListener('message', (event) => {
    if (event.source !== parent) return;
    const m = event.data;
    if (!m || m.dotcmsSandbox !== TAG) return;
    if (m.kind === 'boot') {
      if (worker) return;
      try {
        const url = URL.createObjectURL(new Blob([String(m.data)], { type: 'text/javascript' }));
        worker = new Worker(url);
      } catch (err) {
        send('error', 'The sandbox could not start a worker in its frame: ' + ((err && err.message) || err));
        return;
      }
      worker.onmessage = (e) => send('message', e.data);
      worker.onerror = (e) => {
        e.preventDefault();
        send('error', e.message || 'Unknown worker error');
      };
    } else if (m.kind === 'message' && worker) {
      worker.postMessage(m.data);
    }
  });
  send('ready');
})();
</script></body></html>`;

/** The parts of the page the frame channel uses; a test passes its own. */
export type FrameHost = Pick<Window, 'document' | 'addEventListener' | 'removeEventListener'>;

/** A message on the page↔frame channel. */
interface FrameMessage {
    dotcmsSandbox: typeof CHANNEL_TAG;
    kind: 'ready' | 'boot' | 'message' | 'error';
    data?: unknown;
}

/** Whether `data` is a message on the sandbox channel. */
function isFrameMessage(data: unknown): data is FrameMessage {
    return (
        typeof data === 'object' &&
        data !== null &&
        (data as Partial<FrameMessage>).dotcmsSandbox === CHANNEL_TAG
    );
}

/**
 * Starts the harness worker inside a fresh sandboxed frame and returns the channel to it.
 *
 * The page reads a message only when it comes from this frame's `contentWindow` and carries the
 * channel tag. It posts to the frame with target origin `'*'` because an opaque origin cannot be
 * named; the messages go to this frame's window alone, and nothing in the frame navigates it.
 * Messages posted before the frame is ready wait for it. `close` removes the frame, which ends
 * its worker, and stops listening.
 */
export function openFramedWorker(
    workerCode: string,
    handlers: WorkerChannelHandlers,
    host: FrameHost = window
): WorkerChannel {
    const iframe = host.document.createElement('iframe');
    iframe.setAttribute('sandbox', 'allow-scripts');
    iframe.setAttribute('aria-hidden', 'true');
    iframe.setAttribute('tabindex', '-1');
    iframe.style.display = 'none';
    iframe.srcdoc = SANDBOX_FRAME_DOCUMENT;

    let ready = false;
    let closed = false;
    const waiting: unknown[] = [];

    const toFrame = (kind: FrameMessage['kind'], data: unknown) => {
        const message: FrameMessage = { dotcmsSandbox: CHANNEL_TAG, kind, data };
        iframe.contentWindow?.postMessage(message, '*');
    };

    const onWindowMessage = (event: MessageEvent) => {
        if (closed || event.source === null || event.source !== iframe.contentWindow) {
            return;
        }
        if (!isFrameMessage(event.data)) {
            return;
        }
        const { kind, data } = event.data;
        if (kind === 'ready' && !ready) {
            ready = true;
            toFrame('boot', workerCode);
            for (const message of waiting.splice(0)) {
                toFrame('message', message);
            }
        } else if (kind === 'message') {
            handlers.onMessage(data);
        } else if (kind === 'error') {
            handlers.onError(String(data));
        }
    };

    // Listening before the frame is in the page, so its `ready` cannot be missed.
    host.addEventListener('message', onWindowMessage);
    host.document.body.appendChild(iframe);

    return {
        post: (message) => {
            if (closed) {
                return;
            }
            if (ready) {
                toFrame('message', message);
            } else {
                waiting.push(message);
            }
        },
        close: () => {
            if (closed) {
                return;
            }
            closed = true;
            waiting.length = 0;
            host.removeEventListener('message', onWindowMessage);
            iframe.remove();
        }
    };
}

/** {@link openFramedWorker} on the current page, as an {@link OpenWorkerChannel}. */
export const openFramedWorkerOnPage: OpenWorkerChannel = (workerCode, handlers) =>
    openFramedWorker(workerCode, handlers);
