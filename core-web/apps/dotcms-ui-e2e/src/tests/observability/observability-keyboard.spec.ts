import { ObservabilityPage } from '@pages';
import { expect, Locator, Page, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { healthyResponse } from './helpers/health-responses';
import { logEntries, logsResponse } from './helpers/log-responses';
import { activeProfileChange, loggers, profiles } from './helpers/logging-responses';

/** True when the element that has focus is inside the given element. */
async function focusIsInside(locator: Locator): Promise<boolean> {
    return locator.evaluate((element) => element.contains(document.activeElement));
}

/** Every button of the portlet, the dialogs included, has an accessible name. */
async function expectNamedButtons(page: Page): Promise<void> {
    const buttons = page.locator('dot-observability-shell button, [role="dialog"] button');
    const count = await buttons.count();
    expect(count).toBeGreaterThan(0);

    for (let i = 0; i < count; i++) {
        const button = buttons.nth(i);
        if (await button.isVisible()) {
            // The installed Playwright has no accessible-name matcher, so the name is read from
            // the sources a button's name comes from: aria-labelledby, aria-label, text, title.
            const { name, html } = await button.evaluate((element) => {
                const labelledBy = (element.getAttribute('aria-labelledby') ?? '')
                    .split(/\s+/)
                    .map((id) => document.getElementById(id)?.textContent ?? '')
                    .join(' ');

                return {
                    name: [
                        labelledBy,
                        element.getAttribute('aria-label') ?? '',
                        element.textContent ?? '',
                        element.getAttribute('title') ?? ''
                    ]
                        .join(' ')
                        .trim(),
                    html: element.outerHTML.slice(0, 200)
                };
            });
            expect(name, `button without an accessible name: ${html}`).not.toBe('');
        }
    }
}

/**
 * Keyboard use of the shell, the notice, the profile dialog and the Log viewer (FR-042, FR-047): a
 * logical order, focus kept inside a dialog, Escape to close with focus back on the opener, the
 * arrow keys through the log entries, and a name for every control shown only as an icon.
 */
test.describe('Observability keyboard', () => {
    test.beforeEach(async ({ request, page }) => {
        await ensurePortletInMenu(request, 'observability-beta');
        await new ObservabilityPage(page).mockHealth(healthyResponse());
    });

    test('reach the notice, then the section tabs, then the section, in that order', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({
            profiles: profiles(),
            active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
        });
        await observability.goto('overview');
        await expect(observability.notice).toBeVisible();

        await observability.noticeTurnOff.focus();
        await page.keyboard.press('Tab');
        await expect(observability.tab('overview')).toBeFocused();

        await page.keyboard.press('Tab');
        expect(await focusIsInside(page.getByTestId('observability-outlet'))).toBe(true);
    });

    test('open the profile dialog from the keyboard and keep focus inside it @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles() });
        await observability.goto('overview');

        await observability.overviewTurnOnProfile.focus();
        await page.keyboard.press('Enter');
        await expect(observability.profileDialog).toBeVisible();
        expect(await focusIsInside(observability.profileDialog)).toBe(true);

        for (let i = 0; i < 25; i++) {
            await page.keyboard.press('Tab');
            expect(await focusIsInside(observability.profileDialog)).toBe(true);
        }
        for (let i = 0; i < 10; i++) {
            await page.keyboard.press('Shift+Tab');
            expect(await focusIsInside(observability.profileDialog)).toBe(true);
        }
    });

    test('choose a profile and duration and turn it on with the keyboard alone', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({ profiles: profiles() });
        await observability.goto('overview');

        await observability.overviewTurnOnProfile.focus();
        await page.keyboard.press('Enter');
        await page.getByTestId('profile-dialog-radio-sign-in').focus();
        await page.keyboard.press('Space');
        await observability.profileDialogSubmit.focus();
        await page.keyboard.press('Enter');

        await expect(observability.profileDialog).toContainText('Confirmed on this node.');
        expect(logging.requests.filter((r) => r.method === 'POST')).toHaveLength(1);
    });

    test('close the profile dialog with Escape and return focus to its opener @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles() });
        await observability.goto('overview');

        await observability.overviewTurnOnProfile.focus();
        await page.keyboard.press('Enter');
        await expect(observability.profileDialog).toBeVisible();
        await page.keyboard.press('Escape');

        await expect(observability.profileDialog).toHaveCount(0);
        await expect(observability.overviewTurnOnProfile).toBeFocused();
    });

    test('return focus to the Logging section’s turn-on action after Escape', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles() });
        await observability.goto('logging');

        await observability.profileListTurnOn('sign-in').focus();
        await page.keyboard.press('Enter');
        await expect(observability.profileDialog).toBeVisible();
        await page.keyboard.press('Escape');

        await expect(observability.profileListTurnOn('sign-in')).toBeFocused();
    });

    test('close the turn-off confirmation with Escape and keep the profile on', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
        });
        await observability.goto('overview');

        await observability.noticeTurnOff.focus();
        await page.keyboard.press('Enter');
        await expect(observability.confirmDialog).toContainText('Second Admin');
        // PrimeNG moves focus in after the dialog's enter animation, so this waits for it.
        await expect.poll(() => focusIsInside(observability.confirmDialog)).toBe(true);
        await page.keyboard.press('Escape');

        await expect(observability.notice).toBeVisible();
        await expect(observability.noticeTurnOff).toBeFocused();
        expect(logging.requests.filter((r) => r.method === 'DELETE')).toHaveLength(0);
    });

    test('give every control of the shell, the notice and the dialog an accessible name', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({
            profiles: profiles(),
            active: [activeProfileChange({ userId: 'someone-else', name: 'Second Admin' })]
        });
        await observability.goto('overview');
        await expect(observability.notice).toBeVisible();
        await expectNamedButtons(page);

        await observability.overviewTurnOnProfile.click();
        await expect(observability.profileDialog).toBeVisible();
        await expectNamedButtons(page);
    });

    test('the keyboard reaches an entry, opens it and returns to it', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogs(() => logsResponse(logEntries(5)));
        await observability.goto('logs', '?follow=false');
        await expect(observability.logRows.first()).toBeVisible();

        await observability.logRows.first().focus();
        await page.keyboard.press('ArrowDown');
        await expect(observability.logRows.nth(1)).toBeFocused();
        await page.keyboard.press('Enter');

        await expect(observability.logDetail).toBeVisible();
        await expect(observability.logDetail).toContainText('entry 2');
        await page.keyboard.press('Escape');

        await expect(observability.logDetail).toHaveCount(0);
        await expect(observability.logRows.nth(1)).toBeFocused();
    });

    test('search loggers, open the level dialog and set a level with the keyboard alone @critical', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');

        await observability.loggerSearch.focus();
        await page.keyboard.type('com.dotcms.rendering');
        await expect(observability.loggerRow('com.dotcms.rendering')).toBeVisible();
        await observability.loggerSetLevel('com.dotcms.rendering').focus();
        await page.keyboard.press('Enter');
        await expect(observability.levelDialogSubmit).toBeVisible();
        expect(await focusIsInside(page.getByRole('dialog'))).toBe(true);

        await observability.levelOption('WARN').locator('input').focus();
        await page.keyboard.press('Space');
        await observability.levelDialogSubmit.focus();
        await page.keyboard.press('Enter');

        await expect(observability.levelNotice).toContainText('set to WARN');
        expect(logging.requests.filter((r) => r.method === 'POST')).toHaveLength(1);
    });

    test('keep focus inside the level dialog and return it to the logger on Escape', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
        await observability.goto('logging');
        // The search is debounced and replaces the rows with a loading state when it runs. Open the
        // dialog only once it has settled, or the button pressed is gone by the time focus returns.
        const searched = page.waitForResponse(
            (response) =>
                response.url().includes('/observability/logging/loggers') &&
                response.url().includes('filter=com.dotcms.rendering')
        );
        await observability.loggerSearch.fill('com.dotcms.rendering');
        await searched;
        await expect(page.getByTestId('logger-table-loading')).toHaveCount(0);

        await observability.loggerSetLevel('com.dotcms.rendering').focus();
        await page.keyboard.press('Enter');
        const dialog = page.getByRole('dialog');
        await expect(dialog).toBeVisible();

        for (let i = 0; i < 25; i++) {
            await page.keyboard.press('Tab');
            expect(await focusIsInside(dialog)).toBe(true);
        }
        await page.keyboard.press('Escape');

        await expect(dialog).toHaveCount(0);
        await expect(observability.loggerSetLevel('com.dotcms.rendering')).toBeFocused();
    });

    test('reach Undo from the keyboard after setting a level', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const logging = await observability.mockLogging({
            profiles: profiles(),
            loggers: loggers()
        });
        await observability.goto('logging');
        await observability.loggerSearch.fill('com.dotcms.rendering');
        await observability.loggerSetLevel('com.dotcms.rendering').click();
        await observability.levelOption('WARN').click();
        await observability.levelDialogSubmit.click();
        await expect(observability.levelNoticeUndo).toBeVisible();

        await observability.levelNoticeUndo.focus();
        await page.keyboard.press('Enter');

        await expect(observability.levelNotice).toContainText('back to its previous level');
        expect(logging.requests.filter((r) => r.method === 'DELETE')).toHaveLength(1);
    });

    test('give every control of the logger table, the level dialog and the record an accessible name', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogging({ profiles: profiles(), loggers: loggers() });
        await observability.goto('logging');
        await expect(observability.loggerRow('com.dotcms.rendering')).toBeVisible();
        await expectNamedButtons(page);

        await observability.loggerSetLevel('com.dotcms.rendering').click();
        await expect(observability.levelDialogSubmit).toBeVisible();
        await expectNamedButtons(page);
    });
});
