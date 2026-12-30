import { Component, computed, input, linkedSignal, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

import type { DotAgentApproval } from '../dot-agent.model';

/**
 * One request the agent's code wants to make, waiting in the transcript for the user's Allow
 * or Deny. It shows the request, with the query and body it would send behind a toggle, and
 * reports the answer; the screen's store owns what happens next.
 */
@Component({
    selector: 'dot-agent-approval',
    imports: [ButtonModule, DotMessagePipe],
    templateUrl: './dot-agent-approval.component.html'
})
export class DotAgentApprovalComponent {
    /** The pending request. */
    readonly $approval = input.required<DotAgentApproval>({ alias: 'approval' });

    /** `true` when the user allows the request, `false` when they deny it. */
    readonly $answered = output<boolean>({ alias: 'answered' });

    /** Whether the query and body are shown. Collapsed again for every new request. */
    protected readonly $expanded = linkedSignal({
        source: () => this.$approval().id,
        computation: () => false
    });

    /** The query and body, pretty-printed; `null` for what the request does not send. */
    protected readonly $details = computed(() => {
        const { id, query, body } = this.$approval();

        return {
            id: `dot-agent-approval-details-${id}`,
            query: query ? toJson(query) : null,
            body: body ? toJson(body.type === 'json' ? body.value : body.fields) : null
        };
    });

    protected toggle(): void {
        this.$expanded.update((expanded) => !expanded);
    }
}

function toJson(value: unknown): string {
    return JSON.stringify(value, null, 2);
}
