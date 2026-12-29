import {
    dotcmsConnection,
    executeTool,
    loadLiveSpec,
    type OpenApiSpec,
    type RequestCallEvent,
    searchTool,
    whitelistPolicy
} from '@dotcms/ai/browser';

import type { DotAgentToolsConfig } from './dot-agent.model';
import type { ToolSet } from 'ai';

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
 *
 * Each tool call gets a connection of its own, so a request the policy, the budget or the user
 * refused is reported through `onRefused` with the id of the call that made it, even when the
 * model's code caught the refusal and returned normally. A connection is only configuration:
 * the runtime, and the instance context it loads, are built per call either way.
 */
export function createDotAgentTools({
    origin,
    spec,
    beforeRequest,
    budget,
    platform,
    onRefused,
    onContextError
}: DotAgentToolsConfig): ToolSet {
    const toolsFor = (onCall?: (event: RequestCallEvent) => void) => {
        const connection = dotcmsConnection(
            { url: origin, auth: 'session', beforeRequest, budget, onCall, onContextError },
            platform
        );

        return {
            search: searchTool(connection, { spec }),
            execute: executeTool(connection, { allow: whitelistPolicy })
        };
    };

    const shared = toolsFor();
    const perCall =
        (name: keyof typeof shared): NonNullable<ToolSet[string]['execute']> =>
        (input, options) =>
            toolsFor((event) => {
                if (event.errorCode === 'POLICY') {
                    onRefused?.(options.toolCallId);
                }
            })[name].execute(input as never, options);

    return {
        search: { ...shared.search, execute: perCall('search') },
        execute: { ...shared.execute, execute: perCall('execute') }
    } as ToolSet;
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
