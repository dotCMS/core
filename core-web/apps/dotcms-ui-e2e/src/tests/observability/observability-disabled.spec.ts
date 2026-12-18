import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

/**
 * When the Observability feature flag is off, an administrator who has the portlet in a layout
 * sees a notice naming the property that turns it on, no sections, and the browser asks the
 * observability API for nothing. The server these specs run against has the flag on, so the
 * configuration answer is mocked off.
 */
test.describe('Observability turned off', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('show the turned-off notice and make no observability request', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockFeatureOff();
        const requests = observability.recordObservabilityRequests();

        await observability.goto();

        await expect(observability.featureDisabled).toContainText('turned off');
        await expect(observability.featureDisabled).toContainText(
            'FEATURE_FLAG_OBSERVABILITY_PORTLET'
        );
        await expect(observability.tab('health')).toHaveCount(0);
        expect(requests).toEqual([]);
    });
});
