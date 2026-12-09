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

import { DotMessageService } from '@dotcms/data-access';

import { DotAiAgentComponent } from './dot-ai-agent.component';
import { DOT_AI_AGENT_MODEL_FACTORY } from './dot-ai-agent.model';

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

/** First model call: ask for the content types. */
const TOOL_CALL_STEP = [
    { type: 'stream-start', warnings: [] },
    {
        type: 'tool-call',
        toolCallId: 'call-1',
        toolName: 'listContentTypes',
        input: '{}'
    },
    finish('tool-calls')
];

/** Second model call, after the tool result: the answer. */
const ANSWER_STEP = [
    { type: 'stream-start', warnings: [] },
    { type: 'text-start', id: 'text-1' },
    { type: 'text-delta', id: 'text-1', delta: 'There are ' },
    { type: 'text-delta', id: 'text-1', delta: '**2** content types.' },
    { type: 'text-end', id: 'text-1' },
    finish('stop')
];

const streamOf = (chunks: unknown[]) => ({
    stream: simulateReadableStream<StreamPart>({ chunks: chunks as StreamPart[] })
});

describe('DotAiAgentComponent', () => {
    let spectator: Spectator<DotAiAgentComponent>;
    let model: MockLanguageModelV4;
    let http: HttpTestingController;

    const createComponent = createComponentFactory({
        component: DotAiAgentComponent,
        imports: [MarkdownModule.forRoot()],
        providers: [
            provideHttpClient(),
            provideHttpClientTesting(),
            mockProvider(DotMessageService, { get: (key: string) => key }),
            { provide: DOT_AI_AGENT_MODEL_FACTORY, useValue: () => model }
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

    it('should keep only chat models and select the first', async () => {
        flushModels([
            { id: 'text-embedding-3-small', type: 'embedding' },
            { id: 'gpt-4o', type: 'chat' },
            { id: 'gpt-4o-mini', type: 'chat' }
        ]);
        // ngModel writes the selection into p-select asynchronously.
        await spectator.fixture.whenStable();
        spectator.detectChanges();

        expect(spectator.query(byTestId('dotai-agent-empty'))).toBeTruthy();
        expect(spectator.query(byTestId('dotai-agent-model'))).toHaveText('gpt-4o');
    });

    it('should ask to configure dotAI when the site has no chat model', () => {
        flushModels([{ id: 'dall-e-3', type: 'image' }]);

        expect(spectator.query(byTestId('dotai-agent-no-models'))).toBeTruthy();
        expect(spectator.query(byTestId('dotai-agent-empty'))).toBeFalsy();
    });

    it('should say so when the models cannot be loaded', () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);

        http.expectOne('/api/inference/v1/models').flush(
            { error: { message: 'Authentication required' } },
            { status: 401, statusText: 'Unauthorized' }
        );
        spectator.detectChanges();

        expect(spectator.query(byTestId('dotai-agent-models-error'))).toBeTruthy();
    });

    it('should run a tool call and render the transcript', async () => {
        model = new MockLanguageModelV4({
            doStream: [streamOf(TOOL_CALL_STEP), streamOf(ANSWER_STEP)]
        });
        const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
            new Response(
                JSON.stringify({
                    entity: [
                        { variable: 'Blog', name: 'Blog', baseType: 'CONTENT', extra: 'dropped' },
                        { variable: 'Banner', name: 'Banner', baseType: 'CONTENT' }
                    ]
                }),
                { status: 200, headers: { 'Content-Type': 'application/json' } }
            )
        );
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        type('What content types exist?');
        clickButton('dotai-agent-send');

        await eventually(() =>
            expect(spectator.query(byTestId('dotai-agent-text'))).toHaveText(
                'There are 2 content types.'
            )
        );

        expect(spectator.query(byTestId('dotai-agent-user-message'))).toHaveText(
            'What content types exist?'
        );
        expect(spectator.query(byTestId('dotai-agent-tool'))).toHaveText('listContentTypes');
        expect(spectator.query(byTestId('dotai-agent-tool'))).toHaveText('Done');

        // The tool read the content types through the session, on the page's own origin.
        expect(fetchSpy).toHaveBeenCalledWith(
            '/api/v1/contenttype?per_page=100',
            expect.objectContaining({ credentials: 'same-origin' })
        );

        // The second model call carried the trimmed tool result back to the model.
        expect(model.doStreamCalls).toHaveLength(2);
        const toolMessage = model.doStreamCalls[1].prompt.find((m) => m.role === 'tool');
        expect(JSON.stringify(toolMessage)).toContain('"variable":"Blog"');
        expect(JSON.stringify(toolMessage)).not.toContain('dropped');

        expect(spectator.query(byTestId('dotai-agent-thinking'))).toBeFalsy();
        expect(spectator.query(byTestId('dotai-agent-send'))).toBeTruthy();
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
        clickButton('dotai-agent-send');

        await eventually(() => expect(spectator.query(byTestId('dotai-agent-stop'))).toBeTruthy());

        // Aborting rejects promises the SDK marks handled with a native `await`. In this test
        // environment the SDK is not downlevelled, so that `await` lands after zone.js checks
        // for unhandled rejections and zone logs each one. Only the abort may be logged.
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        clickButton('dotai-agent-stop');

        await eventually(() => expect(spectator.query(byTestId('dotai-agent-send'))).toBeTruthy());
        expect(aborted).toBe(true);
        expect(spectator.query(byTestId('dotai-agent-text'))).toHaveText('Working');
        expect(spectator.query(byTestId('dotai-agent-stopped'))).toBeTruthy();
        expect(spectator.query(byTestId('dotai-agent-error'))).toBeFalsy();
        expect(
            consoleError.mock.calls.every((args) =>
                args.some((arg) => (arg as { name?: string })?.name === 'AbortError')
            )
        ).toBe(true);
    });
});
