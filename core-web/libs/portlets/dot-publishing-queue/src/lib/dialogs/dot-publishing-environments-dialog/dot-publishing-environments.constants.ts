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
    UNSAVED: 'unsaved'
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
