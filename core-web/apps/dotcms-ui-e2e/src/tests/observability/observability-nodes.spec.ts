import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { healthyResponse } from './helpers/health-responses';
import { logEntries, logsResponse } from './helpers/log-responses';
import { metricsResponse } from './helpers/metrics-responses';

/**
 * Every node, with mocked answers: on a cluster the Health and Metrics sections offer a node
 * picker that reads the chosen node, a chosen node that does not answer is named as such, a
 * single node shows no picker, and the Log viewer's All nodes choice labels each entry with its
 * node and names the nodes that did not answer (User Stories 7 and 9).
 */
const SELF = { serverId: 'a1b2c3d4', name: 'dotcms-node-1', self: true };
const OTHER = { serverId: 'e5f6a7b8', name: 'dotcms-node-2', self: false };

test.describe('Observability every node', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('the metrics picker reads the chosen node', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const asked: string[] = [];
        await observability.mockNodes([SELF, OTHER]);
        await observability.mockMetrics(metricsResponse());
        await observability.mockNodeQuery((serverId, area) => {
            asked.push(`${serverId}/${area}`);

            return { ...metricsResponse(), node: { serverId, name: OTHER.name } };
        });

        await observability.goto('metrics');
        await page.getByTestId('node-picker-select').click();
        await page.getByRole('option', { name: 'dotcms-node-2', exact: true }).click();

        await expect(page.getByTestId('node-line-node')).toContainText('dotcms-node-2');
        expect(asked).toContain(`${OTHER.serverId}/metrics`);
    });

    test('a chosen node that does not answer is named as not answering', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockNodes([SELF, OTHER]);
        await observability.mockHealth(healthyResponse());
        await observability.mockNodeQuery(() => 504);

        await observability.goto('health');
        await page.getByTestId('node-picker-select').click();
        await page.getByRole('option', { name: 'dotcms-node-2', exact: true }).click();

        await expect(page.getByTestId('health-node-problem')).toContainText(
            'dotcms-node-2 is not answering'
        );
        await expect(page.getByTestId('health-error')).toHaveCount(0);
        await expect(page.getByTestId('health-rerun-button')).toHaveCount(0);
    });

    test('a single node shows no picker', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockNodes([SELF]);
        await observability.mockMetrics(metricsResponse());

        await observability.goto('metrics');

        await expect(observability.metricsFigures.first()).toBeVisible();
        await expect(page.getByTestId('node-picker')).toHaveCount(0);
    });

    test('all nodes labels each entry with its node and names the nodes that did not answer', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogs(() => logsResponse(logEntries(5)));
        await observability.mockClusterLogs(() => {
            const entries = logEntries(4).map((entry, i) => ({
                ...entry,
                serverId: i % 2 ? OTHER.serverId : SELF.serverId,
                nodeName: i % 2 ? OTHER.name : SELF.name
            }));

            return logsResponse(entries, {
                cursors: { [SELF.serverId]: 3, [OTHER.serverId]: 4 },
                nodes: [
                    { ...SELF, answer: 'ANSWERED' },
                    { ...OTHER, answer: 'ANSWERED' },
                    {
                        serverId: 'c9d0e1f2',
                        name: 'dotcms-node-3',
                        self: false,
                        answer: 'NOT_ANSWERING'
                    }
                ]
            });
        });

        await observability.goto('logs', '?follow=false');
        await page
            .getByTestId('log-filter-nodes')
            .getByRole('button', { name: 'All nodes' })
            .click();

        await expect(page).toHaveURL(/nodes=all/);
        await expect(page.getByTestId('log-entry-node-header')).toBeVisible();
        await expect(page.getByTestId('log-entry-node')).toHaveText([
            'dotcms-node-1',
            'dotcms-node-2',
            'dotcms-node-1',
            'dotcms-node-2'
        ]);
        await expect(page.getByTestId('log-viewer-unanswered')).toContainText('dotcms-node-3');
        await expect(
            page.getByTestId('log-filter-nodes').getByRole('button', { name: 'All nodes' })
        ).toHaveAttribute('aria-pressed', 'true');
    });
});
