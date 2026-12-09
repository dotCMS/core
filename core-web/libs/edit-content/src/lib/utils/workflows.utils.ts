import { DotCMSWorkflow, DotCMSWorkflowAction, WorkflowStep } from '@dotcms/dotcms-models';

import { ActionsByScheme } from '../models/dot-edit-content-field.type';
import { ContentletMode } from '../models/dot-edit-content.model';

/**
 * Parses an array of workflow data and returns a new object with key-value pairs.
 *
 * @param {Object[]} data - The array of workflow data to be parsed.
 * @returns {Object} - The parsed object with key-value pairs.
 */
export const parseWorkflows = (
    data: {
        scheme: DotCMSWorkflow;
        action: DotCMSWorkflowAction;
        firstStep: WorkflowStep;
    }[]
) => {
    if (!Array.isArray(data)) {
        return {};
    }

    return data.reduce((acc, { scheme, action, firstStep }) => {
        if (!acc[scheme.id]) {
            acc[scheme.id] = {
                scheme: {
                    ...scheme
                },
                actions: [],
                firstStep
            };
        }

        acc[scheme.id].actions.push(action);

        return acc;
    }, {});
};

/** The id of the Workflows portlet, where workflow schemes are managed. */
export const WORKFLOW_SCHEMES_PORTLET_ID = 'workflow-schemes';

/** A content type's workflow schemes keyed by scheme id, as the editor state holds them. */
export type SchemesById = Record<
    string,
    {
        scheme: DotCMSWorkflow;
        actions: DotCMSWorkflowAction[];
        firstStep: WorkflowStep;
    }
>;

/**
 * Parses the workflow data like {@link parseWorkflows} and picks the scheme the editor selects
 * on its own: the only one, when there is exactly one. With two or more, the preferred scheme
 * (the one remembered for the content type, for example) if the type still has it; otherwise
 * none, and the author picks one.
 *
 * @param data The workflow data to parse.
 * @param preferredSchemeId The scheme to select when there are two or more, if present.
 * @returns The parsed schemes, plus the selected scheme and its id (`null` when none is selected).
 */
export const parseWorkflowsWithDefault = (
    data: Parameters<typeof parseWorkflows>[0],
    preferredSchemeId: string | null = null
) => {
    const schemes: SchemesById = parseWorkflows(data);
    const schemeIds = Object.keys(schemes);
    const preferred =
        preferredSchemeId && schemeIds.includes(preferredSchemeId) ? preferredSchemeId : null;
    const defaultSchemeId = schemeIds.length === 1 ? schemeIds[0] : preferred;

    return {
        schemes,
        defaultSchemeId,
        defaultScheme: defaultSchemeId ? schemes[defaultSchemeId] : null
    };
};

/**
 * The mode of saved content from its workflow status: `existing` when it is on a scheme and a
 * step, otherwise `reset` (outside any workflow step). Used when saved content loads and when an
 * action has just saved it, so both read it the same way.
 *
 * @param status The content's workflow status; the API answers `null` scheme and step for content
 * outside any workflow.
 * @returns `'existing'` or `'reset'`.
 */
export const getContentletModeFromStatus = (status: {
    scheme?: DotCMSWorkflow | null;
    step?: WorkflowStep | null;
}): Extract<ContentletMode, 'existing' | 'reset'> =>
    status.scheme && status.step ? 'existing' : 'reset';

/**
 * The localStorage key holding the scheme picked per content type, as `{ [contentTypeId]: schemeId }`.
 */
export const WORKFLOW_SCHEME_STORAGE_KEY = 'dotcms.edit-content.workflow-schemes';

/**
 * Reads the remembered schemes; unreadable or unavailable storage counts as none, and an entry
 * whose value is not a scheme id (an old or hand-edited value) is left out.
 */
const readRememberedWorkflowSchemes = (): Record<string, string> => {
    try {
        const stored: unknown = JSON.parse(
            localStorage.getItem(WORKFLOW_SCHEME_STORAGE_KEY) ?? '{}'
        );

        if (!stored || typeof stored !== 'object' || Array.isArray(stored)) {
            return {};
        }

        return Object.fromEntries(
            Object.entries(stored).filter(
                (entry): entry is [string, string] => typeof entry[1] === 'string'
            )
        );
    } catch {
        return {};
    }
};

/**
 * The workflow scheme last picked for a content type in this browser, so the editor can
 * pre-select it when the type has two or more.
 *
 * @param contentTypeId The content type's id.
 * @returns The remembered scheme id, or `null` when there is none.
 */
export const getRememberedWorkflowScheme = (contentTypeId: string): string | null => {
    const schemeId = readRememberedWorkflowSchemes()[contentTypeId];

    return typeof schemeId === 'string' ? schemeId : null;
};

/**
 * Remembers the workflow scheme picked for a content type in this browser. A storage failure
 * is ignored: the pick still applies, it just isn't remembered.
 *
 * @param contentTypeId The content type's id.
 * @param schemeId The picked scheme's id.
 */
export const rememberWorkflowScheme = (contentTypeId: string, schemeId: string): void => {
    try {
        localStorage.setItem(
            WORKFLOW_SCHEME_STORAGE_KEY,
            JSON.stringify({ ...readRememberedWorkflowSchemes(), [contentTypeId]: schemeId })
        );
    } catch {
        // Storage full or blocked: nothing is remembered.
    }
};

/**
 * Parses current workflow actions into a map of scheme ID to actions
 *
 * @param actions Array of workflow actions
 * @returns ActionsByScheme - Record of scheme IDs mapped to their corresponding actions
 */
export const parseActionsByScheme = (actions: DotCMSWorkflowAction[]): ActionsByScheme => {
    if (!Array.isArray(actions)) {
        return {};
    }

    return actions.reduce((acc, action) => {
        const { schemeId } = action;

        if (!acc[schemeId]) {
            acc[schemeId] = [];
        }

        acc[schemeId].push(action);

        return acc;
    }, {} as ActionsByScheme);
};
