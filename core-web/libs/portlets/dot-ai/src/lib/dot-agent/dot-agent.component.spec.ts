import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { simulateReadableStream } from 'ai';
import { MockLanguageModelV4 } from 'ai/test';
import { MarkdownModule } from 'ngx-markdown';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import type { ExecutionContext, SandboxFactory, SandboxResult } from '@dotcms/ai/browser';
import { DotMessageService } from '@dotcms/data-access';

import { DotAgentComponent } from './dot-agent.component';
import { DOT_AGENT_MODEL_FACTORY, DOT_AGENT_PLATFORM } from './dot-agent.model';

/** One part of a model stream, as `MockLanguageModelV4.doStream` must return it. */
type StreamPart =
    Awaited<ReturnType<MockLanguageModelV4['doStream']>>['stream'] extends ReadableStream<infer T>
        ? T
        : never;

const usage = {
    inputTokens: { total: 1, noCache: 1, cacheRead: undefined, cacheWrite: undefined },
    outputTokens: { total: 1, text: 1, reasoning: undefined }
};

const finish = (unified: 'stop' | 'tool-calls') => ({
    type: 'finish' as const,
    finishReason: { unified, raw: unified },
    usage
});

/** A model call that asks for one tool. */
const toolCallStep = (id: string, toolName: 'search' | 'execute', code: string) => [
    { type: 'stream-start', warnings: [] },
    { type: 'tool-call', toolCallId: id, toolName, input: JSON.stringify({ code }) },
    finish('tool-calls')
];

/** The last model call of a run: the answer. */
const ANSWER_STEP = [
    { type: 'stream-start', warnings: [] },
    { type: 'text-start', id: 'text-1' },
    { type: 'text-delta', id: 'text-1', delta: 'There are ' },
    { type: 'text-delta', id: 'text-1', delta: '**2** tags.' },
    { type: 'text-end', id: 'text-1' },
    finish('stop')
];

/** The instance's `/api/openapi.json`: one endpoint the whitelist keeps, one it drops. */
const LIVE_SPEC = {
    openapi: '3.0.1',
    paths: {
        '/api/v2/tags': {
            get: { summary: 'List tags', responses: {} },
            post: { summary: 'Create tags', responses: {} }
        },
        '/api/v1/apps': { get: { summary: 'List apps', responses: {} } }
    },
    components: { schemas: {} }
};

const WRITE_CODE =
    "try { await api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'agent-test' }] }); " +
    "return 'created'; } catch (e) { return e.message; }";

/**
 * The realm's real `AsyncFunction`. Looked up at run time: the test build downlevels `async`
 * syntax for zone.js, so an `async` arrow written here would hand back plain `Function`.
 */
const AsyncFunction = new Function('return (async function () {}).constructor')() as new (
    ...args: string[]
) => (...args: unknown[]) => Promise<unknown>;

/**
 * Runs the model's code in the test's own realm, with the `api` and `spec` the runtime hands a
 * sandbox. jsdom has no `Worker`, so the screen's Web Worker sandbox cannot run here.
 */
const inlineSandbox: SandboxFactory = (config) => ({
    async execute<T>(code: string, context: ExecutionContext): Promise<SandboxResult<T>> {
        try {
            const value = await new AsyncFunction('api', 'spec', code)(
                context.adapters['api'],
                context.variables?.['spec']
            );

            return { success: true, value: value as T, logs: [], executionTime: 0 };
        } catch (error) {
            const { name, message, code } = error as {
                name: string;
                message: string;
                code?: string;
            };

            return { success: false, error: { name, message, code }, logs: [], executionTime: 0 };
        }
    },
    getConfig: () => config ?? { timeout: 0 },
    configure: () => undefined,
    dispose: () => undefined
});

const json = (body: unknown) =>
    new Response(JSON.stringify(body), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
    });

const streamOf = (chunks: unknown[]) => ({
    stream: simulateReadableStream<StreamPart>({ chunks: chunks as StreamPart[] })
});

describe('DotAgentComponent', () => {
    let spectator: Spectator<DotAgentComponent>;
    let model: MockLanguageModelV4;
    let http: HttpTestingController;

    const createComponent = createComponentFactory({
        component: DotAgentComponent,
        imports: [MarkdownModule.forRoot()],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            mockProvider(DotMessageService, { get: (key: string) => key }),
            { provide: DOT_AGENT_MODEL_FACTORY, useValue: () => model },
            { provide: DOT_AGENT_PLATFORM, useValue: { createSandbox: inlineSandbox } }
        ],
        detectChanges: false
    });

    /** Answers `GET /api/inference/v1/models` with these models. */
    const flushModels = (data: { id: string; type: string }[]) => {
        http.expectOne('/api/inference/v1/models').flush({ object: 'list', data });
        spectator.detectChanges();
    };

    const type = (text: string) => {
        const textarea = spectator.query<HTMLTextAreaElement>(byTestId('ai-prompt-input'));
        spectator.typeInElement(text, textarea);
    };

    const clickButton = (testId: string) => {
        const button = spectator.query(byTestId(testId))?.querySelector('button');
        spectator.click(button);
    };

    /** Re-renders until the assertion holds: the agent loop runs on real promises. */
    const eventually = (assertion: () => void) =>
        vi.waitFor(async () => {
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();
            assertion();
        });

    beforeEach(() => {
        spectator = createComponent();
        http = spectator.inject(HttpTestingController);
        spectator.detectChanges();
    });

    afterEach(() => {
        vi.restoreAllMocks();
    });

    /**
     * Answers the page's own requests: the live spec, the instance context the runtime loads
     * before each run, and the tags endpoint. Returns every `METHOD path` asked for.
     */
    const stubDotCMS = () => {
        const calls: { method: string; path: string; init: RequestInit }[] = [];
        vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init = {}) => {
            const path = new URL(String(input), location.origin).pathname;
            calls.push({ method: init.method ?? 'GET', path, init });

            if (path === '/api/openapi.json') {
                return json(LIVE_SPEC);
            }

            if (path === '/api/v2/tags') {
                return json({ entity: [{ label: 'news' }, { label: 'sports' }] });
            }

            return json({ entity: [] });
        });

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
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        type('Create a tag called agent-test');
        clickButton('dot-agent-send');

        await eventually(() =>
            expect(spectator.query(byTestId('dot-agent-approval'))).toBeTruthy()
        );

        return calls;
    };

    it('should keep only chat models and select the first', async () => {
        flushModels([
            { id: 'text-embedding-3-small', type: 'embedding' },
            { id: 'gpt-4o', type: 'chat' },
            { id: 'gpt-4o-mini', type: 'chat' }
        ]);
        // ngModel writes the selection into p-select asynchronously.
        await spectator.fixture.whenStable();
        spectator.detectChanges();

        expect(spectator.query(byTestId('dot-agent-empty'))).toBeTruthy();
        expect(spectator.query(byTestId('dot-agent-model'))).toHaveText('gpt-4o');
    });

    it('should ask to configure dotAI when the site has no chat model', () => {
        flushModels([{ id: 'dall-e-3', type: 'image' }]);

        expect(spectator.query(byTestId('dot-agent-no-models'))).toBeTruthy();
        expect(spectator.query(byTestId('dot-agent-empty'))).toBeFalsy();
    });

    it('should say so when the models cannot be loaded', () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);

        http.expectOne('/api/inference/v1/models').flush(
            { error: { message: 'Authentication required' } },
            { status: 401, statusText: 'Unauthorized' }
        );
        spectator.detectChanges();

        expect(spectator.query(byTestId('dot-agent-models-error'))).toBeTruthy();
    });

    it('should search the live spec, then execute a read through the session', async () => {
        model = new MockLanguageModelV4({
            doStream: [
                streamOf(toolCallStep('call-1', 'search', 'return Object.keys(spec.paths)')),
                streamOf(toolCallStep('call-2', 'search', 'return Object.keys(spec.paths).length')),
                streamOf(
                    toolCallStep(
                        'call-3',
                        'execute',
                        "return await api.request({ path: '/api/v2/tags' })"
                    )
                ),
                streamOf(ANSWER_STEP)
            ]
        });
        const calls = stubDotCMS();
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        type('How many tags are there?');
        clickButton('dot-agent-send');

        await eventually(() =>
            expect(spectator.query(byTestId('dot-agent-text'))).toHaveText('There are 2 tags.')
        );

        const rows = spectator.queryAll(byTestId('dot-agent-tool'));
        // Each row reads "<icon> <tool> <state>".
        expect(rows.map((row) => row.textContent?.replace(/\s+/g, ' ').trim())).toEqual([
            'check search Done',
            'check search Done',
            'check execute Done'
        ]);

        // The spec is the instance's own, read once for the screen and filtered by the whitelist.
        expect(calls.filter((c) => c.path === '/api/openapi.json')).toHaveLength(1);
        expect(toolResultSentAfter(0)).toContain('/api/v2/tags');
        expect(toolResultSentAfter(0)).not.toContain('/api/v1/apps');

        // The read went out on the session cookie, with no token, and nobody was asked.
        const read = calls.find((c) => c.path === '/api/v2/tags');
        expect(read?.init.credentials).toBe('same-origin');
        expect(JSON.stringify(read?.init.headers)).not.toMatch(/authorization/i);
        expect(toolResultSentAfter(2)).toContain('sports');
        expect(spectator.query(byTestId('dot-agent-approval'))).toBeFalsy();
    });

    it('should refuse an endpoint outside the whitelist before any request leaves', async () => {
        model = new MockLanguageModelV4({
            doStream: [
                streamOf(
                    toolCallStep(
                        'call-1',
                        'execute',
                        "try { return await api.request({ path: '/api/v1/apps' }); } catch (e) { return e.message; }"
                    )
                ),
                streamOf(ANSWER_STEP)
            ]
        });
        const calls = stubDotCMS();
        // The model's code catches the refusal, but zone.js checks for an unhandled rejection
        // before the inline sandbox's native `await` attaches its handler, and logs it.
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        type('List the apps');
        clickButton('dot-agent-send');

        await eventually(() => expect(spectator.query(byTestId('dot-agent-text'))).toBeTruthy());

        expect(calls.map((c) => c.path)).not.toContain('/api/v1/apps');
        expect(toolResultSentAfter(0)).toContain('outside the endpoints this agent may call');
        expect(
            consoleError.mock.calls.every((args) =>
                args.some((arg) => (arg as { code?: string })?.code === 'POLICY')
            )
        ).toBe(true);
    });

    it('should ask before a write and show the method and path', async () => {
        await startWrite();

        expect(spectator.query(byTestId('dot-agent-approval'))).toHaveText('POST /api/v2/tags');
        expect(spectator.query(byTestId('dot-agent-thinking'))).toBeFalsy();

        // Settle the prompt so the run ends here rather than in teardown.
        clickButton('dot-agent-approval-deny');
        await eventually(() => expect(spectator.query(byTestId('dot-agent-send'))).toBeTruthy());
    });

    it('should not send a write the user denies', async () => {
        const calls = await startWrite();

        clickButton('dot-agent-approval-deny');

        await eventually(() =>
            expect(spectator.query(byTestId('dot-agent-text'))).toHaveText('There are 2 tags.')
        );
        expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        expect(toolResultSentAfter(0)).toContain('denied by the user');
        expect(spectator.query(byTestId('dot-agent-approval'))).toBeFalsy();
    });

    it('should send a write the user allows', async () => {
        const calls = await startWrite();

        clickButton('dot-agent-approval-allow');

        await eventually(() =>
            expect(spectator.query(byTestId('dot-agent-text'))).toHaveText('There are 2 tags.')
        );
        const write = calls.find((c) => c.method === 'POST');
        expect(write?.path).toBe('/api/v2/tags');
        expect(write?.init.credentials).toBe('same-origin');
        expect(toolResultSentAfter(0)).toContain('created');
        expect(spectator.query(byTestId('dot-agent-approval'))).toBeFalsy();
    });

    it('should deny a pending write when Stop is pressed', async () => {
        const calls = await startWrite();
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        clickButton('dot-agent-stop');

        await eventually(() => expect(spectator.query(byTestId('dot-agent-send'))).toBeTruthy());
        expect(spectator.query(byTestId('dot-agent-approval'))).toBeFalsy();
        expect(calls.filter((c) => c.method === 'POST')).toEqual([]);
        consoleError.mockRestore();
    });

    it('should cancel the run when Stop is pressed', async () => {
        let aborted = false;
        model = new MockLanguageModelV4({
            // Streams one delta, then waits; aborting errors the stream, as fetch does.
            doStream: async ({ abortSignal }) => ({
                stream: new ReadableStream({
                    start(controller) {
                        controller.enqueue({ type: 'stream-start', warnings: [] });
                        controller.enqueue({ type: 'text-start', id: 'text-1' });
                        controller.enqueue({ type: 'text-delta', id: 'text-1', delta: 'Working' });
                        abortSignal?.addEventListener('abort', () => {
                            aborted = true;
                            controller.error(abortSignal.reason);
                        });
                    }
                })
            })
        });
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        type('Tell me everything');
        clickButton('dot-agent-send');

        await eventually(() => expect(spectator.query(byTestId('dot-agent-stop'))).toBeTruthy());

        // Aborting rejects promises the SDK marks handled with a native `await`. In this test
        // environment the SDK is not downlevelled, so that `await` lands after zone.js checks
        // for unhandled rejections and zone logs each one. Only the abort may be logged.
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        clickButton('dot-agent-stop');

        await eventually(() => expect(spectator.query(byTestId('dot-agent-send'))).toBeTruthy());
        expect(aborted).toBe(true);
        expect(spectator.query(byTestId('dot-agent-text'))).toHaveText('Working');
        expect(spectator.query(byTestId('dot-agent-stopped'))).toBeTruthy();
        expect(spectator.query(byTestId('dot-agent-error'))).toBeFalsy();
        expect(
            consoleError.mock.calls.every((args) =>
                args.some((arg) => (arg as { name?: string })?.name === 'AbortError')
            )
        ).toBe(true);
    });
});
