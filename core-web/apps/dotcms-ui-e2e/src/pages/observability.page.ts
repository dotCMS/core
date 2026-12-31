import { Locator, Page, Route } from '@playwright/test';
import { Portlet } from '@utils/portlets';

/** The sections of FR-003, in their fixed order. */
export type ObservabilitySection = 'overview' | 'health' | 'metrics' | 'logging' | 'logs' | 'audit';

const OBSERVABILITY_API = '**/api/v1/observability/**';
const HEALTH_API = '**/api/v1/observability/health';
const CONFIG_API = '**/api/v1/configuration/config*';
const FEATURE_FLAG = 'FEATURE_FLAG_OBSERVABILITY_PORTLET';
const AUDIT_API = '**/api/v1/observability/audit';
const LOGGING_API = '**/api/v1/observability/logging/**';

/** A request the logging mock received, for specs that assert what was sent. */
export interface LoggingRequest {
    method: string;
    path: string;
    body: unknown;
}

/**
 * What the logging mock answers. `active` changes as the mock is written to: a POST adds the
 * change it answers with, a DELETE takes the change off.
 */
export interface LoggingMockState {
    profiles: unknown[];
    active: Record<string, unknown>[];
    /** The loggers the search answers from; a level change updates the logger it names. */
    loggers: Record<string, unknown>[];
    /** The record of changes, newest first; every write adds its entry. */
    history: Record<string, unknown>[];
    requests: LoggingRequest[];
}
const METRICS_API = '**/api/v1/observability/metrics';

/**
 * Page object for the Observability (Beta) portlet. Responses can be mocked so a spec controls
 * the state a section is in (healthy, degraded, loading, empty, error) without a broken node.
 */
export class ObservabilityPage {
    constructor(private readonly page: Page) {}

    /** Opens the portlet, on a given section or on its default, with optional query parameters. */
    async goto(section?: ObservabilitySection, query = ''): Promise<void> {
        await this.page.goto(
            (section ? `${Portlet.ObservabilityBeta}/${section}` : Portlet.ObservabilityBeta) +
                query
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

    get notice(): Locator {
        return this.page.getByTestId('logging-banner');
    }

    get noticeTurnOff(): Locator {
        return this.page.getByTestId('logging-banner-turn-off');
    }

    get overviewTurnOnProfile(): Locator {
        return this.page.getByTestId('overview-turn-on-profile');
    }

    get profileDialog(): Locator {
        return this.page.getByRole('dialog');
    }

    get profileDialogSubmit(): Locator {
        return this.page.getByTestId('profile-dialog-submit');
    }

    profileOption(id: string): Locator {
        return this.page.getByTestId(`profile-dialog-option-${id}`);
    }

    profileListTurnOn(id: string): Locator {
        return this.page.getByTestId(`profile-list-item-${id}`).getByTestId('profile-list-turn-on');
    }

    get loggerSearch(): Locator {
        return this.page.getByTestId('logger-table-search');
    }

    loggerRow(name: string): Locator {
        return this.page.getByTestId(`logger-table-row-${name}`);
    }

    loggerSetLevel(name: string): Locator {
        return this.loggerRow(name).getByTestId('logger-table-set-level');
    }

    get levelDialogSubmit(): Locator {
        return this.page.getByTestId('level-dialog-submit');
    }

    levelOption(level: string): Locator {
        return this.page.getByTestId(`level-dialog-level-${level}`);
    }

    get levelNotice(): Locator {
        return this.page.getByTestId('level-notice');
    }

    get levelNoticeUndo(): Locator {
        return this.page.getByTestId('level-notice-undo');
    }

    get changeHistory(): Locator {
        return this.page.getByTestId('change-history');
    }

    historyEntry(id: number): Locator {
        return this.page.getByTestId(`change-history-entry-${id}`);
    }

    get confirmDialog(): Locator {
        return this.page.getByTestId('observability-confirm-dialog');
    }

    /** The id of the signed-in user, for changes that must be the user's own or someone else's. */
    async currentUserId(): Promise<string> {
        const response = await this.page.request.get('/api/v1/users/current/');

        return (await response.json()).userId;
    }

    /**
     * Answers every `/api/v1/observability/logging/*` call from one in-memory state: profiles,
     * active changes, the logger search, the record of changes, POST (turn on a profile or set a
     * level), PATCH (extend), DELETE (turn off or Undo) and GET of one change. A path listed in
     * `failing` answers 500 instead.
     *
     * @returns The state, so a spec can read the requests made and change what is active.
     */
    async mockLogging(
        initial: {
            profiles?: unknown[];
            active?: Record<string, unknown>[];
            loggers?: Record<string, unknown>[];
            history?: Record<string, unknown>[];
            failing?: string[];
        } = {}
    ): Promise<LoggingMockState> {
        const state: LoggingMockState = {
            profiles: initial.profiles ?? [],
            active: initial.active ?? [],
            loggers: initial.loggers ?? [],
            history: initial.history ?? [],
            requests: []
        };
        let entryId = 1000;
        const record = (change: Record<string, unknown>, action: string) => {
            state.history = [
                {
                    id: ++entryId,
                    changeId: change['changeId'],
                    action,
                    type: change['type'],
                    profileId: change['profileId'],
                    names: change['names'],
                    level: change['level'],
                    origin: 'PORTLET',
                    by: change['createdBy'],
                    at: new Date().toISOString(),
                    endsAt: change['endsAt'],
                    previousEndsAt: null
                },
                ...state.history
            ];
        };
        const userId = await this.currentUserId();

        await this.page.route(LOGGING_API, async (route) => {
            const request = route.request();
            const path = new URL(request.url()).pathname.replace(
                '/api/v1/observability/logging',
                ''
            );
            const method = request.method();
            state.requests.push({ method, path, body: request.postDataJSON() ?? null });
            const changeId = decodeURIComponent(path.split('/')[2] ?? '');
            const existing = state.active.find((change) => change['changeId'] === changeId);
            const params = new URL(request.url()).searchParams;

            if (initial.failing?.includes(path)) {
                return route.fulfill({
                    status: 500,
                    json: { entity: null, errors: [], messages: [] }
                });
            }
            if (method === 'GET' && path === '/loggers') {
                const filter = (params.get('filter') ?? '').toLowerCase();
                const matches = state.loggers.filter((logger) =>
                    String(logger['name']).toLowerCase().includes(filter)
                );

                return route.fulfill({ json: paged(matches, params) });
            }
            if (method === 'GET' && path === '/history') {
                return route.fulfill({ json: paged(state.history, params) });
            }
            if (
                method === 'POST' &&
                path === '/changes' &&
                request.postDataJSON().type === 'LEVEL'
            ) {
                const form = request.postDataJSON();
                const now = Date.now();
                const change = {
                    changeId: `c-level-${state.requests.length}`,
                    type: 'LEVEL',
                    profileId: null,
                    names: [form.name],
                    level: form.level,
                    state: 'ACTIVE',
                    origin: 'PORTLET',
                    createdBy: { userId, name: 'Admin User' },
                    createdAt: new Date(now).toISOString(),
                    endsAt: form.durationMinutes
                        ? new Date(now + form.durationMinutes * 60_000).toISOString()
                        : null,
                    latestAllowedEndsAt: form.durationMinutes
                        ? new Date(now + 240 * 60_000).toISOString()
                        : null,
                    endedBy: null,
                    endedAt: null
                };
                state.active = [...state.active, change];
                state.loggers = state.loggers.map((logger) =>
                    logger['name'] === form.name
                        ? { ...logger, level: form.level, ownLevel: form.level, source: 'PERSON' }
                        : logger
                );
                record(change, 'LEVEL_SET');

                return route.fulfill({
                    status: 201,
                    json: { entity: { ...change, confirmation: confirmationOf(change.changeId) } }
                });
            }

            if (method === 'GET' && path === '/profiles') {
                return route.fulfill({ json: { entity: state.profiles } });
            }
            if (method === 'GET' && path === '/changes/active') {
                return route.fulfill({ json: { entity: state.active } });
            }
            if (method === 'POST' && path === '/changes') {
                const form = request.postDataJSON();
                const now = Date.now();
                const change = {
                    changeId: `c-${form.profileId}`,
                    type: 'PROFILE',
                    profileId: form.profileId,
                    names: ['com.dotcms.auth'],
                    level: 'DEBUG',
                    state: 'ACTIVE',
                    origin: 'PORTLET',
                    createdBy: { userId, name: 'Admin User' },
                    createdAt: new Date(now).toISOString(),
                    endsAt: new Date(now + form.durationMinutes * 60_000).toISOString(),
                    latestAllowedEndsAt: new Date(now + 240 * 60_000).toISOString(),
                    endedBy: null,
                    endedAt: null
                };
                state.active = [...state.active, change];
                record(change, 'TURNED_ON');

                return route.fulfill({
                    status: 201,
                    json: { entity: { ...change, confirmation: confirmationOf(change.changeId) } }
                });
            }
            if (existing && method === 'DELETE') {
                state.active = state.active.filter((change) => change !== existing);
                record(existing, existing['type'] === 'LEVEL' ? 'LEVEL_REVERTED' : 'TURNED_OFF');

                return route.fulfill({
                    json: {
                        entity: {
                            ...existing,
                            state: 'TURNED_OFF',
                            confirmation: confirmationOf(changeId)
                        }
                    }
                });
            }
            if (existing && method === 'GET') {
                return route.fulfill({
                    json: { entity: { ...existing, confirmation: confirmationOf(changeId) } }
                });
            }

            return route.fulfill({ status: 404, json: { entity: null, errors: [] } });
        });

        return state;
    }

    /** Answers `GET /logging/profiles` with an error status; active changes answer empty. */
    async mockProfilesFailure(status: number): Promise<void> {
        await this.page.route(LOGGING_API, (route) =>
            route.request().url().endsWith('/profiles')
                ? route.fulfill({ status, json: { entity: null, errors: [], messages: [] } })
                : route.fulfill({ json: { entity: [] } })
        );
    }

    /** Holds `GET /logging/profiles` unanswered so the loading state stays on screen. */
    async holdProfiles(): Promise<() => void> {
        const held: Route[] = [];
        await this.page.route(LOGGING_API, (route) => {
            if (route.request().url().endsWith('/profiles')) {
                held.push(route);
            } else {
                route.fulfill({ json: { entity: [] } });
            }
        });

        return () => held.forEach((route) => route.abort().catch(() => undefined));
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

    get logRows(): Locator {
        return this.page.getByTestId('log-entry-row');
    }

    get logDetail(): Locator {
        return this.page.getByTestId('log-entry-detail');
    }

    get logMatched(): Locator {
        return this.page.getByTestId('log-viewer-matched');
    }

    get logDownload(): Locator {
        return this.page.getByTestId('log-viewer-download');
    }

    /** The button of one level in the Log viewer's minimum-level choice ("Any", "WARN", ...). */
    logLevel(label: string): Locator {
        return this.page.getByTestId('log-filter-level').getByRole('button', { name: label });
    }

    /**
     * Answers `GET /api/v1/observability/logs` (not the download) with what `answer` builds from
     * the request's address, so a spec can answer each filter differently.
     */
    async mockLogs(answer: (url: URL) => unknown): Promise<void> {
        await this.page.route(
            (url) => url.pathname.endsWith('/api/v1/observability/logs'),
            (route) => route.fulfill({ json: { entity: answer(new URL(route.request().url())) } })
        );
    }

    /** Answers `GET /api/v1/observability/nodes` with these running nodes. */
    async mockNodes(nodes: { serverId: string; name: string; self: boolean }[]): Promise<void> {
        await this.page.route(
            (url) => url.pathname.endsWith('/api/v1/observability/nodes'),
            (route) =>
                route.fulfill({
                    json: { entity: { generatedAt: new Date().toISOString(), nodes } }
                })
        );
    }

    /**
     * Answers `GET /api/v1/observability/nodes/{serverId}/{health|metrics}`: with the entity
     * `answer` returns, or with its status and no entity when it returns a number.
     */
    async mockNodeQuery(answer: (serverId: string, area: string) => unknown): Promise<void> {
        await this.page.route(
            /\/api\/v1\/observability\/nodes\/[^/]+\/(health|metrics)$/,
            (route) => {
                const [, serverId, area] =
                    new URL(route.request().url()).pathname.match(/\/nodes\/([^/]+)\/([a-z]+)$/) ??
                    [];
                const entity = answer(decodeURIComponent(serverId), area);

                return typeof entity === 'number'
                    ? route.fulfill({
                          status: entity,
                          json: { entity: null, errors: [], messages: [] }
                      })
                    : route.fulfill({ json: { entity } });
            }
        );
    }

    /** Answers `GET /api/v1/observability/logs/cluster`, the all-nodes view, from the request's address. */
    async mockClusterLogs(answer: (url: URL) => unknown): Promise<void> {
        await this.page.route(
            (url) => url.pathname.endsWith('/api/v1/observability/logs/cluster'),
            (route) => route.fulfill({ json: { entity: answer(new URL(route.request().url())) } })
        );
    }

    /** Answers `GET /api/v1/observability/logs` with an error status. */
    async mockLogsFailure(status: number): Promise<void> {
        await this.page.route(
            (url) => url.pathname.endsWith('/api/v1/observability/logs'),
            (route) => route.fulfill({ status, json: { entity: null, errors: [], messages: [] } })
        );
    }

    /** Holds `GET /api/v1/observability/logs` unanswered so the loading state stays on screen. */
    async holdLogs(): Promise<() => void> {
        const held: Route[] = [];
        await this.page.route(
            (url) => url.pathname.endsWith('/api/v1/observability/logs'),
            (route) => {
                held.push(route);
            }
        );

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

/** One running node that confirmed at once. */
function confirmationOf(changeId: string) {
    return {
        changeId,
        version: 1,
        requested: 1,
        confirmed: 1,
        complete: true,
        waitedMillis: 5,
        nodes: [
            {
                serverId: 'a1b2c3d4',
                name: 'dotcms-node-1',
                self: true,
                state: 'CONFIRMED',
                confirmedAt: new Date().toISOString(),
                message: null
            }
        ]
    };
}

/** An answer with one page of items and the standard pagination, from `page` and `per_page`. */
function paged(items: unknown[], params: URLSearchParams) {
    const page = Number(params.get('page') ?? '1');
    const perPage = Number(params.get('per_page') ?? '50');

    return {
        entity: items.slice((page - 1) * perPage, page * perPage),
        errors: [],
        messages: [],
        pagination: { currentPage: page, perPage, totalEntries: items.length }
    };
}
