import { signalStore } from '@ngrx/signals';

import { withHealth } from './features/with-health';
import { withLogging } from './features/with-logging';
import { withObservabilityAccess } from './features/with-observability-access';
import { withRefresh } from './features/with-refresh';

/**
 * The portlet's store, provided by the shell so it lives as long as the portlet and survives
 * section switches. Each slice owns its prefix: access, health, logging, and the refresh that drives them.
 */
export const ObservabilityStore = signalStore(
    withObservabilityAccess(),
    withHealth(),
    withLogging(),
    withRefresh()
);
