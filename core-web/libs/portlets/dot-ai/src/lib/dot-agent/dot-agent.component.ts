import { MarkdownModule } from 'ngx-markdown';

import {
    afterRenderEffect,
    Component,
    computed,
    ElementRef,
    inject,
    signal,
    viewChild
} from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { SelectModule } from 'primeng/select';

import {
    DotAgentMessageComponent,
    DotAgentThinkingComponent,
    DotAiPromptInputComponent
} from '@dotcms/ai-ui';
import { DotMessageService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';
import { DotEmptyContainerComponent, DotMessagePipe } from '@dotcms/ui';

import { DotAgentApprovalComponent } from './dot-agent-approval/dot-agent-approval.component';
import { provideAgentMarkdown } from './dot-agent-markdown';
import { DotAgentStore } from './store/dot-agent.store';

import { toEmptyStateConfig } from '../utils/dot-ai-empty-state.utils';

/**
 * A tool-calling agent that runs entirely in the browser.
 *
 * The agent loop (model call, tool call, tool result, next model call) runs in the page,
 * through the Vercel AI SDK. The model is whatever chat model the site's dotAI App configures,
 * reached through dotCMS's OpenAI-compatible `/api/inference/v1` with the session cookie. The
 * tools are the MCP server's `search` and `execute` from `@dotcms/ai/browser` (see
 * `dot-agent.tools.ts`): the model's code runs in a Web Worker and calls this instance on the
 * user's session. Reads go through; every other request waits for the user's Allow or Deny,
 * drawn in the transcript.
 *
 * {@link DotAgentStore} holds the conversation and runs the agent; it is provided here so it
 * lives exactly as long as the screen. This component draws it and keeps the draft.
 */
@Component({
    selector: 'dot-agent',
    imports: [
        FormsModule,
        MarkdownModule,
        ButtonModule,
        SelectModule,
        DotAgentApprovalComponent,
        DotAgentMessageComponent,
        DotAgentThinkingComponent,
        DotAiPromptInputComponent,
        DotEmptyContainerComponent,
        DotMessagePipe
    ],
    // The transcript's own Markdown renderer: no images, no raw HTML (see dot-agent-markdown.ts).
    providers: [DotAgentStore, provideAgentMarkdown()],
    templateUrl: './dot-agent.component.html',
    host: { class: 'block h-full' }
})
export class DotAgentComponent {
    protected readonly store = inject(DotAgentStore);
    readonly #messageService = inject(DotMessageService);

    protected readonly status = ComponentStatus;

    protected readonly emptyConversation = toEmptyStateConfig(this.#messageService, {
        title: 'dot-agent.empty.title',
        subtitle: 'dot-agent.empty.sub',
        icon: 'smart_toy'
    });

    protected readonly noModels = toEmptyStateConfig(this.#messageService, {
        title: 'dot-agent.no-models.title',
        subtitle: 'dot-agent.no-models.sub',
        icon: 'settings'
    });

    protected readonly modelsFailed = toEmptyStateConfig(this.#messageService, {
        title: 'dot-agent.models-error.title',
        subtitle: 'dot-agent.models-error.sub',
        icon: 'error'
    });

    protected readonly $draft = signal('');

    /** One rule, read by both the button's disabled state and the send path. */
    protected readonly $canSend = computed(() => this.store.canSend() && !!this.$draft().trim());

    protected readonly $scroller = viewChild<ElementRef<HTMLElement>>('scroller');

    constructor() {
        // Follow the conversation as it grows. After render, so the new content has height.
        afterRenderEffect(() => {
            this.store.transcript();
            this.store.showThinking();
            const el = this.$scroller()?.nativeElement;

            if (el) {
                el.scrollTop = el.scrollHeight;
            }
        });
    }

    protected onSend(): void {
        if (!this.$canSend()) {
            return;
        }

        this.store.send(this.$draft());
        this.$draft.set('');
    }
}
