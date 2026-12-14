import {
    dotcmsConnection,
    executeTool,
    loadLiveSpec,
    type OpenApiSpec,
    type RequestApproval,
    type RequestBudget,
    type RuntimePlatform,
    searchTool,
    whitelistPolicy
} from '@dotcms/ai/browser';

import type { ToolSet } from 'ai';

/** What the agent's tools need from the screen that hosts them. */
export interface DotAgentToolsConfig {
    /** The dotCMS instance: the page's own origin, whose session cookie authenticates. */
    origin: string;
    /** The instance's OpenAPI document, filtered to the whitelist; `search` reads it. */
    spec: () => Promise<OpenApiSpec>;
    /** Asked before each request the model's code makes; resolve `false` to refuse it. */
    beforeRequest: RequestApproval;
    /** Caps the requests the model's code makes, per tool call and per turn. */
    budget: RequestBudget;
    /** Replaces parts of the browser platform; a spec passes a sandbox that needs no `Worker`. */
    platform?: Partial<RuntimePlatform>;
}

/**
 * The agent's tools: the same `search` and `execute` the dotCMS MCP server gives a model.
 *
 * - `search` runs the model's code against the instance's own OpenAPI document, to find an
 *   endpoint.
 * - `execute` runs the model's code with an `api.request` that calls this instance, on the
 *   user's session: no token exists on the page. The whitelist bounds which endpoints it may
 *   call, `beforeRequest` lets the user decide on each one that would change something, and
 *   `budget` caps how many requests the code may make.
 *
 * Both run the model's code in a Web Worker, never on the page itself.
 */
export function createDotAgentTools({
    origin,
    spec,
    beforeRequest,
    budget,
    platform
}: DotAgentToolsConfig): ToolSet {
    const connection = dotcmsConnection(
        { url: origin, auth: 'session', beforeRequest, budget },
        platform
    );

    return {
        search: searchTool(connection, { spec }),
        execute: executeTool(connection, { allow: whitelistPolicy })
    };
}

/**
 * Reads the instance's `/api/openapi.json` and filters it to the whitelist, once: later calls
 * get the same promise. A failed read is not kept, so the next call tries again.
 */
export function createLiveSpecLoader(): () => Promise<OpenApiSpec> {
    let spec: Promise<OpenApiSpec> | undefined;

    return () => {
        spec ??= loadLiveSpec(fetchJson).catch((error: unknown) => {
            spec = undefined;
            throw error;
        });

        return spec;
    };
}

/** A same-origin GET on the session cookie, as JSON. */
async function fetchJson(path: string): Promise<unknown> {
    const response = await fetch(path, {
        credentials: 'same-origin',
        headers: { Accept: 'application/json' }
    });

    if (!response.ok) {
        throw new Error(`GET ${path} failed with HTTP ${response.status}`);
    }

    return response.json();
}
