import { createOpenAICompatible } from '@ai-sdk/openai-compatible';

import { DOCUMENT } from '@angular/common';
import { inject, InjectionToken } from '@angular/core';

import type { RequestToApprove, RuntimePlatform } from '@dotcms/ai/browser';
import type { AgentMessage } from '@dotcms/ai-ui';
import { AI_INFERENCE_ENDPOINT } from '@dotcms/data-access';

import type { LanguageModel, UIMessage } from 'ai';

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
