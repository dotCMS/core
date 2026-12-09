import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { healthyResponse } from './helpers/health-responses';
import { activeProfileChange, profiles } from './helpers/logging-responses';

/**
 * Click counts of SC-002 with mocked responses: a profile with the default duration is on in at
 * most three clicks from the Overview and two from the Logging section, and an active profile is
 * off in at most two clicks from any section. Each click is counted in a comment.
 */
test.describe('Observability log profiles', () => {
    test.beforeEach(async ({ request, page }) => {
        await ensurePortletInMenu(request, 'observability-beta');
        await new ObservabilityPage(page).mockHealth(healthyResponse());
    });

    test('turn on a profile in three clicks from the Overview @critical', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({ profiles: profiles() });
        await observability.goto('overview');

        await observability.overviewTurnOnProfile.click(); // 1
        await observability.profileOption('sign-in').click(); // 2
        await expect(observability.profileDialogSubmit).toHaveText('Turn on for 30 minutes');
        await observability.profileDialogSubmit.click(); // 3

        await expect(observability.profileDialog).toContainText('Confirmed on this node.');
        expect(logging.requests).toContainEqual({
            method: 'POST',
            path: '/changes',
            body: { type: 'PROFILE', profileId: 'sign-in', durationMinutes: 30 }
        });
    });

    test('turn on a profile in two clicks from the Logging section @critical', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({ profiles: profiles() });
        await observability.goto('logging');

        await observability.profileListTurnOn('sign-in').click(); // 1
        await observability.profileDialogSubmit.click(); // 2

        await expect(observability.profileDialog).toContainText('Confirmed on this node.');
        expect(logging.requests.filter((r) => r.method === 'POST')).toHaveLength(1);
    });

    test('show the notice on every section once a profile is on', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles() });
        await observability.goto('logging');

        await observability.profileListTurnOn('sign-in').click();
        await observability.profileDialogSubmit.click();
        await page.keyboard.press('Escape');

        for (const section of ['overview', 'health', 'logging'] as const) {
            await observability.tab(section).click();
            await expect(observability.notice).toContainText('Sign-in and authentication');
            await expect(observability.notice).toContainText('minutes left');
        }
    });

    test('turn off one’s own profile in one click from any section', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const userId = await observability.currentUserId();
        const logging = await observability.mockLogging({
            profiles: profiles(),
            active: [activeProfileChange({ userId, name: 'Admin User' })]
        });
        await observability.goto('health');

        await observability.noticeTurnOff.click(); // 1

        await expect(observability.notice).toHaveCount(0);
        await expect(observability.confirmDialog.getByRole('button')).toHaveCount(0);
        expect(logging.requests).toContainEqual({
            method: 'DELETE',
            path: '/changes/c-7f3e',
            body: null
        });
    });

    test('turn off someone else’s profile in two clicks, after a confirmation naming them @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
        });
        let browserPopup = false;
        page.on('dialog', async (dialog) => {
            browserPopup = true;
            await dialog.dismiss();
        });
        await observability.goto('overview');

        await observability.noticeTurnOff.click(); // 1
        await expect(observability.confirmDialog).toContainText('Second Admin');
        await observability.confirmDialog.getByRole('button', { name: 'Turn off' }).click(); // 2

        await expect(observability.notice).toHaveCount(0);
        expect(logging.requests.filter((r) => r.method === 'DELETE')).toHaveLength(1);
        expect(browserPopup).toBe(false);
    });

    test('warn before turning on a high-volume profile', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles() });
        await observability.goto('overview');

        await observability.overviewTurnOnProfile.click();
        await observability.profileOption('indexing').click();

        await expect(page.getByTestId('profile-dialog-high-volume')).toBeVisible();
    });
});
