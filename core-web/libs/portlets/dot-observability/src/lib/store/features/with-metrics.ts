import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, type, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { filter, finalize, switchMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { nodeProblem } from './with-nodes';

import { ObservabilityMetrics, ObservabilityNodeProblem } from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

export interface MetricsState {
    metrics: ObservabilityMetrics | null;
    /** LOADING until the first answer, then LOADED; ERROR only when there is nothing to show. */
    metricsStatus: ComponentStatus;
    /** True when the last load failed and the figures on screen are from before. */
    metricsStale: boolean;
    /** When the figures on screen arrived, in epoch milliseconds. */
    metricsLastGoodAt: number | null;
    /** Why the chosen node's figures could not be read, or null. */
    metricsNodeProblem: ObservabilityNodeProblem | null;
}

const initialState: MetricsState = {
    metrics: null,
    metricsStatus: ComponentStatus.LOADING,
    metricsStale: false,
    metricsLastGoodAt: null,
    metricsNodeProblem: null
};

/**
 * The metrics area: the chosen node's latest figures, this node's by default. Switched-off
 * collection is an answer like any other, not an error. A failed load keeps what is on screen
 * and marks it stale; a chosen node that did not answer is marked as such. Only a 401 goes to
 * the shared error handler.
 */
export function withMetrics() {
    return signalStoreFeature(
        { state: type<{ selectedNode: string | null }>() },
        withState<MetricsState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            // The node the read in flight is for; undefined when none is in flight.
            let inFlightFor: string | null | undefined;

            return {
                /**
                 * Reads the chosen node's figures. A call while a read of the same node is in
                 * flight is ignored; choosing another node cancels the read of the old one.
                 */
                loadMetrics: rxMethod<void>(
                    pipe(
                        filter(() => inFlightFor !== store.selectedNode()),
                        switchMap(() => {
                            const node = store.selectedNode();
                            inFlightFor = node;

                            return service.getMetrics(node).pipe(
                                tapResponse({
                                    next: (metrics) =>
                                        patchState(store, {
                                            metrics,
                                            metricsStatus: ComponentStatus.LOADED,
                                            metricsStale: false,
                                            metricsLastGoodAt: Date.now(),
                                            metricsNodeProblem: null
                                        }),
                                    error: (error: HttpErrorResponse) => {
                                        if (error.status === 401) {
                                            httpErrorManager.handle(error);
                                        }
                                        patchState(store, {
                                            metricsNodeProblem: nodeProblem(node, error),
                                            ...(store.metrics()
                                                ? { metricsStale: true }
                                                : { metricsStatus: ComponentStatus.ERROR })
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
                /** Forgets the figures on screen, as when another node is chosen. */
                clearMetrics(): void {
                    patchState(store, initialState);
                }
            };
        })
    );
}
