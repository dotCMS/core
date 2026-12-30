/**
 * How a Web Worker sandbox talks to the worker that runs the harness: post a message in, hear
 * the harness's messages and errors back, and tear everything down. In a browser the worker
 * lives inside a sandboxed frame (`frame-channel.ts`); on Bun it is a plain Web Worker
 * ({@link openDirectWorker}).
 */
export interface WorkerChannel {
    /** Sends one message to the harness. A no-op once closed. */
    post(message: unknown): void;
    /** Stops the worker (and its frame, if any). Safe to call more than once. */
    close(): void;
}

/** What the channel reports back to the sandbox. */
export interface WorkerChannelHandlers {
    /** A message the harness posted. */
    onMessage(data: unknown): void;
    /** The worker failed: it could not start, or threw outside the harness's own handling. */
    onError(message: string): void;
}

/** Starts a worker running `workerCode` and returns the channel to it. */
export type OpenWorkerChannel = (
    workerCode: string,
    handlers: WorkerChannelHandlers
) => WorkerChannel;

/**
 * A Web Worker started from a blob URL in the current realm: what Bun runs, where there is no
 * DOM and no page cookie to protect.
 */
export const openDirectWorker: OpenWorkerChannel = (workerCode, handlers) => {
    const url = URL.createObjectURL(new Blob([workerCode], { type: 'application/javascript' }));
    const worker = new Worker(url);
    let closed = false;

    worker.onmessage = (event: MessageEvent) => handlers.onMessage(event.data);
    worker.onerror = (event: ErrorEvent) => handlers.onError(event.message);

    return {
        post: (message) => {
            if (!closed) {
                worker.postMessage(message);
            }
        },
        close: () => {
            if (!closed) {
                closed = true;
                worker.terminate();
                URL.revokeObjectURL(url);
            }
        }
    };
};
