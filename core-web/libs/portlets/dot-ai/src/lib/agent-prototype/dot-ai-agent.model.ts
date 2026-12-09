import { createOpenAICompatible } from '@ai-sdk/openai-compatible';

import { DOCUMENT } from '@angular/common';
import { inject, InjectionToken } from '@angular/core';

import type { LanguageModel } from 'ai';

/** The OpenAI-compatible inference family the agent talks to, on the page's own origin. */
export const DOT_AI_INFERENCE_PATH = '/api/inference/v1';

/** Builds the language model for a model id from `GET /api/inference/v1/models`. */
export type DotAiAgentModelFactory = (modelId: string) => LanguageModel;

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
export const DOT_AI_AGENT_MODEL_FACTORY = new InjectionToken<DotAiAgentModelFactory>(
    'DOT_AI_AGENT_MODEL_FACTORY',
    {
        providedIn: 'root',
        factory: () => {
            const origin = inject(DOCUMENT).location.origin;
            const provider = createOpenAICompatible({
                name: 'dotcms',
                baseURL: `${origin}${DOT_AI_INFERENCE_PATH}`
            });

            return (modelId: string) => provider(modelId);
        }
    }
);
