import {
    patchState,
    signalStoreFeature,
    type,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';

import { DestroyRef, DOCUMENT, effect, inject, NgZone, Signal, untracked } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import { ObservabilitySectionId } from '../../models/observability.models';

/** How often the areas on screen are read again while the tab is visible. */
export const OBSERVABILITY_REFRESH_MS = 30_000;

/** The sections that show health, and so need the health area loaded. */
const HEALTH_SECTIONS: readonly ObservabilitySectionId[] = ['overview', 'health'];

/** The sections that show figures, and so need the metrics area loaded. */
const METRICS_SECTIONS: readonly ObservabilitySectionId[] = ['overview', 'metrics'];

/** The sections with the node picker, and so need the running nodes loaded. */
const NODE_SECTIONS: readonly ObservabilitySectionId[] = ['health', 'metrics'];

/** The sections that show the audit stream's counts, and so need the audit area loaded. */
const AUDIT_SECTIONS: readonly ObservabilitySectionId[] = ['overview', 'audit'];

/**
 * Keeps the areas the active section shows up to date: one read when access is granted, one
 * when the user switches section, one every 30 seconds while the tab is visible, one when the
 * tab becomes visible again, and one on Refresh. A refresh only reads; it never re-runs the
 * health checks. Profiles that failed to load are read again on the next refresh.
 */
export function withRefresh() {
    return signalStoreFeature(
        {
            props: type<{ canLoad: Signal<boolean> }>(),
            state: type<{ loggingProfilesStatus: ComponentStatus; selectedNode: string | null }>(),
            methods: type<{
                loadNodes: () => void;
                loadHealth: () => void;
                clearHealth: () => void;
                loadMetrics: () => void;
                clearMetrics: () => void;
                loadAudit: () => void;
                loadActiveChanges: () => void;
                loadProfiles: () => void;
            }>()
        },
        withState<{ activeSection: ObservabilitySectionId }>({ activeSection: 'overview' }),
        withMethods((store) => {
            /** Reads the areas the active section shows, once. Does nothing before access is granted. */
            const refresh = (): void => {
                if (!store.canLoad()) {
                    return;
                }

                // The notice above the sections shows the active changes on every section.
                store.loadActiveChanges();
                // The profiles do not change while the server runs, so they are read again only after a failure.
                if (store.loggingProfilesStatus() === ComponentStatus.ERROR) {
                    store.loadProfiles();
                }
                if (NODE_SECTIONS.includes(store.activeSection())) {
                    store.loadNodes();
                }

                if (HEALTH_SECTIONS.includes(store.activeSection())) {
                    store.loadHealth();
                }

                if (METRICS_SECTIONS.includes(store.activeSection())) {
                    store.loadMetrics();
                }

                if (AUDIT_SECTIONS.includes(store.activeSection())) {
                    store.loadAudit();
                }
            };

            return {
                /**
                 * Records the section on screen and, when it changed, reads what it shows, so data
                 * from the last visit is not left on screen until the next timed refresh. The
                 * Overview has no node picker, so going there chooses this node again.
                 */
                setActiveSection(activeSection: ObservabilitySectionId): void {
                    if (activeSection === store.activeSection()) {
                        return;
                    }

                    patchState(store, { activeSection });
                    if (activeSection === 'overview' && store.selectedNode() !== null) {
                        patchState(store, { selectedNode: null });
                        store.clearHealth();
                        store.clearMetrics();
                    }
                    refresh();
                },
                /**
                 * Chooses whose health and metrics to show, null for this node. What another
                 * node showed is cleared at once, so it is never shown under the new choice, and
                 * the active section reads the chosen node.
                 */
                selectNode(selectedNode: string | null): void {
                    if (selectedNode === store.selectedNode()) {
                        return;
                    }

                    patchState(store, { selectedNode });
                    store.clearHealth();
                    store.clearMetrics();
                    refresh();
                },
                refresh
            };
        }),
        withHooks({
            onInit(store) {
                const document = inject(DOCUMENT);

                effect(() => {
                    if (store.canLoad()) {
                        untracked(() => store.refresh());
                    }
                });

                // Outside the zone, so a timer that never ends does not keep the app from
                // becoming stable; the store's signals still schedule change detection.
                const timer = inject(NgZone).runOutsideAngular(() =>
                    setInterval(() => {
                        if (!document.hidden) {
                            store.refresh();
                        }
                    }, OBSERVABILITY_REFRESH_MS)
                );

                const onVisibilityChange = () => {
                    if (!document.hidden) {
                        store.refresh();
                    }
                };
                document.addEventListener('visibilitychange', onVisibilityChange);

                inject(DestroyRef).onDestroy(() => {
                    clearInterval(timer);
                    document.removeEventListener('visibilitychange', onVisibilityChange);
                });
            }
        })
    );
}
