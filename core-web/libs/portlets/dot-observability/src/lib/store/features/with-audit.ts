import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { exhaustMap, timeout } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { ObservabilityAuditStream } from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

export interface AuditState {
    audit: ObservabilityAuditStream | null;
    /** LOADING until the first answer, then LOADED; ERROR only when there is nothing to show. */
    auditStatus: ComponentStatus;
    /** True when the last load failed and the counts on screen are from before. */
    auditStale: boolean;
    /** When the counts on screen arrived, in epoch milliseconds. */
    auditLastGoodAt: number | null;
}

/** A read that has not answered by then ends as a failure, so the next refresh can read again. */
const AUDIT_READ_TIMEOUT_MS = 10_000;

const initialState: AuditState = {
    audit: null,
    auditStatus: ComponentStatus.LOADING,
    auditStale: false,
    auditLastGoodAt: null
};

/**
 * The audit area: the audit stream's counts, or why there are none. A failed load keeps what is
 * on screen and marks it stale. Only a 401 goes to the shared error handler, which sends an
 * expired session to sign in; other failures show as stale data or the error state.
 */
export function withAudit() {
    return signalStoreFeature(
        withState<AuditState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            return {
                /**
                 * Reads the audit stream's counts. A call while a read is in flight is ignored; a
                 * read that takes longer than 10 seconds fails like any other.
                 */
                loadAudit: rxMethod<void>(
                    pipe(
                        exhaustMap(() =>
                            service.getAudit().pipe(
                                timeout(AUDIT_READ_TIMEOUT_MS),
                                tapResponse({
                                    next: (audit) =>
                                        patchState(store, {
                                            audit,
                                            auditStatus: ComponentStatus.LOADED,
                                            auditStale: false,
                                            auditLastGoodAt: Date.now()
                                        }),
                                    error: (error: unknown) => {
                                        if (
                                            error instanceof HttpErrorResponse &&
                                            error.status === 401
                                        ) {
                                            httpErrorManager.handle(error);
                                        }

                                        patchState(
                                            store,
                                            store.audit()
                                                ? { auditStale: true }
                                                : { auditStatus: ComponentStatus.ERROR }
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
