import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { provideRouter } from '@angular/router';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import { DotObservabilityChangeHistoryComponent } from './change-history.component';

import { ObservabilityStore } from '../../../store/observability.store';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedHistory
} from '../../../testing/observability-store.mock';
import { createChangeRecordEntry } from '../../../testing/observability.mocks';

const NOW = new Date('2026-12-09T15:00:00Z');

describe('DotObservabilityChangeHistoryComponent', () => {
    let spectator: Spectator<DotObservabilityChangeHistoryComponent>;
    let store: ObservabilityStoreMock;
    /** The signed-in user's language, as LoginService holds it; read when the page loads. */
    const login = { currentUserLanguageId: 'en_US' };

    const createComponent = createComponentFactory({
        component: DotObservabilityChangeHistoryComponent,
        detectChanges: false,
        providers: [
            provideRouter([]),
            { provide: LoginService, useValue: login },
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(NOW);
        login.currentUserLanguageId = 'en_US';
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    function entry(id: number): HTMLElement | null {
        return spectator.query(byTestId(`change-history-entry-${id}`));
    }

    function inEntry(id: number, testId: string): HTMLElement | null {
        return entry(id)?.querySelector(`[data-testid="${testId}"]`) ?? null;
    }

    function times(id: number, testId: string): (string | null)[] {
        return Array.from(inEntry(id, testId)?.querySelectorAll('time') ?? []).map((time) =>
            time.getAttribute('datetime')
        );
    }

    describe('loading', () => {
        it('should read the first page of the record when it opens', () => {
            spectator.detectChanges();

            expect(store.loadHistory).toHaveBeenCalledTimes(1);
            expect(store.loadHistory).toHaveBeenCalledWith(1);
        });

        it('should never read it again on a timer', () => {
            spectator.detectChanges();

            vi.advanceTimersByTime(10 * 60_000);
            spectator.detectChanges();

            expect(store.loadHistory).toHaveBeenCalledTimes(1);
        });

        it('should say the record covers the last 30 days', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-title'))).toHaveText(
                'Changes in the last 30 days'
            );
        });
    });

    describe('entries', () => {
        beforeEach(() => {
            setLoadedHistory(store, [
                createChangeRecordEntry(),
                createChangeRecordEntry({
                    id: 92,
                    action: 'ENDED_BY_TIME',
                    origin: 'SYSTEM',
                    by: null,
                    at: '2026-12-09T15:30:00Z',
                    endsAt: '2026-12-09T15:30:00Z',
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 93,
                    changeId: 'c-lvl1',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.rendering'],
                    level: 'WARN',
                    by: { userId: 'dotcms.org.1', name: 'Admin User' },
                    at: '2026-12-09T14:40:00Z',
                    endsAt: null,
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 94,
                    changeId: 'c-api1',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.content'],
                    level: 'DEBUG',
                    origin: 'API',
                    by: { userId: 'dotcms.org.3', name: null },
                    at: '2026-12-09T14:45:00Z',
                    endsAt: '2026-12-09T15:15:00Z',
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 95,
                    action: 'TURNED_OFF',
                    at: '2026-12-09T14:50:00Z',
                    endsAt: null,
                    previousEndsAt: null
                })
            ]);
            spectator.detectChanges();
        });

        it('should show the action in words', () => {
            expect(inEntry(91, 'change-history-action')).toHaveText('Extended');
            expect(inEntry(92, 'change-history-action')).toHaveText('Ended by time');
            expect(inEntry(93, 'change-history-action')).toHaveText('Level set');
            expect(inEntry(95, 'change-history-action')).toHaveText('Turned off');
        });

        it('should say who made each change', () => {
            expect(inEntry(91, 'change-history-who')).toHaveText('Second Admin');
        });

        it('should show the user id when the name is not known', () => {
            expect(inEntry(94, 'change-history-who')).toHaveText('dotcms.org.3');
        });

        it('should say "System" for a profile that ended by itself', () => {
            expect(inEntry(92, 'change-history-who')).toHaveText('System');
        });

        it('should name the profile and the loggers a profile change covers', () => {
            const what = inEntry(91, 'change-history-what');

            expect(what).toContainText('Sign-in and authentication');
            expect(what).toContainText('com.dotcms.auth');
            expect(what).toContainText('com.dotcms.rest.WebResource');
        });

        it('should name the logger and level of a level change', () => {
            const what = inEntry(93, 'change-history-what');

            expect(what).toContainText('com.dotcms.rendering');
            expect(what).toContainText('WARN');
        });

        it('should mark a change made through the logger API', () => {
            expect(inEntry(94, 'change-history-origin')).toHaveText('Through the logger API');
            expect(inEntry(93, 'change-history-origin')).not.toExist();
        });

        it('should show when each change was made as a machine-readable time', () => {
            expect(times(91, 'change-history-when')).toEqual(['2026-12-09T14:20:00Z']);
            expect(times(93, 'change-history-when')).toEqual(['2026-12-09T14:40:00Z']);
        });

        it('should show until when a change lasts', () => {
            expect(times(94, 'change-history-until')).toEqual(['2026-12-09T15:15:00Z']);
        });

        it('should read an end time still to come as a future time', () => {
            const until = inEntry(94, 'change-history-until');

            expect(until?.querySelector('[data-testid="time-relative"]')).toHaveText(
                'in 15 minutes'
            );
        });

        it('should show the times in German for a German user after a reload', () => {
            login.currentUserLanguageId = 'de_DE';
            const shown = store.history();
            spectator.fixture.destroy();

            spectator = createComponent();
            setLoadedHistory(store, shown);
            spectator.detectChanges();

            const german = new Intl.RelativeTimeFormat('de-DE', { numeric: 'auto' });
            expect(
                inEntry(91, 'change-history-when')?.querySelector('[data-testid="time-relative"]')
            ).toHaveText(german.format(-40, 'minute'));
            expect(
                inEntry(94, 'change-history-until')?.querySelector('[data-testid="time-relative"]')
            ).toHaveText(german.format(15, 'minute'));
        });

        it('should say "Until restart" for an untimed level change', () => {
            expect(inEntry(93, 'change-history-until')).toHaveText('Until restart');
        });

        it('should show the old and the new end time of an extension', () => {
            expect(times(91, 'change-history-until')).toEqual([
                '2026-12-09T15:30:00Z',
                '2026-12-09T14:30:00Z'
            ]);
            expect(inEntry(91, 'change-history-until')).toContainText('was');
        });

        it('should show no end time for a change that ended', () => {
            expect(times(95, 'change-history-until')).toEqual([]);
            expect(inEntry(95, 'change-history-until')).not.toContainText('Until restart');
        });

        it('should show the entries in the order the server sends them, newest first', () => {
            const ids = spectator
                .queryAll('[data-testid^="change-history-entry-"]')
                .map((element) => element.getAttribute('data-testid'));

            expect(ids).toEqual([
                'change-history-entry-91',
                'change-history-entry-92',
                'change-history-entry-93',
                'change-history-entry-94',
                'change-history-entry-95'
            ]);
        });

        it('should have column headers', () => {
            const headers = spectator.queryAll('th').map((header) => header.textContent?.trim());

            expect(headers).toEqual(['Action', 'Who', 'What', 'When', 'Until']);
        });
    });

    describe('paging', () => {
        it('should say which page is shown and read the next one', () => {
            setLoadedHistory(store, [createChangeRecordEntry()], { total: 137 });
            spectator.detectChanges();
            store.loadHistory.mockClear();

            expect(spectator.query(byTestId('change-history-page'))).toHaveText('Page 1 of 3');
            expect(spectator.query(byTestId('change-history-previous'))).toBeDisabled();

            spectator.click(byTestId('change-history-next'));

            expect(store.loadHistory).toHaveBeenCalledWith(2);
        });

        it('should read the previous page and disable the next one on the last page', () => {
            setLoadedHistory(store, [createChangeRecordEntry()], { total: 137, page: 3 });
            spectator.detectChanges();
            store.loadHistory.mockClear();

            expect(spectator.query(byTestId('change-history-next'))).toBeDisabled();

            spectator.click(byTestId('change-history-previous'));

            expect(store.loadHistory).toHaveBeenCalledWith(2);
        });

        it('should keep the pager on an empty page after the first, so the person can go back', () => {
            // Next was pressed while an entry left the 30 days: the second page comes back empty.
            setLoadedHistory(store, [], { total: 50, page: 2 });
            spectator.detectChanges();
            store.loadHistory.mockClear();

            expect(spectator.query(byTestId('change-history-empty'))).toExist();
            expect(spectator.query(byTestId('change-history-page'))).toHaveText('Page 2 of 2');
            expect(spectator.query(byTestId('change-history-next'))).toBeDisabled();
            expect(spectator.query(byTestId('change-history-previous'))).not.toBeDisabled();

            spectator.click(byTestId('change-history-previous'));

            expect(store.loadHistory).toHaveBeenCalledWith(1);
        });

        it('should go back from an empty page to the last page that has entries', () => {
            setLoadedHistory(store, [], { total: 60, page: 5 });
            spectator.detectChanges();
            store.loadHistory.mockClear();

            spectator.click(byTestId('change-history-previous'));

            expect(store.loadHistory).toHaveBeenCalledWith(2);
        });

        it('should not page a single page of entries', () => {
            setLoadedHistory(store, [createChangeRecordEntry()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-page'))).not.toExist();
        });
    });

    describe('states', () => {
        it('should show loading while the first read waits', () => {
            store.historyStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-loading'))).toExist();
        });

        it('should say when there are no changes', () => {
            setLoadedHistory(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-empty'))).toHaveText(
                'No logging changes in the last 30 days.'
            );
        });

        it('should say when the record could not be read', () => {
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-error'))).toHaveText(
                'The record of changes could not be loaded.'
            );
        });

        it('should offer to read the same page again when nothing could be loaded', () => {
            store.historyPage.set(3);
            store.historyRequestedPage.set(3);
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            store.loadHistory.mockClear();

            spectator.click(byTestId('change-history-retry'));

            expect(store.loadHistory).toHaveBeenCalledWith(3);
        });

        it('should offer to read the same page again when a later read fails', () => {
            setLoadedHistory(store, [createChangeRecordEntry({ id: 91 })], { total: 60, page: 3 });
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            store.loadHistory.mockClear();

            spectator.click(byTestId('change-history-retry'));

            expect(store.loadHistory).toHaveBeenCalledWith(3);
        });

        it('should move focus to the section title when a retry from the out-of-date note succeeds', () => {
            setLoadedHistory(store, [createChangeRecordEntry({ id: 91 })]);
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('change-history-retry'));
            spectator.click(byTestId('change-history-retry'));

            setLoadedHistory(store, [createChangeRecordEntry({ id: 92 })]);
            spectator.detectChanges();

            const title = spectator.query(byTestId('change-history-title'));
            expect(spectator.query(byTestId('change-history-retry'))).not.toExist();
            expect(title).toHaveAttribute('tabindex', '-1');
            expect(document.activeElement).toBe(title);
        });

        it('should move focus to the section title when a retry after nothing could be loaded succeeds', () => {
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('change-history-retry'));
            spectator.click(byTestId('change-history-retry'));
            store.historyStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            setLoadedHistory(store, [createChangeRecordEntry({ id: 92 })]);
            spectator.detectChanges();

            expect(document.activeElement).toBe(spectator.query(byTestId('change-history-title')));
        });

        it('should read the page asked for again after a page change failed, then move focus', () => {
            setLoadedHistory(store, [createChangeRecordEntry({ id: 91 })], { total: 120, page: 1 });
            // Next was pressed and the second page could not be read.
            store.historyRequestedPage.set(2);
            store.historyStatus.set(ComponentStatus.ERROR);
            store.historyAnswers.update((answers) => answers + 1);
            spectator.detectChanges();
            store.loadHistory.mockClear();

            expect(spectator.query(byTestId('change-history-page'))).toContainText('Page 1');

            spectator.focus(byTestId('change-history-retry'));
            spectator.click(byTestId('change-history-retry'));

            expect(store.loadHistory).toHaveBeenCalledWith(2);

            setLoadedHistory(store, [createChangeRecordEntry({ id: 92 })], {
                total: 120,
                page: 2
            });
            spectator.detectChanges();

            expect(entry(92)).toExist();
            expect(spectator.query(byTestId('change-history-page'))).toContainText('Page 2');
            expect(document.activeElement).toBe(spectator.query(byTestId('change-history-title')));
        });

        it('should not move focus on a later reload when the retry itself failed', () => {
            setLoadedHistory(store, [createChangeRecordEntry({ id: 91 })]);
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('change-history-retry'));
            spectator.click(byTestId('change-history-retry'));
            // The retried read fails: the status stays ERROR.
            store.historyAnswers.update((answers) => answers + 1);
            spectator.detectChanges();
            (document.activeElement as HTMLElement).blur();

            // A later ordinary reload succeeds.
            setLoadedHistory(store, [createChangeRecordEntry({ id: 92 })]);
            spectator.detectChanges();

            expect(document.activeElement).not.toBe(
                spectator.query(byTestId('change-history-title'))
            );
        });

        it('should keep the entries and note that they are not current when a later read fails', () => {
            setLoadedHistory(store, [createChangeRecordEntry({ id: 91 })]);
            store.historyStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('change-history-entry-91'))).toExist();
            expect(spectator.query(byTestId('change-history-stale'))).toHaveText(
                'The record of changes could not be read again. It shows the last answer.'
            );
            expect(spectator.query(byTestId('change-history-error'))).not.toExist();
        });
    });

    describe('view output (FR-050)', () => {
        /** The link of an entry, as the address it opens. */
        function viewOutput(id: number): { link: HTMLAnchorElement; url: URL } {
            const link = inEntry(id, 'change-history-view-output') as HTMLAnchorElement;

            return { link, url: new URL(link.href) };
        }

        beforeEach(() => {
            // Newest first: a level change that ended, and a profile whose start is on a later page.
            setLoadedHistory(store, [
                createChangeRecordEntry({
                    id: 103,
                    changeId: 'c-lvl1',
                    action: 'LEVEL_REVERTED',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.content'],
                    at: '2026-12-09T14:30:00Z',
                    endsAt: null,
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 102,
                    changeId: 'c-lvl2',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.rendering'],
                    at: '2026-12-09T14:20:00Z',
                    endsAt: '2026-12-09T15:20:00Z',
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 101,
                    changeId: 'c-lvl1',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['com.dotcms.content'],
                    at: '2026-12-09T14:00:00Z',
                    endsAt: '2026-12-09T14:15:00Z',
                    previousEndsAt: null
                }),
                createChangeRecordEntry({
                    id: 100,
                    changeId: 'c-7f3e',
                    action: 'ENDED_BY_TIME',
                    origin: 'SYSTEM',
                    by: null,
                    at: '2026-12-09T13:30:00Z',
                    endsAt: '2026-12-09T13:30:00Z',
                    previousEndsAt: null
                })
            ]);
            spectator.detectChanges();
        });

        it('should open the Log viewer on the change’s names, from its start to its end', () => {
            for (const id of [101, 103]) {
                const { link, url } = viewOutput(id);

                expect(link).toHaveText('View output');
                expect(url.pathname).toBe('/observability-beta/logs');
                expect(url.searchParams.get('names')).toBe('com.dotcms.content');
                expect(url.searchParams.get('from')).toBe('2026-12-09T14:00:00Z');
                expect(url.searchParams.get('to')).toBe('2026-12-09T14:30:00Z');
            }
        });

        it('should call the root logger what the logger table calls it', () => {
            setLoadedHistory(store, [
                createChangeRecordEntry({
                    id: 103,
                    type: 'LEVEL',
                    profileId: null,
                    names: ['ROOT']
                })
            ]);
            spectator.detectChanges();

            const entry = spectator.query(byTestId('change-history-entry-103'));
            expect(entry).toContainText('Root logger');
            expect(entry).not.toContainText('ROOT');
            expect(viewOutput(103).link).toHaveAttribute(
                'aria-label',
                'View output of Root logger'
            );
        });

        it('should not narrow the Log viewer to a name for a root logger change', () => {
            setLoadedHistory(store, [
                createChangeRecordEntry({
                    id: 104,
                    changeId: 'c-root',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names: ['ROOT'],
                    at: '2026-12-09T14:40:00Z',
                    endsAt: '2026-12-09T15:40:00Z',
                    previousEndsAt: null
                })
            ]);
            spectator.detectChanges();

            const { url } = viewOutput(104);

            expect(url.searchParams.get('names') ?? '').toBe('');
            expect(url.searchParams.get('from')).toBe('2026-12-09T14:40:00Z');
        });

        it.each([
            ['the root logger among other names', ['com.dotcms.content', 'ROOT']],
            ['the root logger under its empty name', ['']]
        ])('should not narrow the Log viewer to a name for a change holding %s', (_case, names) => {
            setLoadedHistory(store, [
                createChangeRecordEntry({
                    id: 105,
                    changeId: 'c-root-2',
                    action: 'LEVEL_SET',
                    type: 'LEVEL',
                    profileId: null,
                    names,
                    at: '2026-12-09T14:40:00Z',
                    endsAt: null,
                    previousEndsAt: null
                })
            ]);
            spectator.detectChanges();

            const { url } = viewOutput(105);

            expect(url.searchParams.has('names')).toBe(false);
            expect(url.searchParams.get('from')).toBe('2026-12-09T14:40:00Z');
        });

        it('should leave the end open for a change that has not ended', () => {
            const { url } = viewOutput(102);

            expect(url.searchParams.get('names')).toBe('com.dotcms.rendering');
            expect(url.searchParams.get('from')).toBe('2026-12-09T14:20:00Z');
            expect(url.searchParams.has('to')).toBe(false);
        });

        it('should leave the start open when the change began on another page', () => {
            const { url } = viewOutput(100);

            expect(url.searchParams.get('names')).toBe(
                'com.dotcms.auth,com.dotcms.cms.login,com.dotcms.rest.WebResource'
            );
            expect(url.searchParams.has('from')).toBe(false);
            expect(url.searchParams.get('to')).toBe('2026-12-09T13:30:00Z');
        });

        it('should name what the link shows, for assistive technology', () => {
            expect(viewOutput(102).link).toHaveAttribute(
                'aria-label',
                'View output of com.dotcms.rendering'
            );
            expect(viewOutput(100).link).toHaveAttribute(
                'aria-label',
                'View output of Sign-in and authentication'
            );
        });
    });
});
