import { vi } from 'vitest';

import { DOCUMENT } from '@angular/common';
import { TestBed } from '@angular/core/testing';

import { DOT_AGENT_MODEL_FACTORY } from './dot-agent.model';

import type { LanguageModel } from 'ai';

/** A language model object, as the factory returns: not a model id string. */
type ModelObject = Extract<LanguageModel, { doGenerate: unknown }>;

/** A minimal OpenAI chat completion. */
const COMPLETION = {
    id: 'chatcmpl-1',
    object: 'chat.completion',
    created: 0,
    model: 'gpt-4o',
    choices: [{ index: 0, message: { role: 'assistant', content: 'Hi' }, finish_reason: 'stop' }],
    usage: { prompt_tokens: 1, completion_tokens: 1, total_tokens: 2 }
};

describe('DOT_AGENT_MODEL_FACTORY', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    /** Asks the real factory's model one question and returns the request it made. */
    const askOnce = async () => {
        const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
            new Response(JSON.stringify(COMPLETION), {
                status: 200,
                headers: { 'Content-Type': 'application/json' }
            })
        );
        const model = TestBed.inject(DOT_AGENT_MODEL_FACTORY)('gpt-4o') as ModelObject;

        const result = await model.doGenerate({
            prompt: [{ role: 'user', content: [{ type: 'text', text: 'Hello' }] }]
        });

        expect(fetchSpy).toHaveBeenCalledTimes(1);
        const [url, init] = fetchSpy.mock.calls[0] as [string, RequestInit];

        return { url, init, headers: new Headers(init.headers), result };
    };

    it("should call the page origin's chat completions endpoint for the model", async () => {
        const origin = TestBed.inject(DOCUMENT).location.origin;

        const { url, init, result } = await askOnce();

        expect(url).toBe(`${origin}/api/inference/v1/chat/completions`);
        expect(init.method).toBe('POST');
        expect(JSON.parse(String(init.body))).toMatchObject({ model: 'gpt-4o' });
        expect(result.content).toEqual([{ type: 'text', text: 'Hi' }]);
    });

    it('should send no Authorization header, leaving the session cookie to authenticate', async () => {
        const { init, headers } = await askOnce();

        expect(headers.has('Authorization')).toBe(false);
        // No credentials mode set: a same-origin fetch, which carries the session cookie.
        expect(init.credentials ?? 'same-origin').toBe('same-origin');
    });
});
