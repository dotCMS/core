/**
 * How an environment distributes a bundle across its endpoints.
 * `PUSH_TO_ONE` sends each bundle to a single endpoint; `PUSH_TO_ALL` sends it to every endpoint.
 */
export const DotPushMode = { PUSH_TO_ONE: 'PUSH_TO_ONE', PUSH_TO_ALL: 'PUSH_TO_ALL' } as const;
export type DotPushMode = (typeof DotPushMode)[keyof typeof DotPushMode];

/** Protocol of a push-publishing endpoint. `awss3` and `static` need a Platform license. */
export const DotEndpointProtocol = {
    HTTP: 'http',
    HTTPS: 'https',
    AWS_S3: 'awss3',
    STATIC: 'static'
} as const;
export type DotEndpointProtocol = (typeof DotEndpointProtocol)[keyof typeof DotEndpointProtocol];

/** A user or role allowed to send to an environment. `id` is the role id the write form expects. */
export interface DotWhoCanSend {
    id: string;
    name: string;
    type: DotWhoCanSendType;
}

/** Whether who can send is a single user or a role. */
export const DotWhoCanSendType = { USER: 'USER', ROLE: 'ROLE' } as const;
export type DotWhoCanSendType = (typeof DotWhoCanSendType)[keyof typeof DotWhoCanSendType];

/**
 * An endpoint as `GET /api/v1/environments` returns it for management.
 * The stored key is never returned: `hasKey` says whether one is stored.
 */
export interface DotPublishingEndpoint {
    id: string;
    name: string;
    protocol: DotEndpointProtocol;
    address: string;
    port: string;
    enabled: boolean;
    hasKey: boolean;
    /** `key=value` configuration of `awss3` / `static` endpoints, secret values masked; `null` otherwise. */
    properties: string | null;
}

/** An environment as `GET /api/v1/environments` returns it for management. */
export interface DotPublishingEnvironment {
    id: string;
    name: string;
    pushMode: DotPushMode;
    whoCanSend: DotWhoCanSend[];
    endpoints: DotPublishingEndpoint[];
}

/** The `entity` of `GET /api/v1/environments`. */
export interface DotPublishingEnvironmentsListing {
    /** Whether the current user may request a token from a receiving server (Get Token). */
    canRequestToken: boolean;
    environments: DotPublishingEnvironment[];
}

/**
 * Outcome of an endpoint status check. `NOT_APPLICABLE` is for static types, and `DISABLED` for an
 * endpoint whose Enabled switch is off; neither asks the receiver.
 */
export const DotEndpointStatusValue = {
    SUCCESS: 'SUCCESS',
    FAILED: 'FAILED',
    NOT_AVAILABLE: 'NOT_AVAILABLE',
    NOT_APPLICABLE: 'NOT_APPLICABLE',
    DISABLED: 'DISABLED'
} as const;
export type DotEndpointStatusValue =
    (typeof DotEndpointStatusValue)[keyof typeof DotEndpointStatusValue];

/** Why an endpoint status check failed, spelled as the server spells it. */
export const DotEndpointStatusReason = {
    UNREACHABLE: 'UNREACHABLE',
    TOKEN_INVALID: 'TOKEN_INVALID',
    TOKEN_EXPIRED: 'TOKEN_EXPIRED',
    NO_KEY: 'NO_KEY'
} as const;
export type DotEndpointStatusReason =
    (typeof DotEndpointStatusReason)[keyof typeof DotEndpointStatusReason];

/** One item of `GET /api/v1/environments/{id}/endpoints/_status`. */
export interface DotEndpointStatus {
    endpointId: string;
    status: DotEndpointStatusValue;
    reason: DotEndpointStatusReason | null;
    /** ISO-8601 time the result was produced; `null` when no check ran. */
    checkedAt: string | null;
}

/** What the environment form edits, and what an environment create or update sends. */
export interface DotEnvironmentValues {
    name: string;
    pushMode: DotPushMode;
    whoCanSend: DotWhoCanSend[];
}

/** What the endpoint form edits, and what an endpoint create or update sends. */
export interface DotEndpointValues {
    name: string;
    protocol: DotEndpointProtocol;
    address: string;
    port: string;
    enabled: boolean;
    /** A new token or key file path; `null` keeps the stored one (FR-022). */
    token: string | null;
    /** `key=value` configuration of static types; `null` for dotCMS receivers. */
    properties: string | null;
}

/** What Get Token asks a receiving server for. */
export interface DotRemoteTokenRequest {
    protocol: 'http' | 'https';
    host: string;
    port: string;
    login: string;
    password: string;
    /** How long the token lasts, in days. */
    expirationDays: number;
}

/** Where an integrity check against an endpoint stands, as the server reports it. */
export const DotIntegrityProcessStatus = {
    NOT_PRESENT: 'nopresent',
    PROCESSING: 'processing',
    FINISHED: 'finished',
    NO_CONFLICTS: 'noConflicts',
    ERROR: 'error'
} as const;
export type DotIntegrityProcessStatus =
    (typeof DotIntegrityProcessStatus)[keyof typeof DotIntegrityProcessStatus];

/** The kinds of conflict an integrity check reports, spelled as the server spells them. */
export const DotIntegrityType = {
    STRUCTURES: 'structures',
    HOSTS: 'hosts',
    FOLDERS: 'folders',
    HTML_PAGES: 'htmlpages',
    FILE_ASSETS: 'fileassets',
    CMS_ROLES: 'cms_roles'
} as const;
export type DotIntegrityType = (typeof DotIntegrityType)[keyof typeof DotIntegrityType];

/** The conflicts of one kind: a table whose rows are keyed by its columns. */
export interface DotIntegrityConflicts {
    title: string;
    columns: string[];
    values: Record<string, string>[];
}

/** Where a conflict is fixed: on this server, or on the receiving one. */
export const DotIntegrityFixSide = { LOCAL: 'local', REMOTE: 'remote' } as const;
export type DotIntegrityFixSide = (typeof DotIntegrityFixSide)[keyof typeof DotIntegrityFixSide];

/** What the server answers to an integrity request: whether it worked, and its message. */
export interface DotIntegrityActionResult {
    success: boolean;
    message: string;
}

/** What the server answers to an environment or endpoint create or update: its id. */
export interface DotSavedEntityId {
    id: string;
}

/**
 * What the server answers to an endpoint create or update: its id, and the warnings the endpoint
 * was saved with. An AWS S3 endpoint whose connection check failed is still saved, with a warning
 * saying why.
 */
export interface DotSavedEndpoint extends DotSavedEntityId {
    warnings: string[];
}
