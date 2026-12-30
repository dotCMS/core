/**
 * `@dotcms/ai/browser` — the `search` and `execute` tools for an agent that runs in a web page
 * served by dotCMS itself (dotAdmin, say). The same tool definitions the MCP server uses, on a
 * platform a browser has: code runs in a Web Worker inside a sandboxed, opaque-origin frame with
 * no network and no cookie.
 *
 * Nothing here, or anything it imports, reaches a Node built-in, the bundled spec or the
 * asset tools (a spec in this package checks the import graph).
 */
import { BROWSER_PLATFORM } from './platform/browser';
import {
    createConnection,
    type DotCMSConnection,
    type DotCMSConnectionConfig
} from './tools/toolkit/connection-core';

import type { RuntimePlatform } from './runtime-core';

/**
 * Describe the dotCMS instance and identity the tools act as, for a page. Tools built on it
 * run model-written code in a Web Worker.
 *
 * `platform` replaces parts of the browser platform; a test passes its own `createSandbox`
 * where there is no `Worker`.
 */
export function dotcmsConnection(
    config: DotCMSConnectionConfig,
    platform?: Partial<RuntimePlatform>
): DotCMSConnection {
    return createConnection(config, { ...BROWSER_PLATFORM, ...platform });
}

export {
    createRequestBudget,
    DEFAULT_REQUESTS_PER_CALL,
    DEFAULT_REQUESTS_PER_TURN
} from './adapter/request-budget';
export { executeTool } from './tools/definitions/execute';
export { searchTool } from './tools/definitions/search';
export { isToolFailure } from './tools/toolkit/tool-runtime';
export { WebWorkerSandbox } from './sandbox/web-worker';
export { LIVE_SPEC_PATH, loadLiveSpec } from './spec/live';
export { whitelistPolicy } from './spec/whitelist';

export type {
    DotCMSConnection,
    DotCMSConnectionConfig,
    Resolvable
} from './tools/toolkit/connection-core';
export type { OpenApiSpec, RuntimePlatform, SpecSource } from './runtime-core';
export type { RequestBudget, RequestLimits } from './adapter/request-budget';
export type {
    MultipartFieldPreview,
    RequestApproval,
    RequestApprovalOptions,
    RequestBodyPreview,
    RequestCallEvent,
    RequestPolicy,
    RequestToApprove
} from './adapter/request-engine';
export type { ISandbox, SandboxFactory } from './sandbox/interface';
export type { ExecutionContext, SandboxConfig, SandboxResult } from './sandbox/types';
export type {
    DotCMSTool,
    DotCMSToolAnnotations,
    ExecuteToolOptions,
    SearchToolOptions,
    ToolCallOptions
} from './tools/toolkit/types';
export type { ToolFailure, ToolFailureCode } from './tools/toolkit/tool-runtime';
export type { CodeToolResult, JSONValue, ToolModelOutput } from './tools/toolkit/results';
