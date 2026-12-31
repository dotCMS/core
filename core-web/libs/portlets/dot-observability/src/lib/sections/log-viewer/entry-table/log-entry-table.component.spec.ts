import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';

import { DotLogEntryTableComponent } from './log-entry-table.component';

import { createLogEntry, createLogEntryRange, LOG_T0 } from '../../../testing/log-viewer.mocks';
import { createObservabilityMessageService } from '../../../testing/observability-messages.mock';

import type { LogEntry } from '../../../models/log-viewer.models';

/** The local time of a timestamp as yyyy-MM-dd HH:mm:ss.SSS, worked out from Date's own fields. */
function localTime(timestamp: number): string {
    const d = new Date(timestamp);
    const pad = (value: number, size = 2) => `${value}`.padStart(size, '0');

    return (
        `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ` +
        `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`
    );
}

describe('DotLogEntryTableComponent', () => {
    let spectator: Spectator<DotLogEntryTableComponent>;
    const sizes: Array<[string, PropertyDescriptor | undefined]> = [];

    const createComponent = createComponentFactory({
        component: DotLogEntryTableComponent,
        detectChanges: false,
        providers: [{ provide: DotMessageService, useFactory: createObservabilityMessageService }]
    });

    const ENTRIES: LogEntry[] = [
        createLogEntry({ seq: 1, level: 'INFO', message: 'Signed in' }),
        createLogEntry({
            seq: 2,
            level: 'ERROR',
            timestamp: LOG_T0 + 1,
            logger: 'com.example.Auth',
            thread: 'worker-2',
            message: 'Assertion rejected\nsecond line'
        }),
        createLogEntry({
            seq: 3,
            level: 'WARN',
            message: '<b>bold</b><img src=x onerror="window.hacked=1">',
            thrown: null
        }),
        createLogEntry({
            seq: 4,
            level: 'FATAL',
            message: 'Out of memory',
            thrown: 'java.lang.OutOfMemoryError: heap\n\tat x.Y.z(Y.java:1)'
        })
    ];

    function rows(): HTMLElement[] {
        return spectator.queryAll(byTestId('log-entry-row'));
    }

    function within(row: HTMLElement, testId: string): HTMLElement | null {
        return row.querySelector(`[data-testid="${testId}"]`);
    }

    function render(entries: LogEntry[] = ENTRIES, hasOlder = false): void {
        spectator.setInput('entries', entries);
        spectator.setInput('hasOlder', hasOlder);
        spectator.detectChanges();
    }

    beforeEach(() => {
        // jsdom has no layout; give the virtual scroller a viewport so it renders rows.
        for (const property of ['offsetHeight', 'clientHeight', 'offsetWidth', 'clientWidth']) {
            sizes.push([
                property,
                Object.getOwnPropertyDescriptor(HTMLElement.prototype, property)
            ]);
            Object.defineProperty(HTMLElement.prototype, property, {
                configurable: true,
                get: () => 800
            });
        }
        spectator = createComponent();
    });

    afterEach(() => {
        for (const [property, descriptor] of sizes.splice(0)) {
            if (descriptor) {
                Object.defineProperty(HTMLElement.prototype, property, descriptor);
            }
        }
    });

    describe('each row', () => {
        beforeEach(() => render());

        it('should show one row per entry, in the order given', () => {
            expect(rows()).toHaveLength(4);
        });

        it('should show the time in the browser time zone with milliseconds', () => {
            const time = within(rows()[0], 'log-entry-time');

            expect(time?.textContent?.trim()).toBe(localTime(LOG_T0));
            expect(time?.querySelector('time')?.getAttribute('datetime')).toBe(
                new Date(LOG_T0).toISOString()
            );
        });

        it('should show the level in words with an icon', () => {
            const level = within(rows()[1], 'log-entry-level');

            expect(level).toHaveText('ERROR');
            expect(level?.querySelector('[data-testid="log-entry-level-icon"]')).not.toBeNull();
        });

        it('should show the logger and the thread', () => {
            expect(within(rows()[1], 'log-entry-logger')).toHaveText('com.example.Auth');
            expect(within(rows()[1], 'log-entry-thread')).toHaveText('worker-2');
        });

        it('should show text exactly as written, never as markup', () => {
            const message = within(rows()[2], 'log-entry-message');

            expect(message?.textContent).toBe('<b>bold</b><img src=x onerror="window.hacked=1">');
            expect(message?.querySelector('b')).toBeNull();
            expect(message?.querySelector('img')).toBeNull();
        });

        it('should keep a multi-line message as one row showing its first line, marked as continuing', () => {
            expect(within(rows()[1], 'log-entry-message')?.textContent).toBe('Assertion rejected');
            expect(within(rows()[1], 'log-entry-continues')).not.toBeNull();
            expect(within(rows()[0], 'log-entry-continues')).toBeNull();
        });

        it('should mark an entry with a stack trace as continuing', () => {
            expect(within(rows()[3], 'log-entry-continues')).not.toBeNull();
        });
    });

    describe('keyboard', () => {
        beforeEach(() => render());

        it('should put only one row in the tab order', () => {
            expect(rows().map((row) => row.getAttribute('tabindex'))).toEqual([
                '0',
                '-1',
                '-1',
                '-1'
            ]);
        });

        it('should move focus and the tab stop with the arrow keys, Home and End', () => {
            rows()[0].focus();

            spectator.dispatchKeyboardEvent(rows()[0], 'keydown', 'ArrowDown');
            spectator.detectChanges();

            expect(document.activeElement).toBe(rows()[1]);
            expect(rows()[1].getAttribute('tabindex')).toBe('0');
            expect(rows()[0].getAttribute('tabindex')).toBe('-1');

            spectator.dispatchKeyboardEvent(rows()[1], 'keydown', 'End');
            spectator.detectChanges();
            expect(document.activeElement).toBe(rows()[3]);

            spectator.dispatchKeyboardEvent(rows()[3], 'keydown', 'Home');
            spectator.detectChanges();
            expect(document.activeElement).toBe(rows()[0]);

            spectator.dispatchKeyboardEvent(rows()[0], 'keydown', 'ArrowUp');
            spectator.detectChanges();
            expect(document.activeElement).toBe(rows()[0]);
        });

        it('should open the entry with Enter', () => {
            let opened: LogEntry | undefined;
            spectator
                .output('openEntry')
                .subscribe((entry: unknown) => (opened = entry as LogEntry));

            spectator.dispatchKeyboardEvent(rows()[1], 'keydown', 'Enter');

            expect(opened).toEqual(ENTRIES[1]);
        });

        it('should open the entry with a click', () => {
            let opened: LogEntry | undefined;
            spectator
                .output('openEntry')
                .subscribe((entry: unknown) => (opened = entry as LogEntry));

            spectator.click(rows()[3]);

            expect(opened).toEqual(ENTRIES[3]);
        });

        it('should keep the tab stop on the same entry when older entries are dropped from the front', () => {
            render(createLogEntryRange(1, 40));
            spectator.component.focusEntry(10);

            render(createLogEntryRange(6, 40));

            const tabbable = rows().filter((row) => row.getAttribute('tabindex') === '0');
            expect(tabbable).toHaveLength(1);
            expect(within(tabbable[0], 'log-entry-message')?.textContent).toContain('entry 10');
        });

        it('should keep the same entries in view when older entries are dropped from the front', () => {
            render(createLogEntryRange(1, 200));
            const viewport = spectator.query(byTestId('log-entry-viewport')) as HTMLElement;
            Object.defineProperty(viewport, 'scrollHeight', {
                configurable: true,
                get: () => 200 * 28
            });
            Object.defineProperty(viewport, 'scrollTop', {
                configurable: true,
                writable: true,
                value: 100 * 28
            });
            spectator.dispatchFakeEvent(viewport, 'scroll');

            render(createLogEntryRange(11, 200));

            expect(viewport.scrollTop).toBe(90 * 28);
        });

        it('should give the tab stop to the first rendered row when the active row has scrolled out of view', () => {
            render(createLogEntryRange(1, 200));
            const viewport = spectator.query(byTestId('log-entry-viewport')) as HTMLElement;
            Object.defineProperty(viewport, 'scrollTop', {
                configurable: true,
                writable: true,
                value: 150 * 28
            });

            spectator.dispatchFakeEvent(viewport, 'scroll');
            spectator.detectChanges();

            const tabbable = rows().filter((row) => row.getAttribute('tabindex') === '0');
            expect(tabbable).toHaveLength(1);
            expect(tabbable[0]).toBe(rows()[0]);
            expect(tabbable[0].getAttribute('data-row-index')).toBe('140');
        });

        it('should give focus back to the row of an entry', () => {
            spectator.component.focusEntry(3);

            expect(document.activeElement).toBe(rows()[2]);
            expect(rows()[2].getAttribute('tabindex')).toBe('0');
        });
    });

    describe('entries arriving anywhere in the list', () => {
        /** Renders entries 101 to 300 and scrolls the viewport, 800 high, to `scrollTop`. */
        function scrolledTo(scrollTop: number): HTMLElement {
            render(createLogEntryRange(101, 200));
            const viewport = spectator.query(byTestId('log-entry-viewport')) as HTMLElement;
            Object.defineProperty(viewport, 'scrollHeight', {
                configurable: true,
                get: () => spectator.component.entries().length * 28
            });
            Object.defineProperty(viewport, 'scrollTop', {
                configurable: true,
                writable: true,
                value: scrollTop
            });
            spectator.dispatchFakeEvent(viewport, 'scroll');

            return viewport;
        }

        /** The list with ten entries older than the first and five newer than the last. */
        function olderAndNewer(): LogEntry[] {
            return [
                ...createLogEntryRange(1, 10),
                ...createLogEntryRange(101, 200),
                ...createLogEntryRange(301, 5)
            ];
        }

        it('should stay at the bottom when older and newer entries arrive together', () => {
            const viewport = scrolledTo(200 * 28 - 800);

            render(olderAndNewer());

            expect(viewport.scrollTop).toBe(215 * 28);
        });

        it('should keep the entry being read in place when rows are put in above it', () => {
            // Row 100 of the list, entry 201, is at the top of the view.
            const viewport = scrolledTo(100 * 28);
            const entries = olderAndNewer();
            entries.splice(60, 0, ...createLogEntryRange(400, 3));

            render(entries);

            // Entry 201 now has 13 more rows above it.
            expect(viewport.scrollTop).toBe(113 * 28);
        });
    });

    describe('older entries', () => {
        it('should offer to load older entries when the server holds more', () => {
            render(ENTRIES, true);
            let asked = 0;
            spectator.output('loadOlder').subscribe(() => asked++);

            const button = spectator.query(byTestId('log-entry-load-older'));
            spectator.click(button?.querySelector('button') ?? (button as HTMLElement));

            expect(asked).toBe(1);
        });

        it('should not offer it when every matching entry is loaded', () => {
            render(ENTRIES, false);

            expect(spectator.query(byTestId('log-entry-load-older'))).toBeNull();
        });
    });

    describe('all nodes', () => {
        const FROM_TWO_NODES: LogEntry[] = [
            createLogEntry({ seq: 7, serverId: 'a', nodeName: 'node-1', message: 'on one' }),
            createLogEntry({ seq: 7, serverId: 'b', nodeName: 'node-2', message: 'on two' })
        ];

        it('should label each entry with its node, even when two nodes share a sequence number', () => {
            render(FROM_TWO_NODES);
            spectator.setInput('showNode', true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('log-entry-node-header'))).toHaveText('Node');
            expect(rows().map((row) => within(row, 'log-entry-node')?.textContent?.trim())).toEqual(
                ['node-1', 'node-2']
            );
        });

        it('should have no node column for this node alone', () => {
            render();

            expect(spectator.query(byTestId('log-entry-node-header'))).toBeNull();
            expect(spectator.query(byTestId('log-entry-node'))).toBeNull();
        });
    });
});
