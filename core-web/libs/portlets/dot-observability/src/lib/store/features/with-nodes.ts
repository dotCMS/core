import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { pipe } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { exhaustMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';

import {
    ObservabilityNodeOption,
    ObservabilityNodeProblem
} from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

export interface NodesState {
    /** The running nodes, this one first; empty until the first answer. */
    nodes: ObservabilityNodeOption[];
    /** The node whose health and metrics are shown; null for this node. */
    selectedNode: string | null;
}

const initialState: NodesState = { nodes: [], selectedNode: null };

/** The readable name of a node, its server id when it is not in the list. */
export function nodeName(nodes: ObservabilityNodeOption[], serverId: string | null): string {
    return nodes.find((node) => node.serverId === serverId)?.name ?? serverId ?? '';
}

/**
 * Why a read of the chosen node failed, or null when the failure is not about the node. A node
 * that left the running list (404) is shown as not answering, never as missing.
 */
export function nodeProblem(
    selectedNode: string | null,
    error: HttpErrorResponse
): ObservabilityNodeProblem | null {
    if (selectedNode === null) {
        return null;
    }
    if (error.status === 504 || error.status === 404) {
        return 'NOT_ANSWERING';
    }

    return error.status === 502 ? 'FAILED' : null;
}

/**
 * The nodes area: the running nodes the Health and Metrics sections can show, and which one is
 * chosen. Reading the list asks no node anything. A failed read keeps the list it had; only a
 * 401 goes to the shared error handler.
 */
export function withNodes() {
    return signalStoreFeature(
        withState<NodesState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            return {
                /** Reads the running nodes. A call while a read is in flight is ignored. */
                loadNodes: rxMethod<void>(
                    pipe(
                        exhaustMap(() =>
                            service.getNodes().pipe(
                                tapResponse({
                                    next: (nodes) => patchState(store, { nodes }),
                                    error: (error: HttpErrorResponse) => {
                                        if (error.status === 401) {
                                            httpErrorManager.handle(error);
                                        }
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
