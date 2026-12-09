import { Chat } from '@ai-sdk/angular';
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
import { MarkdownModule } from 'ngx-markdown';

import { DOCUMENT } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import {
    afterRenderEffect,
    Component,
    computed,
    DestroyRef,
    ElementRef,
    inject,
    NgZone,
    signal,
    viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { SelectModule } from 'primeng/select';

import {
    AGENT_MESSAGE_TONE,
    type AgentMessage,
    DotAgentMessageComponent,
    DotAgentThinkingComponent,
    DotAiPromptInputComponent
} from '@dotcms/ai-ui';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotEmptyContainerComponent, type PrincipalConfiguration } from '@dotcms/ui';

import {
    DOT_AGENT_MODEL_FACTORY,
    DOT_AGENT_PLATFORM,
    DOT_AI_INFERENCE_PATH
} from './dot-agent.model';
import { createDotAgentTools, createLiveSpecLoader } from './dot-agent.tools';

/**
 * The chat message type the agent's stream produces: no data parts, and tool parts typed by
 * the generic `ToolSet` the tool factory declares.
 */
type DotAgentUIMessage = UIMessage<unknown, never, InferUITools<ToolSet>>;

/** One entry of `GET /api/inference/v1/models`. */
interface InferenceModel {
    id: string;
    type?: string;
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

/** A request the model's code wants to make that waits for the user's Allow or Deny. */
export interface DotAgentApproval {
    id: number;
    method: string;
    path: string;
}

/** The most model round trips one question may take: each tool call costs one. */
const MAX_STEPS = 8;

const INSTRUCTIONS =
    'You are an assistant inside the dotCMS admin. You act on this dotCMS instance through ' +
    'its REST API, with two tools. First use `search` to find the endpoint that does the job ' +
    'in the API specification, and read its parameters and request body. Then use `execute` ' +
    'to call it. Reads run at once. Anything that creates, changes or deletes something is ' +
    'shown to the user, who allows or denies it: if a request is denied, do not retry it; ' +
    'tell the user it was not made. Answer in Markdown and keep answers short.';

const EMPTY_CONVERSATION: PrincipalConfiguration = {
    title: 'Ask the agent',
    subtitle:
        'It finds the right dotCMS endpoint and calls it for you. It reads freely, and asks you before it changes anything.',
    icon: 'smart_toy',
    iconStyle: 'material-symbols-rounded'
};

const NO_MODELS: PrincipalConfiguration = {
    title: 'Configure dotAI',
    subtitle: "Add a chat model to this site's dotAI App to use the agent.",
    icon: 'settings',
    iconStyle: 'material-symbols-rounded'
};

const MODELS_FAILED: PrincipalConfiguration = {
    title: 'Could not load models',
    subtitle: 'The inference endpoint did not answer. Check that dotAI is configured.',
    icon: 'error',
    iconStyle: 'material-symbols-rounded'
};

/**
 * A tool-calling agent that runs entirely in the browser.
 *
 * The agent loop (model call, tool call, tool result, next model call) runs here, through the
 * Vercel AI SDK. The model is whatever chat model the site's dotAI App configures, reached
 * through dotCMS's OpenAI-compatible `/api/inference/v1` with the session cookie. The tools
 * are the MCP server's `search` and `execute` from `@dotcms/ai/browser` (see
 * `dot-agent.tools.ts`): the model's code runs in a Web Worker and calls this instance on the
 * user's session. Reads go through; every other request waits for the user's Allow or Deny,
 * drawn in the transcript.
 *
 * One {@link Chat} holds the conversation for the life of the screen. Its transport builds the
 * agent from the model selected at the moment a message is sent, so switching models keeps
 * the history and applies from the next question on.
 */
@Component({
    selector: 'dot-agent',
    imports: [
        FormsModule,
        MarkdownModule,
        ButtonModule,
        SelectModule,
        DotAgentMessageComponent,
        DotAgentThinkingComponent,
        DotAiPromptInputComponent,
        DotEmptyContainerComponent
    ],
    templateUrl: './dot-agent.component.html',
    host: { class: 'block h-full' }
})
export class DotAgentComponent {
    readonly #http = inject(HttpClient);
    readonly #zone = inject(NgZone);
    readonly #createModel = inject(DOT_AGENT_MODEL_FACTORY);
    /** Each pending approval's answer, by id. */
    readonly #answers = new Map<number, (allowed: boolean) => void>();
    #nextApprovalId = 0;
    readonly #tools = createDotAgentTools({
        origin: inject(DOCUMENT).location.origin,
        // Read once for the screen, the first time `search` needs it.
        spec: createLiveSpecLoader(),
        beforeRequest: ({ method, path }) => method === 'GET' || this.#askUser(method, path),
        platform: inject(DOT_AGENT_PLATFORM)
    });

    protected readonly emptyConversation = EMPTY_CONVERSATION;
    protected readonly noModels = NO_MODELS;
    protected readonly modelsFailed = MODELS_FAILED;
    protected readonly status = ComponentStatus;

    protected readonly $modelsStatus = signal<ComponentStatus>(ComponentStatus.LOADING);
    protected readonly $models = signal<string[]>([]);
    protected readonly $modelId = signal<string | null>(null);
    protected readonly $draft = signal('');
    /** Set when the user pressed Stop, so the transcript can say the answer was cut short. */
    protected readonly $stopped = signal(false);
    /** Requests waiting for the user's Allow or Deny, oldest first. */
    protected readonly $approvals = signal<DotAgentApproval[]>([]);

    protected readonly chat = new Chat<DotAgentUIMessage>({
        transport: this.#transport(),
        onError: (error) => console.error('[dot-agent] chat failed', error)
    });

    protected readonly $busy = computed(
        () => this.chat.status === 'submitted' || this.chat.status === 'streaming'
    );

    protected readonly $canSend = computed(
        () => !!this.$modelId() && !!this.$draft().trim() && !this.$busy()
    );

    protected readonly $transcript = computed(() => this.chat.messages.map(toViewMessage));

    /**
     * The thinking indicator shows whenever the agent is working and text is not streaming in
     * at that moment: before the first token, and while a tool runs between two model calls.
     */
    protected readonly $showThinking = computed(() => {
        if (!this.$busy() || this.$approvals().length) {
            return false;
        }

        const last = this.chat.lastMessage;
        const lastPart = last?.role === 'assistant' ? last.parts.at(-1) : undefined;

        return !(lastPart && isTextUIPart(lastPart) && lastPart.state === 'streaming');
    });

    protected readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');

    constructor() {
        this.#loadModels();

        // Leaving the screen mid-answer cancels it, so no request keeps streaming (and
        // spending) into a transcript nobody is looking at. A write nobody answered is denied.
        inject(DestroyRef).onDestroy(() => {
            this.#denyPending();
            this.#stopChat();
        });

        // Follow the conversation as it grows. After render, so the new content has height.
        afterRenderEffect(() => {
            this.$transcript();
            this.$showThinking();
            const el = this.scroller()?.nativeElement;

            if (el) {
                el.scrollTop = el.scrollHeight;
            }
        });
    }

    protected onSend(): void {
        if (!this.$canSend()) {
            return;
        }

        const text = this.$draft().trim();

        this.$draft.set('');
        this.$stopped.set(false);
        // Outside Angular's zone: the Chat's state is signals, which schedule change detection
        // on their own, so the zone would only add an app-wide check per streamed chunk.
        // Failures do not reject this promise: the Chat records them in `chat.error`, which
        // the template renders, and reports them to `onError`.
        this.#zone.runOutsideAngular(() => void this.chat.sendMessage({ text }));
    }

    protected onStop(): void {
        this.$stopped.set(true);
        this.#denyPending();
        this.#stopChat();
    }

    /** The user's answer to one pending request. */
    protected onAnswer(id: number, allowed: boolean): void {
        this.#answers.get(id)?.(allowed);
    }

    /** Shows a request in the transcript and resolves with the user's answer. */
    #askUser(method: string, path: string): Promise<boolean> {
        const id = this.#nextApprovalId++;

        return new Promise<boolean>((resolve) => {
            this.#answers.set(id, (allowed) => {
                this.#answers.delete(id);
                this.$approvals.update((list) => list.filter((approval) => approval.id !== id));
                resolve(allowed);
            });
            this.$approvals.update((list) => [...list, { id, method, path }]);
        });
    }

    #denyPending(): void {
        for (const answer of [...this.#answers.values()]) {
            answer(false);
        }
    }

    #stopChat(): void {
        this.#zone.runOutsideAngular(() => void this.chat.stop());
    }

    #loadModels(): void {
        this.#http
            .get<{ data?: InferenceModel[] }>(`${DOT_AI_INFERENCE_PATH}/models`)
            .pipe(takeUntilDestroyed())
            .subscribe({
                next: ({ data }) => {
                    const models = (data ?? [])
                        .filter((model) => model.type === 'chat')
                        .map((model) => model.id);

                    this.$models.set(models);
                    this.$modelId.set(models[0] ?? null);
                    this.$modelsStatus.set(ComponentStatus.LOADED);
                },
                error: (error) => {
                    console.error('[dot-agent] could not load models', error);
                    this.$modelsStatus.set(ComponentStatus.ERROR);
                }
            });
    }

    /**
     * A transport that runs a fresh {@link ToolLoopAgent} for the selected model on every
     * request, in this page, with no server of its own in between.
     */
    #transport(): ChatTransport<DotAgentUIMessage> {
        return {
            sendMessages: (options) => {
                const modelId = this.$modelId();

                if (!modelId) {
                    return Promise.reject(new Error('No chat model is selected.'));
                }

                const agent = new ToolLoopAgent({
                    model: this.#createModel(modelId),
                    instructions: INSTRUCTIONS,
                    tools: this.#tools,
                    stopWhen: isStepCount(MAX_STEPS)
                });

                return new DirectChatTransport({ agent }).sendMessages(options);
            },
            reconnectToStream: () => Promise.resolve(null)
        };
    }
}

/** Maps one Chat message to what the template draws, dropping parts it has no row for. */
function toViewMessage(message: UIMessage): DotAgentViewMessage {
    const parts: DotAgentViewPart[] = [];

    message.parts.forEach((part, index) => {
        if (isTextUIPart(part)) {
            if (part.text) {
                parts.push({ kind: 'text', key: `${message.id}-${index}`, text: part.text });
            }

            return;
        }

        if (isToolUIPart(part)) {
            parts.push({ kind: 'tool', key: part.toolCallId, row: toToolRow(part) });
        }
    });

    return { id: message.id, role: message.role, parts };
}

/** One compact row per tool call: the tool's name and where the call is. */
function toToolRow(part: Parameters<typeof getToolName>[0]): AgentMessage {
    const text = getToolName(part);

    switch (part.state) {
        case 'output-available':
            return {
                id: part.toolCallId,
                icon: 'check',
                text,
                sub: 'Done',
                tone: AGENT_MESSAGE_TONE.SUCCESS
            };
        case 'output-error':
            return {
                id: part.toolCallId,
                icon: 'error',
                text,
                sub: part.errorText,
                tone: AGENT_MESSAGE_TONE.DANGER
            };
        case 'output-denied':
            return {
                id: part.toolCallId,
                icon: 'block',
                text,
                sub: 'Denied',
                tone: AGENT_MESSAGE_TONE.WARNING
            };
        default:
            return {
                id: part.toolCallId,
                icon: 'build',
                text,
                sub: 'Running',
                tone: AGENT_MESSAGE_TONE.INFO
            };
    }
}
