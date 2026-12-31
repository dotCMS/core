import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';

import { LOG_FILTER_TEXT_DEBOUNCE_MS, DotLogFilterBarComponent } from './log-filter-bar.component';

import { createLogViewerFilter } from '../../../testing/log-viewer.mocks';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';

import type { LogViewerFilter } from '../../../models/log-viewer.models';

describe('DotLogFilterBarComponent', () => {
    let spectator: Spectator<DotLogFilterBarComponent>;
    let emitted: LogViewerFilter[];

    const createComponent = createComponentFactory({
        component: DotLogFilterBarComponent,
        detectChanges: false,
        providers: [{ provide: DotMessageService, useFactory: createObservabilityMessageService }]
    });

    function render(filter: LogViewerFilter = createLogViewerFilter()): void {
        spectator.setInput('filter', filter);
        spectator.detectChanges();
    }

    function chips(): HTMLElement[] {
        return spectator.queryAll(byTestId('log-filter-name-chip'));
    }

    function levelButton(label: string): HTMLElement {
        const found = Array.from(
            spectator.query(byTestId('log-filter-level'))?.querySelectorAll('button') ?? []
        ).find((button) => button.textContent?.trim() === label);
        expect(found).toBeDefined();

        return found as HTMLElement;
    }

    beforeEach(() => {
        vi.useFakeTimers();
        spectator = createComponent();
        emitted = [];
        spectator
            .output('filterChange')
            .subscribe((f: unknown) => emitted.push(f as LogViewerFilter));
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('minimum level', () => {
        it('should offer every level and Any', () => {
            render();

            for (const label of ['Any', 'TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL']) {
                expect(levelButton(label)).toBeTruthy();
            }
        });

        it('should change the filter when a level is chosen', () => {
            render();

            spectator.click(levelButton('WARN'));

            expect(emitted).toEqual([createLogViewerFilter({ level: 'WARN' })]);
        });
    });

    describe('logger or package', () => {
        it('should show every scoped name and part of a name as a removable chip', () => {
            render(createLogViewerFilter({ names: ['com.dotcms.auth'], logger: ['Saver'] }));

            expect(chips().map((chip) => chip.textContent?.trim())).toEqual([
                expect.stringContaining('com.dotcms.auth'),
                expect.stringContaining('Saver')
            ]);
        });

        it('should add what is typed as a part of a name on Enter', () => {
            render(createLogViewerFilter({ logger: ['auth'] }));

            const input = spectator.query(byTestId('log-filter-name-input')) as HTMLInputElement;
            spectator.typeInElement('Saver', input);
            spectator.dispatchKeyboardEvent(input, 'keydown', 'Enter');

            expect(emitted).toEqual([createLogViewerFilter({ logger: ['auth', 'Saver'] })]);
        });

        it('should not add an empty or repeated part', () => {
            render(createLogViewerFilter({ logger: ['auth'] }));

            const input = spectator.query(byTestId('log-filter-name-input')) as HTMLInputElement;
            spectator.typeInElement('  ', input);
            spectator.dispatchKeyboardEvent(input, 'keydown', 'Enter');
            spectator.typeInElement('auth', input);
            spectator.dispatchKeyboardEvent(input, 'keydown', 'Enter');

            expect(emitted).toEqual([]);
        });

        it('should remove a scoped name when its chip is removed', () => {
            render(createLogViewerFilter({ names: ['com.dotcms.auth', 'com.dotcms.rest'] }));

            const remove = chips()[0].querySelector(
                '[data-testid="log-filter-name-remove"]'
            ) as HTMLElement;
            spectator.click(remove);

            expect(emitted).toEqual([createLogViewerFilter({ names: ['com.dotcms.rest'] })]);
        });

        it('should name each remove button after its chip', () => {
            render(createLogViewerFilter({ names: ['com.dotcms.auth'] }));

            expect(
                chips()[0].querySelector('[data-testid="log-filter-name-remove"]')
            ).toHaveAttribute('aria-label', 'Remove com.dotcms.auth');
        });
    });

    describe('text', () => {
        it('should change the filter once typing pauses', () => {
            render();

            spectator.typeInElement('denied', byTestId('log-filter-text'));
            expect(emitted).toEqual([]);

            vi.advanceTimersByTime(LOG_FILTER_TEXT_DEBOUNCE_MS);

            expect(emitted).toEqual([createLogViewerFilter({ text: 'denied' })]);
        });

        it('should show the text from the address', () => {
            render(createLogViewerFilter({ text: 'from the link' }));

            expect(spectator.query(byTestId('log-filter-text'))).toHaveValue('from the link');
        });
    });

    describe('time range', () => {
        it('should read a start time as local time and send it as an ISO instant', () => {
            render();

            const from = spectator.query(byTestId('log-filter-from')) as HTMLInputElement;
            from.value = '2026-12-09T15:00';
            spectator.dispatchFakeEvent(from, 'change');

            expect(emitted).toEqual([
                createLogViewerFilter({ from: new Date(2026, 11, 9, 15, 0).toISOString() })
            ]);
        });

        it('should show and accept seconds, so a shared link keeps its exact range', () => {
            const range = {
                from: new Date(2026, 11, 9, 15, 4, 5).toISOString(),
                to: new Date(2026, 11, 9, 15, 4, 50).toISOString()
            };
            render(createLogViewerFilter(range));

            const from = spectator.query(byTestId('log-filter-from')) as HTMLInputElement;
            const to = spectator.query(byTestId('log-filter-to')) as HTMLInputElement;
            expect(new Date(from.value).toISOString()).toBe(range.from);
            expect(new Date(to.value).toISOString()).toBe(range.to);
            expect(from).toHaveAttribute('step', '1');
            expect(to).toHaveAttribute('step', '1');
        });

        it('should clear the end time when its field is emptied', () => {
            render(createLogViewerFilter({ to: '2026-12-09T15:00:00.000Z' }));

            const to = spectator.query(byTestId('log-filter-to')) as HTMLInputElement;
            to.value = '';
            spectator.dispatchFakeEvent(to, 'change');

            expect(emitted).toEqual([createLogViewerFilter({ to: null })]);
        });
    });

    describe('clear', () => {
        it('should clear every filter but keep following and the node choice', () => {
            render(
                createLogViewerFilter({
                    level: 'ERROR',
                    names: ['a'],
                    logger: ['b'],
                    text: 'c',
                    from: '2026-12-09T15:00:00.000Z',
                    follow: false
                })
            );

            const clear = spectator.query(byTestId('log-filter-clear'));
            spectator.click(clear?.querySelector('button') ?? (clear as HTMLElement));

            expect(emitted).toEqual([createLogViewerFilter({ follow: false })]);
        });
    });

    describe('labels', () => {
        it('should give every field an accessible name', () => {
            render();

            for (const id of [
                'log-filter-name-input',
                'log-filter-text',
                'log-filter-from',
                'log-filter-to'
            ]) {
                const field = spectator.query(byTestId(id)) as HTMLElement;
                const labelled =
                    field.getAttribute('aria-label') ||
                    (field.id && spectator.query(`label[for="${field.id}"]`));
                expect(labelled, id).toBeTruthy();
            }
            expect(spectator.query(byTestId('log-filter-level'))?.getAttribute('aria-label')).toBe(
                'Minimum level'
            );
        });
    });

    describe('nodes', () => {
        function nodeButton(label: string): HTMLElement {
            const found = Array.from(
                spectator.query(byTestId('log-filter-nodes'))?.querySelectorAll('button') ?? []
            ).find((button) => button.textContent?.trim() === label);
            expect(found).toBeDefined();

            return found as HTMLElement;
        }

        it('should offer this node, pressed by default, and all nodes', () => {
            render();

            expect(nodeButton('This node').getAttribute('aria-pressed')).toBe('true');
            expect(nodeButton('All nodes').getAttribute('aria-pressed')).toBe('false');
        });

        it('should emit the filter with all nodes, keeping the rest', () => {
            render(createLogViewerFilter({ level: 'WARN' }));

            spectator.click(nodeButton('All nodes'));

            expect(emitted).toEqual([createLogViewerFilter({ level: 'WARN', nodes: 'all' })]);
        });

        it('should fill only the chosen choice, also after it changes', () => {
            const filled = () =>
                spectator
                    .queryAll('[data-testid="log-filter-nodes"] button')
                    .filter((button) => !button.classList.contains('p-button-outlined'))
                    .map((button) => button.textContent?.trim());

            render();
            expect(filled()).toEqual(['This node']);

            render(createLogViewerFilter({ nodes: 'all' }));
            expect(filled()).toEqual(['All nodes']);
        });
    });

    describe('buttons', () => {
        it('should fill only the chosen level, also after the level changes', () => {
            const filled = () =>
                spectator
                    .queryAll('[data-testid="log-filter-level"] button')
                    .filter((button) => !button.classList.contains('p-button-outlined'))
                    .map((button) => button.textContent?.trim());

            render(createLogViewerFilter({ level: 'WARN' }));
            expect(filled()).toEqual(['WARN']);

            render();
            expect(filled()).toEqual(['Any']);
        });

        it('should not take focus when the page opens', () => {
            render();

            expect(spectator.query('[autofocus]')).not.toExist();
        });
    });
});
