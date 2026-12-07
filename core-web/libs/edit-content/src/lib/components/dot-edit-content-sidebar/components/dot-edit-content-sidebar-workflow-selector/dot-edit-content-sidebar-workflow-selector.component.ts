import { Component, computed, inject, input, linkedSignal, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { SelectItem } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { MultiSelectModule } from 'primeng/multiselect';
import { SelectModule } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSWorkflow } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { WorkflowSelectionState } from '../../../../models/dot-edit-content.model';
import { WORKFLOW_SCHEMES_PORTLET_ID } from '../../../../utils/workflows.utils';
import { DotEditContentSidebarNoticeComponent } from '../dot-edit-content-sidebar-notice/dot-edit-content-sidebar-notice.component';

/** Numbers each selector, so the ids its label is referenced by stay unique on the page. */
let nextSelectorId = 0;

/**
 * The workflow area of the sidebar Actions tab when there is no workflow action to show yet
 * (#38648): assign schemes to a content type that has none, pick one of several, or explain
 * that no action is available. Presentational: the sidebar wires it to the store.
 */
@Component({
    selector: 'dot-edit-content-sidebar-workflow-selector',
    imports: [
        FormsModule,
        ButtonModule,
        MultiSelectModule,
        SelectModule,
        DotMessagePipe,
        DotEditContentSidebarNoticeComponent
    ],
    templateUrl: './dot-edit-content-sidebar-workflow-selector.component.html'
})
export class DotEditContentSidebarWorkflowSelectorComponent {
    /**
     * Which message and controls to show. The component renders `assign`, `assign-denied`,
     * `select` and `no-actions`; the sidebar handles `loading`, `ok` and `none` itself.
     */
    readonly $state = input.required<WorkflowSelectionState>({ alias: 'state' });

    /** The content type's name, for the assign message. */
    readonly $contentTypeName = input<string>('', { alias: 'contentTypeName' });

    /** Schemes that can be assigned to the content type, shown as given. */
    readonly $assignOptions = input<DotCMSWorkflow[]>([], { alias: 'assignOptions' });

    /** Whether the assign options are still loading. */
    readonly $assignOptionsLoading = input<boolean>(false, { alias: 'assignOptionsLoading' });

    /** Whether an assignment is being saved. */
    readonly $assigning = input<boolean>(false, { alias: 'assigning' });

    /** Schemes the author can pick for this content (`value` is the scheme id). */
    readonly $selectOptions = input<SelectItem[]>([], { alias: 'selectOptions' });

    /**
     * The current scheme, when the select is shown above the action buttons to switch it. With
     * one, the select shows it and the "pick a workflow" notice is left out.
     */
    readonly $selectedSchemeId = input<string | null>(null, { alias: 'selectedSchemeId' });

    /**
     * Whether the server refused the assign (403), as opposed to a denial known up front. Only
     * then is the `assign-denied` notice shown as an error.
     */
    readonly $assignRejected = input<boolean>(false, { alias: 'assignRejected' });

    /**
     * Disables the scheme select, as the action buttons are while an action saves, the lock
     * changes or the actions reload: a switch then would not match the content's scheme.
     */
    readonly $disabled = input<boolean>(false, { alias: 'disabled' });

    /** Whether the user can open the Workflows portlet; `null` while unknown. */
    readonly $canAccessWorkflowSchemes = input<boolean | null>(null, {
        alias: 'canAccessWorkflowSchemes'
    });

    /** Emits the ids of the schemes to assign to the content type. */
    readonly assign = output<string[]>();

    /** Emits the id of the scheme picked for this content. */
    readonly schemeSelected = output<string>();

    /**
     * Emits each time the assign multiselect opens, so options that failed to load are asked for
     * again. The store ignores the request while they are loading or already loaded.
     */
    readonly assignOptionsRequested = output<void>();

    readonly #dotMessageService = inject(DotMessageService);

    /**
     * The id of the scheme select's visible label, which names the select through
     * `aria-labelledby`. Unique per instance: stacked editor panels can each render a selector.
     */
    protected readonly selectLabelId = `dot-edit-content-workflow-select-label-${nextSelectorId++}`;

    /** Where the `no-actions` message links to: the Workflows portlet. */
    protected readonly workflowSchemesUrl = `/dotAdmin/#/c/${WORKFLOW_SCHEMES_PORTLET_ID}`;

    /**
     * The `no-actions` message for users who can open the Workflows portlet, split around its
     * `{0}`, where the link to the portlet goes. It reads no signal, so it is computed once; it is
     * a `computed` only so the message is read when that state first renders, not when the
     * component is created.
     */
    protected readonly $noActionsAdminParts = computed(() =>
        this.#splitAroundPlaceholder(
            this.#dotMessageService.get('edit.content.sidebar.workflow.no.actions.admin')
        )
    );

    /**
     * The schemes picked in the assign multiselect. Cleared whenever the state changes, so a
     * denied assign does not leave the refused pick in the disabled multiselect.
     */
    protected readonly $selectedSchemes = linkedSignal<WorkflowSelectionState, DotCMSWorkflow[]>({
        source: this.$state,
        computation: () => []
    });

    /** Emits the ids of the picked schemes; the button is disabled while none is picked. */
    protected onAssign(): void {
        const ids = this.$selectedSchemes().map(({ id }) => id);

        if (ids.length) {
            this.assign.emit(ids);
        }
    }

    /**
     * Splits a message around its `{0}`.
     *
     * @param message The localized message.
     * @returns The text before and after the placeholder (empty when there is none).
     */
    #splitAroundPlaceholder(message: string): [string, string] {
        const [before, after = ''] = message.split('{0}');

        return [before, after];
    }
}
