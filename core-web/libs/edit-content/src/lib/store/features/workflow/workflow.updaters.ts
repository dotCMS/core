import {
    DotCMSContentletWorkflowActions,
    DotCMSWorkflowAction,
    DotCMSWorkflowStatus
} from '@dotcms/dotcms-models';

import { parseActionsByScheme, parseWorkflowsWithDefault } from '../../../utils/workflows.utils';
import { EditContentState } from '../../edit-content.store.model';

/** The workflow part of the editor state, as one load or reload writes it. */
export type WorkflowSlice = Pick<
    EditContentState,
    | 'schemesById'
    | 'schemeId'
    | 'actionsByScheme'
    | 'workflowStep'
    | 'workflowTask'
    | 'hasWorkflowStep'
>;

/**
 * The workflow state for a content type's schemes, written the same way by every path that loads
 * them (new content, translation copy, saved content, reload after assigning schemes).
 *
 * The scheme is the only one, else the one in the content's workflow status, else the preferred
 * one. The step is the status's while the content is on a scheme; otherwise the selected scheme's
 * first step, as picking it does. The task (the Assignee) always comes from the status, and the
 * content has its own step only when the status names both a scheme and a step.
 *
 * @param data The schemes as the workflow actions endpoints return them.
 * @param preferredSchemeId The scheme to select among several (the one remembered for the type).
 * Ignored when the status names a scheme.
 * @param actions The saved content's allowed actions; unsaved content gets the selected scheme's.
 * @param status The saved content's workflow status, when it was asked for.
 * @returns The workflow slice to patch.
 */
export function toWorkflowSlice(
    data: DotCMSContentletWorkflowActions[],
    preferredSchemeId: string | null,
    actions?: DotCMSWorkflowAction[],
    status?: DotCMSWorkflowStatus
): WorkflowSlice {
    const { schemes, defaultSchemeId, defaultScheme } = parseWorkflowsWithDefault(
        data,
        status?.scheme ? null : preferredSchemeId
    );

    return {
        schemesById: schemes,
        schemeId: defaultSchemeId ?? status?.scheme?.id ?? null,
        actionsByScheme: parseActionsByScheme(actions ?? defaultScheme?.actions ?? []),
        workflowStep: status?.scheme ? status.step : (defaultScheme?.firstStep ?? null),
        workflowTask: status?.task ?? null,
        hasWorkflowStep: !!(status?.scheme && status?.step)
    };
}
