import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityMetricValueComponent } from './metric-value.component';

import {
    createObservabilityMessageService,
    OBSERVABILITY_TEST_MESSAGES
} from '../../testing/observability-messages.mock';
import { createMetric, createMissingMetric } from '../../testing/observability.mocks';

import type { ObservabilityMetric } from '../../models/observability.models';

/**
 * One figure: its readable name, its value with the unit in the admin UI locale, and the period
 * it covers. A figure without a value says why, and never shows 0 in its place (FR-012, FR-013,
 * FR-040).
 */
describe('DotObservabilityMetricValueComponent', () => {
    let spectator: Spectator<DotObservabilityMetricValueComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityMetricValueComponent,
        detectChanges: false,
        providers: [{ provide: DotMessageService, useFactory: createObservabilityMessageService }]
    });

    // As after a page reload: only the signed-in user's language is known
    function render(metric: ObservabilityMetric, languageId = 'en_US'): void {
        spectator = createComponent({
            providers: [mockProvider(LoginService, { currentUserLanguageId: languageId })]
        });
        spectator.setInput('metric', metric);
        spectator.detectChanges();
    }

    function shownValue(): string {
        return spectator.query(byTestId('metric-value'))?.textContent?.trim() ?? '';
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-12-09T14:00:00Z'));
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    describe('name', () => {
        it('should show the readable name of the figure', () => {
            render(createMetric({ key: 'http.requests.perMinute', unit: 'PER_MINUTE' }));

            expect(spectator.query(byTestId('metric-label'))).toHaveText('Requests per minute');
        });

        it('should fall back to the key for a figure with no readable name', () => {
            render(createMetric({ key: 'plugin.figure' }));

            expect(spectator.query(byTestId('metric-label'))).toHaveText('plugin.figure');
        });
    });

    describe('figures without a value', () => {
        const CASES: [Exclude<ObservabilityMetric['state'], 'OK'>, string][] = [
            ['NOT_REPORTED', 'Not reported'],
            ['NOT_ENOUGH_DATA', 'Not enough data yet'],
            ['NO_TRAFFIC', 'No traffic'],
            ['NOT_APPLICABLE', 'Not applicable']
        ];

        for (const [state, words] of CASES) {
            it(`should say "${words}" for ${state} and never show 0`, () => {
                render(
                    createMissingMetric(state, {
                        key: 'http.errors.serverShare',
                        unit: 'PERCENT',
                        period: 'LAST_INTERVAL'
                    })
                );

                expect(spectator.query(byTestId('metric-state'))).toHaveText(words);
                expect(spectator.query(byTestId('metric-value'))).not.toExist();
                expect(spectator.element.textContent).not.toMatch(/(^|\D)0(\D|$)/);
            });
        }

        it('should say "Not reported" for a state value that is missing', () => {
            render(
                createMissingMetric('NOT_REPORTED', {
                    key: 'search.clusterState',
                    unit: 'STATE',
                    period: 'AS_OF_CHECK'
                })
            );

            expect(spectator.query(byTestId('metric-state'))).toHaveText('Not reported');
        });
    });

    describe('a real zero', () => {
        it('should show 0 when the node reports 0, so it differs from not reported', () => {
            render(createMetric({ key: 'db.connections.waiting', value: 0 }));

            expect(shownValue()).toBe('0');
            expect(spectator.query(byTestId('metric-state'))).not.toExist();
        });
    });

    describe('small nonzero values', () => {
        function percent(value: number): ObservabilityMetric {
            return createMetric({
                key: 'http.errors.serverShare',
                value,
                unit: 'PERCENT',
                period: 'LAST_INTERVAL',
                intervalSeconds: 61
            });
        }

        it('should show two decimals for a value that one decimal would round to zero', () => {
            render(percent(0.03));

            expect(shownValue()).toBe('0.03%');
        });

        it('should show "<0.01" for a value too small even for two decimals, never 0', () => {
            render(percent(0.004));

            expect(shownValue()).toBe('<0.01%');
        });

        it('should write the smallest shown value in the number format of the locale', () => {
            render(percent(0.004), 'de_DE');

            expect(shownValue()).toBe('<0,01%');
        });

        it('should keep one decimal from 0.05 up', () => {
            render(percent(0.06));

            expect(shownValue()).toBe('0.1%');
        });

        it('should still show a real zero as 0', () => {
            render(percent(0));

            expect(shownValue()).toBe('0%');
        });
    });

    describe('units, formatted for the locale', () => {
        it('should show a count as a grouped number', () => {
            render(createMetric({ key: 'sessions.active', value: 1234 }));

            expect(shownValue()).toBe('1,234');
        });

        it('should show a rate per minute', () => {
            render(
                createMetric({
                    key: 'http.requests.perMinute',
                    value: 604.2,
                    unit: 'PER_MINUTE',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 62
                })
            );

            expect(shownValue()).toBe('604.2 per minute');
        });

        it('should show a share as a percentage', () => {
            render(
                createMetric({
                    key: 'http.errors.serverShare',
                    value: 2.5,
                    unit: 'PERCENT',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 61
                })
            );

            expect(shownValue()).toBe('2.5%');
        });

        it('should show a duration in milliseconds', () => {
            render(
                createMetric({
                    key: 'http.responseTime.averageMs',
                    value: 84.6,
                    unit: 'MILLISECONDS',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 61
                })
            );

            expect(shownValue()).toBe('84.6 ms');
        });

        it('should show memory below a gigabyte in megabytes', () => {
            render(
                createMetric({ key: 'memory.heap.usedBytes', value: 536_870_912, unit: 'BYTES' })
            );

            expect(shownValue()).toBe('512 MB');
        });

        it('should show memory of a gigabyte or more in gigabytes', () => {
            render(
                createMetric({ key: 'memory.heap.usedBytes', value: 1_610_612_736, unit: 'BYTES' })
            );

            expect(shownValue()).toBe('1.5 GB');
        });

        it('should take the memory unit symbols from the messages, so they can be translated', () => {
            spectator = createComponent({
                providers: [
                    mockProvider(LoginService, { currentUserLanguageId: 'fr_FR' }),
                    {
                        provide: DotMessageService,
                        useValue: new MockDotMessageService({
                            ...OBSERVABILITY_TEST_MESSAGES,
                            'observability.metric.bytes.MB': '{0} Mo',
                            'observability.metric.bytes.GB': '{0} Go'
                        })
                    }
                ]
            });
            spectator.setInput(
                'metric',
                createMetric({ key: 'memory.heap.usedBytes', value: 1_610_612_736, unit: 'BYTES' })
            );
            spectator.detectChanges();

            expect(shownValue()).toBe('1,5 Go');
        });

        it('should show a named state in words', () => {
            render(
                createMetric({
                    key: 'search.clusterState',
                    value: null,
                    text: 'GREEN',
                    unit: 'STATE',
                    period: 'AS_OF_CHECK',
                    asOf: '2026-12-09T13:59:41Z'
                })
            );

            expect(shownValue()).toBe('Green');
        });

        it('should show a named state it has no words for as the server gave it', () => {
            render(
                createMetric({
                    key: 'search.clusterState',
                    value: null,
                    text: 'PURPLE',
                    unit: 'STATE',
                    period: 'AS_OF_CHECK',
                    asOf: '2026-12-09T13:59:41Z'
                })
            );

            expect(shownValue()).toBe('PURPLE');
        });

        it('should format numbers in German for a German user after a reload', () => {
            render(
                createMetric({
                    key: 'http.requests.perMinute',
                    value: 1234.5,
                    unit: 'PER_MINUTE',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 62
                }),
                'de_DE'
            );

            expect(shownValue()).toBe('1.234,5 per minute');
        });

        it('should format numbers for the browser locale when the language is not one Intl accepts', () => {
            const metric = createMetric({
                key: 'http.requests.perMinute',
                value: 1234.5,
                unit: 'PER_MINUTE',
                period: 'LAST_INTERVAL',
                intervalSeconds: 62
            });

            expect(() => render(metric, 'not a locale_!!')).not.toThrow();
            expect(shownValue()).toBe(
                `${new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 }).format(1234.5)} per minute`
            );
        });
    });

    describe('period', () => {
        it('should say "Now" for a current value', () => {
            render(createMetric({ key: 'db.connections.active', period: 'CURRENT' }));

            expect(spectator.query(byTestId('metric-period'))).toHaveText('Now');
        });

        it('should state the real interval of a rate', () => {
            render(
                createMetric({
                    key: 'http.requests.perMinute',
                    value: 604.2,
                    unit: 'PER_MINUTE',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 62
                })
            );

            expect(spectator.query(byTestId('metric-period'))).toHaveText('Last 62 seconds');
        });

        it('should state a shorter interval on a node that has just started', () => {
            render(
                createMetric({
                    key: 'http.requests.perMinute',
                    value: 300,
                    unit: 'PER_MINUTE',
                    period: 'LAST_INTERVAL',
                    intervalSeconds: 20
                })
            );

            expect(spectator.query(byTestId('metric-period'))).toHaveText('Last 20 seconds');
        });

        it('should label a total since the node started "Since start", never as current', () => {
            render(
                createMetric({
                    key: 'cache.invalidations.failed',
                    value: 3,
                    period: 'SINCE_START'
                })
            );

            const period = spectator.query(byTestId('metric-period'));
            expect(period).toHaveText('Since start');
            expect(period).not.toContainText('Now');
            expect(period).not.toContainText('Last');
        });

        it('should say a value from a health check is as of the check, with its time', () => {
            render(
                createMetric({
                    key: 'search.clusterState',
                    value: null,
                    text: 'GREEN',
                    unit: 'STATE',
                    period: 'AS_OF_CHECK',
                    asOf: '2026-12-09T13:59:41Z'
                })
            );

            const period = spectator.query(byTestId('metric-period'));
            expect(period).toContainText('As of the last check');
            expect(period?.querySelector('time')).toHaveAttribute(
                'datetime',
                '2026-12-09T13:59:41Z'
            );
        });

        it('should not state an interval the server did not give', () => {
            render(
                createMissingMetric('NOT_ENOUGH_DATA', {
                    key: 'http.requests.perMinute',
                    unit: 'PER_MINUTE',
                    period: 'LAST_INTERVAL'
                })
            );

            expect(spectator.element).not.toContainText('null');
            expect(spectator.element).not.toContainText('{0}');
        });
    });

    describe('named states', () => {
        function stateMetric(text: string): ObservabilityMetric {
            return createMetric({
                key: 'search.clusterState',
                value: null,
                text,
                unit: 'STATE',
                period: 'AS_OF_CHECK',
                asOf: '2026-12-09T13:59:41Z'
            });
        }

        /**
         * Renders once, then shows each named state in turn, and returns each one's icon name,
         * or null when it has no icon. Read in the loop because Angular reuses the element.
         */
        function stateIconNames(...texts: string[]): (string | null)[] {
            render(stateMetric(texts[0]));

            return texts.map((text) => {
                spectator.setInput('metric', stateMetric(text));
                spectator.detectChanges();

                return spectator.query(byTestId('metric-state-icon'))?.textContent?.trim() ?? null;
            });
        }

        it('should show an icon whose shape differs for each cluster state, so colour is never the only cue', () => {
            const shapes = stateIconNames('GREEN', 'YELLOW', 'RED');

            expect(shapes).not.toContain(null);

            expect(new Set(shapes).size).toBe(3);
        });

        it('should show different icons for reachable and unreachable', () => {
            const shapes = stateIconNames('REACHABLE', 'UNREACHABLE');

            expect(shapes[0]).toBeTruthy();
            expect(shapes[1]).toBeTruthy();
            expect(shapes[0]).not.toBe(shapes[1]);
        });

        it('should hide the icon from screen readers because the word carries the meaning', () => {
            render(stateMetric('GREEN'));

            expect(spectator.query(byTestId('metric-state-icon'))).toHaveAttribute(
                'aria-hidden',
                'true'
            );
        });

        it('should show no icon for a state it has no words for', () => {
            render(stateMetric('PURPLE'));

            expect(spectator.query(byTestId('metric-state-icon'))).not.toExist();
        });
    });
});
