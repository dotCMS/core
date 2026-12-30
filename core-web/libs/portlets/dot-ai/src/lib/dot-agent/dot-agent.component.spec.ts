import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockLanguageModelV4 } from 'ai/test';
import { MarkdownModule, MarkdownService } from 'ngx-markdown';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { DotMessageService } from '@dotcms/data-access';

import { DotAgentComponent } from './dot-agent.component';
import { DOT_AGENT_MODEL_FACTORY, DOT_AGENT_PLATFORM } from './dot-agent.model';
import {
    ANSWER_STEP,
    answerStep,
    DotCMSCall,
    dotCMSFetch,
    inlineSandbox,
    streamOf,
    toolCallStep,
    WRITE_CODE
} from './testing/dot-agent.mock';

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

    const type = (text: string) => spectator.typeInElement(text, byTestId('ai-prompt-input'));

    /** Clicks the native button inside the PrimeNG `p-button` carrying this test id. */
    const clickButton = (testId: string) => spectator.click(`[data-testid="${testId}"] button`);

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

    /** Answers the page's own requests from memory. Returns every request it was asked. */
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

        expect(spectator.query(byTestId('dot-agent-empty'))).toHaveText('dot-agent.empty.title');
        expect(spectator.query(byTestId('dot-agent-empty'))).toHaveText('dot-agent.empty.sub');
        expect(spectator.query(byTestId('dot-agent-model'))).toHaveText('gpt-4o');
    });

    it('should say models are loading until they arrive', () => {
        expect(spectator.query(byTestId('dot-agent-models-loading'))).toHaveText(
            'dot-agent.models.loading'
        );

        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        expect(spectator.query(byTestId('dot-agent-models-loading'))).toBeFalsy();
    });

    it('should label the composer from language keys', () => {
        flushModels([{ id: 'gpt-4o', type: 'chat' }]);

        const textarea = spectator.query(byTestId('ai-prompt-input'));
        expect(textarea).toHaveAttribute('placeholder', 'dot-agent.input.placeholder');
        expect(textarea).toHaveAttribute('aria-label', 'dot-agent.input.aria');
        expect(spectator.query(byTestId('dot-agent-send'))).toHaveText('dot-agent.send');
    });

    it('should ask to configure dotAI when the site has no chat model', () => {
        flushModels([{ id: 'dall-e-3', type: 'image' }]);

        expect(spectator.query(byTestId('dot-agent-no-models'))).toHaveText(
            'dot-agent.no-models.title'
        );
        expect(spectator.query(byTestId('dot-agent-empty'))).toBeFalsy();
    });

    it('should say so when the models cannot be loaded', () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);

        http.expectOne('/api/inference/v1/models').flush(
            { error: { message: 'Authentication required' } },
            { status: 401, statusText: 'Unauthorized' }
        );
        spectator.detectChanges();

        expect(spectator.query(byTestId('dot-agent-models-error'))).toHaveText(
            'dot-agent.models-error.title'
        );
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
            'check search dot-agent.tool.done',
            'check search dot-agent.tool.done',
            'check execute dot-agent.tool.done'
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

        expect(spectator.query(byTestId('dot-agent-approval-request'))).toHaveText(
            'POST /api/v2/tags'
        );
        expect(spectator.query(byTestId('dot-agent-approval'))).toHaveText(
            'dot-agent.approval.intro'
        );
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

        await eventually(() =>
            expect(spectator.query(byTestId('dot-agent-stop'))).toHaveText('dot-agent.stop')
        );

        // Aborting rejects promises the SDK marks handled with a native `await`. In this test
        // environment the SDK is not downlevelled, so that `await` lands after zone.js checks
        // for unhandled rejections and zone logs each one. Only the abort may be logged.
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        clickButton('dot-agent-stop');

        await eventually(() => expect(spectator.query(byTestId('dot-agent-send'))).toBeTruthy());
        expect(aborted).toBe(true);
        expect(spectator.query(byTestId('dot-agent-text'))).toHaveText('Working');
        expect(spectator.query(byTestId('dot-agent-stopped'))).toHaveText('dot-agent.stopped');
        expect(spectator.query(byTestId('dot-agent-error'))).toBeFalsy();
        expect(
            consoleError.mock.calls.every((args) =>
                args.some((arg) => (arg as { name?: string })?.name === 'AbortError')
            )
        ).toBe(true);
    });

    describe('step limit', () => {
        /** The model asks for `search` `n` times in a row, never answering. */
        const searchSteps = (n: number) =>
            Array.from({ length: n }, (_, i) =>
                streamOf(toolCallStep(`call-${i}`, 'search', 'return 1'))
            );

        const ask = async (steps: ReturnType<typeof searchSteps>) => {
            model = new MockLanguageModelV4({ doStream: steps });
            stubDotCMS();
            flushModels([{ id: 'gpt-4o', type: 'chat' }]);
            type('Do many things');
            clickButton('dot-agent-send');
            await eventually(() => expect(model.doStreamCalls.length).toBeGreaterThan(0));
            await eventually(() =>
                expect(spectator.query(byTestId('dot-agent-send'))).toBeTruthy()
            );
        };

        it('should say the job may be unfinished when the run stopped at the limit', async () => {
            await ask(searchSteps(9));

            expect(spectator.query(byTestId('dot-agent-step-limit'))).toHaveText(
                'dot-agent.step-limit'
            );
        });

        it('should say nothing when the model answered within the limit', async () => {
            await ask([...searchSteps(7), streamOf(ANSWER_STEP)]);

            expect(spectator.query(byTestId('dot-agent-text'))).toBeTruthy();
            expect(spectator.query(byTestId('dot-agent-step-limit'))).toBeFalsy();
        });
    });

    describe('model output that would load something', () => {
        /** Anything in the rendered answer that fetches on its own, or could. */
        const FETCHING =
            'img, picture, source, video, audio, iframe, object, embed, link, style, ' +
            '[src], [srcset], [poster], [background], [style]';

        /** Runs one turn whose answer is `text` and returns the rendered answer. */
        const answer = async (text: string): Promise<HTMLElement> => {
            model = new MockLanguageModelV4({ doStream: [streamOf(answerStep(text))] });
            flushModels([{ id: 'gpt-4o', type: 'chat' }]);

            type('Hello');
            clickButton('dot-agent-send');

            await eventually(() =>
                expect(spectator.query(byTestId('dot-agent-text'))?.textContent).toContain('end')
            );

            return spectator.query(byTestId('dot-agent-text')) as HTMLElement;
        };

        it('should show a Markdown image as a link the user has to click', async () => {
            const text = await answer('See ![the secret](https://evil.example/x.png?d=abc) end');

            expect(text.querySelector(FETCHING)).toBeNull();
            const link = text.querySelector('a');
            expect(link).toHaveText('the secret');
            expect(link?.getAttribute('href')).toBe('https://evil.example/x.png?d=abc');
            expect(link?.getAttribute('rel')).toBe('noopener noreferrer');
            expect(link?.getAttribute('target')).toBe('_blank');
        });

        it('should leave the rest of dotAdmin rendering Markdown as before', async () => {
            await answer('See ![the secret](https://evil.example/x.png) end');

            // The app-wide service, outside the agent: marked's shared instance is untouched.
            const html = await spectator
                .inject(MarkdownService)
                .parse('![a](https://dotcms.com/a.png)');

            expect(String(html)).toContain('<img src="https://dotcms.com/a.png" alt="a">');
        });

        it('should show an image with a script URL as its alt text only', async () => {
            const text = await answer('![alt only](javascript:alert(1)) end');

            expect(text.querySelector(FETCHING)).toBeNull();
            expect(text.querySelector('a')).toBeNull();
            expect(text).toHaveText('alt only');
        });

        it.each([
            ['an inline raw img', 'Look <img src="https://evil.example/?d=1" alt="x"> end'],
            ['a block raw img', '<img src="https://evil.example/?d=1">\n\nend'],
            ['a picture', '<picture><source srcset="https://evil.example/?d=2"></picture>\n\nend'],
            ['a video', '<video poster="https://evil.example/?d=3"></video>\n\nend'],
            ['an audio', '<audio src="https://evil.example/?d=4"></audio>\n\nend'],
            ['an iframe', '<iframe src="https://evil.example/?d=5"></iframe>\n\nend'],
            ['an object', '<object data="https://evil.example/?d=6"></object>\n\nend'],
            ['an embed', '<embed src="https://evil.example/?d=7">\n\nend'],
            ['a link element', '<link rel="stylesheet" href="https://evil.example/?d=8">\n\nend'],
            [
                'a style element',
                '<style>p{background:url(https://evil.example/?d=9)}</style>\n\nend'
            ],
            [
                'a styled element',
                '<p style="background:url(https://evil.example/?d=10)">styled</p>\n\nend'
            ],
            [
                'a styled span',
                'A <span style="background:url(https://evil.example/?d=11)">s</span> end'
            ]
        ])('should render %s as text, loading nothing', async (_label, markdown) => {
            const text = await answer(markdown);

            expect(text.querySelector(FETCHING)).toBeNull();
            expect(text.textContent).toContain('evil.example');
        });

        it('should open links in a new tab without a referrer, and drop a script URL', async () => {
            const text = await answer(
                '[docs](https://dotcms.com/docs) [here](/dotAdmin/#/c/content) [bad](javascript:alert(1)) end'
            );

            const links = spectator.queryAll('[data-testid="dot-agent-text"] a');
            expect(links.map((a) => a.getAttribute('href'))).toEqual([
                'https://dotcms.com/docs',
                '/dotAdmin/#/c/content'
            ]);
            for (const link of links) {
                expect(link.getAttribute('rel')).toBe('noopener noreferrer');
                expect(link.getAttribute('target')).toBe('_blank');
            }
            expect(text.textContent).toContain('bad');
        });
    });
});
