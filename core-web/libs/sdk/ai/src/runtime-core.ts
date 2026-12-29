import { buildApiAdapter } from './adapter/api-adapter';
import { ContextCache } from './adapter/context-cache';
import {
    executeRequest,
    type DotCMSAuth,
    type RemoteFileFetcher,
    type RequestApproval,
    type RequestCallEvent,
    type RequestMeter,
    type RequestOptions,
    type RequestPolicy,
    toRequestPolicy
} from './adapter/request-engine';
import { startDeadline, TimeoutHold } from './sandbox/deadline';
import { AbortError, serializeError } from './sandbox/errors';
import { ExecutorCore } from './sandbox/executor-core';

import type { DotCMSContext } from './adapter/context';
import type { RequestBudget } from './adapter/request-budget';
import type { SandboxFactory } from './sandbox/interface';
import type { SandboxResult } from './sandbox/types';

/**
 * What differs between the environments a runtime runs in. `createRuntime` (`runtime.ts`)
 * fills it for Node and Bun; the browser entry fills it for a page. Nothing in the runtime
 * core imports an environment's code itself, which is what lets a browser bundle use it.
 */
export interface RuntimePlatform {
    /** Builds the sandbox `run(code)` executes in, one per execution. */
    createSandbox: SandboxFactory;
    /** Downloads `url` file fields. Absent: such a field fails with a `ValidationError`. */
    fetchRemoteFile?: RemoteFileFetcher;
    /** The spec `includeSpec` injects when the config gives none. Absent: no `spec` global. */
    defaultSpec?: () => Promise<Record<string, unknown>>;
}

/** An OpenAPI document, as the `spec` global hands it to code. */
export type OpenApiSpec = Record<string, unknown>;

/** A spec given as-is, or a function read each time one is needed (a host's own cache, say). */
export type SpecSource = OpenApiSpec | (() => OpenApiSpec | Promise<OpenApiSpec>);

/** The spec `source` stands for. */
export async function resolveSpec(source: SpecSource): Promise<OpenApiSpec> {
    return typeof source === 'function' ? source() : source;
}

/**
 * Policy controlling which requests are permitted. Either a list of allowed paths (a request
 * is allowed if its path is an entry or lies under one, matched by whole segment, so
 * `/api/v1/content` does not allow `/api/v1/contenttype`) or a predicate consulted per call.
 * Both verbs honor it, because both flow through the one shared request core.
 */
export type RuntimeAllow = string[] | RequestPolicy;

export interface DotCMSRuntimeConfig {
    /** dotCMS instance URL. */
    url: string;
    /**
     * Server-side token. NEVER enters the sandbox — injected host-side on every call. Required
     * unless `auth` is `'session'`.
     */
    token?: string;
    /**
     * How requests authenticate. `'token'` (default) sends `Authorization: Bearer <token>`;
     * `'session'` sends no `Authorization` header and uses `credentials: 'same-origin'`, for a
     * page served by dotCMS whose session cookie is the credential.
     */
    auth?: DotCMSAuth;
    /** Optional allow-list / policy applied to every request. */
    allow?: RuntimeAllow;
    /**
     * Asked about each request the policy let through, just before it is sent; `false` fails
     * it with a `PolicyError` saying it was denied. A `run(code)`'s timeout is paused while
     * this is pending, so a person deciding does not time the code out.
     */
    beforeRequest?: RequestApproval;
    /**
     * Caps the requests `run(code)` makes through `api.request`, per run and per turn (see
     * `createRequestBudget`). Absent: no cap. Direct `request()` calls and the runtime's own
     * context reads are never counted: only code the runtime did not write is.
     */
    budget?: RequestBudget;
    /** Context-cache + isolation key. Defaults to `__default__`. */
    sessionId?: string;
    /**
     * Inject the OpenAPI `spec` global into `run(code)` (the search use case): `spec` when
     * given, otherwise the platform's bundled spec (Node has one; a browser does not).
     */
    includeSpec?: boolean;
    /**
     * The OpenAPI document `run(code)` sees as `spec`, for a host that reads it at run time
     * (from the instance's `/api/openapi.json`, say) instead of using the bundled one. Given,
     * it is injected whether or not `includeSpec` is set.
     */
    spec?: SpecSource;
    /** Sandbox wall-clock timeout (ms) for `run(code)`. Defaults to 15000. */
    timeout?: number;
    /** Observability hook fired around each request (token/sensitive bodies never logged). */
    onCall?: (event: RequestCallEvent) => void;
    /** Error handler for instance-context load failures (per loader). */
    onContextError?: (label: string, error: unknown) => void;
    /**
     * Whether to leak stack traces (which can contain host paths) to executed/model code.
     * Defaults to false — stacks are withheld from `run(code)` results.
     */
    includeStacks?: boolean;
}

export interface DotCMSRuntime {
    /**
     * DIRECT — you write the call. No worker. Use this whenever you author the call yourself.
     * Routes through the same shared request core as `run`. Pass `opts.signal` to make the
     * call abortable (e.g. to wrap it in your own timeout) — the direct path has no surrounding
     * timeout of its own.
     */
    request(options: RequestOptions, opts?: { signal?: AbortSignal }): Promise<unknown>;
    /**
     * SANDBOXED — runs `code` you did NOT write (a model did) in a confined worker whose
     * `api.request` forwards to the same request core. Returns the structured sandbox result.
     * Aborting `opts.signal` stops the worker and any request in flight, and resolves to an
     * `ABORT` result.
     */
    run<T = unknown>(code: string, opts?: { signal?: AbortSignal }): Promise<SandboxResult<T>>;
    /** Load (or read cached) instance context for this runtime's session+url. */
    loadContext(): Promise<DotCMSContext>;
}

const DEFAULT_TIMEOUT_MS = 15000;
const DEFAULT_SESSION_ID = '__default__';

/** The instance-context lists a load reports failures for, by the name of their global. */
type ContextLabel = keyof DotCMSContext;

/**
 * A warning for each context list that is empty because its load failed. A list that loaded
 * since (and so is no longer empty) is forgotten, and nothing is said about one that loaded
 * empty.
 */
function unloadedContextNotices(context: DotCMSContext, failed: Set<ContextLabel>): string[] {
    const notices: string[] = [];
    for (const label of [...failed]) {
        const value = context[label];
        const empty = value === null || (Array.isArray(value) && value.length === 0);
        if (!empty) {
            failed.delete(label);
            continue;
        }
        notices.push(
            `[WARN] ${label} could not be loaded: the global is empty because the read failed, ` +
                'not because the instance has none. Read it with api.request if you need it.'
        );
    }

    return notices;
}

/**
 * `promise`, unless `signal` aborts first: then a rejection with an `AbortError`. Used so a run
 * that ends stops waiting on a host that ignores the signal it was given.
 */
function untilAborted<T>(promise: Promise<T>, signal: AbortSignal): Promise<T> {
    const ended = () =>
        new AbortError('The run ended before this request was answered; it was not sent.');
    if (signal.aborted) {
        return Promise.reject(ended());
    }

    return new Promise<T>((resolve, reject) => {
        const onAbort = () => reject(ended());
        signal.addEventListener('abort', onAbort, { once: true });
        promise.then(resolve, reject).finally(() => signal.removeEventListener('abort', onAbort));
    });
}

/**
 * The runtime, for any environment: `platform` says where code runs and what the environment
 * offers. `createRuntime` (`runtime.ts`) is this with Node's platform; read its documentation
 * for the two verbs.
 *
 * One runtime, two verbs.
 *
 * `request` is the default — use it when you write the call. `run` is only for code you did
 * not write (a model did). `run(code)` is implemented *as* "spin a worker whose `api.request`
 * forwards to this runtime's request core", so the two verbs cannot drift: one is built on
 * the other, sharing one adapter, one auth path, one allow-list, one error model.
 *
 * Note: this is an execution runtime, not an agent. There is no LLM, no inference, no
 * prompting inside it. The agent is what the *user* builds on top.
 */
export function createRuntimeCore(
    config: DotCMSRuntimeConfig,
    platform: RuntimePlatform
): DotCMSRuntime {
    if (!config.url) throw new Error('createRuntime: `url` is required');
    if (config.auth !== 'session' && !config.token) {
        throw new Error('createRuntime: `token` is required');
    }

    const sessionId = config.sessionId ?? DEFAULT_SESSION_ID;
    const timeout = config.timeout ?? DEFAULT_TIMEOUT_MS;
    const policy = toRequestPolicy(config.allow);

    // The runtime OWNS its context cache instance (keyed on sessionId+url internally), so two
    // runtimes for different instances never collide on a shared module singleton.
    // The context lists whose last load failed, so `run(code)` can say an empty one means
    // "could not be read", not "the instance has none".
    const failedContext = new Set<ContextLabel>();
    const contextCache = new ContextCache({
        onError: (label, error) => {
            failedContext.add(label as ContextLabel);
            config.onContextError?.(label, error);
        }
    });

    // Single source of the adapter/request-core wiring — url→baseUrl/dotcmsUrl, token→authToken,
    // policy, and onCall live in ONE place so `request`, `run`, and `loadContext` can't drift
    // (the design's "one auth path"). Only the per-execution abort `signal` varies.
    const adapterConfig = (
        signal?: AbortSignal,
        beforeRequest: RequestApproval | undefined = config.beforeRequest,
        meter?: RequestMeter,
        onNotice?: (message: string) => void
    ) => ({
        dotcmsUrl: config.url,
        authToken: config.token,
        auth: config.auth,
        policy,
        beforeRequest,
        meter,
        signal,
        onCall: config.onCall,
        onNotice,
        fetchRemoteFile: platform.fetchRemoteFile
    });

    const loadContext = (signal?: AbortSignal): Promise<DotCMSContext> =>
        contextCache.get(sessionId, config.url, buildApiAdapter(adapterConfig(signal)));

    const request = (options: RequestOptions, opts?: { signal?: AbortSignal }): Promise<unknown> =>
        executeRequest(options, {
            baseUrl: config.url,
            authToken: config.token,
            auth: config.auth,
            policy,
            beforeRequest: config.beforeRequest,
            signal: opts?.signal,
            onCall: config.onCall,
            fetchRemoteFile: platform.fetchRemoteFile
        });

    async function run<T = unknown>(
        code: string,
        opts?: { signal?: AbortSignal }
    ): Promise<SandboxResult<T>> {
        // One AbortController per execution: when the sandbox times out (or tears down),
        // we abort it, which propagates through the adapter's signal to any in-flight fetch.
        const controller = new AbortController();

        // While the host's approval is pending, this execution's clock stands still: the
        // time is a person's, not the code's.
        const hold = new TimeoutHold();
        // The host is told when the run ends, and the wait ends with it: a request the code
        // did not wait for, or the other one when one of several failed, is neither left
        // pending in front of a person nor sent if they answer later (the request core checks
        // the same signal before sending).
        const approve = config.beforeRequest;
        const beforeRequest: RequestApproval | undefined = approve
            ? async (req) => {
                  const release = hold.hold();
                  try {
                      return await untilAborted(
                          Promise.resolve(approve(req, { signal: controller.signal })),
                          controller.signal
                      );
                  } finally {
                      release();
                  }
              }
            : undefined;

        // Two adapters, one request core: the context reads are the runtime's own, so only the
        // code's `api.request` is metered against the budget.
        // What the request core tells the code about requests that still went out (headers a
        // session request dropped), added to its logs so the model reads it with the result.
        const notices: string[] = [];
        const contextAdapter = buildApiAdapter(adapterConfig(controller.signal, beforeRequest));
        const adapter = buildApiAdapter(
            adapterConfig(controller.signal, beforeRequest, config.budget?.startCall(), (notice) =>
                notices.push(`[WARN] ${notice}`)
            )
        );

        // dotCMS instance context is THE defining feature of a dotCMS runtime, so the
        // runtime loads and injects it — absorbing the per-tool wiring consumers used to repeat.
        // Context loading is covered by the SAME timeout+abort as the sandbox run, so a hanging
        // context API request can't make run() hang past `timeout` (the load shares the
        // controller, whose signal the adapter already carries into the fetch). The caller's
        // signal and the approval hold apply to it as they do to the code.
        const stopLoadDeadline = startDeadline({
            ms: timeout,
            hold,
            signal: opts?.signal,
            onExpire: () => controller.abort(),
            onAbort: () => controller.abort()
        });
        let context: DotCMSContext;
        try {
            context = await contextCache.get(sessionId, config.url, contextAdapter);
        } catch (err) {
            return {
                success: false,
                error: serializeError(err),
                logs: [],
                executionTime: 0
            };
        } finally {
            stopLoadDeadline();
        }

        let spec: OpenApiSpec | undefined;
        if (config.spec !== undefined) {
            spec = await resolveSpec(config.spec);
        } else if (config.includeSpec && platform.defaultSpec) {
            // The platform loads it, so only an environment that has a bundled spec (Node)
            // pulls one in, and only when a caller opts into it.
            spec = await platform.defaultSpec();
        }
        notices.push(...unloadedContextNotices(context, failedContext));
        const variables: Record<string, unknown> = {
            contentTypes: context.contentTypes,
            sites: context.sites,
            languages: context.languages,
            currentUser: context.currentUser,
            ...(spec === undefined ? {} : { spec })
        };

        const executor = new ExecutorCore({
            sandboxFactory: platform.createSandbox,
            config: {
                adapters: [adapter],
                sandbox: {
                    timeout,
                    timeoutHold: hold,
                    signal: opts?.signal,
                    // A sandbox teardown (timeout, abort, error, completion) aborts in-flight
                    // host work.
                    onTeardown: () => controller.abort()
                }
            }
        });

        const result = await executor.execute<T>(code, {
            adapters: ['api'],
            variables
        });

        // Withhold host stack traces from executed code unless explicitly opted in.
        if (!config.includeStacks && result.error?.stack) {
            delete result.error.stack;
        }

        return notices.length > 0 ? { ...result, logs: [...result.logs, ...notices] } : result;
    }

    return {
        request,
        run,
        loadContext: () => loadContext()
    };
}
