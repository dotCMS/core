import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

/**
 * The Audit stream section against the real backend. The audit events stream is not part of
 * this release, so the section and the Overview card say so (FR-037).
 */
test.describe('Observability audit stream', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('the section says the audit stream is not available in this version', async ({ page }) => {
        const observability = new ObservabilityPage(page);

        await observability.goto('audit');

        await expect(page).toHaveURL(/#\/observability-beta\/audit$/);
        await expect(observability.tab('audit')).toBeVisible();
        await expect(observability.auditNotInThisVersion).toHaveText(
            'The audit stream is not available in this version.'
        );
    });

    test('the Overview card says the same', async ({ page }) => {
        const observability = new ObservabilityPage(page);

        await observability.goto();

        await expect(observability.overviewAuditSummary).toHaveText(
            'The audit stream is not available in this version.'
        );
    });

    test('Refresh reads the audit counts once and never re-runs the health checks', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.goto('audit');
        await expect(observability.auditNotInThisVersion).toBeVisible();
        const requests = observability.recordObservabilityRequests();

        const read = page.waitForResponse('**/api/v1/observability/audit');
        await observability.auditRefresh.click();
        await read;

        expect(requests.filter((url) => url.endsWith('/api/v1/observability/audit'))).toHaveLength(
            1
        );
        expect(requests.some((url) => url.includes('/health/rerun'))).toBe(false);
    });
});
