export interface DotCMSWorkflow {
    archived: boolean;
    creationDate: Date;
    defaultScheme: boolean;
    description: string;
    entryActionId: string | null;
    id: string;
    mandatory: boolean;
    modDate: Date;
    name: string;
    system: boolean;
    variableName?: string;
}

/**
 * Schemes associated to a single content type, as returned by
 * `GET /api/v1/workflow/contenttypes/schemes`.
 */
export interface ContentTypeWorkflowSchemesView {
    contentTypeId: string;
    contentTypeVariable: string;
    schemes: DotCMSWorkflow[];
}

/** The codes of the `errors` in a `GET /api/v1/workflow/contenttypes/schemes` answer. */
export const CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE = {
    CONTENT_TYPE_NOT_FOUND: 'CONTENT_TYPE_NOT_FOUND',
    SCHEMES_FETCH_FAILED: 'SCHEMES_FETCH_FAILED'
} as const;

export type ContentTypeWorkflowSchemesErrorCode =
    (typeof CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE)[keyof typeof CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE];

/**
 * One entry of `errors` in a `GET /api/v1/workflow/contenttypes/schemes` answer: a content type
 * the server could not find, or whose schemes it could not read.
 */
export interface ContentTypeWorkflowSchemesError {
    errorCode: ContentTypeWorkflowSchemesErrorCode;
    message: string;
    /** The content type id or variable it is about. */
    fieldName: string;
}

/** Options for reading the workflow schemes of several content types. */
export interface DotWorkflowSchemesOptions {
    /** Error, rather than return an incomplete list, when some types' schemes could not be read. */
    failOnPartial?: boolean;
}

export interface DotWorkflowPayload {
    assign: string;
    comments: string;
    pathToMove: string;
    environment: string[];
    expireDate: string;
    filterKey: string;
    publishDate: string;
    pushActionSelected: string;
    timezoneId: string;
}

export interface DotProcessedWorkflowPayload {
    assign: string;
    comments: string;
    expireDate?: string;
    expireTime?: string;
    filterKey: string;
    iWantTo?: string;
    publishDate?: string;
    publishTime?: string;
    whereToSend?: string;
    environment?: string[];
    pushActionSelected?: string;
    timezoneId: string;
    pathToMove: string;
    contentlet?: Record<string, unknown>;
}

export interface DotCMSWorkflowStatus {
    scheme: DotCMSWorkflow;
    step: WorkflowStep;
    task: WorkflowTask;
    firstStep?: WorkflowStep;
}

export interface WorkflowStep {
    creationDate: number;
    enableEscalation: boolean;
    escalationAction: string | null;
    escalationTime: number;
    id: string;
    myOrder: number;
    name: string;
    resolved: boolean;
    schemeId: string;
}

export interface WorkflowTask {
    assignedTo: string;
    belongsTo: string | null;
    createdBy: string;
    creationDate: number;
    description: string;
    dueDate: string | null;
    id: string;
    inode: string;
    languageId: number;
    modDate: number;
    new: boolean;
    status: string;
    title: string;
    webasset: string;
}
