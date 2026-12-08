import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { EMPTY, Observable, from, of } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, inject } from '@angular/core';

import { catchError, concatMap, map, switchMap, take, toArray } from 'rxjs/operators';

import { DotLicenseService, DotPublishingEnvironmentsService } from '@dotcms/data-access';
import { DotPublishingEnvironment } from '@dotcms/dotcms-models';

import {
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

/** How a change Save sent turned out. */
interface DotChangeOutcome {
    change: DotPendingChange;
    ok: boolean;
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
 * The working copy after a successful Save: real ids instead of the dialog's, typed tokens dropped
 * (they are stored now), deleted endpoints gone.
 *
 * @param working the working copy
 * @param ids     the server id of each environment and endpoint the Save created
 * @returns the new saved state
 */
function settle(
    working: DotWorkingEnvironment[],
    ids: Map<string, string>
): DotWorkingEnvironment[] {
    return working.map((env) => ({
        ...env,
        id: ids.get(env.id) ?? env.id,
        endpoints: env.endpoints
            .filter((ep) => !ep.deleted)
            .map((ep) => ({
                ...ep,
                id: ids.get(ep.id) ?? ep.id,
                hasKey: ep.hasKey || !!ep.token,
                token: null
            }))
    }));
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
                    selectedId: environments.some((env) => env.id === store.selectedId())
                        ? store.selectedId()
                        : (environments[0]?.id ?? null)
                });
            },

            /**
             * Sends every pending change, one at a time in the order that lets a name freed in the
             * same Save be reused (FR-027). When every change succeeds the working copy becomes
             * the saved state.
             */
            save(): void {
                const changes = store.pendingChanges();
                if (changes.length === 0 || store.saving()) {
                    return;
                }

                const ids = new Map<string, string>();
                patchState(store, { saving: true, saveResult: null });
                from(changes)
                    .pipe(
                        concatMap((change) =>
                            send(change, ids).pipe(
                                map((id): DotChangeOutcome => {
                                    ids.set(change.id, id);

                                    return { change, ok: true };
                                }),
                                catchError(() => of<DotChangeOutcome>({ change, ok: false }))
                            )
                        ),
                        toArray()
                    )
                    .subscribe((outcomes) => {
                        const failed = outcomes.filter((outcome) => !outcome.ok).length;
                        const result = { saved: outcomes.length - failed, failed };
                        if (failed > 0) {
                            patchState(store, { saving: false, saveResult: result });

                            return;
                        }

                        const settled = settle(store.environments(), ids);
                        patchState(store, {
                            saving: false,
                            saveResult: result,
                            environments: settled,
                            saved: settled,
                            selectedId: ids.get(store.selectedId() ?? '') ?? store.selectedId()
                        });
                    });
            }
        };
    })
);
