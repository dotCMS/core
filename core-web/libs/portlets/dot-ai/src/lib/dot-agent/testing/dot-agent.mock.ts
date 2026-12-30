import { simulateReadableStream } from 'ai';

import type { ExecutionContext, SandboxFactory, SandboxResult } from '@dotcms/ai/browser';

import type { MockLanguageModelV4 } from 'ai/test';

/**
 * Fixtures shared by the screen's specs: a model stream built step by step, the instance's
 * API answered from memory, and a sandbox that runs the model's code in the test's own realm.
 */

/** One part of a model stream, as `MockLanguageModelV4.doStream` must return it. */
type StreamPart =
    Awaited<ReturnType<MockLanguageModelV4['doStream']>>['stream'] extends ReadableStream<infer T>
        ? T
        : never;

const usage = {
    inputTokens: { total: 1, noCache: 1, cacheRead: undefined, cacheWrite: undefined },
    outputTokens: { total: 1, text: 1, reasoning: undefined }
};

const finish = (unified: 'stop' | 'tool-calls') => ({
    type: 'finish' as const,
    finishReason: { unified, raw: unified },
    usage
});

/** A model call that asks for one tool. */
export const toolCallStep = (id: string, toolName: 'search' | 'execute', code: string) => [
    { type: 'stream-start', warnings: [] },
    { type: 'tool-call', toolCallId: id, toolName, input: JSON.stringify({ code }) },
    finish('tool-calls')
];

/** A model call that answers with this text in one piece. */
export const answerStep = (text: string) => [
    { type: 'stream-start', warnings: [] },
    { type: 'text-start', id: 'text-1' },
    { type: 'text-delta', id: 'text-1', delta: text },
    { type: 'text-end', id: 'text-1' },
    finish('stop')
];

/** The last model call of a run: the answer. */
export const ANSWER_STEP = [
    { type: 'stream-start', warnings: [] },
    { type: 'text-start', id: 'text-1' },
    { type: 'text-delta', id: 'text-1', delta: 'There are ' },
    { type: 'text-delta', id: 'text-1', delta: '**2** tags.' },
    { type: 'text-end', id: 'text-1' },
    finish('stop')
];

/** The instance's `/api/openapi.json`: one endpoint the whitelist keeps, one it drops. */
export const LIVE_SPEC = {
    openapi: '3.0.1',
    paths: {
        '/api/v2/tags': {
            get: { summary: 'List tags', responses: {} },
            post: { summary: 'Create tags', responses: {} }
        },
        '/api/v1/apps': { get: { summary: 'List apps', responses: {} } }
    },
    components: { schemas: {} }
};

/** Model code that creates a tag, and returns the refusal's message if it is denied. */
export const WRITE_CODE =
    "try { await api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'agent-test' }] }); " +
    "return 'created'; } catch (e) { return e.message; }";

/** Wraps a list of stream parts the way `MockLanguageModelV4.doStream` returns them. */
export const streamOf = (chunks: unknown[]) => ({
    stream: simulateReadableStream<StreamPart>({ chunks: chunks as StreamPart[] })
});

/**
 * The realm's real `AsyncFunction`. Looked up at run time: the test build downlevels `async`
 * syntax for zone.js, so an `async` arrow written here would hand back plain `Function`.
 */
const AsyncFunction = new Function('return (async function () {}).constructor')() as new (
    ...args: string[]
) => (...args: unknown[]) => Promise<unknown>;

/**
 * Runs the model's code in the test's own realm, with the `api` and the globals the runtime hands a
 * sandbox. jsdom has no `Worker`, so the screen's Web Worker sandbox cannot run here.
 */
export const inlineSandbox: SandboxFactory = (config) => ({
    async execute<T>(code: string, context: ExecutionContext): Promise<SandboxResult<T>> {
        // Like the real sandboxes, the run's end tears it down, which ends the run's signal.
        try {
            return await runInline<T>(code, context);
        } finally {
            config?.onTeardown?.();
        }
    },
    getConfig: () => config ?? { timeout: 0 },
    configure: () => undefined,
    dispose: () => undefined
});

async function runInline<T>(code: string, context: ExecutionContext): Promise<SandboxResult<T>> {
    try {
        // The globals the runtime injects (`spec`, and the instance context: `sites`,
        // `contentTypes`, `languages`, `currentUser`), as the code's parameters.
        const variables = { spec: undefined, ...context.variables };
        const value = await new AsyncFunction('api', ...Object.keys(variables), code)(
            context.adapters['api'],
            ...Object.values(variables)
        );

        return { success: true, value: value as T, logs: [], executionTime: 0 };
    } catch (error) {
        const { name, message, code } = error as { name: string; message: string; code?: string };

        return { success: false, error: { name, message, code }, logs: [], executionTime: 0 };
    }
}

/** Model code that waits on something that never settles: the call runs until it is stopped. */
export const NEVER_ENDING_CODE = 'await new Promise(() => undefined); return "unreachable";';

/** One request the page made, as the fake `fetch` below saw it. */
export interface DotCMSCall {
    method: string;
    path: string;
    init: RequestInit;
}

const json = (body: unknown) =>
    new Response(JSON.stringify(body), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
    });

/**
 * A `fetch` that answers the page's own requests: the live spec, the instance context the
 * runtime loads before each run, and the tags endpoint. Records every call in `calls`.
 */
export const dotCMSFetch =
    (calls: DotCMSCall[], failing: Record<string, number> = {}) =>
    async (input: string | URL | Request, init: RequestInit = {}): Promise<Response> => {
        const path = new URL(String(input), location.origin).pathname;
        calls.push({ method: init.method ?? 'GET', path, init });

        // A path the test makes fail answers with that HTTP status.
        if (failing[path]) {
            return new Response(JSON.stringify({ message: 'failed' }), {
                status: failing[path],
                headers: { 'Content-Type': 'application/json' }
            });
        }

        if (path === '/api/openapi.json') {
            return json(LIVE_SPEC);
        }

        if (path === '/api/v2/tags') {
            return json({ entity: [{ label: 'news' }, { label: 'sports' }] });
        }

        return json({ entity: [] });
    };
