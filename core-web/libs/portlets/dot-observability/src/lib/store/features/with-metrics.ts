import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { exhaustMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { ObservabilityMetrics } from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

export interface MetricsState {
    metrics: ObservabilityMetrics | null;
    /** LOADING until the first answer, then LOADED; ERROR only when there is nothing to show. */
    metricsStatus: ComponentStatus;
    /** True when the last load failed and the figures on screen are from before. */
    metricsStale: boolean;
    /** When the figures on screen arrived, in epoch milliseconds. */
    metricsLastGoodAt: number | null;
}

const initialState: MetricsState = {
    metrics: null,
    metricsStatus: ComponentStatus.LOADING,
    metricsStale: false,
    metricsLastGoodAt: null
};

/**
 * The metrics area: the node's latest figures. Switched-off collection is an answer like any
 * other, not an error. A failed load keeps what is on screen and marks it stale; only a 401
 * goes to the shared error handler.
 */
export function withMetrics() {
    return signalStoreFeature(
        withState<MetricsState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            return {
                /** Reads the node's figures. A call while a read is in flight is ignored. */
                loadMetrics: rxMethod<void>(
                    pipe(
                        exhaustMap(() =>
                            service.getMetrics().pipe(
                                tapResponse({
                                    next: (metrics) =>
                                        patchState(store, {
                                            metrics,
                                            metricsStatus: ComponentStatus.LOADED,
                                            metricsStale: false,
                                            metricsLastGoodAt: Date.now()
                                        }),
                                    error: (error: HttpErrorResponse) => {
                                        if (error.status === 401) {
                                            httpErrorManager.handle(error);
                                        }
                                        patchState(
                                            store,
                                            store.metrics()
                                                ? { metricsStale: true }
                                                : { metricsStatus: ComponentStatus.ERROR }
                                        );
                                    }
                                })
                            )
                        )
                    )
                )
            };
        })
    );
}
