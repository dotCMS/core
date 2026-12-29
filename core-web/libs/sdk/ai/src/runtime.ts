import { NODE_PLATFORM } from './platform/node';
import { createRuntimeCore, type DotCMSRuntime, type DotCMSRuntimeConfig } from './runtime-core';

export type { DotCMSRuntime, DotCMSRuntimeConfig, RuntimeAllow } from './runtime-core';

/**
 * The front door. One runtime, two verbs.
 *
 * `request` is the default — use it when you write the call. `run` is only for code you did
 * not write (a model did). `run(code)` is implemented *as* "spin a worker whose `api.request`
 * forwards to this runtime's request core", so the two verbs cannot drift: one is built on
 * the other, sharing one adapter, one auth path, one allow-list, one error model.
 *
 * Code runs in `worker_threads` on Node and a Web Worker on Bun; a `url` file field is
 * downloaded with the guarded Node fetcher; `includeSpec` injects the bundled spec. The
 * environment-neutral runtime underneath is `createRuntimeCore` (`runtime-core.ts`).
 *
 * Note: this is an execution runtime, not an agent. There is no LLM, no inference, no
 * prompting inside it. The agent is what the *user* builds on top.
 */
export function createRuntime(config: DotCMSRuntimeConfig): DotCMSRuntime {
    return createRuntimeCore(config, NODE_PLATFORM);
}

// ---- Re-exports a runtime consumer wants alongside the front door --------------------
// (errors to branch on, the result shape, the binary-response helper, the typed builder,
// and the instance-context types injected into `run(code)`). Kept here so callers of
// `@dotcms/ai/runtime` don't have to reach into the lower subpaths for the common cases.

// The typed builder for custom, schema-validated, model-facing operations.
export { defineAdapter, describeAdapterForLLM } from './sandbox/define-adapter';
export type {
    AdapterContext,
    AdapterDef,
    AdapterMethodDef,
    DefinedAdapter
} from './sandbox/define-adapter';

// The one typed error hierarchy, surfaced identically from `request()` and `run()`.
export {
    DotCMSError,
    ValidationError,
    PolicyError,
    HttpError,
    NetworkError,
    TimeoutError,
    AbortError,
    SandboxError,
    RuntimeError,
    isDotCMSError,
    serializeError
} from './sandbox/errors';
export type { DotCMSErrorCode, SerializedDotCMSError } from './sandbox/errors';

// Result shape returned by `run()`, and the binary-response helpers callers need to decode it.
export type { SandboxResult, SandboxResultError } from './sandbox/types';

// The context-cap helper that turns a `run()` result into the capped string a tool returns.
export { formatSandboxResult } from './sandbox/format-result';
export type { FormatSandboxResultOptions } from './sandbox/format-result';
export { isBinaryResponseEnvelope } from './adapter/request-core';

// Caps on the requests `run(code)` makes, per run and per turn.
export {
    createRequestBudget,
    DEFAULT_REQUESTS_PER_CALL,
    DEFAULT_REQUESTS_PER_TURN
} from './adapter/request-budget';
export type { RequestBudget, RequestLimits } from './adapter/request-budget';
export type {
    MultipartFieldPreview,
    RequestApproval,
    RequestApprovalOptions,
    RequestBodyPreview,
    RequestToApprove
} from './adapter/request-engine';
export type {
    BinaryResponseEnvelope,
    RequestOptions,
    RequestCallEvent,
    ResponseBodyInfo
} from './adapter/request-core';

// Instance-context types injected into `run(code)` as globals.
export type {
    DotCMSContext,
    ContentTypeSummary,
    SiteSummary,
    LanguageSummary,
    CurrentUserSummary
} from './adapter/context';
