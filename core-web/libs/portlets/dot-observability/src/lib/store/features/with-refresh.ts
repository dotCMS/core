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

/**
 * Keeps the areas the active section shows up to date: one read when access is granted, one
 * every 30 seconds while the tab is visible, one when the tab becomes visible again, and one
 * on Refresh. A refresh only reads; it never re-runs the checks. Profiles that failed to load are read
 * again on the next refresh.
 */
export function withRefresh() {
    return signalStoreFeature(
        {
            props: type<{ canLoad: Signal<boolean> }>(),
            state: type<{ loggingProfilesStatus: ComponentStatus }>(),
            methods: type<{
                loadHealth: () => void;
                loadActiveChanges: () => void;
                loadProfiles: () => void;
            }>()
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

                // The notice above the sections shows the active changes on every section.
                store.loadActiveChanges();
                // The profiles do not change while the server runs, so they are read again only after a failure.
                if (store.loggingProfilesStatus() === ComponentStatus.ERROR) {
                    store.loadProfiles();
                }
                if (HEALTH_SECTIONS.includes(store.activeSection())) {
                    store.loadHealth();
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
