import { mockProvider } from '@openng/spectator/vitest';
import { APICallError } from 'ai';
import { MockLanguageModelV4 } from 'ai/test';
import { Observable, of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { createEnvironmentInjector, EnvironmentInjector, NgZone } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { AGENT_MESSAGE_TONE } from '@dotcms/ai-ui';
import { DotAiInferenceService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus, DotAiInferenceModel } from '@dotcms/dotcms-models';

import { DotAgentStore } from './dot-agent.store';

import { DOT_AGENT_MODEL_FACTORY, DOT_AGENT_PLATFORM } from '../dot-agent.model';
import {
    ANSWER_STEP,
    DotCMSCall,
    dotCMSFetch,
    inlineSandbox,
    NEVER_ENDING_CODE,
    streamOf,
    toolCallStep,
    WRITE_CODE
} from '../testing/dot-agent.mock';

const CHAT_MODELS: DotAiInferenceModel[] = [
    { id: 'text-embedding-3-small', type: 'embedding' },
    { id: 'gpt-4o', type: 'chat' },
    { id: 'gpt-4o-mini', type: 'chat' }
];

describe('DotAgentStore', () => {
    let model: MockLanguageModelV4;
    let injector: EnvironmentInjector;
    let store: InstanceType<typeof DotAgentStore>;

    /** Creates the store as the screen does, in an injector of its own that a test can destroy. */
    const createStore = (models: Observable<DotAiInferenceModel[]> = of(CHAT_MODELS)) => {
        TestBed.configureTestingModule({
            providers: [
                mockProvider(DotAiInferenceService, { getModels: () => models }),
                mockProvider(DotMessageService, { get: (key: string) => key }),
                { provide: DOT_AGENT_MODEL_FACTORY, useValue: () => model },
                { provide: DOT_AGENT_PLATFORM, useValue: { createSandbox: inlineSandbox } }
            ]
        });
        injector = createEnvironmentInjector([DotAgentStore], TestBed.inject(EnvironmentInjector));
        store = injector.get(DotAgentStore);
    };

    const stubDotCMS = (failing: Record<string, number> = {}) => {
        const calls: DotCMSCall[] = [];
        vi.spyOn(globalThis, 'fetch').mockImplementation(dotCMSFetch(calls, failing));

        return calls;
    };

    /** What the model was sent back for the tool call it made in step `step`. */
    const toolResultSentAfter = (step: number) =>
        JSON.stringify(
            model.doStreamCalls[step + 1].prompt.filter((m) => m.role === 'tool').at(-1)
        );

    /** The row of part `part` of transcript message `message`; fails when it is not a tool row. */
    const toolRow = (message: number, part: number) => {
        const found = store.transcript()[message]?.parts[part];
        if (found?.kind !== 'tool') {
            throw new Error(`message ${message} part ${part} is not a tool row`);
        }

        return found.row;
    };

    /** Runs one question whose single tool call runs `code`, to its answer. */
    const runOneCall = async (code: string, failing: Record<string, number> = {}) => {
        model = new MockLanguageModelV4({
            doStream: [streamOf(toolCallStep('call-1', 'execute', code)), streamOf(ANSWER_STEP)]
        });
        const calls = stubDotCMS(failing);
        createStore();

        store.send('Do it');
        await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
        await vi.waitFor(() => expect(store.busy()).toBe(false));

        return calls;
    };

    const startWrite = async () => {
        model = new MockLanguageModelV4({
            doStream: [
                streamOf(toolCallStep('call-1', 'execute', WRITE_CODE)),
                streamOf(ANSWER_STEP)
            ]
        });
        const calls = stubDotCMS();
        createStore();

        store.send('Create a tag called agent-test');
        await vi.waitFor(() => expect(store.approvals()).toHaveLength(1));

        return calls;
    };

    afterEach(() => {
        vi.restoreAllMocks();
    });

    describe('models', () => {
        it('should keep only chat models and select the first', () => {
            createStore();

            expect(store.modelsStatus()).toBe(ComponentStatus.LOADED);
            expect(store.models()).toEqual(['gpt-4o', 'gpt-4o-mini']);
            expect(store.modelId()).toBe('gpt-4o');
            expect(store.canSend()).toBe(true);
        });

        it('should select nothing when the site has no chat model', () => {
            createStore(of([{ id: 'dall-e-3', type: 'image' }]));

            expect(store.modelsStatus()).toBe(ComponentStatus.LOADED);
            expect(store.models()).toEqual([]);
            expect(store.modelId()).toBeNull();
            expect(store.canSend()).toBe(false);
        });

        it('should report an error when the models cannot be loaded', () => {
            const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

            createStore(throwError(() => new Error('401')));

            expect(store.modelsStatus()).toBe(ComponentStatus.ERROR);
            expect(consoleError).toHaveBeenCalled();
        });

        it('should switch to the model the user selects', () => {
            createStore();

            store.selectModel('gpt-4o-mini');

            expect(store.modelId()).toBe('gpt-4o-mini');
        });
    });

    describe('send', () => {
        it('should ignore a blank message', async () => {
            model = new MockLanguageModelV4({ doStream: [streamOf(ANSWER_STEP)] });
            createStore();

            store.send('   ');
            // The Chat awaits before it records a message or calls the model: give a send that
            // did go out the time to reach it.
            await new Promise((resolve) => setTimeout(resolve, 50));

            expect(model.doStreamCalls).toHaveLength(0);
            expect(store.transcript()).toEqual([]);
            expect(store.busy()).toBe(false);
        });

        it("should start the agent loop outside Angular's zone", async () => {
            // Checked at the call, not inside the model: the SDK's native `await` drops the
            // zone context, so the model would see no zone either way.
            model = new MockLanguageModelV4({ doStream: [streamOf(ANSWER_STEP)] });
            createStore();
            const outside = vi.spyOn(TestBed.inject(NgZone), 'runOutsideAngular');

            store.send('Hello');

            expect(outside).toHaveBeenCalledTimes(1);
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
        });

        it('should search the live spec, then execute a read through the session', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'search', 'return Object.keys(spec.paths)')),
                    streamOf(
                        toolCallStep(
                            'call-2',
                            'execute',
                            "return await api.request({ path: '/api/v2/tags' })"
                        )
                    ),
                    streamOf(ANSWER_STEP)
                ]
            });
            const calls = stubDotCMS();
            createStore();

            store.send('How many tags are there?');

            // `busy` turns true a tick after `send`, so wait for the answer itself.
            await vi.waitFor(() =>
                expect(store.transcript().at(-1)?.parts.at(-1)).toEqual(
                    expect.objectContaining({ text: 'There are **2** tags.' })
                )
            );
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            const [question, answer] = store.transcript();
            expect(question.role).toBe('user');
            expect(
                answer.parts.map((part) => (part.kind === 'tool' ? part.row : part.text))
            ).toEqual([
                expect.objectContaining({ text: 'search', sub: 'dot-agent.tool.done' }),
                expect.objectContaining({ text: 'execute', sub: 'dot-agent.tool.done' }),
                'There are **2** tags.'
            ]);
            expect(calls.filter((c) => c.path === '/api/openapi.json')).toHaveLength(1);
            expect(toolResultSentAfter(1)).toContain('sports');
            expect(store.approvals()).toEqual([]);
            expect(store.error()).toBeNull();
        });
    });

    describe('approvals', () => {
        it('should hold a write for the user and show it as running', async () => {
            await startWrite();

            expect(store.approvals()).toEqual([
                {
                    id: expect.any(Number),
                    method: 'POST',
                    path: '/api/v2/tags',
                    body: { type: 'json', value: [{ name: 'agent-test' }] }
                }
            ]);
            expect(store.showThinking()).toBe(false);
            const tool = store.transcript().at(-1)?.parts.at(-1);
            expect(tool?.kind === 'tool' && tool.row.sub).toBe('dot-agent.tool.running');

            store.answer(store.approvals()[0].id, false);
            await vi.waitFor(() => expect(store.busy()).toBe(false));
        });

        it('should show the user the query a write sends', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(
                        toolCallStep(
                            'call-1',
                            'execute',
                            "return await api.request({ method: 'DELETE', path: '/api/v2/tags/news', query: { force: true } })"
                        )
                    ),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS();
            createStore();

            store.send('Delete the news tag');
            await vi.waitFor(() => expect(store.approvals()).toHaveLength(1));

            expect(store.approvals()[0]).toEqual({
                id: expect.any(Number),
                method: 'DELETE',
                path: '/api/v2/tags/news',
                query: { force: 'true' }
            });

            store.answer(store.approvals()[0].id, false);
            await vi.waitFor(() => expect(store.busy()).toBe(false));
        });

        it('should not send a write the user denies', async () => {
            const calls = await startWrite();

            store.answer(store.approvals()[0].id, false);

            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(store.approvals()).toEqual([]);
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
            expect(toolResultSentAfter(0)).toContain('denied by the user');
        });

        it('should send a write the user allows', async () => {
            const calls = await startWrite();

            store.answer(store.approvals()[0].id, true);

            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(store.approvals()).toEqual([]);
            expect(calls.find((c) => c.method === 'POST')?.path).toBe('/api/v2/tags');
            expect(toolResultSentAfter(0)).toContain('created');
        });

        it('should deny a pending write when Stop is pressed', async () => {
            const calls = await startWrite();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);

            store.stop();

            expect(store.approvals()).toEqual([]);
            expect(store.stopped()).toBe(true);
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        });

        it('should deny a pending write when the screen goes away', async () => {
            const calls = await startWrite();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);

            injector.destroy();

            expect(store.approvals()).toEqual([]);
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        });
    });

    describe('request budget', () => {
        /** Model code that makes `n` reads and returns the refusals, if any. */
        const reads = (n: number) =>
            `const refused = [];
             for (let i = 0; i < ${n}; i++) {
                 try { await api.request({ path: '/api/v2/tags' }); }
                 catch (e) { refused.push(e.message); }
             }
             return refused;`;

        const tagReads = (calls: DotCMSCall[]) =>
            calls.filter((c) => c.method === 'GET' && c.path === '/api/v2/tags').length;

        const answered = () =>
            vi.waitFor(() =>
                expect(store.transcript().at(-1)?.parts.at(-1)).toEqual(
                    expect.objectContaining({ text: 'There are **2** tags.' })
                )
            );

        it('should stop a turn at 50 requests, and give the next message its own 50', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'execute', reads(20))),
                    streamOf(toolCallStep('call-2', 'execute', reads(20))),
                    streamOf(toolCallStep('call-3', 'execute', reads(20))),
                    streamOf(ANSWER_STEP),
                    streamOf(toolCallStep('call-4', 'execute', reads(5))),
                    streamOf(ANSWER_STEP)
                ]
            });
            const calls = stubDotCMS();
            createStore();

            store.send('Read the tags many times');
            await answered();
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(tagReads(calls)).toBe(50);
            expect(toolResultSentAfter(2)).toContain('50 requests per turn');

            store.send('Read them again');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(4));
            await answered();
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(tagReads(calls)).toBe(55);
            expect(toolResultSentAfter(4)).toContain('[]');
        });

        it('should show an over-budget call on its tool row as a policy refusal shows', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    // Not caught: the 21st request fails the whole call.
                    streamOf(
                        toolCallStep(
                            'call-1',
                            'execute',
                            "for (let i = 0; i < 21; i++) await api.request({ path: '/api/v2/tags' }); return 'all read';"
                        )
                    ),
                    streamOf(ANSWER_STEP),
                    // The user denies a write, also not caught.
                    streamOf(
                        toolCallStep(
                            'call-2',
                            'execute',
                            "await api.request({ method: 'POST', path: '/api/v2/tags', body: [] }); return 'created';"
                        )
                    ),
                    streamOf(ANSWER_STEP)
                ]
            });
            const calls = stubDotCMS();
            createStore();

            store.send('Read the tags 21 times');
            await answered();
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(tagReads(calls)).toBe(20);
            expect(toolResultSentAfter(0)).toContain('PolicyError');
            expect(toolResultSentAfter(0)).toContain('20 requests per call');

            store.send('Create a tag');
            await vi.waitFor(() => expect(store.approvals()).toHaveLength(1));
            store.answer(store.approvals()[0].id, false);
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(4));
            await answered();
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            const failedRow = (id: string) => ({
                id,
                text: 'execute',
                icon: 'error',
                sub: 'dot-agent.tool.failed',
                tone: AGENT_MESSAGE_TONE.DANGER
            });
            expect(toolResultSentAfter(2)).toContain('PolicyError');
            expect(toolRow(1, 0)).toEqual(failedRow('call-1'));
            expect(toolRow(3, 0)).toEqual(failedRow('call-2'));
        });
    });

    describe('tool rows', () => {
        const failed = (text = 'execute') => ({
            id: 'call-1',
            text,
            icon: 'error',
            sub: 'dot-agent.tool.failed',
            tone: AGENT_MESSAGE_TONE.DANGER
        });
        const refused = {
            id: 'call-1',
            text: 'execute',
            icon: 'block',
            sub: 'dot-agent.tool.refused',
            tone: AGENT_MESSAGE_TONE.WARNING
        };

        it('should show a call that succeeded as done', async () => {
            await runOneCall("return await api.request({ path: '/api/v2/tags' });");

            expect(toolRow(1, 0)).toEqual({
                id: 'call-1',
                text: 'execute',
                icon: 'check',
                sub: 'dot-agent.tool.done',
                tone: AGENT_MESSAGE_TONE.SUCCESS
            });
        });

        it('should show a write the user denied as refused, even when the code caught it', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'execute', WRITE_CODE)),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS();
            createStore();
            store.send('Create a tag');
            await vi.waitFor(() => expect(store.approvals()).toHaveLength(1));

            store.answer(store.approvals()[0].id, false);
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(toolResultSentAfter(0)).toContain('denied by the user');
            expect(toolRow(1, 0)).toEqual(refused);
        });

        it('should show a path the whitelist refused as refused, even when the code caught it', async () => {
            await runOneCall(
                "try { await api.request({ path: '/api/v1/apps' }); } catch (e) { return e.message; }"
            );

            expect(toolResultSentAfter(0)).toContain('outside the endpoints this agent may call');
            expect(toolRow(1, 0)).toEqual(refused);
        });

        it('should show a call over the request budget as failed', async () => {
            await runOneCall(
                "for (let i = 0; i < 21; i++) await api.request({ path: '/api/v2/tags' }); return 'all read';"
            );

            expect(toolResultSentAfter(0)).toContain('20 requests per call');
            expect(toolRow(1, 0)).toEqual(failed());
        });

        it('should show a call that timed out as failed', async () => {
            await runOneCall(
                "throw Object.assign(new Error('Execution timed out after 45000ms'), { name: 'TimeoutError', code: 'TIMEOUT' });"
            );

            expect(toolResultSentAfter(0)).toContain('TimeoutError');
            expect(toolRow(1, 0)).toEqual(failed());
        });

        it('should show a tool that answered with a failure as failed', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'search', 'return Object.keys(spec.paths)')),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS({ '/api/openapi.json': 500 });
            createStore();

            store.send('Find the tags endpoint');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(toolResultSentAfter(0)).toContain('"ok":false');
            expect(toolRow(1, 0)).toEqual(failed('search'));
        });
    });

    describe('chat failures', () => {
        const failWith = async (error: Error) => {
            model = new MockLanguageModelV4({
                // Not `async`: this file is compiled to zone.js promises, which a provider's
                // own code is not. Thrown here, the error rejects the mock's native promise,
                // as a real provider's failed request does.
                doStream: () => {
                    throw error;
                }
            });
            createStore();
            const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

            store.send('Hello');
            await vi.waitFor(() => expect(store.error()).not.toBeNull());

            return consoleError;
        };

        const apiError = (statusCode?: number) =>
            new APICallError({
                message: 'provider said: invalid key sk-secret for prompt "Hello"',
                url: 'http://localhost/api/inference/v1/chat/completions',
                requestBodyValues: { messages: [{ role: 'user', content: 'Hello' }] },
                statusCode,
                isRetryable: false
            });

        it.each([
            ['an expired session', 401, 'dot-agent.error.session'],
            ['a refused session', 403, 'dot-agent.error.session'],
            ['a rate limit', 429, 'dot-agent.error.rate-limit'],
            ['a provider failure', 500, 'dot-agent.error.provider'],
            ['a bad gateway', 502, 'dot-agent.error.provider'],
            ['no answer at all', undefined, 'dot-agent.error.network']
        ])('should explain %s', async (_label, status, key) => {
            await failWith(apiError(status));

            expect(store.error()).toBe(key);
        });

        it('should explain a network failure', async () => {
            await failWith(new TypeError('Failed to fetch'));

            expect(store.error()).toBe('dot-agent.error.network');
        });

        it('should fall back to a general message for anything else', async () => {
            await failWith(new Error('something unexpected'));

            expect(store.error()).toBe('dot-agent.error.generic');
        });

        it('should never show or log what the provider said', async () => {
            // A failed stream rejects promises the SDK marks handled with a native `await`. In
            // this test environment the SDK is not downlevelled, so that `await` lands after
            // zone.js checks for unhandled rejections, and zone would log each one: something
            // the admin's downlevelled build does not do. Zone's report is turned off here so
            // that what is left is what the store and the SDK log themselves.
            const zone = Zone as unknown as Record<string, unknown>;
            const ignoreZoneReports = Zone.__symbol__('ignoreConsoleErrorUncaughtError');
            zone[ignoreZoneReports] = true;

            try {
                const consoleError = await failWith(apiError(401));
                await new Promise((resolve) => setTimeout(resolve, 20));
                // An Error's message is not enumerable: spell it out, or a logged error looks clean.
                const logged = JSON.stringify(consoleError.mock.calls, (_key, value) =>
                    value instanceof Error
                        ? { ...value, name: value.name, message: value.message }
                        : value
                );

                expect(store.error()).not.toContain('sk-secret');
                expect(logged).not.toContain('sk-secret');
                expect(logged).not.toContain('Hello');
                expect(logged).toContain('[dot-agent] model call failed');
            } finally {
                zone[ignoreZoneReports] = undefined;
            }
        });

        it('should keep a tool error readable for the model on the next message', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    // Input the tool's schema refuses: the SDK records a tool error.
                    streamOf([
                        { type: 'stream-start', warnings: [] },
                        {
                            type: 'tool-call',
                            toolCallId: 'call-1',
                            toolName: 'execute',
                            input: JSON.stringify({ script: 'return 1' })
                        },
                        {
                            type: 'finish',
                            finishReason: { unified: 'tool-calls', raw: 'tool-calls' },
                            usage: {
                                inputTokens: {
                                    total: 1,
                                    noCache: 1,
                                    cacheRead: undefined,
                                    cacheWrite: undefined
                                },
                                outputTokens: { total: 1, text: 1, reasoning: undefined }
                            }
                        }
                    ]),
                    streamOf(ANSWER_STEP),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS();
            createStore();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);

            store.send('Do it');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            store.send('Again');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(4));
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            const resentHistory = JSON.stringify(model.doStreamCalls[2].prompt);
            expect(resentHistory).toContain('call-1');
            expect(resentHistory).not.toContain('dot-agent.error');
            expect(resentHistory).toMatch(/invalid input|code/i);
        });
    });

    describe('approvals that outlive their run', () => {
        it('should drop the other write when the code ends after one is denied', async () => {
            const both =
                "await Promise.all([api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'a' }] }), " +
                "api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'b' }] })]); return 'both';";
            model = new MockLanguageModelV4({
                doStream: [streamOf(toolCallStep('call-1', 'execute', both)), streamOf(ANSWER_STEP)]
            });
            const calls = stubDotCMS();
            createStore();
            store.send('Create two tags');
            await vi.waitFor(() => expect(store.approvals()).toHaveLength(2));
            const [first, second] = store.approvals();

            store.answer(first.id, false);
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(store.approvals()).toEqual([]);
            store.answer(second.id, true);
            await new Promise((resolve) => setTimeout(resolve, 0));
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        });

        it('should drop a write the code did not wait for when the code ends', async () => {
            const calls = await runOneCall(
                "api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'a' }] }).catch(() => undefined); return 'started';"
            );

            expect(store.approvals()).toEqual([]);
            await new Promise((resolve) => setTimeout(resolve, 0));
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        });
    });

    describe('step limit', () => {
        const searchSteps = (n: number) =>
            Array.from({ length: n }, (_, i) =>
                streamOf(toolCallStep(`call-${i}`, 'search', 'return 1'))
            );

        it('should say the answer was cut off when the model was still calling tools at the limit', async () => {
            model = new MockLanguageModelV4({ doStream: searchSteps(9) });
            stubDotCMS();
            createStore();

            store.send('Do many things');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(model.doStreamCalls).toHaveLength(8);
            expect(store.stepLimit()).toBe(true);
            expect(store.error()).toBeNull();
        });

        it('should say nothing when the model answers within the limit', async () => {
            model = new MockLanguageModelV4({
                doStream: [...searchSteps(7), streamOf(ANSWER_STEP)]
            });
            stubDotCMS();
            createStore();

            store.send('Do a few things');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(model.doStreamCalls).toHaveLength(8);
            expect(store.stepLimit()).toBe(false);
        });

        it('should clear the notice on the next message', async () => {
            model = new MockLanguageModelV4({
                doStream: [...searchSteps(8), streamOf(ANSWER_STEP)]
            });
            stubDotCMS();
            createStore();
            store.send('Do many things');
            await vi.waitFor(() => expect(store.stepLimit()).toBe(true));

            store.send('Continue');

            expect(store.stepLimit()).toBe(false);
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(4));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
        });
    });

    describe('instance context', () => {
        it('should tell the model a list could not be loaded, and log which one', async () => {
            const consoleWarn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);

            await runOneCall('return sites.length;', { '/api/v1/site': 500 });

            expect(toolResultSentAfter(0)).toContain('sites could not be loaded');
            expect(consoleWarn).toHaveBeenCalledWith(
                '[dot-agent] could not load the instance context',
                'sites',
                500
            );
        });
    });

    describe('stop', () => {
        it('should cancel the run and keep what was streamed', async () => {
            let aborted = false;
            model = new MockLanguageModelV4({
                doStream: async ({ abortSignal }) => ({
                    stream: new ReadableStream({
                        start(controller) {
                            controller.enqueue({ type: 'stream-start', warnings: [] });
                            controller.enqueue({ type: 'text-start', id: 'text-1' });
                            controller.enqueue({
                                type: 'text-delta',
                                id: 'text-1',
                                delta: 'Working'
                            });
                            abortSignal?.addEventListener('abort', () => {
                                aborted = true;
                                controller.error(abortSignal.reason);
                            });
                        }
                    })
                })
            });
            createStore();

            store.send('Tell me everything');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            vi.spyOn(console, 'error').mockImplementation(() => undefined);

            store.stop();

            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(aborted).toBe(true);
            expect(store.stopped()).toBe(true);
            expect(store.error()).toBeNull();
            expect(store.transcript().at(-1)?.parts).toEqual([
                expect.objectContaining({ kind: 'text', text: 'Working' })
            ]);
        });

        it('should answer the next message after Stop while a write waited for the user', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'execute', WRITE_CODE)),
                    streamOf(ANSWER_STEP)
                ]
            });
            const calls = stubDotCMS();
            createStore();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            store.send('Create a tag called agent-test');
            await vi.waitFor(() => expect(store.approvals()).toHaveLength(1));

            store.stop();
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            store.send('What happened?');

            await vi.waitFor(() => expect(store.transcript().length).toBeGreaterThanOrEqual(3));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(store.error()).toBeNull();
            expect(store.transcript()).toHaveLength(4);
            expect(store.transcript()[3].parts.at(-1)).toEqual(
                expect.objectContaining({ text: 'There are **2** tags.' })
            );
            expect(toolResultSentAfter(0)).toContain('call-1');
            expect(toolResultSentAfter(0)).toContain('stopped by the user');
            expect(toolResultSentAfter(0)).toContain('may or may not have reached');
            expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        });

        it('should answer the next message after Stop while a call was running', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'execute', NEVER_ENDING_CODE)),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS();
            createStore();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            store.send('Run something long');
            await vi.waitFor(() =>
                expect(store.transcript().at(-1)?.parts.at(-1)?.kind).toBe('tool')
            );

            store.stop();
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            store.send('Never mind');

            await vi.waitFor(() => expect(store.transcript().length).toBeGreaterThanOrEqual(3));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(store.error()).toBeNull();
            expect(store.transcript()).toHaveLength(4);
            expect(toolResultSentAfter(0)).toContain('stopped by the user');
        });

        it('should show a call cut off by Stop as stopped, now and in later turns', async () => {
            model = new MockLanguageModelV4({
                doStream: [
                    streamOf(toolCallStep('call-1', 'execute', NEVER_ENDING_CODE)),
                    streamOf(ANSWER_STEP)
                ]
            });
            stubDotCMS();
            createStore();
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            store.send('Run something long');
            await vi.waitFor(() =>
                expect(store.transcript().at(-1)?.parts.at(-1)?.kind).toBe('tool')
            );
            const stoppedRow = {
                id: 'call-1',
                text: 'execute',
                icon: 'stop_circle',
                sub: 'dot-agent.tool.stopped',
                tone: AGENT_MESSAGE_TONE.WARNING
            };

            store.stop();
            await vi.waitFor(() => expect(store.busy()).toBe(false));

            expect(toolRow(1, 0)).toEqual(stoppedRow);

            store.send('Never mind');
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(4));
            expect(toolRow(1, 0)).toEqual(stoppedRow);
            await vi.waitFor(() => expect(store.busy()).toBe(false));
            expect(toolRow(1, 0)).toEqual(stoppedRow);
        });

        it('should clear the stopped notice on the next message', async () => {
            model = new MockLanguageModelV4({ doStream: [streamOf(ANSWER_STEP)] });
            createStore();
            store.stop();

            store.send('Hello');

            expect(store.stopped()).toBe(false);
            // Let the answer finish so the run ends here rather than in teardown.
            await vi.waitFor(() => expect(store.transcript()).toHaveLength(2));
            await vi.waitFor(() => expect(store.busy()).toBe(false));
        });
    });
});
