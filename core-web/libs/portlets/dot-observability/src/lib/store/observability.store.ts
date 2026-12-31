import { signalStore } from '@ngrx/signals';

import { withAudit } from './features/with-audit';
import { withHealth } from './features/with-health';
import { withLogging } from './features/with-logging';
import { withMetrics } from './features/with-metrics';
import { withNodes } from './features/with-nodes';
import { withObservabilityAccess } from './features/with-observability-access';
import { withRefresh } from './features/with-refresh';

/**
 * The portlet's store, provided by the shell so it lives as long as the portlet and survives
 * section switches. Each slice owns its prefix: access, the running nodes and the chosen one,
 * health, metrics, logging, audit, and the refresh that drives them.
 */
export const ObservabilityStore = signalStore(
    withObservabilityAccess(),
    withNodes(),
    withHealth(),
    withMetrics(),
    withLogging(),
    withAudit(),
    withRefresh()
);
