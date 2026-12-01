import { DotCMSWorkflow, DotCMSWorkflowAction, WorkflowStep } from '@dotcms/dotcms-models';

import { CurrentContentActionsWithScheme } from '../models/dot-edit-content-field.type';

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
export type ParsedWorkflowSchemes = Record<
    string,
    {
        scheme: DotCMSWorkflow;
        actions: DotCMSWorkflowAction[];
        firstStep: WorkflowStep;
    }
>;

/**
 * Parses the workflow data like {@link parseWorkflows} and picks the scheme the editor selects
 * on its own: the only one, when there is exactly one. With two or more the author picks one.
 *
 * @param data The workflow data to parse.
 * @returns The parsed schemes, plus the selected scheme and its id (`null` when none is selected).
 */
export const parseWorkflowsWithDefault = (data: Parameters<typeof parseWorkflows>[0]) => {
    const schemes: ParsedWorkflowSchemes = parseWorkflows(data);
    const schemeIds = Object.keys(schemes);
    const defaultSchemeId = schemeIds.length === 1 ? schemeIds[0] : null;

    return {
        schemes,
        defaultSchemeId,
        defaultScheme: defaultSchemeId ? schemes[defaultSchemeId] : null
    };
};

/**
 * Parses current workflow actions into a map of scheme ID to actions
 *
 * @param actions Array of workflow actions
 * @returns CurrentContentActionsWithScheme - Record of scheme IDs mapped to their corresponding actions
 */
export const parseCurrentActions = (
    actions: DotCMSWorkflowAction[]
): CurrentContentActionsWithScheme => {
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
    }, {} as CurrentContentActionsWithScheme);
};
