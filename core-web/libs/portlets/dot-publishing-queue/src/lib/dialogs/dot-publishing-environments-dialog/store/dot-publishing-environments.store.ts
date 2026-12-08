import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { EMPTY, Observable, from, of } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, inject } from '@angular/core';

import { catchError, concatMap, map, switchMap, take, toArray } from 'rxjs/operators';

import { DotLicenseService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotPublishingEnvironment } from '@dotcms/dotcms-models';

import {
    DotChangeFailure,
    DotEndpointValues,
    DotEnvironmentValues,
    DotPendingChange,
    DotPendingState,
    DotSaveResult,
    DotWorkingEndpoint,
    DotWorkingEnvironment,
    TEMP_ID_PREFIX
} from '../dot-publishing-environments.models';

/** Where the dialog is: loading the listing, showing it, failed, or below the license level. */
export type DotPublishingEnvironmentsStatus = 'loading' | 'ready' | 'error' | 'unlicensed';

export interface DotPublishingEnvironmentsState {
    status: DotPublishingEnvironmentsStatus;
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
}

const initialState: DotPublishingEnvironmentsState = {
    status: 'loading',
    errorMessage: null,
    environments: [],
    saved: [],
    saving: false,
    saveResult: null,
    failures: {},
    selectedId: null,
    canRequestToken: false,
    platform: false
};

/** Order Save sends changes in, so a name freed in the same Save can be reused (FR-027). */
const SEND_ORDER: ReadonlyArray<Pick<DotPendingChange, 'kind' | 'action'>> = [
    { kind: 'endpoint', action: 'delete' },
    { kind: 'environment', action: 'delete' },
    { kind: 'environment', action: 'update' },
    { kind: 'endpoint', action: 'update' },
    { kind: 'environment', action: 'create' },
    { kind: 'endpoint', action: 'create' }
];

/** How a change Save sent turned out: saved, or why not. */
interface DotChangeOutcome {
    change: DotPendingChange;
    failure: DotChangeFailure | null;
}

/**
 * The message to show for a failed request: the server's own message when it sent one.
 *
 * @param error what the request failed with
 * @returns the message
 */
function serverMessage(error: unknown): string {
    if (error instanceof HttpErrorResponse) {
        const body = error.error as { message?: string; errors?: { message?: string }[] } | null;

        return body?.message ?? body?.errors?.[0]?.message ?? error.message;
    }

    return error instanceof Error ? error.message : String(error);
}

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
        .forEach((env) => changes.push({ kind: 'environment', action: 'delete', id: env.id }));

    for (const env of working) {
        const savedEnv = savedById.get(env.id);
        if (!savedEnv) {
            changes.push({ kind: 'environment', action: 'create', id: env.id });
        } else if (environmentChanged(env, savedEnv)) {
            changes.push({ kind: 'environment', action: 'update', id: env.id });
        }

        const savedEndpoints = new Map((savedEnv?.endpoints ?? []).map((ep) => [ep.id, ep]));
        for (const endpoint of env.endpoints) {
            const savedEndpoint = savedEndpoints.get(endpoint.id);
            const base = { kind: 'endpoint' as const, id: endpoint.id, environmentId: env.id };
            if (!savedEndpoint) {
                if (!endpoint.deleted) {
                    changes.push({ ...base, action: 'create' });
                }
            } else if (endpoint.deleted) {
                changes.push({ ...base, action: 'delete' });
            } else if (endpointChanged(endpoint, savedEndpoint)) {
                changes.push({ ...base, action: 'update' });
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
        return { reason: 'unknown' };
    }

    return { reason: 'error', message: serverMessage(error) };
}

/** An endpoint as it is once saved: the typed token is stored, so it is no longer pending. */
const stored = (endpoint: DotWorkingEndpoint, id: string): DotWorkingEndpoint => ({
    ...endpoint,
    id,
    hasKey: endpoint.hasKey || !!endpoint.token || !!endpoint.properties,
    token: null,
    deleted: false
});

/**
 * Folds the changes Save managed to send into the saved state and the working copy (FR-027): what
 * was created takes the server's id in both, what was deleted leaves both, what was updated is
 * copied to the saved state. Failed changes are left alone, so they stay pending.
 *
 * @param saved    what the server had before the Save
 * @param working  the working copy
 * @param outcomes how each change went
 * @param ids      the server id of each environment and endpoint the Save created
 * @returns the new saved state and working copy
 */
function applyOutcomes(
    saved: DotWorkingEnvironment[],
    working: DotWorkingEnvironment[],
    outcomes: DotChangeOutcome[],
    ids: Map<string, string>
): { saved: DotWorkingEnvironment[]; working: DotWorkingEnvironment[] } {
    let nextSaved = structuredClone(saved);
    let nextWorking = structuredClone(working);
    const real = (id: string) => ids.get(id) ?? id;

    for (const { change, failure } of outcomes) {
        if (failure) {
            continue;
        }

        if (change.kind === 'environment') {
            const env = nextWorking.find((e) => e.id === change.id);
            if (change.action === 'delete') {
                nextSaved = nextSaved.filter((e) => e.id !== change.id);
            } else if (change.action === 'update' && env) {
                nextSaved = nextSaved.map((e) =>
                    e.id === change.id
                        ? {
                              ...e,
                              name: env.name,
                              pushMode: env.pushMode,
                              whoCanSend: env.whoCanSend
                          }
                        : e
                );
            } else if (env) {
                const id = real(change.id);
                nextSaved = [...nextSaved, { ...env, id, endpoints: [] }];
                nextWorking = nextWorking.map((e) => (e.id === change.id ? { ...e, id } : e));
            }

            continue;
        }

        const environmentId = real(change.environmentId ?? '');
        const workingEnv = nextWorking.find((e) => e.id === environmentId);
        const endpoint = workingEnv?.endpoints.find((ep) => ep.id === change.id);
        const inEnvironment = (
            list: DotWorkingEnvironment[],
            update: (env: DotWorkingEnvironment) => DotWorkingEnvironment
        ) => list.map((e) => (e.id === environmentId ? update(e) : e));

        if (change.action === 'delete') {
            const drop = (env: DotWorkingEnvironment) => ({
                ...env,
                endpoints: env.endpoints.filter((ep) => ep.id !== change.id)
            });
            nextSaved = inEnvironment(nextSaved, drop);
            nextWorking = inEnvironment(nextWorking, drop);
        } else if (endpoint) {
            const id = real(change.id);
            const settledEndpoint = stored(endpoint, id);
            nextSaved = inEnvironment(nextSaved, (env) => ({
                ...env,
                endpoints:
                    change.action === 'update'
                        ? env.endpoints.map((ep) => (ep.id === id ? settledEndpoint : ep))
                        : [...env.endpoints, settledEndpoint]
            }));
            nextWorking = inEnvironment(nextWorking, (env) => ({
                ...env,
                endpoints: env.endpoints.map((ep) => (ep.id === change.id ? settledEndpoint : ep))
            }));
        }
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
            /** How each changed environment or endpoint differs from what is saved. */
            pendingStates: computed<Record<string, DotPendingState>>(() =>
                Object.fromEntries(
                    pendingChanges().map((change) => [
                        change.id,
                        change.action === 'create'
                            ? 'created'
                            : change.action === 'update'
                              ? 'updated'
                              : 'deleted'
                    ])
                )
            )
        };
    }),
    withMethods((store) => {
        const service = inject(DotPublishingEnvironmentsService);
        const license = inject(DotLicenseService);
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

        /**
         * The server call for one change.
         *
         * @param change the change
         * @param ids    server ids of what this Save created so far, by the dialog's id
         * @returns the call, answering the id of what it created or changed
         */
        function send(change: DotPendingChange, ids: Map<string, string>): Observable<string> {
            const environmentId = change.environmentId
                ? (ids.get(change.environmentId) ?? change.environmentId)
                : '';

            if (change.kind === 'environment') {
                const env = store.environments().find((e) => e.id === change.id);
                switch (change.action) {
                    case 'delete':
                        return service.deleteEnvironment(change.id).pipe(map(() => change.id));
                    case 'update':
                        return service
                            .updateEnvironment(
                                change.id,
                                environmentValues(env as DotWorkingEnvironment)
                            )
                            .pipe(map(() => change.id));
                    default:
                        return service
                            .createEnvironment(environmentValues(env as DotWorkingEnvironment))
                            .pipe(map(({ id }) => id));
                }
            }

            const endpoint = store
                .environments()
                .find((e) => e.id === change.environmentId)
                ?.endpoints.find((ep) => ep.id === change.id) as DotWorkingEndpoint;
            switch (change.action) {
                case 'delete':
                    return service.deleteEndpoint(change.id).pipe(map(() => change.id));
                case 'update':
                    return service
                        .updateEndpoint(change.id, environmentId, endpointValues(endpoint))
                        .pipe(map(() => change.id));
                default:
                    return service
                        .createEndpoint(environmentId, endpointValues(endpoint))
                        .pipe(map(({ id }) => id));
            }
        }

        /**
         * Reloads what the server has after a Save with unknown outcomes, keeping the working copy:
         * a change that did save stops being pending, one that did not stays, and a create the
         * server now has is taken over by name (FR-029).
         *
         * @param unknownCreates the dialog's ids of the creates whose outcome is unknown
         */
        function reloadSaved(unknownCreates: Set<string>): void {
            service
                .getEnvironments()
                .pipe(
                    take(1),
                    catchError(() => EMPTY)
                )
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
                patchState(store, { status: 'loading', errorMessage: null });
                license
                    .isProfessional()
                    .pipe(
                        take(1),
                        switchMap((licensed) => {
                            if (!licensed) {
                                patchState(store, { status: 'unlicensed' });

                                return EMPTY;
                            }

                            license
                                .isPlatform()
                                .pipe(take(1))
                                .subscribe((platform) => patchState(store, { platform }));

                            return service.getEnvironments().pipe(take(1));
                        }),
                        catchError((error: unknown) => {
                            patchState(store, {
                                status: 'error',
                                errorMessage: serverMessage(error)
                            });

                            return EMPTY;
                        })
                    )
                    .subscribe((listing) => {
                        const environments = toWorkingCopy(listing.environments);
                        patchState(store, {
                            status: 'ready',
                            environments,
                            saved: environments,
                            canRequestToken: listing.canRequestToken,
                            selectedId: listing.environments[0]?.id ?? null
                        });
                    });
            },

            /**
             * Shows the given environment in the detail pane.
             *
             * @param id the environment id
             */
            select(id: string): void {
                patchState(store, { selectedId: id });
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

                return id;
            },

            /**
             * Changes an environment in the working copy.
             *
             * @param id     the environment id
             * @param values its new values
             */
            updateEnvironment(id: string, values: DotEnvironmentValues): void {
                updateWorking(id, (env) => ({ ...env, ...values }));
            },

            /**
             * Takes an environment out of the working copy, with its endpoints, and selects the
             * first remaining one when it was selected.
             *
             * @param id the environment id
             */
            deleteEnvironment(id: string): void {
                const environments = store.environments().filter((env) => env.id !== id);
                patchState(store, {
                    environments,
                    selectedId:
                        store.selectedId() === id
                            ? (environments[0]?.id ?? null)
                            : store.selectedId()
                });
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
             * Changes an endpoint in the working copy. A `null` token keeps the stored one.
             *
             * @param environmentId the environment
             * @param id            the endpoint id
             * @param values        its new values
             */
            updateEndpoint(environmentId: string, id: string, values: DotEndpointValues): void {
                updateWorkingEndpoint(environmentId, id, (ep) => ({ ...ep, ...values }));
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
                                    failure: { reason: 'waiting', on: change.environmentId }
                                });
                            }

                            return send(change, ids).pipe(
                                map((id): DotChangeOutcome => {
                                    ids.set(change.id, id);

                                    return { change, failure: null };
                                }),
                                catchError((error: unknown) => {
                                    if (change.action === 'create') {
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
                        const { saved, working } = applyOutcomes(
                            store.saved(),
                            store.environments(),
                            outcomes,
                            ids
                        );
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
                                failed: failed.length
                            },
                            environments: working,
                            saved,
                            failures,
                            selectedId: ids.get(store.selectedId() ?? '') ?? store.selectedId()
                        });

                        const unknown = failed.filter(
                            ({ failure }) => failure?.reason === 'unknown'
                        );
                        if (unknown.length > 0) {
                            // Only a create can be recognised by name; an update or a delete
                            // shows up as saved or not through the reloaded state itself.
                            reloadSaved(
                                new Set(
                                    unknown
                                        .filter(({ change }) => change.action === 'create')
                                        .map(({ change }) => change.id)
                                )
                            );
                        }
                    });
            }
        };
    })
);
