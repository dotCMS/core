import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Clipboard } from '@angular/cdk/clipboard';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { ConfirmationService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { ComponentStatus } from '@dotcms/dotcms-models';

import {
    DotObservabilityLoggerTableComponent,
    LOGGER_SEARCH_DEBOUNCE_MS
} from './logger-table.component';

import { ObservabilityStore } from '../../../store/observability.store';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock,
    setLoadedLoggers
} from '../../../testing/observability-store.mock';
import {
    createConfirmation,
    createLevelChange,
    createLoggerState,
    createNodeConfirmation
} from '../../../testing/observability.mocks';

const NOW = new Date('2026-12-09T14:01:00Z');

describe('DotObservabilityLoggerTableComponent', () => {
    let spectator: Spectator<DotObservabilityLoggerTableComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityLoggerTableComponent,
        detectChanges: false,
        providers: [
            provideNoopAnimations(),
            ConfirmationService,
            mockProvider(Clipboard),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(NOW);
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    function row(name: string): HTMLElement | null {
        return spectator.query(byTestId(`logger-table-row-${name}`));
    }

    function inRow(name: string, testId: string): HTMLElement | null {
        return row(name)?.querySelector(`[data-testid="${testId}"]`) ?? null;
    }

    function search(text: string): void {
        spectator.typeInElement(text, byTestId('logger-table-search'));
        spectator.detectChanges();
    }

    describe('returning focus when the search replaced the row that opened the dialog', () => {
        const LOGGER = createLoggerState({ name: 'com.dotcms.content' });

        /** Opens the dialog while a search waits, then lets the search swap the rows for the skeleton. */
        function openDuringSearch(): void {
            setLoadedLoggers(store, [LOGGER]);
            spectator.detectChanges();
            search('content');
            const opener = inRow(LOGGER.name, 'logger-table-set-level') as HTMLElement;
            opener.focus();
            spectator.click(opener);
            vi.advanceTimersByTime(LOGGER_SEARCH_DEBOUNCE_MS);
            store.loggers.set([]);
            store.loggersStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();
        }

        function closeDialog(): void {
            spectator.click(
                spectator.query(byTestId('level-dialog-cancel'), { root: true }) as HTMLElement
            );
            spectator.detectChanges();
            vi.advanceTimersByTime(1000);
            spectator.detectChanges();
        }

        it('should focus the same logger’s Set level control', () => {
            openDuringSearch();
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.auth' }), LOGGER]);
            spectator.detectChanges();

            closeDialog();

            expect(document.activeElement).toBe(inRow(LOGGER.name, 'logger-table-set-level'));
        });

        it('should wait for the rows when the dialog closes before they arrive', () => {
            openDuringSearch();
            closeDialog();

            setLoadedLoggers(store, [LOGGER]);
            spectator.detectChanges();

            expect(document.activeElement).toBe(inRow(LOGGER.name, 'logger-table-set-level'));
        });

        it('should focus the search box when the logger is no longer listed', () => {
            openDuringSearch();
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.auth' })]);
            spectator.detectChanges();

            closeDialog();

            expect(document.activeElement).toBe(spectator.query(byTestId('logger-table-search')));
        });

        it('should leave focus where the person moved it while the rows load', () => {
            openDuringSearch();
            closeDialog();
            const box = spectator.query(byTestId('logger-table-search')) as HTMLElement;
            box.focus();

            setLoadedLoggers(store, [LOGGER]);
            spectator.detectChanges();

            expect(document.activeElement).toBe(box);
        });
    });

    describe('search', () => {
        it('should list the loggers when it opens', () => {
            spectator.detectChanges();

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: '', page: 1 });
        });

        it('should read the same search again when it opens after an earlier visit', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.content' })], {
                total: 60,
                page: 2,
                filter: 'content'
            });
            spectator.fixture.destroy();
            store.searchLoggers.mockClear();

            spectator = createComponent();

            expect(store.searchLoggers).toHaveBeenCalledTimes(1);
            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: 'content', page: 2 });

            spectator.detectChanges();
            expect(spectator.query(byTestId('logger-table-search'))).toHaveValue('content');
        });

        it('should give the search box a label', () => {
            spectator.detectChanges();

            const input = spectator.query(byTestId('logger-table-search'));
            const label = spectator.query(`label[for="${input?.id}"]`);
            expect(input?.id).toBeTruthy();
            expect(label).toHaveText('Find a logger by part of its name');
        });

        it('should limit the search box to the 300 characters the server accepts', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-search'))).toHaveAttribute(
                'maxlength',
                '300'
            );
        });

        it('should search by part of a name 300 ms after typing stops', () => {
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            search('cont');
            vi.advanceTimersByTime(100);
            search('content.busi');
            vi.advanceTimersByTime(299);

            expect(store.searchLoggers).not.toHaveBeenCalled();

            vi.advanceTimersByTime(1);

            expect(store.searchLoggers).toHaveBeenCalledTimes(1);
            expect(store.searchLoggers).toHaveBeenCalledWith({
                filter: 'content.busi',
                page: 1
            });
        });
    });

    describe('rows', () => {
        beforeEach(() => {
            setLoadedLoggers(store, [
                createLoggerState({ name: 'com.dotcms.rendering' }),
                createLoggerState({
                    name: 'com.dotcms.content.business',
                    level: 'DEBUG',
                    ownLevel: 'DEBUG',
                    source: 'PROFILE',
                    profileId: 'sign-in',
                    changeId: 'c-7f3e'
                }),
                createLoggerState({
                    name: 'com.dotcms.content.business.ContentletJsonHelper',
                    level: 'DEBUG',
                    ownLevel: null,
                    source: 'INHERITED',
                    inheritedFrom: 'com.dotcms.content.business'
                }),
                createLoggerState({
                    name: 'com.dotcms.workflow',
                    level: 'WARN',
                    ownLevel: 'WARN',
                    source: 'PERSON',
                    changeId: 'c-lvl9'
                }),
                // The service has already turned the server's empty root name into ROOT.
                createLoggerState({ name: 'ROOT', level: 'WARN', ownLevel: 'WARN' }),
                createLoggerState({ name: 'com.dotcms.security', protected: true })
            ]);
            spectator.detectChanges();
        });

        it('should show each logger’s level', () => {
            expect(inRow('com.dotcms.rendering', 'logger-table-level')).toHaveText('INFO');
            expect(inRow('com.dotcms.content.business', 'logger-table-level')).toHaveText('DEBUG');
        });

        it('should say in words where each level comes from', () => {
            expect(inRow('com.dotcms.rendering', 'logger-table-source')).toHaveText(
                'Configuration'
            );
            expect(inRow('com.dotcms.content.business', 'logger-table-source')).toHaveText(
                'Profile'
            );
            expect(inRow('com.dotcms.workflow', 'logger-table-source')).toHaveText(
                'Set by a person'
            );
        });

        it('should name the logger an inherited level comes from', () => {
            const source = inRow(
                'com.dotcms.content.business.ContentletJsonHelper',
                'logger-table-source'
            );

            expect(source).toContainText('Inherited');
            expect(source).toContainText('from com.dotcms.content.business');
        });

        it('should note that a logger is held by a profile and that a level set here wins', () => {
            const note = inRow('com.dotcms.content.business', 'logger-table-profile-note');

            expect(note).toContainText('Held by the Sign-in and authentication profile');
            expect(note).toContainText('the profile will not change it back');
            expect(inRow('com.dotcms.rendering', 'logger-table-profile-note')).not.toExist();
        });

        it('should show a readable name first, with the technical name and a copy button', () => {
            const name = 'com.dotcms.content.business.ContentletJsonHelper';

            expect(inRow(name, 'copy-name-label')).toHaveText('ContentletJsonHelper');
            expect(inRow(name, 'copy-name-technical')).toHaveText(name);

            spectator.click(inRow(name, 'copy-name-button') as HTMLElement);

            expect(spectator.inject(Clipboard).copy).toHaveBeenCalledWith(name);
        });

        it('should call the root logger by name', () => {
            expect(inRow('ROOT', 'copy-name-label')).toHaveText('Root logger');
            expect(inRow('ROOT', 'copy-name-technical')).toHaveText('ROOT');
        });

        it('should mark a protected logger and disable its level action with the reason', () => {
            const action = inRow('com.dotcms.security', 'logger-table-set-level');
            const reasonId = action?.getAttribute('aria-describedby');

            expect(inRow('com.dotcms.security', 'logger-table-protected')).toHaveText('Protected');
            expect(action).toBeDisabled();
            expect(reasonId).toBeTruthy();
            expect(spectator.query(`[id="${reasonId}"]`)).toHaveText(
                'This logger writes the security, admin or activity lines and cannot be changed.'
            );
            expect(inRow('com.dotcms.rendering', 'logger-table-set-level')).not.toBeDisabled();
        });

        it('should open the level dialog for the root logger with ROOT and its confirmation', () => {
            spectator.click(inRow('ROOT', 'logger-table-set-level') as HTMLElement);
            spectator.detectChanges();

            expect(spectator.query('[role="dialog"]', { root: true })).toContainText(
                'Set the level of Root logger'
            );
        });

        it('should name the root logger in words on its action and where a level comes from', () => {
            setLoadedLoggers(store, [
                createLoggerState({ name: 'ROOT' }),
                createLoggerState({ source: 'INHERITED', ownLevel: null, inheritedFrom: 'ROOT' })
            ]);
            spectator.detectChanges();

            expect(inRow('ROOT', 'logger-table-set-level')).toHaveAttribute(
                'aria-label',
                'Set level of Root logger'
            );
            expect(inRow('com.dotcms.rendering', 'logger-table-source')).toContainText(
                'from Root logger'
            );
        });

        it('should give each level action an accessible name with the logger', () => {
            expect(inRow('com.dotcms.rendering', 'logger-table-set-level')).toHaveAttribute(
                'aria-label',
                'Set level of com.dotcms.rendering'
            );
        });

        it('should open the level dialog for the logger chosen', () => {
            spectator.click(inRow('com.dotcms.rendering', 'logger-table-set-level') as HTMLElement);
            spectator.detectChanges();

            const dialog = spectator.query('[role="dialog"]', { root: true });
            expect(dialog).toContainText('Set the level of com.dotcms.rendering');
            expect(dialog).toContainText('Current level: INFO');
        });
    });

    describe('a name with no logger yet', () => {
        beforeEach(() => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.newpkg' })], {
                filter: 'com.dotcms.newpkg.NotLoggedYet'
            });
            spectator.detectChanges();
        });

        it('should offer to set a level for a typed name that is not listed', () => {
            search('com.dotcms.newpkg.NotLoggedYet');

            expect(spectator.query(byTestId('logger-table-set-typed'))).toHaveText(
                'Set a level for com.dotcms.newpkg.NotLoggedYet'
            );
        });

        it('should open the level dialog for the typed name', () => {
            search('com.dotcms.newpkg.NotLoggedYet');
            spectator.click(byTestId('logger-table-set-typed'));
            spectator.detectChanges();

            expect(spectator.query('[role="dialog"]', { root: true })).toContainText(
                'Set the level of com.dotcms.newpkg.NotLoggedYet'
            );
        });

        it('should not offer it for a listed name', () => {
            search('com.dotcms.newpkg');

            expect(spectator.query(byTestId('logger-table-set-typed'))).not.toExist();
        });

        it('should not offer it for text that is not a logger name', () => {
            search('content business');

            expect(spectator.query(byTestId('logger-table-set-typed'))).not.toExist();
        });
    });

    describe('paging', () => {
        it('should say which page is shown and move to the next one with the same filter', () => {
            setLoadedLoggers(store, [createLoggerState()], { total: 120, filter: 'content' });
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            expect(spectator.query(byTestId('logger-table-page'))).toHaveText('Page 1 of 3');
            expect(spectator.query(byTestId('logger-table-previous'))).toBeDisabled();

            spectator.click(byTestId('logger-table-next'));

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: 'content', page: 2 });
        });

        it('should disable the next page on the last one', () => {
            setLoadedLoggers(store, [createLoggerState()], { total: 120, page: 3 });
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-next'))).toBeDisabled();
            expect(spectator.query(byTestId('logger-table-previous'))).not.toBeDisabled();
        });

        /** What the store does on a page change: the rows go and the new page loads. */
        function turnTo(page: number): void {
            store.loggers.set([]);
            store.loggersPage.set(page);
            store.loggersStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();
        }

        it('should keep focus on Next while the next page loads and after it arrives', () => {
            setLoadedLoggers(store, [createLoggerState()], { total: 120, filter: 'content' });
            spectator.detectChanges();
            const next = spectator.query(byTestId('logger-table-next')) as HTMLElement;
            spectator.focus(next);

            spectator.click(next);
            turnTo(2);

            expect(document.activeElement).toBe(next);
            expect(next).not.toBeDisabled();

            setLoadedLoggers(store, [createLoggerState()], {
                total: 120,
                page: 2,
                filter: 'content'
            });
            spectator.detectChanges();

            expect(document.activeElement).toBe(next);
        });

        it('should move focus from Next to Previous on reaching the last page', () => {
            setLoadedLoggers(store, [createLoggerState()], { total: 120, page: 2 });
            spectator.detectChanges();
            const next = spectator.query(byTestId('logger-table-next')) as HTMLElement;
            spectator.focus(next);

            spectator.click(next);
            turnTo(3);

            expect(next).toBeDisabled();
            expect(document.activeElement).toBe(spectator.query(byTestId('logger-table-previous')));
        });

        it('should move focus from Previous to Next on reaching the first page', () => {
            setLoadedLoggers(store, [createLoggerState()], { total: 120, page: 2 });
            spectator.detectChanges();
            const previous = spectator.query(byTestId('logger-table-previous')) as HTMLElement;
            spectator.focus(previous);

            spectator.click(previous);
            turnTo(1);

            expect(previous).toBeDisabled();
            expect(document.activeElement).toBe(spectator.query(byTestId('logger-table-next')));
        });

        it('should keep the pager on a page past the last when the total shrank', () => {
            setLoadedLoggers(store, [], { total: 60, page: 4 });
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-page'))).toHaveText('Page 4 of 4');
            expect(spectator.query(byTestId('logger-table-next'))).toBeDisabled();
        });

        it('should go back to the last page that has loggers from an empty page', () => {
            setLoadedLoggers(store, [], { total: 60, page: 4 });
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            spectator.click(byTestId('logger-table-previous'));

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: '', page: 2 });
        });

        it('should keep the pager when nothing is left and a later page is shown', () => {
            setLoadedLoggers(store, [], { total: 0, page: 2 });
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            spectator.click(byTestId('logger-table-previous'));

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: '', page: 1 });
        });

        it('should not page a single page of loggers', () => {
            setLoadedLoggers(store, [createLoggerState()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-page'))).not.toExist();
        });
    });

    describe('states', () => {
        it('should show loading while the first search waits', () => {
            store.loggersStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-loading'))).toExist();
            expect(spectator.query(byTestId('logger-table-empty'))).not.toExist();
        });

        it('should say when no logger matches', () => {
            setLoadedLoggers(store, []);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-empty'))).toHaveText(
                'No logger matches.'
            );
        });

        it('should say when the loggers could not be loaded', () => {
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(spectator.query(byTestId('logger-table-error'))).toHaveText(
                'Loggers could not be loaded.'
            );
            expect(spectator.query(byTestId('logger-table-search'))).toExist();
        });

        it('should offer to try again with the same search when nothing could be loaded', () => {
            store.loggersFilter.set('content');
            store.loggersPage.set(2);
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            spectator.click(byTestId('logger-table-retry'));

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: 'content', page: 2 });
        });

        it('should offer to try again with the same search when a later read fails', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.rendering' })], {
                total: 60,
                page: 2,
                filter: 'rendering'
            });
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            store.searchLoggers.mockClear();

            spectator.click(byTestId('logger-table-retry'));

            expect(store.searchLoggers).toHaveBeenCalledWith({ filter: 'rendering', page: 2 });
        });

        it('should move focus to the section title when a retry from the out-of-date note succeeds', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.rendering' })]);
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('logger-table-retry'));
            spectator.click(byTestId('logger-table-retry'));

            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.content' })]);
            spectator.detectChanges();

            const title = spectator.query(byTestId('logger-table-title'));
            expect(spectator.query(byTestId('logger-table-retry'))).not.toExist();
            expect(title).toHaveAttribute('tabindex', '-1');
            expect(document.activeElement).toBe(title);
        });

        it('should move focus to the section title when a retry after nothing could be loaded succeeds', () => {
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('logger-table-retry'));
            spectator.click(byTestId('logger-table-retry'));
            store.loggersStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();

            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.content' })]);
            spectator.detectChanges();

            expect(document.activeElement).toBe(spectator.query(byTestId('logger-table-title')));
        });

        it('should not move focus on a later reload when the retry itself failed', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.rendering' })]);
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('logger-table-retry'));
            spectator.click(byTestId('logger-table-retry'));
            // The retried read fails: the status stays ERROR.
            store.loggersAnswers.update((answers) => answers + 1);
            spectator.detectChanges();
            const searchBox = spectator.query(byTestId('logger-table-search')) as HTMLElement;
            searchBox.focus();
            searchBox.blur();

            // A later ordinary reload succeeds.
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.content' })]);
            spectator.detectChanges();

            expect(document.activeElement).not.toBe(
                spectator.query(byTestId('logger-table-title'))
            );
        });

        it('should leave focus where it was moved while a retry from the out-of-date note waits', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.rendering' })]);
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();
            spectator.focus(byTestId('logger-table-retry'));
            spectator.click(byTestId('logger-table-retry'));
            const searchBox = spectator.query(byTestId('logger-table-search')) as HTMLElement;
            searchBox.focus();

            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.content' })]);
            spectator.detectChanges();

            expect(document.activeElement).toBe(searchBox);
        });

        it('should keep the rows and note that they are not current when a later read fails', () => {
            setLoadedLoggers(store, [createLoggerState({ name: 'com.dotcms.rendering' })]);
            store.loggersStatus.set(ComponentStatus.ERROR);
            spectator.detectChanges();

            expect(row('com.dotcms.rendering')).toExist();
            expect(spectator.query(byTestId('logger-table-stale'))).toHaveText(
                'Loggers could not be read again. The list shows the last answer.'
            );
            expect(spectator.query(byTestId('logger-table-error'))).not.toExist();
        });
    });

    describe('notice after a level change', () => {
        const timed = createLevelChange({
            confirmation: createConfirmation({ changeId: 'c-lvl1' })
        });

        it('should show nothing until a level is set', () => {
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice'))).not.toExist();
        });

        it('should state the change, how long it lasts and the node confirmations', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toHaveAttribute('role', 'status');
            expect(notice).toContainText('com.dotcms.content set to DEBUG for 15 minutes.');
            expect(notice).toContainText('Confirmed on all 2 nodes.');
        });

        it('should name one minute in the singular', () => {
            store.levelNotice.set(
                createLevelChange({
                    createdAt: '2026-12-09T14:00:00Z',
                    endsAt: '2026-12-09T14:01:00Z'
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice'))).toContainText(
                'com.dotcms.content set to DEBUG for 1 minute.'
            );
        });

        it('should call the root logger what the table and the dialog call it', () => {
            store.levelNotice.set(createLevelChange({ names: ['ROOT'], level: 'WARN' }));
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toContainText('Root logger set to WARN');
            expect(notice).not.toContainText('ROOT');
        });

        it('should say no node has confirmed when the change asked no node', () => {
            store.levelNotice.set(
                createLevelChange({
                    confirmation: createConfirmation({
                        changeId: 'c-lvl1',
                        requested: 0,
                        confirmed: 0,
                        complete: false,
                        nodes: []
                    })
                })
            );
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toContainText('No node has confirmed the change yet.');
            expect(notice).not.toContainText('Confirmed on all');
        });

        it('should say an untimed change lasts until restart and belongs in the logging configuration', () => {
            store.levelNotice.set(
                createLevelChange({
                    names: ['com.dotcms.rendering'],
                    level: 'WARN',
                    endsAt: null,
                    confirmation: createConfirmation({ changeId: 'c-lvl1' })
                })
            );
            store.levelNoticeMessages.set([
                'This change lasts until it is changed back or the node restarts. A lasting change belongs in the logging configuration.'
            ]);
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toContainText('com.dotcms.rendering set to WARN until restart.');
            expect(notice).toContainText('A lasting change belongs in the logging configuration.');
        });

        it('should show the notes the server sent with the change', () => {
            store.levelNotice.set(timed);
            store.levelNoticeMessages.set([
                'The security, admin and activity loggers were left unchanged.'
            ]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice'))).toContainText(
                'The security, admin and activity loggers were left unchanged.'
            );
        });

        it('should say once that an untimed change lasts until restart', () => {
            const untilRestart =
                'This change lasts until it is changed back or the node restarts. A lasting change belongs in the logging configuration.';
            store.levelNotice.set(
                createLevelChange({
                    names: ['com.dotcms.rendering'],
                    level: 'WARN',
                    endsAt: null,
                    confirmation: createConfirmation({ changeId: 'c-lvl1' })
                })
            );
            store.levelNoticeMessages.set([untilRestart]);
            spectator.detectChanges();

            const text = spectator.query(byTestId('level-notice'))?.textContent ?? '';
            expect(text.split(untilRestart).length - 1).toBe(1);
        });

        it('should name the nodes that did not confirm', () => {
            store.levelNotice.set(
                createLevelChange({
                    confirmation: createConfirmation({
                        changeId: 'c-lvl1',
                        confirmed: 1,
                        complete: false,
                        nodes: [
                            createNodeConfirmation(),
                            createNodeConfirmation({
                                serverId: 'e5f6a7b8',
                                name: 'dotcms-node-2',
                                self: false,
                                state: 'NOT_CONFIRMED',
                                confirmedAt: null
                            })
                        ]
                    })
                })
            );
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toContainText('1 of 2 nodes confirmed.');
            expect(notice).toContainText('Not confirmed: dotcms-node-2');
        });

        it('should undo the change', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();

            spectator.click(byTestId('level-notice-undo'));

            expect(store.undoLevel).toHaveBeenCalledWith('c-lvl1');
        });

        it('should move focus to the notice once the undo is done', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();
            spectator.focus(byTestId('level-notice-undo'));
            spectator.click(byTestId('level-notice-undo'));

            store.levelNotice.set(
                createLevelChange({
                    state: 'TURNED_OFF',
                    confirmation: createConfirmation({ changeId: 'c-lvl1' })
                })
            );
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toHaveAttribute('tabindex', '-1');
            expect(document.activeElement).toBe(notice);
        });

        it('should leave focus where it is when the notice ends after the person moved on', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();
            spectator.focus(byTestId('level-notice-undo'));
            spectator.click(byTestId('level-notice-undo'));
            // The undo was refused with a generic error; the person goes on to search.
            store.levelNoticeErrorKey.set('observability.logging.error.generic');
            spectator.detectChanges();
            const searchBox = spectator.query(byTestId('logger-table-search')) as HTMLElement;
            spectator.focus(searchBox);

            // A later read of the active changes finds that the change has ended.
            store.levelNotice.set(
                createLevelChange({
                    state: 'ENDED_BY_TIME',
                    confirmation: createConfirmation({ changeId: 'c-lvl1' })
                })
            );
            spectator.detectChanges();

            expect(document.activeElement).toBe(searchBox);
        });

        it('should not offer Undo twice while the undo is saved', () => {
            store.levelNotice.set(timed);
            store.levelUndoing.set('c-lvl1');
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice-undo'))).toBeDisabled();
        });

        it('should name the nodes that restarted after the change was made', () => {
            store.levelNotice.set(
                createLevelChange({
                    endsAt: null,
                    confirmation: createConfirmation({
                        changeId: 'c-lvl1',
                        requested: 1,
                        confirmed: 1,
                        complete: true,
                        nodes: [
                            createNodeConfirmation(),
                            createNodeConfirmation({
                                serverId: 'e5f6a7b8',
                                name: 'dotcms-node-3',
                                self: false,
                                state: 'RESTARTED',
                                confirmedAt: null
                            })
                        ]
                    })
                })
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice'))).toContainText(
                'Restarted since the change, which ended there: dotcms-node-3'
            );
        });

        describe('confirmations', () => {
            const partial = createLevelChange({
                confirmation: createConfirmation({
                    changeId: 'c-lvl1',
                    confirmed: 1,
                    complete: false,
                    nodes: [
                        createNodeConfirmation(),
                        createNodeConfirmation({
                            serverId: 'e5f6a7b8',
                            name: 'dotcms-node-2',
                            self: false,
                            state: 'NOT_CONFIRMED',
                            confirmedAt: null
                        })
                    ]
                })
            });

            it('should offer to check the confirmations again when some nodes have not confirmed', () => {
                store.levelNotice.set(partial);
                spectator.detectChanges();

                const button = spectator.query(byTestId('level-notice-recheck'));
                expect(button).toHaveText('Check confirmations again');

                spectator.click(button as HTMLElement);

                expect(store.recheckLevelNotice).toHaveBeenCalledWith('c-lvl1');
            });

            it('should offer it after an undo that not every node has confirmed', () => {
                store.levelNotice.set({ ...partial, state: 'TURNED_OFF' });
                spectator.detectChanges();

                expect(spectator.query(byTestId('level-notice-recheck'))).toExist();
            });

            it('should not offer it when every node has confirmed', () => {
                store.levelNotice.set(timed);
                spectator.detectChanges();

                expect(spectator.query(byTestId('level-notice-recheck'))).not.toExist();
            });
        });

        it('should stay on screen with no timer', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();

            vi.advanceTimersByTime(10 * 60_000);
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice-undo'))).toExist();
            expect(store.dismissLevelNotice).not.toHaveBeenCalled();
        });

        it('should be dismissed on request', () => {
            store.levelNotice.set(timed);
            spectator.detectChanges();

            spectator.click(byTestId('level-notice-dismiss'));

            expect(store.dismissLevelNotice).toHaveBeenCalled();
        });

        it('should say the change was undone, with the confirmations, and offer no Undo after', () => {
            store.levelNotice.set(
                createLevelChange({
                    state: 'TURNED_OFF',
                    confirmation: createConfirmation({ changeId: 'c-lvl1' })
                })
            );
            spectator.detectChanges();

            const notice = spectator.query(byTestId('level-notice'));
            expect(notice).toContainText('com.dotcms.content is back to its previous level.');
            expect(notice).toContainText('Confirmed on all 2 nodes.');
            expect(spectator.query(byTestId('level-notice-undo'))).not.toExist();
        });

        it('should show a refused undo as translated text', () => {
            store.levelNotice.set(timed);
            store.levelNoticeErrorKey.set('observability.error.CHANGE_NOT_ACTIVE');
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice-error'))).toHaveText(
                'This logging change has already ended.'
            );
        });

        it('should name the change in a refused undo that takes it', () => {
            store.levelNotice.set(timed);
            store.levelNoticeErrorKey.set('observability.error.CHANGE_NOT_FOUND');
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice-error'))).toHaveText(
                'There is no logging change with the id c-lvl1.'
            );
        });

        it('should not show a refusal from the level dialog or a profile action in the notice', () => {
            store.levelNotice.set(timed);
            store.loggingErrorKey.set('observability.error.PROTECTED_LOGGER');
            spectator.detectChanges();

            expect(spectator.query(byTestId('level-notice-error'))).not.toExist();
        });
    });
});
