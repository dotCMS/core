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
import { degradedResponse, emptyResponse, healthyResponse } from './helpers/health-responses';
import {
    activeProfileChange,
    historyEntries,
    loggers,
    profiles
} from './helpers/logging-responses';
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

/**
 * Scans only the portlet and its dialogs, so findings in the surrounding admin shell do not fail
 * this spec.
 */
async function expectNoViolations(page: Page): Promise<void> {
    const builder = new AxeBuilder({ page }).include('dot-observability-shell');
    // A dialog may be attached outside the shell; axe refuses an include that matches nothing.
    if ((await page.locator('[role="dialog"], [role="alertdialog"]').count()) > 0) {
        builder.include('[role="dialog"], [role="alertdialog"]');
    }
    const results = await builder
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

    test.describe('logging', () => {
        test('notice has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockHealth(healthyResponse());
            await observability.mockLogging({
                profiles: profiles(),
                active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
            });
            await observability.goto('overview');
            await expect(observability.notice).toBeVisible();

            await expectNoViolations(page);
        });

        test('turn-off confirmation has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockHealth(healthyResponse());
            await observability.mockLogging({
                profiles: profiles(),
                active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
            });
            await observability.goto('overview');
            await observability.noticeTurnOff.click();
            await expect(observability.confirmDialog).toContainText('Second Admin');

            await expectNoViolations(page);
        });

        test('profile dialog has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockHealth(healthyResponse());
            await observability.mockLogging({ profiles: profiles() });
            await observability.goto('overview');
            await observability.overviewTurnOnProfile.click();
            await observability.profileOption('indexing').click();
            await expect(page.getByTestId('profile-dialog-high-volume')).toBeVisible();

            await expectNoViolations(page);
        });

        test('profile dialog result has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockHealth(healthyResponse());
            await observability.mockLogging({ profiles: profiles() });
            await observability.goto('logging');
            await observability.profileListTurnOn('sign-in').click();
            await observability.profileDialogSubmit.click();
            await expect(observability.profileDialog).toContainText('Confirmed on this node.');

            await expectNoViolations(page);
        });

        test('Logging section loading state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            const release = await observability.holdProfiles();
            await observability.goto('logging');
            await expect(page.getByTestId('profile-list-loading')).toBeVisible();

            await expectNoViolations(page);
            release();
        });

        test('Logging section loaded state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles() });
            await observability.goto('logging');
            await expect(page.getByTestId('profile-list-item-sign-in')).toBeVisible();

            await expectNoViolations(page);
        });

        test('Logging section empty state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: [] });
            await observability.goto('logging');
            await expect(page.getByTestId('profile-list-empty')).toBeVisible();

            await expectNoViolations(page);
        });

        test('Logging section error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockProfilesFailure(500);
            await observability.goto('logging');
            await expect(page.getByTestId('profile-list-error')).toBeVisible();

            await expectNoViolations(page);
        });
    });

    test.describe('logger levels', () => {
        test('logger table has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
            await observability.goto('logging');
            await expect(observability.loggerRow('com.dotcms.security')).toBeVisible();

            await expectNoViolations(page);
        });

        test('logger table empty state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: [] });
            await observability.goto('logging');
            await expect(page.getByTestId('logger-table-empty')).toBeVisible();

            await expectNoViolations(page);
        });

        test('logger table error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), failing: ['/loggers'] });
            await observability.goto('logging');
            await expect(page.getByTestId('logger-table-error')).toBeVisible();

            await expectNoViolations(page);
        });

        test('level dialog has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
            await observability.goto('logging');
            await observability.loggerSetLevel('com.dotcms.rendering').click();
            await observability.levelOption('TRACE').click();
            await expect(page.getByTestId('level-dialog-volume-note')).toBeVisible();

            await expectNoViolations(page);
        });

        test('level dialog with the until-restart note has no WCAG 2.1 AA violations', async ({
            page
        }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
            await observability.goto('logging');
            await observability.loggerSetLevel('com.dotcms.rendering').click();
            await observability.levelOption('WARN').click();
            await expect(page.getByTestId('level-dialog-until-restart')).toBeVisible();

            await expectNoViolations(page);
        });

        test('level confirmation has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
            await observability.goto('logging');
            await observability.loggerSetLevel('com.dotcms.rendering').click();
            await observability.levelOption('ALL').click();
            await observability.levelDialogSubmit.click();
            await expect(observability.confirmDialog).toContainText('large volume of log lines');

            await expectNoViolations(page);
        });

        test('Undo notice has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
            await observability.goto('logging');
            await observability.loggerSetLevel('com.dotcms.rendering').click();
            await observability.levelOption('WARN').click();
            await observability.levelDialogSubmit.click();
            await expect(observability.levelNoticeUndo).toBeVisible();

            await expectNoViolations(page);
        });
    });

    test.describe('record of changes', () => {
        test('loaded state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), history: historyEntries() });
            await observability.goto('logging');
            await expect(observability.historyEntry(91)).toBeVisible();

            await expectNoViolations(page);
        });

        test('empty state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), history: [] });
            await observability.goto('logging');
            await expect(page.getByTestId('change-history-empty')).toBeVisible();

            await expectNoViolations(page);
        });

        test('error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogging({ profiles: profiles(), failing: ['/history'] });
            await observability.goto('logging');
            await expect(page.getByTestId('change-history-error')).toBeVisible();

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
