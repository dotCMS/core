import {
    patchState,
    signalStoreFeature,
    type,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';

import { DestroyRef, DOCUMENT, effect, inject, NgZone, Signal, untracked } from '@angular/core';

import { ObservabilitySectionId } from '../../models/observability.models';

/** How often the areas on screen are read again while the tab is visible. */
export const OBSERVABILITY_REFRESH_MS = 30_000;

/** The sections that show health, and so need the health area loaded. */
const HEALTH_SECTIONS: readonly ObservabilitySectionId[] = ['overview', 'health'];

/** The sections that show figures, and so need the metrics area loaded. */
const METRICS_SECTIONS: readonly ObservabilitySectionId[] = ['overview', 'metrics'];

/**
 * Keeps the areas the active section shows up to date: one read when access is granted, one
 * every 30 seconds while the tab is visible, one when the tab becomes visible again, and one
 * on Refresh. A refresh only reads; it never re-runs the checks.
 */
export function withRefresh() {
    return signalStoreFeature(
        {
            props: type<{ canLoad: Signal<boolean> }>(),
            methods: type<{ loadHealth: () => void; loadMetrics: () => void }>()
        },
        withState<{ activeSection: ObservabilitySectionId }>({ activeSection: 'overview' }),
        withMethods((store) => ({
            setActiveSection(activeSection: ObservabilitySectionId): void {
                patchState(store, { activeSection });
            },
            /** Reads the areas the active section shows, once. Does nothing before access is granted. */
            refresh(): void {
                if (!store.canLoad()) {
                    return;
                }

                const section = store.activeSection();
                if (HEALTH_SECTIONS.includes(section)) {
                    store.loadHealth();
                }
                if (METRICS_SECTIONS.includes(section)) {
                    store.loadMetrics();
                }
            }
        })),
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
