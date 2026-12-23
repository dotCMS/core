import {
    DotEndpointProtocol,
    DotPushMode,
    DotWhoCanSend,
    DotEndpointStatus,
    DotEndpointValues,
    DotEnvironmentValues,
    DotEndpointStatusReason,
    DotIntegrityConflicts,
    DotIntegrityType,
    DotPublishingEndpoint,
    DotPublishingEnvironment
} from '@dotcms/dotcms-models';

import {
    DotBannerKind,
    DotChangeAction,
    DotChangeFailureReason,
    DotChangeKind,
    DotConflictMessageKind,
    DotEndpointField,
    DotEndpointStatusKind,
    DotEnvironmentsDialogStatus,
    DotFormMode,
    DotIntegrityStateValue
} from './dot-publishing-environments.constants';

export { DotOpenMenu, DotPendingState } from './dot-publishing-environments.constants';

export type { DotEndpointValues, DotEnvironmentValues } from '@dotcms/dotcms-models';

/**
 * An endpoint in the dialog's working copy: the server's endpoint plus what is pending for it.
 * A deleted endpoint stays listed, marked as pending removal, until Save.
 */
export interface DotWorkingEndpoint extends DotPublishingEndpoint {
    /** A token typed in the form and not saved yet; `null` when the stored one is kept. */
    token: string | null;
    /** Removed in the dialog, not saved yet. */
    deleted: boolean;
}

/** An environment in the dialog's working copy. */
export interface DotWorkingEnvironment extends Omit<DotPublishingEnvironment, 'endpoints'> {
    endpoints: DotWorkingEndpoint[];
}

/**
 * One server operation Save will send: the net effect of everything done to one environment or
 * endpoint since the last save (FR-027).
 */
export interface DotPendingChange {
    kind: DotChangeKind;
    action: DotChangeAction;
    /** The environment or endpoint id; a `tmp-` id until it is created. */
    id: string;
    /** The environment an endpoint belongs to. */
    environmentId?: string;
}

/**
 * Why a change did not save: the server refused it, it waits on a change that was refused (an
 * endpoint of an environment that could not be created), or its outcome is unknown because the
 * connection was lost (FR-027 to FR-029).
 */
export type DotChangeFailure =
    | { reason: typeof DotChangeFailureReason.ERROR; message: string }
    | { reason: typeof DotChangeFailureReason.WAITING; on: string }
    | { reason: typeof DotChangeFailureReason.UNKNOWN };

/** How the last Save went. */
export interface DotSaveResult {
    saved: number;
    failed: number;
    /** The endpoints that were saved with a warning, such as an AWS S3 check that failed. */
    warnings: DotSaveWarning[];
}

/** A warning an endpoint was saved with, and the endpoint's name to say which one. */
export interface DotSaveWarning {
    endpointName: string;
    message: string;
}

/** Prefix of the ids the dialog gives environments and endpoints it creates, until Save. */
export const TEMP_ID_PREFIX = 'tmp-';

/** Where an integrity check against an endpoint stands in the dialog. */
export interface DotIntegrityState {
    state: DotIntegrityStateValue;
}

/**
 * The banner over the selected environment: an integrity check running or done, or the outcome of
 * deleting its push history (FR-031, FR-033). It belongs to that environment.
 */
export type DotEnvironmentsBanner =
    | {
          kind: typeof DotBannerKind.CHECKING | typeof DotBannerKind.IN_SYNC;
          environmentId: string;
          endpointName: string;
      }
    | {
          kind: typeof DotBannerKind.COULD_NOT_START | typeof DotBannerKind.CHECK_FAILED;
          environmentId: string;
          endpointName: string;
          message: string;
      }
    | { kind: typeof DotBannerKind.HISTORY_DELETED; environmentId: string }
    /** `message` is the server's, when the request itself failed. */
    | { kind: typeof DotBannerKind.HISTORY_NOT_DELETED; environmentId: string; message?: string };

/** The conflicts an integrity check found, shown in the Integrity results dialog (FR-034). */
export interface DotOpenConflicts {
    endpointId: string;
    results: Partial<Record<DotIntegrityType, DotIntegrityConflicts>>;
}

/**
 * What the Status column shows for an endpoint (FR-035): a check running (a status check or an
 * integrity check), its outcome, "—" when there is nothing to report (a static endpoint, or
 * `notAvailable` when the receiver's answer said nothing about the key), or Unsaved when the endpoint
 * is new or its address, port or key changed since it was saved.
 */
export type DotEndpointStatusDisplay =
    | { kind: typeof DotEndpointStatusKind.FAILED; reason: DotEndpointStatusReason }
    | { kind: Exclude<DotEndpointStatusKind, typeof DotEndpointStatusKind.FAILED> };

/** The state of the Publishing Environments dialog. */
export interface DotPublishingEnvironmentsState {
    status: DotEnvironmentsDialogStatus;
    /** The server's message when the listing could not be loaded. */
    errorMessage: string | null;
    /** The working copy: what is saved plus every change not saved yet. */
    environments: DotWorkingEnvironment[];
    /** What the server has, as of the last load or save. */
    saved: DotWorkingEnvironment[];
    saving: boolean;
    /** How the last Save went; `null` before the first one. */
    saveResult: DotSaveResult | null;
    /** Why each change of the last Save did not save, by environment or endpoint id. */
    failures: Record<string, DotChangeFailure>;
    selectedId: string | null;
    /** Whether the current user may request a token from a receiving server (Get Token). */
    canRequestToken: boolean;
    /** Whether the license is Platform, which the static endpoint types need (FR-019). */
    platform: boolean;
    /** Integrity checks by endpoint id. */
    integrity: Record<string, DotIntegrityState>;
    /** The banner over the selected environment. */
    banner: DotEnvironmentsBanner | null;
    /** Conflicts shown in the Integrity results dialog. */
    conflicts: DotOpenConflicts | null;
    /** Outcome of the last fix or discard in the Integrity results dialog. */
    conflictMessage: { kind: DotConflictMessageKind; message: string } | null;
    /** The last status the server reported for each endpoint, by endpoint id. */
    statuses: Record<string, DotEndpointStatus>;
    /** The endpoints whose status is being asked for, by id; each one waits only for its own receiver. */
    statusChecking: string[];
}

/**
 * How a change Save sent turned out: saved, or why not. `sent` holds the values the request carried,
 * read when it went out, so an edit typed while the Save runs is not taken as saved.
 */
export interface DotChangeOutcome {
    change: DotPendingChange;
    failure: DotChangeFailure | null;
    sent?: DotEnvironmentValues | DotEndpointValues;
    /** The warnings the server saved an endpoint with. */
    warnings?: string[];
}

/** The environment form, when open: adding one, or editing the one with this id. */
export type DotEnvironmentFormState =
    | { mode: typeof DotFormMode.CREATE }
    | { mode: typeof DotFormMode.EDIT; id: string };

/** The endpoint form, when open: adding one to an environment, or editing one of its endpoints. */
export type DotEndpointFormState =
    | { mode: typeof DotFormMode.CREATE; environmentId: string }
    | { mode: typeof DotFormMode.EDIT; environmentId: string; id: string };

/** A confirmation waiting for an answer. */
export interface DotConfirmState {
    messageKey: string;
    args: string[];
    acceptKey: string;
    accept: () => void;
}

/** The fields the environment form edits, and the state of its who-can-send search. */
export interface DotEnvironmentFormFields {
    name: string;
    pushMode: DotPushMode;
    whoCanSend: DotWhoCanSend[];
    /** Users and roles offered for what was typed in the who-can-send field. */
    suggestions: DotWhoCanSend[];
    /** Message key of the name error, or `null`. */
    error: string | null;
}

/** The fields the endpoint form edits, and the state of its Get Token sub-form. */
export interface DotEndpointFormFields {
    name: string;
    protocol: DotEndpointProtocol;
    address: string;
    port: string;
    token: string;
    properties: string;
    enabled: boolean;
    /** Fields left empty on the last attempt to save. */
    missing: DotEndpointField[];
    getTokenOpen: boolean;
    login: string;
    password: string;
    expirationDays: number;
    requestingToken: boolean;
    getTokenError: string | null;
}
