import { of } from 'rxjs';

import { Component, computed, inject, input, output } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';

import { SelectItem } from 'primeng/api';
import { SelectModule } from 'primeng/select';

import { catchError } from 'rxjs/operators';

import { DotCurrentUserService, DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';

import { WorkflowAreaStatus } from '../../../../models/dot-edit-content.model';
import { WORKFLOW_SCHEMES_PORTLET_ID } from '../../../../utils/workflows.utils';
import { DotEditContentSidebarNoticeComponent } from '../dot-edit-content-sidebar-notice/dot-edit-content-sidebar-notice.component';

/** Logged when the Workflows portlet access check fails; the link to it is then hidden. */
const PORTLET_ACCESS_CHECK_FAILED =
    '[edit-content] The access check for the ' +
    WORKFLOW_SCHEMES_PORTLET_ID +
    ' portlet failed; the link to it is hidden.';

/** The states whose message links to the Workflows portlet, for users who can open it. */
const STATES_WITH_PORTLET_LINK: readonly WorkflowAreaStatus[] = ['no-scheme', 'no-actions'];

/**
 * The workflow area of the sidebar Actions tab when there is no workflow action to show yet
 * (#38648): say the content type has no scheme, pick one of several, or explain that no action is
 * available. The sidebar wires it to the store; the component itself only asks whether the user
 * can open the Workflows portlet, for the link in the `no-scheme` and `no-actions` messages.
 */
@Component({
    selector: 'dot-edit-content-sidebar-workflow-selector',
    imports: [FormsModule, SelectModule, DotMessagePipe, DotEditContentSidebarNoticeComponent],
    templateUrl: './dot-edit-content-sidebar-workflow-selector.component.html'
})
export class DotEditContentSidebarWorkflowSelectorComponent {
    /**
     * Which message and controls to show. The component renders `no-scheme`, `select` and
     * `no-actions`; the sidebar handles `loading`, `ok` and `none` itself.
     */
    readonly $status = input.required<WorkflowAreaStatus>({ alias: 'status' });

    /** Schemes the author can pick for this content (`value` is the scheme id). */
    readonly $schemeOptions = input<SelectItem[]>([], { alias: 'schemeOptions' });

    /**
     * The current scheme, when the select is shown above the action buttons to switch it. With
     * one, the select shows it and the "pick a workflow" notice is left out.
     */
    readonly $schemeId = input<string | null>(null, { alias: 'schemeId' });

    /**
     * Disables the scheme select, as the action buttons are while an action saves, the lock
     * changes or the actions reload: a switch then would not match the content's scheme.
     */
    readonly $disabled = input<boolean>(false, { alias: 'disabled' });

    /** Emits the id of the scheme picked for this content. */
    readonly schemeSelected = output<string>();

    readonly #dotMessageService = inject(DotMessageService);
    readonly #dotCurrentUserService = inject(DotCurrentUserService);

    /** Where the `no-scheme` and `no-actions` messages link to: the Workflows portlet. */
    protected readonly workflowSchemesUrl = `/dotAdmin/#/c/${WORKFLOW_SCHEMES_PORTLET_ID}`;

    /**
     * Whether the status's message links to the Workflows portlet. A `computed`, so moving between
     * `no-scheme` and `no-actions` does not change the resource's params and ask again.
     */
    readonly #needsPortletAccess = computed(() =>
        STATES_WITH_PORTLET_LINK.includes(this.$status())
    );

    /**
     * Whether the user can open the Workflows portlet. Asked only while the status is `no-scheme`
     * or `no-actions`, the two messages that link to it, and once for as long as the area stays
     * in either of them. A failed check counts as no access: the plain message is shown, with no
     * error toast, and the failure is logged to the console.
     */
    readonly #portletAccess = rxResource({
        params: () => this.#needsPortletAccess() || undefined,
        stream: () =>
            this.#dotCurrentUserService.hasAccessToPortlet(WORKFLOW_SCHEMES_PORTLET_ID).pipe(
                catchError((error: unknown) => {
                    console.warn(PORTLET_ACCESS_CHECK_FAILED, error);

                    return of(false);
                })
            )
    });

    /** Whether the message links to the Workflows portlet; false until the check answers. */
    protected readonly $canAccessWorkflowSchemes = computed(
        () => this.#portletAccess.hasValue() && this.#portletAccess.value()
    );

    /**
     * The `no-scheme` message for users who can open the Workflows portlet, split around its
     * `{0}`, where the link to the portlet goes. It reads no signal, so it is computed once; it is
     * a `computed` only so the message is read when that state first renders, not when the
     * component is created.
     */
    protected readonly $noSchemeAdminParts = computed(() =>
        this.#splitAroundPlaceholder(
            this.#dotMessageService.get('edit.content.sidebar.workflow.no.scheme.admin')
        )
    );

    /** The `no-actions` message for users who can open the Workflows portlet; as above. */
    protected readonly $noActionsAdminParts = computed(() =>
        this.#splitAroundPlaceholder(
            this.#dotMessageService.get('edit.content.sidebar.workflow.no.actions.admin')
        )
    );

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
