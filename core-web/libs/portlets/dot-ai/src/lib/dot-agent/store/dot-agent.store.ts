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
    type ChatTransport,
    DirectChatTransport,
    getToolName,
    type InferUITools,
    isStepCount,
    isTextUIPart,
    isToolUIPart,
    ToolLoopAgent,
    type ToolSet,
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
    type RequestToApprove
} from '@dotcms/ai/browser';
import { AGENT_MESSAGE_TONE, type AgentMessage } from '@dotcms/ai-ui';
import { DotAiInferenceService, DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import {
    DOT_AGENT_MODEL_FACTORY,
    DOT_AGENT_PLATFORM,
    type DotAgentApproval,
    type DotAgentViewMessage,
    type DotAgentViewPart
} from '../dot-agent.model';
import { createDotAgentTools, createLiveSpecLoader } from '../dot-agent.tools';

/**
 * The chat message type the agent's stream produces: no data parts, and tool parts typed by
 * the generic `ToolSet` the tool factory declares.
 */
type DotAgentUIMessage = UIMessage<unknown, never, InferUITools<ToolSet>>;

interface DotAgentState {
    modelsStatus: ComponentStatus;
    /** The ids of the site's chat models. */
    models: string[];
    /** The model the next question goes to. */
    modelId: string | null;
    /** Set when the user pressed Stop, so the transcript can say the answer was cut short. */
    stopped: boolean;
    /** Requests waiting for the user's Allow or Deny, oldest first. */
    approvals: DotAgentApproval[];
}

const initialState: DotAgentState = {
    modelsStatus: ComponentStatus.LOADING,
    models: [],
    modelId: null,
    stopped: false,
    approvals: []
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
        /** Each pending approval's answer, by id. */
        const answers = new Map<number, (allowed: boolean) => void>();
        let nextApprovalId = 0;

        /** Shows a request in the transcript and resolves with the user's answer. */
        const askUser = (request: RequestToApprove): Promise<boolean> => {
            const id = nextApprovalId++;

            return new Promise<boolean>((resolve) => {
                answers.set(id, (allowed) => {
                    answers.delete(id);
                    patchState(store, (state) => ({
                        approvals: state.approvals.filter((approval) => approval.id !== id)
                    }));
                    resolve(allowed);
                });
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
            beforeRequest: (request) => request.method === 'GET' || askUser(request),
            budget,
            platform: inject(DOT_AGENT_PLATFORM)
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
                    return Promise.reject(new Error(messages.get('dot-agent.error.no-model')));
                }

                const agent = new ToolLoopAgent({
                    model: createModel(modelId),
                    instructions: INSTRUCTIONS,
                    tools,
                    // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
                    stopWhen: isStepCount(MAX_STEPS)
                });

                return new DirectChatTransport({ agent }).sendMessages(options);
            },
            reconnectToStream: () => Promise.resolve(null)
        };

        return {
            _answers: answers,
            _budget: budget,
            _chat: new Chat<DotAgentUIMessage>({
                transport,
                onError: (error) => console.error('[dot-agent] chat failed', error)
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
            transcript: computed(() =>
                store._chat.messages.map((message) =>
                    toViewMessage(message, (key) => messages.get(key))
                )
            ),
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

                patchState(store, { stopped: false });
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

/** Maps one Chat message to what the template draws, dropping parts it has no row for. */
function toViewMessage(
    message: UIMessage,
    translate: (key: string) => string
): DotAgentViewMessage {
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
            parts.push({ kind: 'tool', key: part.toolCallId, row: toToolRow(part, translate) });
        }
    });

    return { id: message.id, role: message.role, parts };
}

/** One compact row per tool call: the tool's name and where the call is. */
function toToolRow(
    part: Parameters<typeof getToolName>[0],
    translate: (key: string) => string
): AgentMessage {
    // nosemgrep: detect-vercelai -- the Vercel AI SDK is this screen's approved agent runtime
    const row = { id: part.toolCallId, text: getToolName(part) };

    switch (part.state) {
        case 'output-available':
            return {
                ...row,
                icon: 'check',
                sub: translate('dot-agent.tool.done'),
                tone: AGENT_MESSAGE_TONE.SUCCESS
            };
        case 'output-error':
            return { ...row, icon: 'error', sub: part.errorText, tone: AGENT_MESSAGE_TONE.DANGER };
        case 'output-denied':
            return {
                ...row,
                icon: 'block',
                sub: translate('dot-agent.tool.denied'),
                tone: AGENT_MESSAGE_TONE.WARNING
            };
        default:
            return {
                ...row,
                icon: 'build',
                sub: translate('dot-agent.tool.running'),
                tone: AGENT_MESSAGE_TONE.INFO
            };
    }
}
