import { mockProvider } from '@openng/spectator/vitest';
import { MockLanguageModelV4 } from 'ai/test';
import { Observable, of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { createEnvironmentInjector, EnvironmentInjector, NgZone } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { DotAiInferenceService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus, DotAiInferenceModel } from '@dotcms/dotcms-models';

import { DotAgentStore } from './dot-agent.store';

import { DOT_AGENT_MODEL_FACTORY, DOT_AGENT_PLATFORM } from '../dot-agent.model';
import {
    ANSWER_STEP,
    DotCMSCall,
    dotCMSFetch,
    inlineSandbox,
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

    const stubDotCMS = () => {
        const calls: DotCMSCall[] = [];
        vi.spyOn(globalThis, 'fetch').mockImplementation(dotCMSFetch(calls));

        return calls;
    };

    /** What the model was sent back for the tool call it made in step `step`. */
    const toolResultSentAfter = (step: number) =>
        JSON.stringify(
            model.doStreamCalls[step + 1].prompt.filter((m) => m.role === 'tool').at(-1)
        );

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
        it('should ignore a blank message', () => {
            model = new MockLanguageModelV4({ doStream: [streamOf(ANSWER_STEP)] });
            createStore();

            store.send('   ');

            expect(store.busy()).toBe(false);
            expect(model.doStreamCalls).toHaveLength(0);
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
                expect.objectContaining({ method: 'POST', path: '/api/v2/tags' })
            ]);
            expect(store.showThinking()).toBe(false);
            const tool = store.transcript().at(-1)?.parts.at(-1);
            expect(tool?.kind === 'tool' && tool.row.sub).toBe('dot-agent.tool.running');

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
