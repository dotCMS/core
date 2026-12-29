import { Chat } from '@ai-sdk/angular';
import {
    patchState,
    signalStore,
    withComputed,
    withHooks,
    withMethods,
    withProps,
    withState
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import {
    APICallError,
    type ChatTransport,
    DirectChatTransport,
    getToolName,
    isStepCount,
    isTextUIPart,
    isToolUIPart,
    RetryError,
    ToolLoopAgent,
    type UIMessage
} from 'ai';
import { EMPTY, pipe } from 'rxjs';

import { DOCUMENT } from '@angular/common';
import { computed, inject, NgZone } from '@angular/core';

import { catchError, switchMap, tap } from 'rxjs/operators';

import {
    createRequestBudget,
    DEFAULT_REQUESTS_PER_CALL,
    DEFAULT_REQUESTS_PER_TURN,
    isToolFailure,
    type RequestToApprove
} from '@dotcms/ai/browser';
import { AGENT_MESSAGE_TONE, type AgentMessage } from '@dotcms/ai-ui';
import { DotAiInferenceService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import {
    DOT_AGENT_MODEL_FACTORY,
    DOT_AGENT_PLATFORM,
    type DotAgentRowContext,
    type DotAgentState,
    type DotAgentUIMessage,
    type DotAgentViewMessage,
    type DotAgentViewPart
} from '../dot-agent.model';
import { createDotAgentTools, createLiveSpecLoader } from '../dot-agent.tools';

const initialState: DotAgentState = {
    modelsStatus: ComponentStatus.LOADING,
    models: [],
    modelId: null,
    stopped: false,
    stepLimit: false,
    approvals: [],
    refusedToolCalls: []
};

/** The most model round trips one question may take: each tool call costs one. */
const MAX_STEPS = 8;

/** What the model is told about its job. Model-facing, so not a language key. */
const INSTRUCTIONS =
    'You are an assistant inside the dotCMS admin. You act on this dotCMS instance through ' +
    'its REST API, with two tools. First use `search` to find the endpoint that does the job ' +
    'in the API specification, and read its parameters and request body. Then use `execute` ' +
    'to call it. Reads run at once. Anything that creates, changes or deletes something is ' +
    'shown to the user, who allows or denies it: if a request is denied, do not retry it; ' +
    'tell the user it was not made. ' +
    `One \`execute\` call may make at most ${DEFAULT_REQUESTS_PER_CALL} requests and one user ` +
    `message at most ${DEFAULT_REQUESTS_PER_TURN} in all; past that, requests are refused, so ` +
    'batch or narrow the work instead of looping over items one request at a time. ' +
    'Answer in Markdown and keep answers short.';

/**
 * The result the model is given for a tool call that Stop (or a failed stream) cut off before
 * it had one. Model-facing, so not a language key.
 */
const STOPPED_TOOL_RESULT =
    'This tool call was stopped by the user before it finished, so it has no result. Requests ' +
    'it had already sent may or may not have reached the server: check before repeating ' +
    'anything that creates, changes or deletes something.';

/**
 * The browser agent screen: the site's chat models, the conversation, and the writes waiting
 * for the user.
 *
 * Provided on the screen's component, not in root, so each visit gets its own conversation
 * and its own live spec loader, and leaving the screen runs `onDestroy`.
 *
 * The AI SDK {@link Chat} and the agent transport are not state: they are live objects with
 * their own signals, an `AbortController` and a stream reader. They sit in private props
 * (`_chat`, `_answers`) rather than a separate service, because their lifetime is exactly the
 * store's, and the store's computeds read the Chat's signals directly.
 */
export const DotAgentStore = signalStore(
    withState(initialState),
    withProps((store) => {
        const createModel = inject(DOT_AGENT_MODEL_FACTORY);
        const messages = inject(DotMessageService);
        const translate = (key: string) => messages.get(key);
        /** Each pending approval's answer, by id. */
        const answers = new Map<number, (allowed: boolean) => void>();
        let nextApprovalId = 0;

        /**
         * Shows a request in the transcript and resolves with the user's answer. When the run
         * that made the request ends first (`signal`), nobody waits for the answer any more:
         * the request leaves the transcript and is not sent.
         */
        const askUser = (request: RequestToApprove, signal?: AbortSignal): Promise<boolean> => {
            const id = nextApprovalId++;

            return new Promise<boolean>((resolve) => {
                if (signal?.aborted) {
                    resolve(false);

                    return;
                }

                const settle = (allowed: boolean) => {
                    answers.delete(id);
                    signal?.removeEventListener('abort', dropped);
                    patchState(store, (state) => ({
                        approvals: state.approvals.filter((approval) => approval.id !== id)
                    }));
                    resolve(allowed);
                };
                const dropped = () => settle(false);

                answers.set(id, settle);
                signal?.addEventListener('abort', dropped, { once: true });
                patchState(store, (state) => ({
                    approvals: [...state.approvals, { ...request, id }]
                }));
            });
        };

        /** One for the conversation; `send` starts a new turn on it for each message. */
        const budget = createRequestBudget({
            perCall: DEFAULT_REQUESTS_PER_CALL,
            perTurn: DEFAULT_REQUESTS_PER_TURN
        });

        const tools = createDotAgentTools({
            origin: inject(DOCUMENT).location.origin,
            // Read once for the screen, the first time `search` needs it.
            spec: createLiveSpecLoader(),
            beforeRequest: (request, options) =>
                request.method === 'GET' || askUser(request, options?.signal),
            budget,
            platform: inject(DOT_AGENT_PLATFORM),
            onRefused: (toolCallId) =>
                patchState(store, (state) =>
                    state.refusedToolCalls.includes(toolCallId)
                        ? {}
                        : { refusedToolCalls: [...state.refusedToolCalls, toolCallId] }
                ),
            // The list's name and the HTTP status only: never the response, which may echo
            // the request.
            onContextError: (label, error) =>
                console.warn(
                    '[dot-agent] could not load the instance context',
                    label,
                    statusOf(error)
                )
        });

        /**
         * A transport that runs a fresh {@link ToolLoopAgent} for the selected model on every
         * request, in this page, with no server of its own in between. Switching models keeps
         * the history and applies from the next question on.
         */
        const transport: ChatTransport<DotAgentUIMessage> = {
            sendMessages: (options) => {
                const modelId = store.modelId();

                if (!modelId) {
                    return Promise.reject(new Error(translate('dot-agent.error.no-model')));
                }

                const agent = new ToolLoopAgent({
                    model: createModel(modelId),
                    instructions: INSTRUCTIONS,
                    tools,
                    // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
                    stopWhen: isStepCount(MAX_STEPS),
                    // Replaces the SDK's own `console.error(error)`, which prints what the
                    // provider answered and the request it was sent.
                    onError: ({ error }) => logFailure('model call failed', error)
                });

                return new DirectChatTransport({
                    agent,
                    // What the screen shows for a failed answer, instead of the SDK's
                    // "An error occurred." for everything. Never the provider's own message.
                    onError: (error) => translate(chatErrorKey(error)),
                    // Setting `onError` would otherwise also replace the error text of a failed
                    // tool call, which the model reads back on the next message.
                    redactToolErrors: false
                })
                    .sendMessages({
                        ...options,
                        messages: closeUnfinishedToolCalls(options.messages)
                    })
                    .catch((error: unknown) => {
                        logFailure('model call failed', error);
                        throw new Error(translate(chatErrorKey(error)));
                    });
            },
            reconnectToStream: () => Promise.resolve(null)
        };

        return {
            _answers: answers,
            _budget: budget,
            _chat: new Chat<DotAgentUIMessage>({
                transport,
                onError: (error) => logFailure('chat failed', error),
                // A run that ends normally while the model was still asking for tools was cut
                // off by the step limit, not finished.
                onFinish: ({ isAbort, isError, finishReason }) =>
                    patchState(store, {
                        stepLimit: !isAbort && !isError && finishReason === 'tool-calls'
                    })
            })
        };
    }),
    withComputed((store) => {
        const messages = inject(DotMessageService);

        const busy = computed(
            () => store._chat.status === 'submitted' || store._chat.status === 'streaming'
        );

        return {
            busy,
            /** A model is selected and no answer is running. The draft is the component's. */
            canSend: computed(() => !!store.modelId() && !busy()),
            transcript: computed(() => {
                const refused = new Set(store.refusedToolCalls());
                const last = store._chat.lastMessage;

                return store._chat.messages.map((message) =>
                    toViewMessage(message, {
                        translate: (key) => messages.get(key),
                        // Only the message being answered can have a call still running.
                        live: busy() && message === last,
                        refused
                    })
                );
            }),
            /**
             * The thinking indicator shows whenever the agent is working, no request is
             * waiting for the user, and text is not streaming in at that moment: before the
             * first token, and while a tool runs between two model calls.
             */
            showThinking: computed(() => {
                if (!busy() || store.approvals().length) {
                    return false;
                }

                const last = store._chat.lastMessage;
                const lastPart = last?.role === 'assistant' ? last.parts.at(-1) : undefined;

                // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
                return !(lastPart && isTextUIPart(lastPart) && lastPart.state === 'streaming');
            }),
            error: computed(() => store._chat.error?.message ?? null)
        };
    }),
    withMethods((store) => {
        const zone = inject(NgZone);
        const inference = inject(DotAiInferenceService);

        const denyPending = () => {
            for (const answer of [...store._answers.values()]) {
                answer(false);
            }
        };

        const stopChat = () => zone.runOutsideAngular(() => void store._chat.stop());

        return {
            loadModels: rxMethod<void>(
                pipe(
                    tap(() => patchState(store, { modelsStatus: ComponentStatus.LOADING })),
                    switchMap(() =>
                        inference.getModels().pipe(
                            tap((all) => {
                                const models = all
                                    .filter((model) => model.type === 'chat')
                                    .map((model) => model.id);

                                patchState(store, {
                                    models,
                                    modelId: models[0] ?? null,
                                    modelsStatus: ComponentStatus.LOADED
                                });
                            }),
                            // Rendered inline as the screen's error state: without a model
                            // there is nothing else to show, and the same endpoint failing is
                            // what "dotAI is not configured" looks like.
                            catchError((error) => {
                                console.error('[dot-agent] could not load models', error);
                                patchState(store, { modelsStatus: ComponentStatus.ERROR });

                                return EMPTY;
                            })
                        )
                    )
                )
            ),
            selectModel(modelId: string | null): void {
                patchState(store, { modelId });
            },
            send(text: string): void {
                const trimmed = text.trim();

                if (!trimmed || !store.canSend()) {
                    return;
                }

                patchState(store, { stopped: false, stepLimit: false });
                // A new message is a new turn: its requests are counted from zero.
                store._budget.startTurn();
                // Outside Angular's zone: the Chat's state is signals, which schedule change
                // detection on their own, so the zone would only add an app-wide check per
                // streamed chunk. Failures do not reject this promise: the Chat records them
                // in its `error`, which `error` exposes, and reports them to `onError`.
                zone.runOutsideAngular(() => void store._chat.sendMessage({ text: trimmed }));
            },
            /** Cancels the answer, and denies any request still waiting for the user. */
            stop(): void {
                patchState(store, { stopped: true });
                denyPending();
                stopChat();
            },
            /** The user's answer to one pending request. */
            answer(id: number, allowed: boolean): void {
                store._answers.get(id)?.(allowed);
            },
            _denyPending: denyPending,
            _stopChat: stopChat
        };
    }),
    withHooks({
        onInit(store) {
            store.loadModels();
        },
        // Leaving the screen mid-answer cancels it, so no request keeps streaming (and
        // spending) into a transcript nobody is looking at. A write nobody answered is denied.
        onDestroy(store) {
            store._denyPending();
            store._stopChat();
        }
    })
);

/**
 * The history as the model is sent it: a tool call Stop cut off has no result, and the SDK
 * refuses a history with a call and no result (`AI_MissingToolResultsError`), so every later
 * message would fail. Such a call is sent as failed, with a result saying it was stopped. The
 * Chat's own messages are left as they are, so the transcript still shows the call as stopped.
 */
function closeUnfinishedToolCalls(messages: DotAgentUIMessage[]): DotAgentUIMessage[] {
    return messages.map((message) => ({
        ...message,
        parts: message.parts.map((part) =>
            // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
            isToolUIPart(part) &&
            (part.state === 'input-streaming' || part.state === 'input-available')
                ? ({
                      ...part,
                      state: 'output-error',
                      errorText: STOPPED_TOOL_RESULT
                  } as DotAgentUIMessage['parts'][number])
                : part
        )
    }));
}

/**
 * The language key for a failed answer. A provider's own message can carry an API key or the
 * prompt, so only the HTTP status (or its absence) decides.
 */
function chatErrorKey(error: unknown): string {
    const cause = RetryError.isInstance(error) ? error.lastError : error;

    if (APICallError.isInstance(cause)) {
        const status = cause.statusCode;

        if (status === undefined) {
            return 'dot-agent.error.network';
        }

        if (status === 401 || status === 403) {
            return 'dot-agent.error.session';
        }

        return status === 429 ? 'dot-agent.error.rate-limit' : 'dot-agent.error.provider';
    }

    return cause instanceof TypeError ? 'dot-agent.error.network' : 'dot-agent.error.generic';
}

/** The HTTP status an error carries, if any. */
function statusOf(error: unknown): number | undefined {
    const cause = RetryError.isInstance(error) ? error.lastError : error;
    const status = APICallError.isInstance(cause)
        ? cause.statusCode
        : (cause as { status?: unknown } | null | undefined)?.status;

    return typeof status === 'number' ? status : undefined;
}

/**
 * Logs a failure by its name and HTTP status only: the message and the request it carries can
 * hold an API key or the prompt. A cancelled answer is not a failure.
 */
function logFailure(what: string, error: unknown): void {
    const name = error instanceof Error ? error.name : typeof error;

    if (name === 'AbortError') {
        return;
    }

    console.error(`[dot-agent] ${what}`, { name, status: statusOf(error) });
}

/** Maps one Chat message to what the template draws, dropping parts it has no row for. */
function toViewMessage(message: UIMessage, context: DotAgentRowContext): DotAgentViewMessage {
    const parts: DotAgentViewPart[] = [];

    message.parts.forEach((part, index) => {
        // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
        if (isTextUIPart(part)) {
            if (part.text) {
                parts.push({ kind: 'text', key: `${message.id}-${index}`, text: part.text });
            }

            return;
        }

        // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
        if (isToolUIPart(part)) {
            parts.push({ kind: 'tool', key: part.toolCallId, row: toToolRow(part, context) });
        }
    });

    return { id: message.id, role: message.role, parts };
}

/**
 * Whether a tool's result is a failure: `search` and `execute` resolve rather than throw, with
 * a `ToolFailure` or, for the model's code, a result text starting with `Error: `.
 */
function isFailedOutput(output: unknown): boolean {
    const result = (output as { result?: unknown } | null | undefined)?.result;

    return isToolFailure(output) || (typeof result === 'string' && result.startsWith('Error: '));
}

/** One compact row per tool call: the tool's name and how the call went. */
function toToolRow(
    part: Parameters<typeof getToolName>[0],
    { translate, live, refused }: DotAgentRowContext
): AgentMessage {
    // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
    const row = { id: part.toolCallId, text: getToolName(part) };
    const failed = {
        ...row,
        icon: 'error',
        sub: translate('dot-agent.tool.failed'),
        tone: AGENT_MESSAGE_TONE.DANGER
    };

    if (part.state === 'output-error') {
        return failed;
    }

    if (part.state === 'output-available') {
        if (isFailedOutput(part.output)) {
            return failed;
        }

        return refused.has(part.toolCallId)
            ? {
                  ...row,
                  icon: 'block',
                  sub: translate('dot-agent.tool.refused'),
                  tone: AGENT_MESSAGE_TONE.WARNING
              }
            : {
                  ...row,
                  icon: 'check',
                  sub: translate('dot-agent.tool.done'),
                  tone: AGENT_MESSAGE_TONE.SUCCESS
              };
    }

    // No result yet: running while its answer is, stopped once it is not.
    return live
        ? {
              ...row,
              icon: 'build',
              sub: translate('dot-agent.tool.running'),
              tone: AGENT_MESSAGE_TONE.INFO
          }
        : {
              ...row,
              icon: 'stop_circle',
              sub: translate('dot-agent.tool.stopped'),
              tone: AGENT_MESSAGE_TONE.WARNING
          };
}
