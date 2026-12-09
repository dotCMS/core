import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { BreadcrumbComponent } from '@components/breadcrumb.component';

import { healthyResponse } from './helpers/health-responses';

/** Each section has its own address, a reload keeps it, and switching does not grow the breadcrumb (FR-003). */
test.describe('Observability navigation', () => {
    test.beforeEach(async ({ request, page }) => {
        await ensurePortletInMenu(request, 'observability-beta');
        await new ObservabilityPage(page).mockHealth(healthyResponse());
    });

    test('open the Overview by default', async ({ page }) => {
        const observability = new ObservabilityPage(page);

        await observability.goto();

        await expect(page).toHaveURL(/#\/observability-beta\/overview$/);
        await expect(observability.overviewHealth).toBeVisible();
    });

    test('give each section its own address and keep it on reload @critical', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.goto();

        await observability.tab('health').click();
        await expect(page).toHaveURL(/#\/observability-beta\/health$/);
        await expect(observability.healthRows.first()).toBeVisible();

        await page.reload();

        await expect(page).toHaveURL(/#\/observability-beta\/health$/);
        await expect(observability.healthRows.first()).toBeVisible();
    });

    test('switch sections without growing the breadcrumb', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const breadcrumb = new BreadcrumbComponent(page).getBreadcrumb();
        await observability.goto();
        await expect(observability.overviewHealth).toBeVisible();
        const before = await breadcrumb.textContent();

        await observability.tab('health').click();
        await expect(page).toHaveURL(/\/health$/);
        await observability.tab('overview').click();
        await expect(page).toHaveURL(/\/overview$/);
        await observability.tab('health').click();
        await expect(page).toHaveURL(/\/health$/);

        await expect(breadcrumb).toHaveText(before ?? '');
    });
});
