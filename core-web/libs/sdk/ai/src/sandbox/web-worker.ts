import { aborted, startDeadline, timedOut } from './deadline';
import { serializeError } from './errors';
import { openFramedWorkerOnPage } from './frame-channel';
import { DEFAULT_RESOURCE_LIMITS, WEB_WORKER_CODE } from './worker-harness';

import type { ISandbox } from './interface';
import type {
    AdapterCallMessage,
    ExecutionContext,
    ResolvedSandboxConfig,
    ResultMessage,
    SandboxConfig,
    SandboxResult
} from './types';
import type { OpenWorkerChannel, WorkerChannel } from './worker-channel';

const DYNAMIC_IMPORT_REFUSED =
    'Dynamic import() is disabled in the sandbox; reach the host only through adapters.';

/** The line terminators of ECMAScript: LF, CR, LINE SEPARATOR and PARAGRAPH SEPARATOR. */
const LINE_TERMINATORS = '\n\r  ';

/**
 * Whether `code` has `import` followed, after any gap a classic script accepts, by `(`. The gap
 * is whitespace and line terminators, block comments, `//` comments, and Annex B's HTML-like
 * comments (`<!--` to the end of the line, and `-->` to the end of the line, which a script
 * only accepts at a line start but which is taken anywhere here). Errs towards refusing: an
 * `import` inside a string or a comment counts too. A scanner, not a regex, so that no input
 * makes it backtrack.
 */
function callsDynamicImport(code: string): boolean {
    for (let at = code.indexOf('import'); at !== -1; at = code.indexOf('import', at + 1)) {
        // Part of a longer name (`reimport`), so not the keyword.
        if (at > 0 && /[\w$]/.test(code[at - 1])) {
            continue;
        }
        if (code[skipGap(code, at + 'import'.length)] === '(') {
            return true;
        }
    }

    return false;
}

/** The index of the first character at or after `from` that is not whitespace or a comment. */
function skipGap(code: string, from: number): number {
    let i = from;
    while (i < code.length) {
        if (/\s/.test(code[i])) {
            // \s is ECMAScript's WhiteSpace and LineTerminator, U+FEFF and U+2028/9 included.
            i += 1;
        } else if (code.startsWith('/*', i)) {
            const end = code.indexOf('*/', i + 2);
            i = end === -1 ? code.length : end + 2;
        } else if (
            code.startsWith('//', i) ||
            code.startsWith('<!--', i) ||
            code.startsWith('-->', i)
        ) {
            i = lineEnd(code, i);
        } else {
            break;
        }
    }

    return i;
}

/** The index of the next line terminator at or after `from`, or the end of `code`. */
function lineEnd(code: string, from: number): number {
    let i = from;
    while (i < code.length && !LINE_TERMINATORS.includes(code[i])) {
        i += 1;
    }

    return i;
}

/**
 * Parses `code` as the body of an async function on the host, so that a syntax error is
 * reported as one, and code that closes the wrapper it is compiled into (`}; ...;
 * (async function () {`) is refused: the constructor parses the body on its own. The function
 * is constructed and dropped, never called, so nothing the model wrote runs on the page.
 * Returns the SyntaxError, or `undefined` when the code parses or when the page forbids eval
 * (an EvalError under its Content-Security-Policy), in which case the worker reports it as
 * before.
 */
function syntaxErrorIn(code: string): SyntaxError | undefined {
    const AsyncFunction = Object.getPrototypeOf(async function () {
        /* only its constructor is used */
    }).constructor as new (body: string) => unknown;
    try {
        // Constructed only: never called.
        new AsyncFunction(code);
    } catch (error) {
        if (error instanceof SyntaxError) {
            return error;
        }
        // EvalError (the page's policy refuses eval) or anything else: no check, carry on.
    }

    return undefined;
}

const DEFAULT_CONFIG: ResolvedSandboxConfig = {
    timeout: 5000,
    globals: {},
    // Kept for config parity with the Node backend; a Web Worker cannot enforce these
    // (no `resourceLimits` option), so they are advisory here — documented, not silently dropped.
    resourceLimits: DEFAULT_RESOURCE_LIMITS
};

/**
 * The sandbox as a standard Web Worker: what a browser runs, and (with Bun's bootstrap and a
 * plain worker, see `bun-worker.ts`) what Bun runs. One worker per execution, stopped when it
 * settles, times out or is aborted.
 *
 * In a browser the worker runs inside a sandboxed, opaque-origin frame whose policy denies all
 * network (`frame-channel.ts`), so the code has no cookie and no way to send a request except the
 * adapter calls this host answers.
 */
export class WebWorkerSandbox implements ISandbox {
    private config: ResolvedSandboxConfig;
    private readonly workerCode: string;
    private readonly openChannel: OpenWorkerChannel;
    private readonly compileIntoWorker: boolean;

    /**
     * `workerCode` is the harness the worker runs; the browser one unless a backend passes its
     * own. `openChannel` starts the worker: inside a sandboxed frame on the page unless a backend
     * (Bun) or a test passes its own. `compileIntoWorker` (the browser's way) appends the code to
     * the worker script as a function, since the frame's policy allows no eval; Bun passes
     * `false` and its harness compiles the code it is sent, as before.
     */
    constructor(
        config?: SandboxConfig,
        workerCode: string = WEB_WORKER_CODE,
        openChannel: OpenWorkerChannel = openFramedWorkerOnPage,
        compileIntoWorker = true
    ) {
        this.config = { ...DEFAULT_CONFIG, ...config };
        this.workerCode = workerCode;
        this.openChannel = openChannel;
        this.compileIntoWorker = compileIntoWorker;
    }

    getConfig(): SandboxConfig {
        return { ...this.config };
    }

    configure(config: Partial<SandboxConfig>): void {
        this.config = { ...this.config, ...config };
    }

    async execute<T = unknown>(code: string, context: ExecutionContext): Promise<SandboxResult<T>> {
        const startTime = performance.now();

        // Compiled into the worker script, the code is parsed before the harness can look at
        // it, so the import() check and the syntax check happen here, before anything starts.
        if (this.compileIntoWorker) {
            const refused = callsDynamicImport(code)
                ? { name: 'Error', message: DYNAMIC_IMPORT_REFUSED }
                : syntaxErrorIn(code);
            if (refused) {
                return {
                    success: false,
                    error: { name: refused.name, message: refused.message },
                    logs: [],
                    executionTime: performance.now() - startTime
                };
            }
        }
        const workerCode = this.compileIntoWorker
            ? `${this.workerCode}\nglobalThis.__dotcmsCompiled = async function () {\n${code}\n};`
            : this.workerCode;

        return new Promise((resolve) => {
            const adapterMethods: Record<string, string[]> = {};
            for (const [name, methods] of Object.entries(context.adapters)) {
                adapterMethods[name] = Object.keys(methods);
            }

            let resolved = false;
            // Assigned below. `let`, not `const`, so a handler that runs before `openChannel`
            // returns reads `undefined` instead of throwing in the temporal dead zone.
            // eslint-disable-next-line prefer-const
            let channel: WorkerChannel | undefined;
            const cleanup = () => {
                if (!resolved) {
                    resolved = true;
                    channel?.close();
                    // Let the host abort any in-flight adapter work (threaded AbortSignal).
                    this.config.onTeardown?.();
                }
            };

            const onMessage = async (message: unknown) => {
                const { type, ...data } = message as { type: string } & Record<string, unknown>;

                if (type === 'ready') {
                    channel?.post({ type: 'execute', data: { code } });
                } else if (type === 'adapter_call') {
                    const { adapter, method, args, id } = data as unknown as AdapterCallMessage;
                    // A result for an execution that already ended (a timeout while this adapter
                    // call was in flight) has nowhere to go.
                    const postResult = (payload: Record<string, unknown>) => {
                        if (resolved) {
                            return;
                        }
                        try {
                            channel?.post({ type: 'adapter_result', data: payload });
                        } catch {
                            /* worker gone — nothing to deliver the result to */
                        }
                    };
                    try {
                        const adapterObj = context.adapters[adapter];
                        if (!adapterObj || !adapterObj[method]) {
                            throw new Error(`Adapter method not found: ${adapter}.${method}`);
                        }
                        const result = await (adapterObj[method] as (...a: unknown[]) => unknown)(
                            ...args
                        );
                        postResult({ id, result });
                    } catch (err) {
                        // Send the serialized error (typed shape round-trips); drop `stack`
                        // so host stacks don't cross into the sandbox.
                        const error = serializeError(err);
                        delete error.stack;
                        postResult({ id, error });
                    }
                } else if (type === 'result') {
                    stopDeadline();
                    cleanup();
                    const r = data as unknown as ResultMessage;
                    resolve({
                        success: r.success,
                        value: r.value as T,
                        error: r.error,
                        logs: r.logs || [],
                        executionTime: performance.now() - startTime
                    });
                }
            };

            const onError = (message: string) => {
                stopDeadline();
                cleanup();
                resolve({
                    success: false,
                    error: {
                        name: 'WorkerError',
                        code: 'RUNTIME',
                        message: message || 'Unknown worker error'
                    },
                    logs: [],
                    executionTime: performance.now() - startTime
                });
            };

            // The timeout counts only time the host does not hold (see TimeoutHold), and the
            // caller's signal ends the execution early.
            const stopDeadline = startDeadline({
                ms: this.config.timeout,
                hold: this.config.timeoutHold,
                signal: this.config.signal,
                onExpire: () => {
                    if (!resolved) {
                        cleanup();
                        resolve(timedOut(this.config.timeout, startTime));
                    }
                },
                onAbort: () => {
                    if (!resolved) {
                        cleanup();
                        resolve(aborted(startTime));
                    }
                }
            });

            if (resolved) {
                // Aborted before it started: start nothing.
                return;
            }

            channel = this.openChannel(workerCode, {
                onMessage: (message) => void onMessage(message),
                onError
            });

            channel.post({
                type: 'init',
                data: {
                    variables: context.variables || {},
                    adapterMethods,
                    globals: this.config.globals
                }
            });
        });
    }
    dispose(): void {
        // Workers are created per execution, nothing to dispose
    }
}
