import { Route } from '@angular/router';

import { DotObservabilityShellComponent } from './dot-observability-shell/dot-observability-shell.component';
import { DotObservabilityAuditComponent } from './sections/audit/audit.component';
import { DotObservabilityHealthComponent } from './sections/health/health.component';
import { DotObservabilityLogViewerComponent } from './sections/log-viewer/log-viewer.component';
import { DotObservabilityLoggingComponent } from './sections/logging/logging.component';
import { DotObservabilityMetricsComponent } from './sections/metrics/metrics.component';
import { DotObservabilityOverviewComponent } from './sections/overview/overview.component';

/** The shell at the portlet root, with one child route per section in the fixed order. */
export const dotObservabilityRoutes: Route[] = [
    {
        path: '',
        component: DotObservabilityShellComponent,
        children: [
            { path: '', redirectTo: 'overview', pathMatch: 'full' },
            { path: 'overview', component: DotObservabilityOverviewComponent },
            { path: 'health', component: DotObservabilityHealthComponent },
            { path: 'metrics', component: DotObservabilityMetricsComponent },
            { path: 'logging', component: DotObservabilityLoggingComponent },
            { path: 'logs', component: DotObservabilityLogViewerComponent },
            { path: 'audit', component: DotObservabilityAuditComponent }
        ]
    }
];
