import {
    createRuntimeCore,
    type DotCMSRuntime,
    type DotCMSRuntimeConfig,
    type OpenApiSpec,
    type RuntimePlatform
} from '../../runtime-core';
import {
    AbortError,
    HttpError,
    isDotCMSError,
    NetworkError,
    TimeoutError,
    type DotCMSErrorCode
} from '../../sandbox/errors';

import type { RequestOptions } from '../../adapter/request-engine';

/**
 * Wall-clock deadline applied to every direct `dotcms.request()` a tool makes.
 *
 * `createRuntime`'s `timeout` bounds `run()` only; `request()` is documented as having no
 * surrounding timeout of its own. Without a deadline a wedged instance hangs the tool call
 * forever — the model gets no error, no result, and no way to tell the difference from slow
 * work — and `TIMEOUT`, the one unambiguously retryable code, could never be produced.
 */
const DEFAULT_REQUEST_TIMEOUT_MS = 30_000;

/**
 * The runtime settings a tool host supplies once. Everything else a tool needs (its sandbox
 * timeout, whether it gets the `spec` global) is decided per tool, not by the host.
 */
export type ToolRuntimeConfig = Pick<
    DotCMSRuntimeConfig,
    | 'url'
    | 'token'
    | 'auth'
    | 'allow'
    | 'beforeRequest'
    | 'budget'
    | 'onCall'
    | 'onContextError'
    | 'includeStacks'
>;

/** What an individual tool asks of the runtime it is handed for one call. */
export interface ToolRuntimeOptions {
    /** Sandbox wall-clock timeout (ms) for `run()`. */
    timeout?: number;
    /** Inject the OpenAPI `spec` global into `run()`. */
    includeSpec?: boolean;
    /** The spec to inject as `spec`, already resolved by the tool. */
    spec?: OpenApiSpec;
    /** Deadline (ms) for each direct `request()`. Default {@link DEFAULT_REQUEST_TIMEOUT_MS}. */
    requestTimeout?: number;
}

/**
 * Cap on any single error string handed back to the model.
 *
 * A dotCMS 5xx returns its full HTML stack-trace page, tens to hundreds of KB, and
 * `HttpError.message` embeds the body verbatim. A transfer manifest keeps one message PER
 * FAILED FILE, so 200 files against a broken instance would otherwise carry 200 copies of
 * that page in a single tool result.
 */
export const MAX_ERROR_CHARS = 2_000;

/**
 * The tool host is misconfigured — a deployment problem, not a bad tool call.
 *
 * Carries its own `code` so it lands in {@link ToolFailure} as `CONFIGURATION` rather than
 * `UNKNOWN`, which is what lets the model tell "I called this wrong" from "this server
 * cannot serve anyone right now".
 */
export class ConfigurationError extends Error {
    readonly code = 'CONFIGURATION' as const;

    /**
     * `cause` carries the underlying error for the HOST (e.g. what a token resolver threw). It
     * is never part of the message, which is what reaches the model.
     */
    constructor(message: string, options?: { cause?: unknown }) {
        super(message);
        this.name = 'ConfigurationError';
        if (options?.cause !== undefined) {
            // Standard ES2022 `cause`, assigned defensively for older lib targets.
            (this as { cause?: unknown }).cause = options.cause;
        }
    }
}

/**
 * Build the runtime one tool call runs against. One place owns the per-request deadline —
 * so every tool constructs its runtime the same way instead of re-deriving it (and silently
 * drifting on which options they set).
 *
 * Called once per tool invocation, deliberately: the runtime owns its context cache, so a
 * fresh runtime is what lets the next call see sites, content types or languages the
 * previous call created. That is also why no session id is threaded through — a runtime
 * that lives for one call has nothing to key a cache on.
 *
 * `platform` is the connection's: where the call's code runs and what its environment offers.
 */
export function createToolRuntime(
    config: ToolRuntimeConfig,
    opts: ToolRuntimeOptions | undefined,
    platform: RuntimePlatform
): DotCMSRuntime {
    let runtime: DotCMSRuntime;
    try {
        runtime = createRuntimeCore(
            {
                ...config,
                timeout: opts?.timeout,
                includeSpec: opts?.includeSpec,
                spec: opts?.spec
            },
            platform
        );
    } catch (error) {
        // `createRuntime` throws e.g. "token is required" when the host passed no token.
        // Raw, that reads to a model as a problem with ITS call — and the transfer tools' own
        // descriptions tell it "you do NOT need a dotCMS token, never go looking for them", so
        // a host misconfiguration would push it toward exactly the credential-hunting those
        // descriptions forbid. Say plainly whose problem it is.
        throw new ConfigurationError(
            `The dotCMS tools are not configured: ${errorMessage(error)}. Whoever runs this ` +
                `server or agent supplies the dotCMS URL and token, through the tools' dotCMS ` +
                `connection. This is not a problem with the call and no argument can fix it — ` +
                `report it and stop; do not look for credentials.`
        );
    }

    const requestTimeout = opts?.requestTimeout ?? DEFAULT_REQUEST_TIMEOUT_MS;

    return {
        ...runtime,
        /**
         * `request` with a default deadline. A caller that passes its own signal keeps full
         * control and is left alone; otherwise the call is bounded and a deadline hit is
         * reported as `TIMEOUT` rather than `ABORT`, because the two mean opposite things to
         * the model — a timeout is worth retrying, a caller-initiated abort is not.
         */
        request: (options: RequestOptions, reqOpts?: { signal?: AbortSignal }) => {
            if (reqOpts?.signal) {
                return runtime.request(options, reqOpts);
            }

            const controller = new AbortController();
            const timer = setTimeout(() => controller.abort(), requestTimeout);

            return runtime
                .request(options, { signal: controller.signal })
                .catch((error: unknown) => {
                    if (controller.signal.aborted && error instanceof AbortError) {
                        throw new TimeoutError(
                            `Request ${options.method ?? 'GET'} ${options.path} exceeded the ` +
                                `${requestTimeout}ms deadline and was aborted. The instance may be ` +
                                `overloaded or wedged; this is worth retrying.`,
                            requestTimeout
                        );
                    }
                    throw error;
                })
                .finally(() => clearTimeout(timer));
        }
    };
}

/**
 * Normalize any thrown value to a message string, capped at {@link MAX_ERROR_CHARS}.
 *
 * The cap is the point: see MAX_ERROR_CHARS for why an uncapped `HttpError.message` is a
 * real problem rather than a cosmetic one.
 */
export function errorMessage(error: unknown): string {
    const raw = error instanceof Error ? error.message : String(error);

    return raw.length <= MAX_ERROR_CHARS
        ? raw
        : `${raw.slice(0, MAX_ERROR_CHARS)}… [truncated, ${raw.length} chars total]`;
}

/**
 * Give a caught error a clearer message, and return that SAME error for the caller to throw.
 *
 * For an operation that explains a failure in its own terms ("the save was rejected as a
 * net-loss conflict…") before rethrowing. Wrapping it in a new `Error` instead loses the
 * error's class, and with it the `code`, the HTTP `status` and whether a retry can help: a 503
 * worth retrying reaches the model as `UNKNOWN`, not retryable. Only a non-`Error` throw, which
 * has no class to keep, becomes a plain `Error`.
 */
export function withMessage(error: unknown, message: string): Error {
    if (error instanceof Error) {
        error.message = message;
        return error;
    }

    return new Error(message);
}

/**
 * Whether re-issuing the same call could plausibly succeed.
 *
 * This is the single most useful thing a tool can tell the calling model, and the one it
 * cannot work out for itself: a 429 on file 3 of 200 and a permanent 403 read identically
 * once flattened to a message, so the model either abandons a transfer that would have
 * succeeded or retries one that never can.
 */
function isRetryable(error: unknown): boolean {
    // A deadline hit, or a request that never got a response (refused, reset, DNS): the
    // instance may be restarting or briefly unreachable, and the same call can succeed.
    if (error instanceof TimeoutError || error instanceof NetworkError) {
        return true;
    }
    if (error instanceof HttpError) {
        // 408 Request Timeout and 429 Too Many Requests are explicitly transient; 5xx is the
        // instance failing rather than the request being wrong. Every other 4xx is the call
        // itself being wrong, and retrying it unchanged cannot help.
        return error.status === 408 || error.status === 429 || error.status >= 500;
    }

    // ABORT is caller-initiated, VALIDATION/POLICY are the call being wrong, and
    // SANDBOX/RUNTIME are bugs. None of them improve on a retry.
    return false;
}

/**
 * Every code a {@link ToolFailure} can carry: the runtime's error codes, `CONFIGURATION` for a
 * connection the host has not set up, and `UNKNOWN` for anything that is not a typed error.
 * A union rather than `string`, so a host switching on it gets completion and a misspelt code
 * is a compile error rather than a branch that silently never runs.
 */
export type ToolFailureCode = DotCMSErrorCode | ConfigurationError['code'] | 'UNKNOWN';

/** Stable machine-readable code for any thrown value. */
function errorCode(error: unknown): ToolFailureCode {
    if (isDotCMSError(error)) {
        return error.code;
    }

    return error instanceof ConfigurationError ? error.code : 'UNKNOWN';
}

/** The structured failure a tool returns instead of a bare message. */
export interface ToolFailure {
    ok: false;
    operation: string;
    error: string;
    /** Stable machine-readable code (`HTTP`, `TIMEOUT`, `POLICY`, …), or `UNKNOWN`. */
    code: ToolFailureCode;
    /**
     * Whether retrying could help. A FIELD rather than only a type, because MCP hands the
     * model a STRING — `instanceof` is unavailable on the far side, so anything the model
     * needs to branch on has to survive JSON.
     */
    retryable: boolean;
    /** HTTP status when the failure was an HTTP error. */
    status?: number;
    [key: string]: unknown;
}

/**
 * Build the failure a tool returns instead of throwing.
 *
 * Owns the `[dotCMS - <operation>]` prefix convention in one place rather than as a
 * template string at each throw site, and preserves the typed detail (`code`, `status`,
 * `retryable`) that flattening to `.message` used to discard.
 *
 * Deliberately NOT a parallel error hierarchy: `formatSandboxResult` remains the layer for
 * sandbox results (`execute`/`search` already use it). This is only for failures a tool
 * call raises outside a sandbox result — a direct request, invalid arguments, a host
 * misconfiguration.
 */
export function toToolFailure(
    operation: string,
    error: unknown,
    extra?: Record<string, unknown>
): ToolFailure {
    return {
        // Caller context goes FIRST, so it can add fields but never overwrite `ok`, `code` or
        // `retryable` — the fields a model and a host branch on.
        ...extra,
        ok: false,
        operation,
        error: `[dotCMS - ${operation}]: ${errorMessage(error)}`,
        code: errorCode(error),
        retryable: isRetryable(error),
        ...(error instanceof HttpError ? { status: error.status } : {})
    };
}

/** Whether a tool result is a {@link ToolFailure} rather than the tool's normal result. */
export function isToolFailure(value: unknown): value is ToolFailure {
    return (
        typeof value === 'object' &&
        value !== null &&
        (value as { ok?: unknown }).ok === false &&
        typeof (value as { code?: unknown }).code === 'string'
    );
}
