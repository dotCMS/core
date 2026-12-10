import { vi } from 'vitest';

import { signal } from '@angular/core';

import { ComponentStatus } from '@dotcms/dotcms-models';

import type { ObservabilityHealth } from '../models/observability.models';

/**
 * A stand-in for `ObservabilityStore` in section specs: writable signals for the state the
 * sections read, and spies for the actions they call. Tests set the signals to the state
 * they are about.
 */
export function createObservabilityStoreMock() {
    return {
        health: signal<ObservabilityHealth | null>(null),
        healthStatus: signal<string>(ComponentStatus.LOADING),
        healthStale: signal(false),
        healthLastGoodAt: signal<number | null>(null),
        healthRerunning: signal(false),
        healthRerunIncomplete: signal(false),
        healthRerunFailed: signal(false),
        activeSection: signal('overview'),
        refresh: vi.fn(),
        loadHealth: vi.fn(),
        rerunHealth: vi.fn()
    };
}

export type ObservabilityStoreMock = ReturnType<typeof createObservabilityStoreMock>;

/** Puts the mock in the loaded state with the given answer. */
export function setLoadedHealth(store: ObservabilityStoreMock, health: ObservabilityHealth): void {
    store.health.set(health);
    store.healthStatus.set(ComponentStatus.LOADED);
    store.healthStale.set(false);
}
