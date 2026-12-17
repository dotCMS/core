import { ComponentStatus } from '@dotcms/dotcms-models';

/**
 * Where the dialog is: loading the listing, showing it, failed, or below the license level
 * (FR-038). The first three are the shared loading states.
 */
export const DotEnvironmentsDialogStatus = {
    LOADING: ComponentStatus.LOADING,
    LOADED: ComponentStatus.LOADED,
    ERROR: ComponentStatus.ERROR,
    UNLICENSED: 'UNLICENSED'
} as const;
export type DotEnvironmentsDialogStatus =
    (typeof DotEnvironmentsDialogStatus)[keyof typeof DotEnvironmentsDialogStatus];

/** Where an integrity check against an endpoint stands in the dialog. */
export const DotIntegrityStateValue = {
    CHECKING: 'checking',
    IN_SYNC: 'inSync',
    CONFLICTS: 'conflicts'
} as const;
export type DotIntegrityStateValue =
    (typeof DotIntegrityStateValue)[keyof typeof DotIntegrityStateValue];

/** What the banner over the selected environment reports (FR-031, FR-033). */
export const DotBannerKind = {
    CHECKING: 'checking',
    IN_SYNC: 'inSync',
    COULD_NOT_START: 'couldNotStart',
    CHECK_FAILED: 'checkFailed',
    HISTORY_DELETED: 'historyDeleted',
    HISTORY_NOT_DELETED: 'historyNotDeleted'
} as const;
export type DotBannerKind = (typeof DotBannerKind)[keyof typeof DotBannerKind];

/** What the Status column shows for an endpoint (FR-035). */
export const DotEndpointStatusKind = {
    CHECKING: 'checking',
    SUCCESS: 'success',
    FAILED: 'failed',
    NONE: 'none',
    NOT_AVAILABLE: 'notAvailable',
    UNSAVED: 'unsaved',
    DISABLED: 'disabled'
} as const;
export type DotEndpointStatusKind =
    (typeof DotEndpointStatusKind)[keyof typeof DotEndpointStatusKind];

/** Fields the endpoint form can flag as missing. */
export const DotEndpointField = {
    NAME: 'name',
    ADDRESS: 'address',
    PORT: 'port',
    TOKEN: 'token',
    PROPERTIES: 'properties'
} as const;
export type DotEndpointField = (typeof DotEndpointField)[keyof typeof DotEndpointField];

/** Whether a form adds something new or edits what exists. */
export const DotFormMode = { CREATE: 'create', EDIT: 'edit' } as const;
export type DotFormMode = (typeof DotFormMode)[keyof typeof DotFormMode];

/** What a pending change applies to. */
export const DotChangeKind = { ENVIRONMENT: 'environment', ENDPOINT: 'endpoint' } as const;
export type DotChangeKind = (typeof DotChangeKind)[keyof typeof DotChangeKind];

/** What Save does with a pending change. */
export const DotChangeAction = { CREATE: 'create', UPDATE: 'update', DELETE: 'delete' } as const;
export type DotChangeAction = (typeof DotChangeAction)[keyof typeof DotChangeAction];

/** How an environment or endpoint differs from what is saved. */
export const DotPendingState = {
    CREATED: 'created',
    UPDATED: 'updated',
    DELETED: 'deleted'
} as const;
export type DotPendingState = (typeof DotPendingState)[keyof typeof DotPendingState];

/**
 * Why a change did not save: the server refused it, it waits on a change that was refused, or its
 * outcome is unknown because the connection was lost (FR-027 to FR-029).
 */
export const DotChangeFailureReason = {
    ERROR: 'error',
    WAITING: 'waiting',
    UNKNOWN: 'unknown'
} as const;
export type DotChangeFailureReason =
    (typeof DotChangeFailureReason)[keyof typeof DotChangeFailureReason];

/** Which actions menu is open: the selected environment's, an endpoint's, or the right-click one. */
export const DotOpenMenu = {
    ENVIRONMENT: 'environment',
    ENDPOINT: 'endpoint',
    CONTEXT: 'context'
} as const;
export type DotOpenMenu = (typeof DotOpenMenu)[keyof typeof DotOpenMenu];

/** How the last fix or discard in the Integrity results dialog went. */
export const DotConflictMessageKind = { SUCCESS: 'success', ERROR: 'error' } as const;
export type DotConflictMessageKind =
    (typeof DotConflictMessageKind)[keyof typeof DotConflictMessageKind];
