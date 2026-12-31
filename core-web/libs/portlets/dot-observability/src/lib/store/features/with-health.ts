import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, type, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { exhaustMap, filter, finalize, switchMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { nodeProblem } from './with-nodes';

import { ObservabilityHealth, ObservabilityNodeProblem } from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

export interface HealthState {
    health: ObservabilityHealth | null;
    /** LOADING until the first answer, then LOADED; ERROR only when there is nothing to show. */
    healthStatus: ComponentStatus;
    /** True when the last load failed and the data on screen is from before. */
    healthStale: boolean;
    /** When the data on screen arrived, in epoch milliseconds. */
    healthLastGoodAt: number | null;
    healthRerunning: boolean;
    /**
     * True when the last re-run answered before every check had finished. Kept apart from the
     * health answer, which only a re-run carries, so later reads do not clear it; the next re-run
     * does.
     */
    healthRerunIncomplete: boolean;
    /**
     * True when the last re-run request failed, for example because it did not reach the server.
     * Kept until the next re-run starts.
     */
    healthRerunFailed: boolean;
    /** Message key for the live region once a re-run has finished, or null. */
    healthAnnouncement: string | null;
    /** Why the chosen node's health could not be read, or null. */
    healthNodeProblem: ObservabilityNodeProblem | null;
}

const initialState: HealthState = {
    health: null,
    healthStatus: ComponentStatus.LOADING,
    healthStale: false,
    healthLastGoodAt: null,
    healthRerunning: false,
    healthRerunIncomplete: false,
    healthRerunFailed: false,
    healthAnnouncement: null,
    healthNodeProblem: null
};

/**
 * The health area: the chosen node's checks and overall status, this node's by default. A failed
 * load keeps what is on screen and marks it stale instead of clearing it; a chosen node that did
 * not answer is marked as such. Only a 401 goes to the shared error handler, which sends an
 * expired session to sign in; other failures show as stale data or the error state.
 */
export function withHealth() {
    return signalStoreFeature(
        { state: type<{ selectedNode: string | null }>() },
        withState<HealthState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            const received = (health: ObservabilityHealth): Partial<HealthState> => ({
                health,
                healthStatus: ComponentStatus.LOADED,
                healthStale: false,
                healthLastGoodAt: Date.now(),
                healthNodeProblem: null
            });

            // The node the read in flight is for; undefined when none is in flight.
            let inFlightFor: string | null | undefined;

            // Moves on when a re-run answers or the health is cleared, so a read that was in
            // flight across either can tell that its own is older. A failed re-run leaves it
            // alone, so the read still lands.
            let rerunGeneration = 0;

            const reportUnauthorized = (error: HttpErrorResponse): void => {
                if (error.status === 401) {
                    httpErrorManager.handle(error);
                }
            };

            return {
                /**
                 * Reads the chosen node's health. A call while a read of the same node is in
                 * flight is ignored and choosing another node cancels the read of the old one;
                 * an answer or failure of a read that a re-run overtook is dropped, and an answer
                 * that arrives while a re-run is running does not replace results on screen.
                 */
                loadHealth: rxMethod<void>(
                    pipe(
                        filter(() => inFlightFor !== store.selectedNode()),
                        switchMap(() => {
                            const generation = rerunGeneration;
                            const node = store.selectedNode();
                            inFlightFor = node;

                            return service.getHealth(node).pipe(
                                tapResponse({
                                    next: (health) => {
                                        // During a re-run the server holds a mix of new and old
                                        // results; keep what is on screen, as the progress
                                        // message says, until the re-run answers.
                                        const rerunHidesIt =
                                            store.selectedNode() === null &&
                                            store.healthRerunning() &&
                                            store.health() !== null;
                                        if (generation === rerunGeneration && !rerunHidesIt) {
                                            patchState(store, received(health));
                                        }
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        reportUnauthorized(error);
                                        if (generation !== rerunGeneration) {
                                            return;
                                        }

                                        patchState(store, {
                                            healthNodeProblem: nodeProblem(node, error),
                                            ...(store.health()
                                                ? { healthStale: true }
                                                : { healthStatus: ComponentStatus.ERROR })
                                        });
                                    }
                                }),
                                finalize(() => {
                                    if (inFlightFor === node) {
                                        inFlightFor = undefined;
                                    }
                                })
                            );
                        })
                    )
                ),
                /**
                 * Forgets the health on screen, as when another node is chosen, and drops the
                 * answer of a read still in flight, which is for the node chosen before. A re-run
                 * in flight is this node's and goes on, so its progress is kept.
                 */
                clearHealth(): void {
                    rerunGeneration++;
                    inFlightFor = undefined;
                    patchState(store, {
                        ...initialState,
                        healthRerunning: store.healthRerunning()
                    });
                },
                /**
                 * Runs every check once. The results on screen stay until the new ones arrive; a
                 * call while a re-run is in flight is ignored. Whether the re-run finished every
                 * check is kept until the next re-run starts.
                 */
                rerunHealth: rxMethod<void>(
                    pipe(
                        exhaustMap(() => {
                            patchState(store, {
                                healthRerunning: true,
                                healthRerunIncomplete: false,
                                healthRerunFailed: false,
                                healthAnnouncement: null
                            });

                            return service.rerunHealth().pipe(
                                tapResponse({
                                    next: (health) => {
                                        // The re-run is this node's; another node chosen since
                                        // keeps its own results on screen, and its read in
                                        // flight still lands.
                                        if (store.selectedNode() !== null) {
                                            return;
                                        }
                                        rerunGeneration++;
                                        const incomplete = health.rerun?.completed === false;
                                        patchState(store, {
                                            ...received(health),
                                            healthRerunIncomplete: incomplete,
                                            healthAnnouncement: incomplete
                                                ? 'observability.health.rerun.incomplete'
                                                : 'observability.health.rerun.done'
                                        });
                                    },
                                    // A re-run is a chosen action, so any failure is reported: on
                                    // screen here, because the shared handler shows nothing for
                                    // some failures, such as a request that never reached the server.
                                    error: (error: HttpErrorResponse) => {
                                        if (store.selectedNode() === null) {
                                            patchState(store, {
                                                healthRerunFailed: true,
                                                healthAnnouncement:
                                                    'observability.health.rerun.error'
                                            });
                                        }
                                        httpErrorManager.handle(error);
                                    },
                                    finalize: () => patchState(store, { healthRerunning: false })
                                })
                            );
                        })
                    )
                )
            };
        })
    );
}
