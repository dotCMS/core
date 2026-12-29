import { createOpenAICompatible } from '@ai-sdk/openai-compatible';

import { DOCUMENT } from '@angular/common';
import { inject, InjectionToken } from '@angular/core';

import type {
    OpenApiSpec,
    RequestApproval,
    RequestBudget,
    RequestToApprove,
    RuntimePlatform
} from '@dotcms/ai/browser';
import type { AgentMessage } from '@dotcms/ai-ui';
import { AI_INFERENCE_ENDPOINT } from '@dotcms/data-access';
import type { ComponentStatus } from '@dotcms/dotcms-models';

import type { InferUITools, LanguageModel, ToolSet, UIMessage } from 'ai';

/** Builds the language model for a model id from `GET /api/inference/v1/models`. */
export type DotAgentModelFactory = (modelId: string) => LanguageModel;

/**
 * How the agent screen turns a model id into a language model. Its own token so a spec can
 * hand the screen a mock model instead of the network.
 *
 * The provider is given no `apiKey`, so it sends no `Authorization` header: the request is a
 * same-origin `fetch` and the browser attaches the dotCMS session cookie.
 *
 * `baseURL` is absolute because the provider builds each request URL with `new URL(baseURL +
 * path)`, which throws on a relative path.
 */
export const DOT_AGENT_MODEL_FACTORY = new InjectionToken<DotAgentModelFactory>(
    'DOT_AGENT_MODEL_FACTORY',
    {
        providedIn: 'root',
        factory: () => {
            const origin = inject(DOCUMENT).location.origin;
            const provider = createOpenAICompatible({
                name: 'dotcms',
                baseURL: `${origin}${AI_INFERENCE_ENDPOINT}`
            });

            return (modelId: string) => provider(modelId);
        }
    }
);

/**
 * Replaces parts of the platform the agent's tools run model-written code on. Empty in the
 * app, where code runs in a Web Worker; a spec supplies a sandbox, since jsdom has no `Worker`.
 */
export const DOT_AGENT_PLATFORM = new InjectionToken<Partial<RuntimePlatform>>(
    'DOT_AGENT_PLATFORM',
    { providedIn: 'root', factory: () => ({}) }
);

/**
 * A request the model's code wants to make that waits for the user's Allow or Deny: its method
 * and path, and the query and body it would send, exactly as the request engine would send them.
 */
export interface DotAgentApproval extends RequestToApprove {
    id: number;
}

/** A message part as the template draws it: markdown text, or one row per tool call. */
export type DotAgentViewPart =
    | { kind: 'text'; key: string; text: string }
    | { kind: 'tool'; key: string; row: AgentMessage };

/** A chat message as the template draws it. */
export interface DotAgentViewMessage {
    id: string;
    role: UIMessage['role'];
    parts: DotAgentViewPart[];
}

/**
 * The chat message type the agent's stream produces: no data parts, and tool parts typed by
 * the generic `ToolSet` the tool factory declares.
 */
export type DotAgentUIMessage = UIMessage<unknown, never, InferUITools<ToolSet>>;

/** The agent screen's state. The conversation itself is the AI SDK Chat's, not state. */
export interface DotAgentState {
    modelsStatus: ComponentStatus;
    /** The ids of the site's chat models. */
    models: string[];
    /** The model the next question goes to. */
    modelId: string | null;
    /** Set when the user pressed Stop, so the transcript can say the answer was cut short. */
    stopped: boolean;
    /**
     * Set when the last answer ended at the step limit while the model was still calling
     * tools, so the transcript can say the job may be unfinished.
     */
    stepLimit: boolean;
    /** Requests waiting for the user's Allow or Deny, oldest first. */
    approvals: DotAgentApproval[];
    /**
     * The tool calls in which a request was refused (by the whitelist or the request budget)
     * or denied by the user. Kept on the host, since the model's code can catch the refusal
     * and return normally.
     */
    refusedToolCalls: string[];
}

/** What drawing one tool call's row needs besides the call itself. */
export interface DotAgentRowContext {
    translate: (key: string) => string;
    /** Whether the call's message is the one being answered right now. */
    live: boolean;
    /** The tool calls in which a request was refused or denied. */
    refused: ReadonlySet<string>;
}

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
    /** Told the id of each tool call in which a request was refused or denied. */
    onRefused?: (toolCallId: string) => void;
    /** Told which instance-context list (sites, content types…) could not be loaded. */
    onContextError?: (label: string, error: unknown) => void;
}
