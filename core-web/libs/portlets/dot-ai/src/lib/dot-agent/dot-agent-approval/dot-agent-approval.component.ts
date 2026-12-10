import { Component, input, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

import type { DotAgentApproval } from '../dot-agent.model';

/**
 * One request the agent's code wants to make, waiting in the transcript for the user's Allow
 * or Deny. It shows the request and reports the answer; the screen's store owns what happens
 * next.
 */
@Component({
    selector: 'dot-agent-approval',
    imports: [ButtonModule, DotMessagePipe],
    templateUrl: './dot-agent-approval.component.html'
})
export class DotAgentApprovalComponent {
    /** The pending request. */
    readonly approval = input.required<DotAgentApproval>();

    /** `true` when the user allows the request, `false` when they deny it. */
    readonly answered = output<boolean>();
}
