import AxeBuilder from '@axe-core/playwright';
import { ObservabilityPage } from '@pages';
import { expect, Page, test } from '@playwright/test';
import { ensurePortletInMenu } from '@requests/menu';

import { filterLike, logEntries, logsResponse } from './helpers/log-responses';

/**
 * The Log viewer section with mocked answers: a shared address restores the filters, the level
 * filter replaces the address and asks the server again, the download goes to the server with the
 * browser's time zone, 20,000 entries render in the virtual table and filter (SC-012), text is
 * shown literally, the keyboard reaches every entry, and axe finds no WCAG 2.1 AA violations in
 * any state (FR-046 to FR-049, FR-051, SC-006).
 */
const WCAG_21_AA = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'];

/** Colour contrast comes from the shared theme, not from this portlet. See #38954. */
const RULES_OUTSIDE_THE_PORTLET = ['color-contrast'];

async function expectNoViolations(page: Page): Promise<void> {
    const results = await new AxeBuilder({ page })
        .include('dot-observability-shell')
        .withTags(WCAG_21_AA)
        .disableRules(RULES_OUTSIDE_THE_PORTLET)
        .analyze();

    expect(results.violations).toEqual([]);
}

/** Opens the Log viewer on an address, with the given query parameters. */
async function openLogs(page: Page, query = ''): Promise<void> {
    await new ObservabilityPage(page).goto('logs', query);
}

test.describe('Observability Log viewer', () => {
    test.beforeEach(async ({ request }) => {
        await ensurePortletInMenu(request, 'observability-beta');
    });

    test('a shared address restores the filters and asks the server for them', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const asked: URL[] = [];
        await observability.mockLogs((url) => {
            asked.push(url);

            return logsResponse(filterLike(logEntries(60), url));
        });

        await openLogs(page, '?level=WARN&names=com.dotcms.auth&text=entry&follow=false');

        await expect(observability.logRows.first()).toBeVisible();
        const first = asked[0];
        expect(first.searchParams.get('level')).toBe('WARN');
        expect(first.searchParams.get('names')).toBe('com.dotcms.auth');
        expect(first.searchParams.get('text')).toBe('entry');
        expect(first.searchParams.get('after')).toBe('-1');
        await expect(page.getByTestId('log-filter-name-chip')).toContainText('com.dotcms.auth');
        await expect(page.getByTestId('log-filter-text')).toHaveValue('entry');
        await expect(observability.logLevel('WARN')).toHaveAttribute('aria-pressed', 'true');
        await expect(page.getByTestId('log-viewer-follow')).toContainText('Follow');
    });

    test('the level filter replaces the address and shows only matching entries', async ({
        page
    }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogs((url) => logsResponse(filterLike(logEntries(60), url)));
        await openLogs(page, '?follow=false');
        await expect(observability.logMatched).toContainText('60');
        const historyBefore = await page.evaluate(() => history.length);

        await observability.logLevel('ERROR').click();

        await expect(page).toHaveURL(/level=ERROR/);
        await expect(observability.logMatched).toContainText('20');
        for (const level of await page.getByTestId('log-entry-level').allTextContents()) {
            expect(['ERROR', 'FATAL']).toContain(level.trim());
        }
        expect(await page.evaluate(() => history.length)).toBe(historyBefore);
    });

    test('download asks the server for every match in the browser time zone', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogs((url) => logsResponse(filterLike(logEntries(10), url)));
        let downloadUrl: URL | undefined;
        await page.route('**/api/v1/observability/logs/download**', (route) => {
            downloadUrl = new URL(route.request().url());

            return route.fulfill({
                status: 200,
                headers: {
                    'Content-Type': 'text/plain; charset=utf-8',
                    'Content-Disposition':
                        'attachment; filename="dotcms-log-dotcms-node-1-20261209-150000.txt"'
                },
                body: '2026-12-09T15:00:00.000+01:00 ERROR [worker-0] dotcms-node-1 a.B - x\n'
            });
        });
        await openLogs(page, '?level=ERROR&follow=false');
        await expect(observability.logRows.first()).toBeVisible();

        const [download] = await Promise.all([
            page.waitForEvent('download'),
            observability.logDownload.click()
        ]);

        expect(download.suggestedFilename()).toBe('dotcms-log-dotcms-node-1-20261209-150000.txt');
        const browserZone = await page.evaluate(
            () => Intl.DateTimeFormat().resolvedOptions().timeZone
        );
        expect(downloadUrl?.searchParams.get('tz')).toBe(browserZone);
        expect(downloadUrl?.searchParams.get('level')).toBe('ERROR');
        expect(downloadUrl?.searchParams.get('nodes')).toBe('this');
    });

    test('20,000 entries render in the virtual table and filter (SC-012)', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const all = logEntries(20_000);
        await observability.mockLogs((url) => logsResponse(filterLike(all, url)));
        await openLogs(page, '?follow=false');

        await expect(observability.logMatched).toContainText('20,000');
        expect(await observability.logRows.count()).toBeLessThan(500);

        const started = Date.now();
        await page.getByTestId('log-filter-text').fill('entry 19999');
        await expect(observability.logMatched).toContainText('1 matching');
        expect(Date.now() - started).toBeLessThan(2_000 + 300);
        await expect(observability.logRows).toHaveCount(1);
        await expect(page.getByTestId('log-entry-message')).toHaveText('entry 19999');
    });

    test('entry text is shown literally, never as markup', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        const [entry] = logEntries(1);
        entry.message = '<img src=x data-testid="injected"><b>bold</b>';
        await observability.mockLogs(() => logsResponse([entry]));
        await openLogs(page, '?follow=false');

        await expect(page.getByTestId('log-entry-message')).toHaveText(
            '<img src=x data-testid="injected"><b>bold</b>'
        );
        await expect(page.getByTestId('injected')).toHaveCount(0);
    });

    test('the keyboard reaches an entry, opens it and returns to it', async ({ page }) => {
        const observability = new ObservabilityPage(page);
        await observability.mockLogs(() => logsResponse(logEntries(5)));
        await openLogs(page, '?follow=false');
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

    test.describe('accessibility', () => {
        test('loading state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            const release = await observability.holdLogs();
            await openLogs(page);
            await expect(page.getByTestId('log-viewer-loading')).toBeVisible();

            await expectNoViolations(page);
            release();
        });

        test('loaded state, with a level note and skipped entries, has no violations', async ({
            page
        }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogs(() =>
                logsResponse(logEntries(30), {
                    levelNotes: [{ name: 'com.dotcms.auth', effectiveLevel: 'INFO' }],
                    notHeld: { count: 2, first: Date.now() - 5000, last: Date.now() }
                })
            );
            await openLogs(page, '?level=DEBUG&names=com.dotcms.auth&follow=false');
            await expect(page.getByTestId('log-viewer-level-note')).toBeVisible();

            await expectNoViolations(page);
        });

        test('entry detail has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogs(() => logsResponse(logEntries(3)));
            await openLogs(page, '?follow=false');
            await observability.logRows.first().click();
            await expect(observability.logDetail).toBeVisible();

            await expectNoViolations(page);
        });

        test('empty state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogs(() => logsResponse([]));
            await openLogs(page, '?follow=false');
            await expect(page.getByTestId('log-viewer-empty')).toBeVisible();

            await expectNoViolations(page);
        });

        test('error state has no WCAG 2.1 AA violations', async ({ page }) => {
            const observability = new ObservabilityPage(page);
            await observability.mockLogsFailure(500);
            await openLogs(page);
            await expect(page.getByTestId('log-viewer-error')).toBeVisible();

            await expectNoViolations(page);
        });
    });
});
