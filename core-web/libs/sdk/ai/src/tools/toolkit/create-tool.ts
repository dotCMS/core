import { z } from 'zod';

import { resolveConnection, type DotCMSConnection } from './connection-core';
import { modelChosenPolicy, toolPolicy, type Endpoint } from './endpoints';
import { modelOutputText, renderToolOutput } from './results';
import { createToolRuntime, toToolFailure, type ToolFailure } from './tool-runtime';

import { ValidationError } from '../../sandbox/errors';

import type {
    DotCMSTool,
    DotCMSToolAnnotations,
    ExecuteToolOptions,
    RequestToolOptions,
    SearchToolOptions
} from './types';
import type { DotCMSRuntime, OpenApiSpec, RuntimePlatform } from '../../runtime-core';

/** The union of every factory's options — what `createTool` may find on any of them. */
type AnyToolOptions = Partial<ExecuteToolOptions> &
    Partial<RequestToolOptions> &
    Partial<SearchToolOptions>;

/** What a tool's handler receives for one call. */
export interface ToolContext<TOptions extends object> {
    /** The options the tool's factory was called with. */
    options: TOptions;
    /**
     * Build this call's runtime from the resolved connection. Throws `ConfigurationError` when
     * the URL or token is empty, which `execute` turns into a `CONFIGURATION` failure.
     */
    runtime(runtimeOptions?: {
        timeout?: number;
        includeSpec?: boolean;
        spec?: OpenApiSpec;
    }): DotCMSRuntime;
    /** The connection's platform: where code runs, and what the environment has bundled. */
    platform: RuntimePlatform;
    /** Aborts when the agent loop cancels this call. */
    signal?: AbortSignal;
}

/**
 * The static half of a tool — everything except the connection and options a consumer passes
 * its factory. `handler` receives input that already passed `inputSchema`, and anything it
 * throws becomes a `ToolFailure`.
 */
export interface ToolDefinition<TInput extends z.ZodObject, TResult, TOptions extends object> {
    name: string;
    title: string;
    description: string;
    inputSchema: TInput;
    annotations: DotCMSToolAnnotations;
    /**
     * Every endpoint the tool calls — enforced, not documented: any other request fails with
     * a `POLICY` failure before it reaches the wire. `'model-chosen'` is for `execute` alone,
     * where the model picks the endpoints and the consumer's `allow` bounds them instead.
     */
    endpoints: readonly Endpoint[] | 'model-chosen';
    /** Appended to the rejection message when a request falls outside `endpoints`. */
    endpointHint?: string;
    /**
     * The tool's text form, for a tool whose result IS text (`search`, `execute`): shown to the
     * model as text rather than as a JSON string escaped inside an object. Omit it and results
     * are shown as structured JSON. Declared here, typed against `TResult`, so the choice is the
     * tool's — never inferred from what a result happens to look like.
     */
    toText?: (result: TResult) => string;
    handler(input: z.output<TInput>, ctx: ToolContext<TOptions>): Promise<TResult>;
}

/** Identity helper that infers the generics, so each handler sees its own input type. */
export function defineTool<TInput extends z.ZodObject, TResult, TOptions extends object = object>(
    definition: ToolDefinition<TInput, TResult, TOptions>
): ToolDefinition<TInput, TResult, TOptions> {
    return definition;
}

/**
 * Turn a definition, a connection and a consumer's options into the tool a framework
 * registers.
 *
 * Cheap and side-effect free: nothing is resolved or fetched here. The connection is resolved
 * inside `execute`, on every call — so a host started without credentials still boots and
 * lists its tools, and each call reports the `CONFIGURATION` problem instead of the host
 * crashing at startup.
 *
 * The one thing checked here is the consumer's own static `allow` list (`executeTool`), which
 * becomes the tool's policy now: an entry that is not a path throws a `ValidationError`, so a
 * malformed security boundary fails at startup instead of opening the API (see
 * `toRequestPolicy`).
 */
export function createTool<TInput extends z.ZodObject, TResult, TOptions extends AnyToolOptions>(
    definition: ToolDefinition<TInput, TResult, TOptions>,
    connection: DotCMSConnection,
    options: TOptions
): DotCMSTool<TInput, TResult> {
    // The tool owns its endpoints; only `execute`'s are the model's to choose and the
    // consumer's to bound.
    const policy =
        definition.endpoints === 'model-chosen'
            ? modelChosenPolicy(options.allow)
            : toolPolicy(definition.name, definition.endpoints, definition.endpointHint);

    // One rendering, two views of it: `toModelOutput` for frameworks that take structured model
    // output (the AI SDK), `toText` for text-only transports (MCP). They cannot disagree.
    const render = (output: TResult | ToolFailure) => renderToolOutput(definition.toText, output);

    return {
        name: definition.name,
        title: definition.title,
        description: definition.description,
        inputSchema: definition.inputSchema,
        annotations: definition.annotations,
        toModelOutput: ({ output }) => render(output),
        toText: (output) => modelOutputText(render(output)),
        async execute(input, callOptions) {
            // The trust boundary, same as `defineAdapter`'s `input`: AI SDK and MCP validate
            // before calling, but a hand-rolled agent loop may not, and a handler must never
            // see input its schema did not accept. Re-parsing already-valid input is a no-op.
            const parsed = definition.inputSchema.safeParse(input);
            if (!parsed.success) {
                return toToolFailure(
                    definition.name,
                    new ValidationError(
                        `Invalid arguments for "${definition.name}":\n${z.prettifyError(parsed.error)}`,
                        parsed.error.issues
                    )
                );
            }

            // A throw that escapes here reaches an MCP client as a PROTOCOL error, or an agent
            // loop as an exception, rather than as a result the model can read and act on.
            try {
                const { url, token, config, platform } = await resolveConnection(connection);

                const ctx: ToolContext<TOptions> = {
                    options,
                    platform,
                    signal: callOptions?.abortSignal,
                    runtime: (runtimeOptions) =>
                        createToolRuntime(
                            {
                                url,
                                token,
                                auth: config.auth,
                                allow: policy,
                                beforeRequest: config.beforeRequest,
                                budget: config.budget,
                                onCall: config.onCall,
                                onContextError: config.onContextError,
                                includeStacks: options.includeStacks
                            },
                            { ...runtimeOptions, requestTimeout: options.requestTimeout },
                            platform
                        )
                };

                return await definition.handler(parsed.data, ctx);
            } catch (error) {
                return toToolFailure(definition.name, error);
            }
        }
    };
}
