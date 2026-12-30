import { ObservabilityPage } from '@pages';
import { expect, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { healthyResponse } from './helpers/health-responses';
import { historyEntries, loggers, profiles } from './helpers/logging-responses';

/**
 * Individual logger levels (User Story 4) and the record of changes (User Story 5) with mocked
 * responses: find a logger, set a level, read the notice, Undo it, and see the record follow.
 */
test.describe('Observability logger levels', () => {
    test.beforeEach(async ({ request, page }) => {
        await ensurePortletInMenu(request, 'observability-beta');
        await new ObservabilityPage(page).mockHealth(healthyResponse());
    });

    test('find a logger by part of its name', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');

        await observability.loggerSearch.fill('content');

        await expect(observability.loggerRow('com.dotcms.content')).toBeVisible();
        await expect(
            observability.loggerRow('com.dotcms.content.business.ContentletJsonHelper')
        ).toContainText('Inherited');
        await expect(observability.loggerRow('com.dotcms.rendering')).toHaveCount(0);
        expect(logging.requests).toContainEqual({ method: 'GET', path: '/loggers', body: null });
    });

    test('set a package to DEBUG for 15 minutes, see the notice and Undo it @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');
        await observability.loggerSearch.fill('com.dotcms.content');

        await observability.loggerSetLevel('com.dotcms.content').click();
        await observability.levelOption('DEBUG').click();
        await page.getByTestId('level-dialog-duration-custom').click();
        await page.getByTestId('level-dialog-custom-minutes').fill('15');
        await expect(observability.levelDialogSubmit).toHaveText('Set to DEBUG for 15 minutes');
        await observability.levelDialogSubmit.click();

        await expect(page.getByRole('dialog')).toHaveCount(0);
        await expect(observability.levelNotice).toContainText(
            'com.dotcms.content set to DEBUG for 15 minutes.'
        );
        await expect(observability.levelNotice).toContainText('Confirmed on this node.');
        await expect(observability.notice).toContainText('com.dotcms.content');
        expect(logging.requests).toContainEqual({
            method: 'POST',
            path: '/changes',
            body: { type: 'LEVEL', name: 'com.dotcms.content', level: 'DEBUG', durationMinutes: 15 }
        });

        await observability.levelNoticeUndo.click();

        await expect(observability.levelNotice).toContainText(
            'com.dotcms.content is back to its previous level.'
        );
        await expect(observability.notice).toHaveCount(0);
        expect(
            logging.requests.filter((r) => r.method === 'DELETE' && r.path.startsWith('/changes/'))
        ).toHaveLength(1);
    });

    test('set a less detailed level until restart, with the note that says so', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');
        await observability.loggerSearch.fill('com.dotcms.rendering');

        await observability.loggerSetLevel('com.dotcms.rendering').click();
        await observability.levelOption('WARN').click();

        await expect(page.getByTestId('level-dialog-duration-30')).toHaveCount(0);
        await expect(page.getByTestId('level-dialog-until-restart')).toContainText(
            'A lasting change belongs in the logging configuration.'
        );
        await observability.levelDialogSubmit.click();

        await expect(observability.levelNotice).toContainText(
            'com.dotcms.rendering set to WARN until restart.'
        );
        await expect(observability.notice).toContainText('Until restart');
        expect(logging.requests).toContainEqual({
            method: 'POST',
            path: '/changes',
            body: { type: 'LEVEL', name: 'com.dotcms.rendering', level: 'WARN' }
        });
    });

    test('confirm TRACE in the product dialog, never a browser pop-up', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        let browserPopup = false;
        page.on('dialog', async (dialog) => {
            browserPopup = true;
            await dialog.dismiss();
        });
        await observability.goto('logging');
        await observability.loggerSearch.fill('com.dotcms.rendering');

        await observability.loggerSetLevel('com.dotcms.rendering').click();
        await observability.levelOption('TRACE').click();
        await expect(page.getByTestId('level-dialog-volume-note')).toBeVisible();
        await observability.levelDialogSubmit.click();

        await expect(observability.confirmDialog).toContainText('large volume of log lines');
        expect(logging.requests.filter((r) => r.method === 'POST')).toHaveLength(0);
        await observability.confirmDialog.getByRole('button', { name: 'Set level' }).click();

        await expect(observability.levelNotice).toContainText('set to TRACE');
        expect(browserPopup).toBe(false);
    });

    test('refuse to change a protected logger, saying why', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
        await observability.goto('logging');
        await observability.loggerSearch.fill('security');

        await expect(observability.loggerSetLevel('com.dotcms.security')).toBeDisabled();
        await expect(observability.loggerRow('com.dotcms.security')).toContainText('Protected');
    });

    test('set a level for a class that has not logged yet', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');

        await observability.loggerSearch.fill('com.dotcms.content.NotLoggedYet');
        await page.getByTestId('logger-table-set-typed').click();
        await observability.levelDialogSubmit.click();

        await expect(observability.levelNotice).toContainText('com.dotcms.content.NotLoggedYet');
        expect(logging.requests).toContainEqual({
            method: 'POST',
            path: '/changes',
            body: {
                type: 'LEVEL',
                name: 'com.dotcms.content.NotLoggedYet',
                level: 'DEBUG',
                durationMinutes: 30
            }
        });
    });

    test('show the record of changes, and the new change in it after a level is set', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers(),
            history: historyEntries()
        });
        await observability.goto('logging');

        await expect(observability.historyEntry(92)).toContainText('System');
        await expect(observability.historyEntry(91)).toContainText('Second Admin');
        await expect(observability.historyEntry(90)).toContainText('Through the logger API');

        await observability.loggerSearch.fill('com.dotcms.rendering');
        await observability.loggerSetLevel('com.dotcms.rendering').click();
        await observability.levelOption('WARN').click();
        await observability.levelDialogSubmit.click();

        await expect(observability.changeHistory.getByTestId(/^change-history-entry-/)).toHaveCount(
            4
        );
        await expect(observability.changeHistory).toContainText('Level set');
        await expect(observability.changeHistory).toContainText('Admin User');
    });
});
