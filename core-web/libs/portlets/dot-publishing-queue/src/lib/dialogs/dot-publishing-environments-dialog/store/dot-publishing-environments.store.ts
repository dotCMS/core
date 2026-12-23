import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { EMPTY, Observable, Subscription, defer, from, merge, of, timer } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef, computed, inject } from '@angular/core';

import {
    catchError,
    concatMap,
    map,
    retry,
    switchMap,
    take,
    takeWhile,
    toArray
} from 'rxjs/operators';

import {
    DotHttpErrorManagerService,
    DotLicenseService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import {
    DotEndpointStatus,
    DotEndpointStatusValue,
    DotIntegrityFixSide,
    DotIntegrityProcessStatus,
    DotIntegrityType,
    DotPublishingEnvironment,
    DotPushMode
} from '@dotcms/dotcms-models';

import { isDotCMSReceiver } from '../../../util/endpoint-protocol.util';
import { serverMessage } from '../../../util/server-message.util';
import {
    DotBannerKind,
    DotChangeAction,
    DotChangeFailureReason,
    DotChangeKind,
    DotConflictMessageKind,
    DotEndpointStatusKind,
    DotEnvironmentsDialogStatus,
    DotIntegrityStateValue,
    DotPendingState
} from '../dot-publishing-environments.constants';
import {
    DotChangeFailure,
    DotChangeOutcome,
    DotEndpointStatusDisplay,
    DotEndpointValues,
    DotIntegrityState,
    DotEnvironmentValues,
    DotPendingChange,
    DotPublishingEnvironmentsState,
    DotWorkingEndpoint,
    DotWorkingEnvironment,
    TEMP_ID_PREFIX
} from '../dot-publishing-environments.models';

const initialState: DotPublishingEnvironmentsState = {
    status: DotEnvironmentsDialogStatus.LOADING,
    errorMessage: null,
    environments: [],
    saved: [],
    saving: false,
    saveResult: null,
    failures: {},
    selectedId: null,
    canRequestToken: false,
    platform: false,
    integrity: {},
    banner: null,
    conflicts: null,
    conflictMessage: null,
    statuses: {},
    statusChecking: []
};

/** How often a running integrity check is followed, as the legacy tab follows it. */
const INTEGRITY_POLL_MS = 5000;

/** How long to wait before asking again for what is saved after a reload failed (FR-029). */
const RELOAD_RETRY_MS = 5000;

/** The text of a failed request: the body when the server answered with text, else its message. */
function requestMessage(error: unknown): string {
    if (
        error instanceof HttpErrorResponse &&
        typeof error.error === 'string' &&
        error.error.trim()
    ) {
        return error.error;
    }

    return serverMessage(error);
}

/** How a change shows on its row, by what Save will do with it. */
const PENDING_STATE: Record<DotChangeAction, DotPendingState> = {
    [DotChangeAction.CREATE]: DotPendingState.CREATED,
    [DotChangeAction.UPDATE]: DotPendingState.UPDATED,
    [DotChangeAction.DELETE]: DotPendingState.DELETED
};

/** Order Save sends changes in, so a name freed in the same Save can be reused (FR-027). */
const SEND_ORDER: ReadonlyArray<Pick<DotPendingChange, 'kind' | 'action'>> = [
    { kind: DotChangeKind.ENDPOINT, action: DotChangeAction.DELETE },
    { kind: DotChangeKind.ENVIRONMENT, action: DotChangeAction.DELETE },
    { kind: DotChangeKind.ENVIRONMENT, action: DotChangeAction.UPDATE },
    { kind: DotChangeKind.ENDPOINT, action: DotChangeAction.UPDATE },
    { kind: DotChangeKind.ENVIRONMENT, action: DotChangeAction.CREATE },
    { kind: DotChangeKind.ENDPOINT, action: DotChangeAction.CREATE }
];

/**
 * Turns the server's listing into the dialog's working copy: nothing typed, nothing deleted.
 *
 * @param environments the listing
 * @returns the working copy
 */
function toWorkingCopy(environments: DotPublishingEnvironment[]): DotWorkingEnvironment[] {
    return environments.map((environment) => ({
        ...environment,
        endpoints: environment.endpoints.map((endpoint) => ({
            ...endpoint,
            token: null,
            deleted: false
        }))
    }));
}

/** Whether an id was given by the dialog to something not created on the server yet. */
const isTemp = (id: string) => id.startsWith(TEMP_ID_PREFIX);

/** The form values of an environment in the working copy. */
function environmentValues(environment: DotWorkingEnvironment): DotEnvironmentValues {
    return {
        name: environment.name,
        pushMode: environment.pushMode,
        whoCanSend: environment.whoCanSend
    };
}

/** The form values of an endpoint in the working copy. */
function endpointValues(endpoint: DotWorkingEndpoint): DotEndpointValues {
    return {
        name: endpoint.name,
        protocol: endpoint.protocol,
        address: endpoint.address,
        port: endpoint.port,
        enabled: endpoint.enabled,
        token: endpoint.token,
        properties: endpoint.properties
    };
}

/** Whether an environment differs from its saved version in anything Save sends. */
function environmentChanged(working: DotWorkingEnvironment, saved: DotWorkingEnvironment): boolean {
    const who = (env: DotWorkingEnvironment) =>
        env.whoCanSend
            .map((entry) => entry.id)
            .sort()
            .join(',');

    return (
        working.name !== saved.name ||
        working.pushMode !== saved.pushMode ||
        who(working) !== who(saved)
    );
}

/** Whether an endpoint differs from its saved version in anything Save sends. */
function endpointChanged(working: DotWorkingEndpoint, saved: DotWorkingEndpoint): boolean {
    return (
        working.token !== null ||
        working.name !== saved.name ||
        working.protocol !== saved.protocol ||
        working.address !== saved.address ||
        working.port !== saved.port ||
        working.enabled !== saved.enabled ||
        working.properties !== saved.properties
    );
}

/**
 * The net effect of everything done in the dialog since the last save, in the order Save sends it
 * (FR-027): what was created and then deleted sends nothing, several edits send one update with the
 * final values, and deleting an environment replaces any change to its endpoints.
 *
 * @param saved   what the server has
 * @param working the working copy
 * @returns the changes to send
 */
function netEffect(
    saved: DotWorkingEnvironment[],
    working: DotWorkingEnvironment[]
): DotPendingChange[] {
    const changes: DotPendingChange[] = [];
    const savedById = new Map(saved.map((env) => [env.id, env]));
    const workingIds = new Set(working.map((env) => env.id));

    saved
        .filter((env) => !workingIds.has(env.id))
        .forEach((env) =>
            changes.push({
                kind: DotChangeKind.ENVIRONMENT,
                action: DotChangeAction.DELETE,
                id: env.id
            })
        );

    for (const env of working) {
        const savedEnv = savedById.get(env.id);
        if (!savedEnv) {
            changes.push({
                kind: DotChangeKind.ENVIRONMENT,
                action: DotChangeAction.CREATE,
                id: env.id
            });
        } else if (environmentChanged(env, savedEnv)) {
            changes.push({
                kind: DotChangeKind.ENVIRONMENT,
                action: DotChangeAction.UPDATE,
                id: env.id
            });
        }

        const savedEndpoints = new Map((savedEnv?.endpoints ?? []).map((ep) => [ep.id, ep]));
        for (const endpoint of env.endpoints) {
            const savedEndpoint = savedEndpoints.get(endpoint.id);
            const base = { kind: DotChangeKind.ENDPOINT, id: endpoint.id, environmentId: env.id };
            if (!savedEndpoint) {
                if (!endpoint.deleted) {
                    changes.push({ ...base, action: DotChangeAction.CREATE });
                }
            } else if (endpoint.deleted) {
                changes.push({ ...base, action: DotChangeAction.DELETE });
            } else if (endpointChanged(endpoint, savedEndpoint)) {
                changes.push({ ...base, action: DotChangeAction.UPDATE });
            }
        }
    }

    const rank = (change: DotPendingChange) =>
        SEND_ORDER.findIndex((o) => o.kind === change.kind && o.action === change.action);

    return changes
        .map((change, index) => ({ change, index }))
        .sort((a, b) => rank(a.change) - rank(b.change) || a.index - b.index)
        .map(({ change }) => change);
}

/**
 * Why a request failed, as the dialog reports it: no answer at all means the outcome is unknown
 * (FR-029); anything else is a refusal with the server's message.
 *
 * @param error what the request failed with
 * @returns the failure
 */
function failureOf(error: unknown): DotChangeFailure {
    if (error instanceof HttpErrorResponse && error.status === 0) {
        return { reason: DotChangeFailureReason.UNKNOWN };
    }

    return { reason: DotChangeFailureReason.ERROR, message: serverMessage(error) };
}

/** An endpoint as it is once saved: the typed token is stored, so it is no longer pending. */
const stored = (endpoint: DotWorkingEndpoint, id: string): DotWorkingEndpoint => ({
    ...endpoint,
    id,
    hasKey: endpoint.hasKey || !!endpoint.token || !!endpoint.properties,
    token: null,
    deleted: false
});

/** What a Save managed to send, to fold into the saved state and the working copy. */
interface DotSaveOutcomes {
    /** What the server had before the Save. */
    saved: DotWorkingEnvironment[];
    /** The working copy as it is now, edits typed while the Save ran included. */
    working: DotWorkingEnvironment[];
    /** How each change went, with the values its request carried. */
    outcomes: DotChangeOutcome[];
    /** The server id of each environment and endpoint the Save created, by the dialog's id. */
    ids: Map<string, string>;
}

/**
 * Folds the changes Save managed to send into the saved state and the working copy (FR-027): what
 * was created takes the server's id in both, what was deleted leaves both, what was updated is
 * copied to the saved state. The saved state takes the values each request carried, not the
 * working copy's, so an edit typed while the Save ran stays pending (SC-003). Failed changes are
 * left alone, so they stay pending.
 *
 * @returns the new saved state and working copy
 */
function applyOutcomes({ saved, working, outcomes, ids }: DotSaveOutcomes): {
    saved: DotWorkingEnvironment[];
    working: DotWorkingEnvironment[];
} {
    let nextSaved = structuredClone(saved);
    let nextWorking = structuredClone(working);
    const real = (id: string) => ids.get(id) ?? id;

    for (const { change, failure, sent } of outcomes) {
        if (failure) {
            continue;
        }

        if (change.kind === DotChangeKind.ENVIRONMENT) {
            const values = sent as DotEnvironmentValues;
            if (change.action === DotChangeAction.DELETE) {
                nextSaved = nextSaved.filter((e) => e.id !== change.id);
            } else if (change.action === DotChangeAction.UPDATE) {
                nextSaved = nextSaved.map((e) => (e.id === change.id ? { ...e, ...values } : e));
            } else {
                const id = real(change.id);
                nextSaved = [...nextSaved, { id, ...values, endpoints: [] }];
                nextWorking = nextWorking.map((e) => (e.id === change.id ? { ...e, id } : e));
            }

            continue;
        }

        const environmentId = real(change.environmentId ?? '');
        const inEnvironment = (
            list: DotWorkingEnvironment[],
            update: (env: DotWorkingEnvironment) => DotWorkingEnvironment
        ) => list.map((e) => (e.id === environmentId ? update(e) : e));

        if (change.action === DotChangeAction.DELETE) {
            const drop = (env: DotWorkingEnvironment) => ({
                ...env,
                endpoints: env.endpoints.filter((ep) => ep.id !== change.id)
            });
            nextSaved = inEnvironment(nextSaved, drop);
            nextWorking = inEnvironment(nextWorking, drop);

            continue;
        }

        const values = sent as DotEndpointValues;
        const id = real(change.id);
        const before = nextSaved
            .find((e) => e.id === environmentId)
            ?.endpoints.find((ep) => ep.id === id);
        const settled = stored(
            { id, hasKey: before?.hasKey ?? false, deleted: false, ...values },
            id
        );
        nextSaved = inEnvironment(nextSaved, (env) => ({
            ...env,
            endpoints:
                change.action === DotChangeAction.UPDATE
                    ? env.endpoints.map((ep) => (ep.id === id ? settled : ep))
                    : [...env.endpoints, settled]
        }));
        nextWorking = inEnvironment(nextWorking, (env) => {
            const current = env.endpoints.find((ep) => ep.id === change.id);
            if (!current) {
                // Removed from the dialog while it was being created: now a saved endpoint to
                // delete on the next Save.
                return { ...env, endpoints: [...env.endpoints, { ...settled, deleted: true }] };
            }

            return {
                ...env,
                endpoints: env.endpoints.map((ep) =>
                    ep.id === change.id
                        ? {
                              ...ep,
                              id,
                              hasKey: settled.hasKey,
                              // A token typed again while the Save ran is still pending.
                              token: ep.token === values.token ? null : ep.token
                          }
                        : ep
                )
            };
        });
    }

    return { saved: nextSaved, working: nextWorking };
}

/**
 * After a reload, takes over the server's id for whatever the dialog created whose outcome was
 * unknown but which the server now has: names are unique on the server, so the same name is the
 * same environment or endpoint, and sending it again would be refused as a duplicate.
 *
 * @param saved    what the server has, freshly loaded
 * @param working  the working copy
 * @param unknown  the dialog's ids of creates whose outcome is unknown
 * @returns the working copy and the ids it took over, by the dialog's id
 */
function adoptCreated(
    saved: DotWorkingEnvironment[],
    working: DotWorkingEnvironment[],
    unknown: Set<string>
): { working: DotWorkingEnvironment[]; adopted: Map<string, string> } {
    const adopted = new Map<string, string>();
    const savedEnvByName = new Map(saved.map((env) => [env.name, env]));
    const savedEndpointByName = new Map(
        saved.flatMap((env) => env.endpoints.map((ep) => [ep.name, ep] as const))
    );

    const next = working.map((env) => {
        const serverEnv = unknown.has(env.id) ? savedEnvByName.get(env.name) : undefined;
        if (serverEnv) {
            adopted.set(env.id, serverEnv.id);
        }

        return {
            ...env,
            id: serverEnv?.id ?? env.id,
            endpoints: env.endpoints.map((ep) => {
                const serverEndpoint = unknown.has(ep.id)
                    ? savedEndpointByName.get(ep.name)
                    : undefined;
                if (!serverEndpoint) {
                    return ep;
                }
                adopted.set(ep.id, serverEndpoint.id);

                return stored(ep, serverEndpoint.id);
            })
        };
    });

    return { working: next, adopted };
}

/**
 * State of the Publishing Environments dialog. Provided by the dialog component, so it lives as
 * long as the dialog is open. Every edit changes the working copy only; Save sends the difference
 * from what is saved.
 */
export const DotPublishingEnvironmentsStore = signalStore(
    withState<DotPublishingEnvironmentsState>(initialState),
    withComputed((store) => {
        const pendingChanges = computed(() => netEffect(store.saved(), store.environments()));

        return {
            /** The environment shown in the detail pane. */
            selectedEnvironment: computed(
                () => store.environments().find((env) => env.id === store.selectedId()) ?? null
            ),
            /** What Save will send, in order. */
            pendingChanges,
            /** Whether anything is waiting for Save. */
            hasPendingChanges: computed(() => pendingChanges().length > 0),
            /**
             * Environments deleted in the dialog whose deletion did not save: refused, or its
             * outcome unknown. Deleting takes an environment out of the working copy, so these are
             * listed apart, still pending, to carry the failure the Save reported (FR-027, FR-029).
             */
            failedRemovals: computed(() => {
                const workingIds = new Set(store.environments().map((env) => env.id));
                const failures = store.failures();

                return store.saved().filter((env) => !workingIds.has(env.id) && failures[env.id]);
            }),
            /** How each changed environment or endpoint differs from what is saved. */
            pendingStates: computed<Record<string, DotPendingState>>(() =>
                Object.fromEntries(
                    pendingChanges().map((change) => [change.id, PENDING_STATE[change.action]])
                )
            )
        };
    }),
    withMethods((store) => {
        const service = inject(DotPublishingEnvironmentsService);
        const dotMessageService = inject(DotMessageService);
        const license = inject(DotLicenseService);
        /** Integrity checks being followed, by endpoint id. */
        const polls = new Map<string, Subscription>();
        /** The status requests in flight, one per endpoint; only the selected environment's answers are kept. */
        let statusRequest: Subscription | null = null;
        /** The reload after a Save with unknown outcomes, retried until the server answers. */
        let reload: Subscription | null = null;
        const httpErrorManager = inject(DotHttpErrorManagerService);
        inject(DestroyRef).onDestroy(() => {
            polls.forEach((poll) => poll.unsubscribe());
            statusRequest?.unsubscribe();
            reload?.unsubscribe();
        });
        let nextTempId = 0;

        /** A new id for something created in the dialog. */
        const tempId = () => `${TEMP_ID_PREFIX}${++nextTempId}`;

        /** Applies a change to one environment of the working copy. */
        const updateWorking = (
            id: string,
            change: (env: DotWorkingEnvironment) => DotWorkingEnvironment
        ) =>
            patchState(store, {
                environments: store.environments().map((env) => (env.id === id ? change(env) : env))
            });

        /** Applies a change to one endpoint of the working copy. */
        const updateWorkingEndpoint = (
            environmentId: string,
            id: string,
            change: (endpoint: DotWorkingEndpoint) => DotWorkingEndpoint
        ) =>
            updateWorking(environmentId, (env) => ({
                ...env,
                endpoints: env.endpoints.map((ep) => (ep.id === id ? change(ep) : ep))
            }));

        /** Forgets why a change did not save, once the user edits it: the old reason may no longer hold. */
        const clearFailure = (id: string) => {
            if (!store.failures()[id]) {
                return;
            }

            const failures = { ...store.failures() };
            delete failures[id];
            patchState(store, { failures });
        };

        /**
         * The server call for one change.
         *
         * @param change the change
         * @param ids    server ids of what this Save created so far, by the dialog's id
         * @returns the call, answering the id of what it created or changed and the values it sent
         */
        function send(
            change: DotPendingChange,
            ids: Map<string, string>
        ): Observable<{
            id: string;
            sent?: DotEnvironmentValues | DotEndpointValues;
            warnings?: string[];
        }> {
            const environmentId = change.environmentId
                ? (ids.get(change.environmentId) ?? change.environmentId)
                : '';

            if (change.kind === DotChangeKind.ENVIRONMENT) {
                const env = store.environments().find((e) => e.id === change.id);
                if (change.action === DotChangeAction.DELETE) {
                    return service
                        .deleteEnvironment(change.id)
                        .pipe(map(() => ({ id: change.id })));
                }
                const sent = environmentValues(env as DotWorkingEnvironment);

                return change.action === DotChangeAction.UPDATE
                    ? service
                          .updateEnvironment(change.id, sent)
                          .pipe(map(() => ({ id: change.id, sent })))
                    : service.createEnvironment(sent).pipe(map(({ id }) => ({ id, sent })));
            }

            if (change.action === DotChangeAction.DELETE) {
                return service.deleteEndpoint(change.id).pipe(map(() => ({ id: change.id })));
            }
            const endpoint = store
                .environments()
                .find((e) => e.id === change.environmentId)
                ?.endpoints.find((ep) => ep.id === change.id) as DotWorkingEndpoint;
            const sent = endpointValues(endpoint);

            return (
                change.action === DotChangeAction.UPDATE
                    ? service.updateEndpoint(change.id, environmentId, sent)
                    : service.createEndpoint(environmentId, sent)
            ).pipe(map(({ id, warnings }) => ({ id, sent, warnings })));
        }

        /**
         * Whether an integrity check may run against an endpoint (FR-032): a saved dotCMS receiver
         * with no unsaved change, the first one of a Push to One environment or any of a Push to
         * All one.
         */
        function integrityAllowed(environmentId: string, endpointId: string): boolean {
            const saved = store.saved().find((env) => env.id === environmentId);
            const endpoint = saved?.endpoints.find((ep) => ep.id === endpointId);
            const pending = store.pendingStates();
            if (!saved || !endpoint || pending[endpointId] || pending[environmentId]) {
                return false;
            }
            if (!isDotCMSReceiver(endpoint.protocol)) {
                return false;
            }

            return (
                saved.pushMode === DotPushMode.PUSH_TO_ALL || saved.endpoints[0]?.id === endpointId
            );
        }

        /** The name of a saved endpoint, for banners. */
        function endpointName(environmentId: string, endpointId: string): string {
            return (
                store
                    .saved()
                    .find((env) => env.id === environmentId)
                    ?.endpoints.find((ep) => ep.id === endpointId)?.name ?? endpointId
            );
        }

        /** Records where an endpoint's integrity check stands; `null` forgets it. */
        function setIntegrity(endpointId: string, state: DotIntegrityState['state'] | null): void {
            const integrity = { ...store.integrity() };
            if (state) {
                integrity[endpointId] = { state };
            } else {
                delete integrity[endpointId];
            }
            patchState(store, { integrity });
        }

        /**
         * Follows a running integrity check every 5 seconds until it finishes (FR-033): in sync,
         * conflicts to show in the results dialog, an error, or gone.
         */
        function follow(environmentId: string, endpointId: string): void {
            polls.get(endpointId)?.unsubscribe();
            const name = endpointName(environmentId, endpointId);
            const poll = timer(INTEGRITY_POLL_MS, INTEGRITY_POLL_MS)
                .pipe(
                    concatMap(() => service.integrityStatus(endpointId).pipe(take(1))),
                    takeWhile(({ status }) => status === DotIntegrityProcessStatus.PROCESSING, true)
                )
                .subscribe({
                    next: ({ status, message }) => {
                        if (status === DotIntegrityProcessStatus.PROCESSING) {
                            return;
                        }
                        polls.delete(endpointId);
                        if (status === DotIntegrityProcessStatus.NO_CONFLICTS) {
                            setIntegrity(endpointId, DotIntegrityStateValue.IN_SYNC);
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.IN_SYNC,
                                    environmentId,
                                    endpointName: name
                                }
                            });
                        } else if (status === DotIntegrityProcessStatus.FINISHED) {
                            setIntegrity(endpointId, DotIntegrityStateValue.CONFLICTS);
                            showConflicts(environmentId, endpointId);
                        } else if (status === DotIntegrityProcessStatus.ERROR) {
                            setIntegrity(endpointId, null);
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.CHECK_FAILED,
                                    environmentId,
                                    endpointName: name,
                                    message
                                }
                            });
                        } else {
                            // Gone: the server restarted or the check expired.
                            setIntegrity(endpointId, null);
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.CHECK_FAILED,
                                    environmentId,
                                    endpointName: name,
                                    message
                                }
                            });
                        }
                    },
                    error: (error: unknown) => {
                        polls.delete(endpointId);
                        setIntegrity(endpointId, null);
                        patchState(store, {
                            banner: {
                                kind: DotBannerKind.CHECK_FAILED,
                                environmentId,
                                endpointName: name,
                                message: requestMessage(error)
                            }
                        });
                    }
                });
            polls.set(endpointId, poll);
        }

        /**
         * Loads the conflicts of a finished check into the Integrity results dialog. When they
         * cannot be loaded the results dialog has nothing to open with, so the banner reports it.
         */
        function showConflicts(environmentId: string, endpointId: string): void {
            service
                .integrityResult(endpointId)
                .pipe(take(1))
                .subscribe({
                    next: (results) =>
                        patchState(store, {
                            conflicts: { endpointId, results },
                            conflictMessage: null,
                            banner: null
                        }),
                    error: (error: unknown) => {
                        setIntegrity(endpointId, null);
                        patchState(store, {
                            banner: {
                                kind: DotBannerKind.CHECK_FAILED,
                                environmentId,
                                endpointName: endpointName(environmentId, endpointId),
                                message: requestMessage(error)
                            }
                        });
                    }
                });
        }

        /**
         * Asks for the status of each dotCMS receiver of a saved environment, one request per
         * endpoint, so a slow or unreachable receiver holds back only its own row (FR-035). Answers
         * that arrive after another environment was selected are dropped.
         *
         * @param environmentId the environment, or `null` when none is selected
         */
        function requestStatus(environmentId: string | null): void {
            statusRequest?.unsubscribe();
            statusRequest = null;
            if (!environmentId || environmentId.startsWith(TEMP_ID_PREFIX)) {
                patchState(store, { statusChecking: [] });

                return;
            }
            const endpointIds =
                store
                    .saved()
                    .find((env) => env.id === environmentId)
                    // A push skips a disabled endpoint, so its receiver is not asked either.
                    ?.endpoints.filter((ep) => ep.enabled && isDotCMSReceiver(ep.protocol))
                    .map((ep) => ep.id) ?? [];
            patchState(store, { statusChecking: endpointIds });
            let reported = false;
            statusRequest = merge(
                ...endpointIds.map((endpointId) =>
                    service.getEndpointStatus(environmentId, endpointId).pipe(
                        take(1),
                        map((status): DotEndpointStatus => ({ ...status, endpointId })),
                        // Reported once per environment, and the receiver shown as not available
                        // rather than as "—".
                        catchError((error: HttpErrorResponse) => {
                            if (!reported) {
                                reported = true;
                                httpErrorManager.handle(error);
                            }

                            return of<DotEndpointStatus>({
                                endpointId,
                                status: DotEndpointStatusValue.NOT_AVAILABLE,
                                reason: null,
                                checkedAt: null
                            });
                        })
                    )
                )
            ).subscribe((status) => {
                if (store.selectedId() !== environmentId) {
                    return;
                }
                patchState(store, {
                    statusChecking: store.statusChecking().filter((id) => id !== status.endpointId),
                    statuses: { ...store.statuses(), [status.endpointId]: status }
                });
            });
        }

        /**
         * Finds the integrity checks already running when the dialog opens and follows them: the
         * server keeps them in the login session, so only checks started in this login are found.
         */
        function resumeIntegrityChecks(): void {
            for (const env of store.saved()) {
                for (const endpoint of env.endpoints) {
                    if (!integrityAllowed(env.id, endpoint.id)) {
                        continue;
                    }
                    service
                        .integrityStatus(endpoint.id)
                        .pipe(take(1))
                        .subscribe({
                            next: ({ status }) => {
                                if (status !== DotIntegrityProcessStatus.PROCESSING) {
                                    return;
                                }
                                setIntegrity(endpoint.id, DotIntegrityStateValue.CHECKING);
                                patchState(store, {
                                    banner: {
                                        kind: DotBannerKind.CHECKING,
                                        environmentId: env.id,
                                        endpointName: endpoint.name
                                    }
                                });
                                follow(env.id, endpoint.id);
                            },
                            error: (error: unknown) =>
                                patchState(store, {
                                    banner: {
                                        kind: DotBannerKind.CHECK_FAILED,
                                        environmentId: env.id,
                                        endpointName: endpoint.name,
                                        message: requestMessage(error)
                                    }
                                })
                        });
                }
            }
        }

        /**
         * Applies the outcome of a fix or discard to the Integrity results dialog: a kind that
         * worked leaves it, and with none left the dialog closes.
         */
        function settleConflictType(
            type: DotIntegrityType,
            outcome: Observable<{ success: boolean; message: string }>
        ): void {
            outcome.pipe(take(1)).subscribe({
                next: ({ success, message }) => {
                    const open = store.conflicts();
                    if (!success || !open) {
                        patchState(store, {
                            conflictMessage: { kind: DotConflictMessageKind.ERROR, message }
                        });

                        return;
                    }
                    const results = { ...open.results };
                    delete results[type];
                    const remaining = Object.keys(results).length > 0;
                    if (!remaining) {
                        setIntegrity(open.endpointId, null);
                    }
                    patchState(store, {
                        conflicts: remaining ? { ...open, results } : null,
                        conflictMessage: remaining
                            ? { kind: DotConflictMessageKind.SUCCESS, message }
                            : null
                    });
                },
                error: (error: unknown) =>
                    patchState(store, {
                        conflictMessage: {
                            kind: DotConflictMessageKind.ERROR,
                            message: requestMessage(error)
                        }
                    })
            });
        }

        /**
         * Reloads what the server has after a Save with unknown outcomes, keeping the working copy:
         * a change that did save stops being pending, one that did not stays, and a create the
         * server now has is taken over by name (FR-029).
         *
         * @param unknownCreates the dialog's ids of the creates whose outcome is unknown
         */
        function reloadSaved(unknownCreates: Set<string>): void {
            reload?.unsubscribe();
            // The connection is usually still down right after the Save, so keep asking.
            reload = defer(() => service.getEnvironments())
                .pipe(take(1), retry({ delay: () => timer(RELOAD_RETRY_MS) }))
                .subscribe((listing) => {
                    const saved = toWorkingCopy(listing.environments);
                    const { working, adopted } = adoptCreated(
                        saved,
                        store.environments(),
                        unknownCreates
                    );
                    const failures = { ...store.failures() };
                    adopted.forEach((_, tempId) => delete failures[tempId]);
                    patchState(store, {
                        saved,
                        environments: working,
                        failures,
                        selectedId: adopted.get(store.selectedId() ?? '') ?? store.selectedId()
                    });
                });
        }

        return {
            /**
             * Loads every environment and selects the first one. Below the Professional license
             * level the dialog shows its unlicensed state instead, without asking for the listing
             * (FR-038).
             */
            load(): void {
                patchState(store, {
                    status: DotEnvironmentsDialogStatus.LOADING,
                    errorMessage: null
                });
                license
                    .isProfessional()
                    .pipe(
                        take(1),
                        switchMap((licensed) => {
                            if (!licensed) {
                                patchState(store, {
                                    status: DotEnvironmentsDialogStatus.UNLICENSED
                                });

                                return EMPTY;
                            }

                            license
                                .isPlatform()
                                .pipe(take(1))
                                .subscribe({
                                    next: (platform) => patchState(store, { platform }),
                                    // Without the answer the static types stay hidden (FR-019).
                                    error: (error: HttpErrorResponse) =>
                                        httpErrorManager.handle(error)
                                });

                            return service.getEnvironments().pipe(take(1));
                        }),
                        catchError((error: unknown) => {
                            patchState(store, {
                                status: DotEnvironmentsDialogStatus.ERROR,
                                errorMessage: serverMessage(error)
                            });

                            return EMPTY;
                        })
                    )
                    .subscribe((listing) => {
                        const environments = toWorkingCopy(listing.environments);
                        patchState(store, {
                            status: DotEnvironmentsDialogStatus.LOADED,
                            environments,
                            saved: environments,
                            canRequestToken: listing.canRequestToken,
                            selectedId: listing.environments[0]?.id ?? null
                        });
                        requestStatus(store.selectedId());
                        resumeIntegrityChecks();
                    });
            },

            /**
             * Shows the given environment in the detail pane.
             *
             * @param id the environment id
             */
            select(id: string): void {
                const banner = store.banner();
                const changed = id !== store.selectedId();
                patchState(store, {
                    selectedId: id,
                    // A banner belongs to the environment it was raised for.
                    banner: banner && banner.environmentId !== id ? null : banner
                });
                if (changed) {
                    requestStatus(id);
                }
            },

            /**
             * Adds an environment to the working copy and selects it.
             *
             * @param values name, push mode and who can send
             * @returns the dialog's id for it, until Save creates it
             */
            addEnvironment(values: DotEnvironmentValues): string {
                const id = tempId();
                patchState(store, {
                    environments: [...store.environments(), { id, ...values, endpoints: [] }],
                    selectedId: id
                });
                requestStatus(id);

                return id;
            },

            /**
             * Changes an environment in the working copy, and clears the error its last Save left.
             *
             * @param id     the environment id
             * @param values its new values
             */
            updateEnvironment(id: string, values: DotEnvironmentValues): void {
                updateWorking(id, (env) => ({ ...env, ...values }));
                clearFailure(id);
            },

            /**
             * Takes an environment out of the working copy, with its endpoints, and selects the
             * first remaining one when it was selected.
             *
             * @param id the environment id
             */
            deleteEnvironment(id: string): void {
                const environments = store.environments().filter((env) => env.id !== id);
                const wasSelected = store.selectedId() === id;
                patchState(store, {
                    environments,
                    selectedId: wasSelected ? (environments[0]?.id ?? null) : store.selectedId()
                });
                if (wasSelected) {
                    requestStatus(store.selectedId());
                }
            },

            /**
             * Adds an endpoint to an environment of the working copy.
             *
             * @param environmentId the environment
             * @param values        the endpoint's values
             * @returns the dialog's id for it, until Save creates it
             */
            addEndpoint(environmentId: string, values: DotEndpointValues): string {
                const id = tempId();
                updateWorking(environmentId, (env) => ({
                    ...env,
                    endpoints: [...env.endpoints, { id, ...values, hasKey: false, deleted: false }]
                }));

                return id;
            },

            /**
             * Changes an endpoint in the working copy, and clears the error its last Save left. A
             * `null` token keeps the token it holds: one typed earlier and not saved yet, or else
             * the stored one.
             *
             * @param environmentId the environment
             * @param id            the endpoint id
             * @param values        its new values
             */
            updateEndpoint(environmentId: string, id: string, values: DotEndpointValues): void {
                updateWorkingEndpoint(environmentId, id, (ep) => ({
                    ...ep,
                    ...values,
                    token: values.token ?? ep.token
                }));
                clearFailure(id);
            },

            /**
             * Switches an endpoint on or off in the working copy.
             *
             * @param environmentId the environment
             * @param id            the endpoint id
             * @param enabled       whether it is enabled
             */
            setEndpointEnabled(environmentId: string, id: string, enabled: boolean): void {
                updateWorkingEndpoint(environmentId, id, (ep) => ({ ...ep, enabled }));
            },

            /**
             * Deletes an endpoint in the working copy. A saved endpoint stays listed, marked as
             * pending removal; one created in the dialog simply goes away.
             *
             * @param environmentId the environment
             * @param id            the endpoint id
             */
            deleteEndpoint(environmentId: string, id: string): void {
                if (isTemp(id)) {
                    updateWorking(environmentId, (env) => ({
                        ...env,
                        endpoints: env.endpoints.filter((ep) => ep.id !== id)
                    }));

                    return;
                }

                updateWorkingEndpoint(environmentId, id, (ep) => ({ ...ep, deleted: true }));
            },

            /**
             * What the Status column shows for an endpoint (FR-035). A new endpoint, or one whose
             * type, address, port or key changed, is Unsaved: what the server would check is not
             * what the row shows. An integrity check in progress shows as Checking… too. A disabled
             * endpoint, which a push skips, is Disabled as soon as it is switched off; switched back
             * on, it is Unsaved until saved, since the server still holds it disabled.
             *
             * @param environmentId the environment
             * @param endpointId    the endpoint
             * @returns what to show
             */
            endpointStatus(environmentId: string, endpointId: string): DotEndpointStatusDisplay {
                if (store.integrity()[endpointId]?.state === DotIntegrityStateValue.CHECKING) {
                    return { kind: DotEndpointStatusKind.CHECKING };
                }
                const working = store
                    .environments()
                    .find((env) => env.id === environmentId)
                    ?.endpoints.find((ep) => ep.id === endpointId);
                const saved = store
                    .saved()
                    .find((env) => env.id === environmentId)
                    ?.endpoints.find((ep) => ep.id === endpointId);
                if (working && !working.enabled) {
                    return { kind: DotEndpointStatusKind.DISABLED };
                }
                if (
                    !working ||
                    !saved ||
                    !saved.enabled ||
                    working.protocol !== saved.protocol ||
                    working.address !== saved.address ||
                    working.port !== saved.port ||
                    !!working.token
                ) {
                    return { kind: DotEndpointStatusKind.UNSAVED };
                }
                // A static endpoint has no receiver to ask (FR-035).
                if (!isDotCMSReceiver(working.protocol)) {
                    return { kind: DotEndpointStatusKind.NONE };
                }
                if (store.statusChecking().includes(endpointId)) {
                    return { kind: DotEndpointStatusKind.CHECKING };
                }
                const reported = store.statuses()[endpointId];
                if (reported?.status === DotEndpointStatusValue.SUCCESS) {
                    return { kind: DotEndpointStatusKind.SUCCESS };
                }
                if (reported?.status === DotEndpointStatusValue.FAILED && reported.reason) {
                    return { kind: DotEndpointStatusKind.FAILED, reason: reported.reason };
                }
                if (reported?.status === DotEndpointStatusValue.NOT_AVAILABLE) {
                    return { kind: DotEndpointStatusKind.NOT_AVAILABLE };
                }

                return { kind: DotEndpointStatusKind.NONE };
            },

            /**
             * Whether Check Integrity is offered on an endpoint (FR-030, FR-032).
             *
             * @param environmentId the environment
             * @param endpointId    the endpoint
             * @returns `true` when a check may run against it
             */
            canCheckIntegrity(environmentId: string, endpointId: string): boolean {
                return integrityAllowed(environmentId, endpointId);
            },

            /**
             * Whether Delete Push History is offered on an environment: a saved one with no unsaved
             * change (FR-030).
             *
             * @param environmentId the environment
             * @returns `true` when its push history may be deleted
             */
            canDeletePushHistory(environmentId: string): boolean {
                return (
                    store.saved().some((env) => env.id === environmentId) &&
                    !store.pendingStates()[environmentId]
                );
            },

            /**
             * Starts an integrity check against an endpoint and follows it (FR-033).
             *
             * @param environmentId the environment
             * @param endpointId    the endpoint
             */
            checkIntegrity(environmentId: string, endpointId: string): void {
                const name = endpointName(environmentId, endpointId);
                service
                    .checkIntegrity(endpointId)
                    .pipe(take(1))
                    .subscribe({
                        next: ({ success, message }) => {
                            if (!success) {
                                patchState(store, {
                                    banner: {
                                        kind: DotBannerKind.COULD_NOT_START,
                                        environmentId,
                                        endpointName: name,
                                        message
                                    }
                                });

                                return;
                            }
                            setIntegrity(endpointId, DotIntegrityStateValue.CHECKING);
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.CHECKING,
                                    environmentId,
                                    endpointName: name
                                }
                            });
                            follow(environmentId, endpointId);
                        },
                        error: (error: unknown) =>
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.COULD_NOT_START,
                                    environmentId,
                                    endpointName: name,
                                    message: requestMessage(error)
                                }
                            })
                    });
            },

            /**
             * Deletes an environment's push history at once, so the next push resends everything
             * (FR-031).
             *
             * @param environmentId the environment
             */
            deletePushHistory(environmentId: string): void {
                service
                    .deletePushHistory(environmentId)
                    .pipe(take(1))
                    .subscribe({
                        next: (deleted) =>
                            patchState(store, {
                                banner: {
                                    kind: deleted
                                        ? DotBannerKind.HISTORY_DELETED
                                        : DotBannerKind.HISTORY_NOT_DELETED,
                                    environmentId
                                }
                            }),
                        error: (error: unknown) =>
                            patchState(store, {
                                banner: {
                                    kind: DotBannerKind.HISTORY_NOT_DELETED,
                                    environmentId,
                                    message: requestMessage(error)
                                }
                            })
                    });
            },

            /**
             * Fixes one kind of conflict on this server or the receiving one (FR-034).
             *
             * @param type the kind of conflict
             * @param side where to fix it
             */
            fixConflicts(type: DotIntegrityType, side: DotIntegrityFixSide): void {
                const open = store.conflicts();
                if (open) {
                    settleConflictType(type, service.fixConflicts(open.endpointId, type, side));
                }
            },

            /**
             * Discards one kind of conflict (FR-034).
             *
             * @param type the kind of conflict
             */
            discardConflicts(type: DotIntegrityType): void {
                const open = store.conflicts();
                if (open) {
                    settleConflictType(
                        type,
                        service.discardConflicts(open.endpointId, type).pipe(
                            map(() => ({
                                success: true,
                                message: dotMessageService.get(
                                    'push_publish_integrity_conflicts_discarded'
                                )
                            }))
                        )
                    );
                }
            },

            /** Hides the banner. A running check keeps being followed. */
            dismissBanner(): void {
                patchState(store, { banner: null });
            },

            /** Closes the Integrity results dialog. */
            closeConflicts(): void {
                patchState(store, { conflicts: null, conflictMessage: null });
            },

            /** Throws away every change not saved yet. */
            discard(): void {
                const environments = store.saved();
                patchState(store, {
                    environments,
                    failures: {},
                    selectedId: environments.some((env) => env.id === store.selectedId())
                        ? store.selectedId()
                        : (environments[0]?.id ?? null)
                });
            },

            /**
             * Sends every pending change, one at a time in the order that lets a name freed in the
             * same Save be reused (FR-027). Each change that succeeds becomes part of the saved
             * state; each one that fails stays pending with the reason: the server's message, a
             * failed environment it waits on, or an unknown outcome (FR-027 to FR-029). After an
             * unknown outcome, what is saved is reloaded in place so nothing pending is lost.
             */
            save(): void {
                const changes = store.pendingChanges();
                if (changes.length === 0 || store.saving()) {
                    return;
                }

                const ids = new Map<string, string>();
                const failedCreates = new Set<string>();
                patchState(store, { saving: true, saveResult: null, failures: {} });
                from(changes)
                    .pipe(
                        concatMap((change): Observable<DotChangeOutcome> => {
                            // An endpoint of an environment that could not be created waits on it.
                            if (change.environmentId && failedCreates.has(change.environmentId)) {
                                return of({
                                    change,
                                    failure: {
                                        reason: DotChangeFailureReason.WAITING,
                                        on: change.environmentId
                                    }
                                });
                            }

                            return send(change, ids).pipe(
                                map(({ id, sent, warnings }): DotChangeOutcome => {
                                    ids.set(change.id, id);

                                    return { change, failure: null, sent, warnings };
                                }),
                                catchError((error: unknown) => {
                                    if (change.action === DotChangeAction.CREATE) {
                                        failedCreates.add(change.id);
                                    }

                                    return of<DotChangeOutcome>({
                                        change,
                                        failure: failureOf(error)
                                    });
                                })
                            );
                        }),
                        toArray()
                    )
                    .subscribe((outcomes) => {
                        const failed = outcomes.filter((outcome) => outcome.failure);
                        const { saved, working } = applyOutcomes({
                            saved: store.saved(),
                            working: store.environments(),
                            outcomes,
                            ids
                        });
                        const failures: Record<string, DotChangeFailure> = Object.fromEntries(
                            failed.map(({ change, failure }) => [
                                change.id,
                                failure as DotChangeFailure
                            ])
                        );
                        patchState(store, {
                            saving: false,
                            saveResult: {
                                saved: outcomes.length - failed.length,
                                failed: failed.length,
                                warnings: outcomes.flatMap(({ sent, warnings }) =>
                                    (warnings ?? []).map((message) => ({
                                        endpointName: sent?.name ?? '',
                                        message
                                    }))
                                )
                            },
                            environments: working,
                            saved,
                            failures,
                            selectedId: ids.get(store.selectedId() ?? '') ?? store.selectedId()
                        });
                        if (failed.length < outcomes.length) {
                            // The server dropped the status of what was saved; ask again.
                            requestStatus(store.selectedId());
                        }

                        const unknown = failed.filter(
                            ({ failure }) => failure?.reason === DotChangeFailureReason.UNKNOWN
                        );
                        if (unknown.length > 0) {
                            // Only a create can be recognised by name; an update or a delete
                            // shows up as saved or not through the reloaded state itself.
                            reloadSaved(
                                new Set(
                                    unknown
                                        .filter(
                                            ({ change }) => change.action === DotChangeAction.CREATE
                                        )
                                        .map(({ change }) => change.id)
                                )
                            );
                        }
                    });
            }
        };
    })
);
