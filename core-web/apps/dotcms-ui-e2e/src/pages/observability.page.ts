import { Locator, Page, Route } from '@playwright/test';
import { Portlet } from '@utils/portlets';

/** The sections of FR-003, in their fixed order. */
export type ObservabilitySection = 'overview' | 'health' | 'metrics' | 'logging' | 'logs' | 'audit';

const OBSERVABILITY_API = '**/api/v1/observability/**';
const HEALTH_API = '**/api/v1/observability/health';
const CONFIG_API = '**/api/v1/configuration/config*';
const FEATURE_FLAG = 'FEATURE_FLAG_OBSERVABILITY_PORTLET';
const AUDIT_API = '**/api/v1/observability/audit';
const METRICS_API = '**/api/v1/observability/metrics';

/**
 * Page object for the Observability (Beta) portlet. Responses can be mocked so a spec controls
 * the state a section is in (healthy, degraded, loading, empty, error) without a broken node.
 */
export class ObservabilityPage {
    constructor(private readonly page: Page) {}

    /** Opens the portlet, on a given section or on its default. */
    async goto(section?: ObservabilitySection): Promise<void> {
        await this.page.goto(
            section ? `${Portlet.ObservabilityBeta}/${section}` : Portlet.ObservabilityBeta
        );
    }

    tab(section: ObservabilitySection): Locator {
        return this.page.getByTestId(`observability-tab-${section}`);
    }

    get featureDisabled(): Locator {
        return this.page.getByTestId('observability-feature-disabled');
    }

    get accessDenied(): Locator {
        return this.page.getByTestId('observability-access-denied');
    }

    get overviewHealth(): Locator {
        return this.page.getByTestId('overview-health');
    }

    get overviewHealthStatus(): Locator {
        return this.page.getByTestId('overview-health-status');
    }

    get overviewHealthSummary(): Locator {
        return this.page.getByTestId('overview-health-summary');
    }

    get healthRows(): Locator {
        return this.page.getByTestId('health-check-row');
    }

    /**
     * Makes the configuration endpoint report the Observability feature flag as off. The server
     * the specs run against has it on, so this is how a spec reaches the turned-off notice. Any
     * other key in the same request is passed through unchanged.
     */
    async mockFeatureOff(): Promise<void> {
        await this.page.route(CONFIG_API, async (route) => {
            const keys = new URL(route.request().url()).searchParams.get('keys') ?? '';
            if (!keys.split(',').includes(FEATURE_FLAG)) {
                return route.continue();
            }
            const response = await route.fetch();
            const body = await response.json();
            await route.fulfill({
                response,
                json: { ...body, entity: { ...body.entity, [FEATURE_FLAG]: 'false' } }
            });
        });
    }

    get metricsFigures(): Locator {
        return this.page.getByTestId('metrics-figure');
    }

    get overviewMetrics(): Locator {
        return this.page.getByTestId('overview-metrics');
    }

    /** Answers `GET /api/v1/observability/health` with the given entity. */
    async mockHealth(entity: unknown): Promise<void> {
        await this.page.route(HEALTH_API, (route) => route.fulfill({ json: { entity } }));
    }

    /** Answers `GET /api/v1/observability/health` with an error status. */
    async mockHealthFailure(status: number): Promise<void> {
        await this.page.route(HEALTH_API, (route) =>
            route.fulfill({ status, json: { entity: null, errors: [], messages: [] } })
        );
    }

    /** Holds `GET /api/v1/observability/health` unanswered so the loading state stays on screen. */
    async holdHealth(): Promise<() => void> {
        const held: Route[] = [];
        await this.page.route(HEALTH_API, (route) => {
            held.push(route);
        });

        return () => held.forEach((route) => route.abort().catch(() => undefined));
    }

    get overviewAudit(): Locator {
        return this.page.getByTestId('overview-audit');
    }

    get overviewAuditSummary(): Locator {
        return this.page.getByTestId('overview-audit-summary');
    }

    get auditNotInThisVersion(): Locator {
        return this.page.getByTestId('audit-not-in-this-version');
    }

    get auditRefresh(): Locator {
        return this.page.getByTestId('audit-refresh-button');
    }

    /** Answers `GET /api/v1/observability/audit` with the given entity. */
    async mockAudit(entity: unknown): Promise<void> {
        await this.page.route(AUDIT_API, (route) => route.fulfill({ json: { entity } }));
    }

    /** Answers `GET /api/v1/observability/audit` with an error status. */
    async mockAuditFailure(status: number): Promise<void> {
        await this.page.route(AUDIT_API, (route) =>
            route.fulfill({ status, json: { entity: null, errors: [], messages: [] } })
        );
    }

    /** Answers `GET /api/v1/observability/metrics` with the given entity. */
    async mockMetrics(entity: unknown): Promise<void> {
        await this.page.route(METRICS_API, (route) => route.fulfill({ json: { entity } }));
    }

    /** Answers `GET /api/v1/observability/metrics` with an error status. */
    async mockMetricsFailure(status: number): Promise<void> {
        await this.page.route(METRICS_API, (route) =>
            route.fulfill({ status, json: { entity: null, errors: [], messages: [] } })
        );
    }

    /** Holds `GET /api/v1/observability/audit` unanswered so the loading state stays on screen. */
    async holdAudit(): Promise<() => void> {
        const held: Route[] = [];
        await this.page.route(AUDIT_API, (route) => {
            held.push(route);
        });

        return () => held.forEach((route) => route.abort().catch(() => undefined));
    }

    /** Holds `GET /api/v1/observability/metrics` unanswered so the loading state stays on screen. */
    async holdMetrics(): Promise<() => void> {
        const held: Route[] = [];
        await this.page.route(METRICS_API, (route) => {
            held.push(route);
        });

        return () => held.forEach((route) => route.abort().catch(() => undefined));
    }

    /**
     * Records every request the browser makes to the observability API from now on.
     *
     * @returns The list, filled as requests happen.
     */
    recordObservabilityRequests(): string[] {
        const urls: string[] = [];
        this.page.on('request', (request) => {
            if (request.url().includes('/api/v1/observability')) {
                urls.push(request.url());
            }
        });

        return urls;
    }

    /** The route glob for every observability endpoint, for specs that block them all. */
    static readonly API = OBSERVABILITY_API;
}
