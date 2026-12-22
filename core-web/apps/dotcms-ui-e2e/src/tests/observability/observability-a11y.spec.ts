import AxeBuilder from '@axe-core/playwright';
import { ObservabilityPage } from '@pages';
import { expect, Page, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import {
    attentionResponse,
    emptyAuditResponse,
    notInThisVersionResponse,
    switchedOffResponse
} from './helpers/audit-responses';
import { degradedResponse, emptyResponse } from './helpers/health-responses';
import {
    emptyMetricsResponse,
    metricsResponse,
    switchedOffMetricsResponse
} from './helpers/metrics-responses';

/**
 * axe with the WCAG 2.1 A and AA rules on every section in each of its states, with mocked
 * responses (SC-006). Each later phase adds its section here.
 */
const WCAG_21_AA = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'];

/**
 * Colour contrast is left out: the colours come from the shared theme and the configured brand
 * colour, not from this portlet, and some of the defaults fall below 4.5:1. See #38954.
 */
const RULES_OUTSIDE_THE_PORTLET = ['color-contrast'];

/** Scans only the portlet, so findings in the surrounding admin shell do not fail this spec. */
async function expectNoViolations(page: Page): Promise<void> {
    const results = await new AxeBuilder({ page })
        .include('dot-observability-shell')
        .withTags(WCAG_21_AA)
        .disableRules(RULES_OUTSIDE_THE_PORTLET)
        .analyze();

    expect(results.violations).toEqual([]);
}

test.describe('Observability accessibility', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('shell has no WCAG 2.1 AA violations', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockHealth(degradedResponse());
        await observability.goto();
        await expect(observability.tab('overview')).toBeVisible();

        await expectNoViolations(page);
    });

    test('access message has no WCAG 2.1 AA violations', async ({ page }) => {
        // The gate reads the current user; answering "not an administrator" shows the message
        // without creating a user.
        await page.route('**/api/v1/users/current/', (route) =>
            route.fulfill({
                json: { admin: false, userId: 'someone', email: 'someone@dotcms.test' }
            })
        );
        const observability = new ObservabilityPage(page);
        await observability.goto();
        await expect(observability.accessDenied).toBeVisible();

        await expectNoViolations(page);
    });

    for (const section of ['overview', 'health'] as const) {
        test.describe(`${section} section`, () => {
            test('loading state has no WCAG 2.1 AA violations', async ({ page }) => {
                const observability = new ObservabilityPage(page);
                const release = await observability.holdHealth();
                await observability.goto(section);
                await expect(
                    page.getByTestId(
                        section === 'overview' ? 'overview-health-loading' : 'health-loading'
                    )
                ).toBeVisible();

                await expectNoViolations(page);
                release();
            });

            test('loaded state has no WCAG 2.1 AA violations', async ({ page }) => {
                const observability = new ObservabilityPage(page);
                await observability.mockHealth(degradedResponse());
                await observability.goto(section);
                await expect(
                    section === 'overview'
                        ? observability.overviewHealthSummary
                        : observability.healthRows.first()
                ).toBeVisible();

                await expectNoViolations(page);
            });

            test('empty state has no WCAG 2.1 AA violations', async ({ page }) => {
                const observability = new ObservabilityPage(page);
                await observability.mockHealth(emptyResponse());
                await observability.goto(section);
                await expect(
                    page.getByTestId(
                        section === 'overview' ? 'overview-health-empty' : 'health-empty'
                    )
                ).toBeVisible();

                await expectNoViolations(page);
            });

            test('error state has no WCAG 2.1 AA violations', async ({ page }) => {
                const observability = new ObservabilityPage(page);
                await observability.mockHealthFailure(500);
                await observability.goto(section);
                await expect(
                    page.getByTestId(
                        section === 'overview' ? 'overview-health-error' : 'health-error'
                    )
                ).toBeVisible();

                await expectNoViolations(page);
            });
        });
    }

    test.describe('audit section', () => {
        test('loading state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            const release = await observability.holdAudit();
            await observability.goto('audit');
            await expect(page.getByTestId('audit-loading')).toBeVisible();

            await expectNoViolations(page);
            release();
        });

        const loadedStates = [
            {
                name: 'not available in this version',
                entity: notInThisVersionResponse,
                testId: 'audit-not-in-this-version'
            },
            { name: 'counts with attention', entity: attentionResponse, testId: 'audit-attention' },
            { name: 'switched off', entity: switchedOffResponse, testId: 'audit-switched-off' },
            { name: 'empty', entity: emptyAuditResponse, testId: 'audit-empty' }
        ];

        for (const state of loadedStates) {
            test(`${state.name} state has no WCAG 2.1 AA violations`, async ({ page }) => {
                const observability = new ObservabilityPage(page);
                await observability.mockAudit(state.entity());
                await observability.goto('audit');
                await expect(page.getByTestId(state.testId)).toBeVisible();

                await expectNoViolations(page);
            });
        }

        test('error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockAuditFailure(500);
            await observability.goto('audit');
            await expect(page.getByTestId('audit-error')).toBeVisible();

            await expectNoViolations(page);
        });
    });

    test.describe('metrics section', () => {
        test('loading state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            const release = await observability.holdMetrics();
            await observability.goto('metrics');
            await expect(page.getByTestId('metrics-loading')).toBeVisible();

            await expectNoViolations(page);
            release();
        });

        test('loaded state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockMetrics(metricsResponse());
            await observability.goto('metrics');
            await expect(observability.metricsFigures.first()).toBeVisible();

            await expectNoViolations(page);
        });

        test('empty state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockMetrics(emptyMetricsResponse());
            await observability.goto('metrics');
            await expect(page.getByTestId('metrics-empty')).toBeVisible();

            await expectNoViolations(page);
        });

        test('error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockMetricsFailure(500);
            await observability.goto('metrics');
            await expect(page.getByTestId('metrics-error')).toBeVisible();

            await expectNoViolations(page);
        });

        test('switched-off state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockMetrics(switchedOffMetricsResponse());
            await observability.goto('metrics');
            await expect(page.getByTestId('metrics-switched-off')).toBeVisible();

            await expectNoViolations(page);
        });
    });

    test('overview audit card with attention has no WCAG 2.1 AA violations', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockHealth(degradedResponse());
        await observability.mockAudit(attentionResponse());
        await observability.goto('overview');
        await expect(page.getByTestId('overview-audit-attention')).toBeVisible();

        await expectNoViolations(page);
    });

    test('overview key figures have no WCAG 2.1 AA violations', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockHealth(degradedResponse());
        await observability.mockMetrics(metricsResponse());
        await observability.goto('overview');
        await expect(page.getByTestId('overview-metric').first()).toBeVisible();

        await expectNoViolations(page);
    });
});
