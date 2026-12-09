import {
    DotEndpointStatusReason,
    DotIntegrityConflicts,
    DotIntegrityType,
    DotPublishingEndpoint,
    DotPublishingEnvironment
} from '@dotcms/dotcms-models';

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

/** How an environment or endpoint differs from what is saved. */
export type DotPendingState = 'created' | 'updated' | 'deleted';

/**
 * One server operation Save will send: the net effect of everything done to one environment or
 * endpoint since the last save (FR-027).
 */
export interface DotPendingChange {
    kind: 'environment' | 'endpoint';
    action: 'create' | 'update' | 'delete';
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
    | { reason: 'error'; message: string }
    | { reason: 'waiting'; on: string }
    | { reason: 'unknown' };

/** How the last Save went. */
export interface DotSaveResult {
    saved: number;
    failed: number;
}

/** Prefix of the ids the dialog gives environments and endpoints it creates, until Save. */
export const TEMP_ID_PREFIX = 'tmp-';

/** Where an integrity check against an endpoint stands in the dialog. */
export interface DotIntegrityState {
    state: 'checking' | 'inSync' | 'conflicts';
}

/**
 * The banner over the selected environment: an integrity check running or done, or the outcome of
 * deleting its push history (FR-031, FR-033). It belongs to that environment.
 */
export type DotEnvironmentsBanner =
    | { kind: 'checking' | 'inSync'; environmentId: string; endpointName: string }
    | {
          kind: 'couldNotStart' | 'checkFailed';
          environmentId: string;
          endpointName: string;
          message: string;
      }
    | { kind: 'historyDeleted' | 'historyNotDeleted'; environmentId: string };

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
    | { kind: 'checking' }
    | { kind: 'success' }
    | { kind: 'failed'; reason: DotEndpointStatusReason }
    | { kind: 'none' }
    | { kind: 'notAvailable' }
    | { kind: 'unsaved' };
