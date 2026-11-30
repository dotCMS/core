import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { SkeletonModule } from 'primeng/skeleton';

import { DotCMSWorkflowAction } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotWorkflowState } from '../../../../models/dot-edit-content.model';

/**
 * Component that displays the workflow status of a content item: scheme, step, assignee and
 * the reset action. Picking a scheme happens in the sidebar Actions tab (#38648).
 *
 * @export
 * @class DotEditContentSidebarWorkflowComponent
 */
@Component({
    selector: 'dot-edit-content-sidebar-workflow',
    imports: [DotMessagePipe, SkeletonModule, ButtonModule],
    templateUrl: './dot-edit-content-sidebar-workflow.component.html',
    styleUrl: './dot-edit-content-sidebar-workflow.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotEditContentSidebarWorkflowComponent {
    /**
     * Whether a scheme is selected for the content. Without one the workflow reads "-" and there
     * is no step or assignee to show yet, so those rows are hidden.
     */
    readonly $hasSelectedScheme = input<boolean>(true, { alias: 'hasSelectedScheme' });

    /**
     * Output event to reset the workflow.
     *
     * @type {Output<string>}
     * @memberof DotEditContentSidebarWorkflowComponent
     */
    readonly onResetWorkflow = output<string>();

    /**
     * The workflow status of the content item.
     *
     * @type {DotWorkflowState}
     * @memberof DotEditContentSidebarWorkflowComponent
     */
    $workflow = input<DotWorkflowState | null>(null, {
        alias: 'workflow'
    });

    /**
     * Whether the workflow status is loading.
     *
     * @type {boolean}
     * @memberof DotEditContentSidebarWorkflowComponent
     */
    $isLoading = input<boolean>(true, {
        alias: 'isLoading'
    });

    /**
     * The reset action of the current scheme, if any.
     *
     * @type {DotCMSWorkflowAction | null}
     * @memberof DotEditContentSidebarWorkflowComponent
     */
    $resetWorkflowAction = input<DotCMSWorkflowAction | null>(null, {
        alias: 'resetWorkflowAction'
    });
}
