import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { degradedResponse, healthyResponse } from './helpers/health-responses';

/** At 1280 by 800 the overall status is on the first screen, without scrolling (SC-001). */
test.describe('Observability overview', () => {
    test.use({ viewport: { width: 1280, height: 800 } });

    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('see a healthy node at a glance without scrolling @critical', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockHealth(healthyResponse());

        await observability.goto();

        await expect(observability.overviewHealthStatus).toBeInViewport();
        await expect(observability.overviewHealthStatus).toContainText('Up');
        await expect(observability.overviewHealthSummary).toHaveText('All 12 checks are healthy');
        await expect(observability.overviewHealth).toContainText('dotcms-node-1');
        expect(await page.evaluate(() => window.scrollY)).toBe(0);
    });

    test('see a degraded node and the check that needs attention without scrolling @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockHealth(degradedResponse());

        await observability.goto();

        await expect(observability.overviewHealthStatus).toBeInViewport();
        await expect(observability.overviewHealthStatus).toContainText('Degraded');
        await expect(observability.overviewHealthSummary).toHaveText(
            '1 of 12 checks needs attention'
        );
        await expect(observability.overviewHealth).toContainText(
            'Search cluster did not answer within 750 ms'
        );
        expect(await page.evaluate(() => window.scrollY)).toBe(0);
    });
});
