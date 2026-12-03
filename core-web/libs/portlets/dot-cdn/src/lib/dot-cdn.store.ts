import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { format, subDays } from 'date-fns';
import { combineLatest, EMPTY, Observable, of } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';

import { catchError, filter, finalize, mergeMap, switchMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';

import { CdnDateFilter } from './dot-cdn-filters/dot-cdn-filters.component';
import {
    ChartData,
    DotCDNState,
    DotCDNStats,
    DotChartStats,
    Loader,
    LoadingState,
    PurgeReturnData
} from './dot-cdn.models';
import { DotCDNService, StatsRequest } from './dot-cdn.service';

@Injectable()
export class DotCDNStore extends ComponentStore<DotCDNState> {
    private readonly dotCdnService = inject(DotCDNService);
    private readonly httpErrorManager = inject(DotHttpErrorManagerService);
    private readonly globalStore = inject(GlobalStore);

    /**
     * The id of the site selected in the toolbar, and every later selection. The toolbar switches
     * sites through the GlobalStore, so this follows every switch, the first one included.
     */
    private readonly hostId$ = toObservable(this.globalStore.currentSiteId).pipe(
        filter((hostId): hostId is string => !!hostId)
    );

    constructor() {
        super({
            chartBandwidthData: { labels: [], datasets: [] },
            chartRequestsData: { labels: [], datasets: [] },
            chartCacheHitRateData: { labels: [], datasets: [] },
            chartErrorData: { labels: [], datasets: [] },
            cdnDomain: '',
            statsData: [],
            isChartLoading: false,
            isPurgeUrlsLoading: false,
            isPurgeZoneLoading: false
        });
        const today = new Date();
        this.loadStats({
            dateFrom: format(subDays(today, 30), 'yyyy-MM-dd'),
            dateTo: format(today, 'yyyy-MM-dd'),
            hourly: false
        });
    }

    readonly vm$ = this.select(
        ({
            isChartLoading,
            chartBandwidthData,
            chartRequestsData,
            chartCacheHitRateData,
            chartErrorData,
            statsData,
            cdnDomain
        }) => ({
            chartBandwidthData,
            chartRequestsData,
            chartCacheHitRateData,
            chartErrorData,
            statsData,
            isChartLoading,
            cdnDomain
        })
    );

    readonly vmPurgeLoaders$ = this.select(({ isPurgeUrlsLoading, isPurgeZoneLoading }) => ({
        isPurgeUrlsLoading,
        isPurgeZoneLoading
    }));

    readonly updateChartState = this.updater(
        (
            state,
            chartData: Omit<
                DotCDNState,
                'isChartLoading' | 'isPurgeUrlsLoading' | 'isPurgeZoneLoading'
            >
        ) => ({
            ...state,
            chartBandwidthData: chartData.chartBandwidthData,
            chartRequestsData: chartData.chartRequestsData,
            chartCacheHitRateData: chartData.chartCacheHitRateData,
            chartErrorData: chartData.chartErrorData,
            cdnDomain: chartData.cdnDomain,
            statsData: chartData.statsData
        })
    );

    /**
     * Loads the statistics for the latest filter and the selected site, and again whenever
     * either changes. A newer request cancels an older one still in flight, so a slow earlier
     * response cannot overwrite the charts or clear the loading flag of the current one.
     */
    loadStats = this.effect((filter$: Observable<CdnDateFilter>): Observable<DotCDNStats> => {
        return combineLatest([filter$, this.hostId$]).pipe(
            switchMap(([filter, hostId]: [CdnDateFilter, string]) => {
                // Clear the previous result so failed requests cannot show stale site or filter data.
                this.updateChartState({
                    chartBandwidthData: { labels: [], datasets: [] },
                    chartRequestsData: { labels: [], datasets: [] },
                    chartCacheHitRateData: { labels: [], datasets: [] },
                    chartErrorData: { labels: [], datasets: [] },
                    cdnDomain: '',
                    statsData: []
                });
                this.dispatchLoading({
                    loadingState: LoadingState.LOADING,
                    loader: Loader.CHART
                });

                const request: StatsRequest = {
                    hostId,
                    dateFrom: filter.dateFrom,
                    dateTo: filter.dateTo,
                    hourly: filter.hourly
                };

                return this.dotCdnService.requestStats(request).pipe(
                    tapResponse({
                        next: (data: DotCDNStats) => {
                            const result = this.getChartStatsData(data, filter.hourly);
                            this.updateChartState(result);
                        },
                        error: (error: HttpErrorResponse) => this.httpErrorManager.handle(error)
                    }),
                    finalize(() =>
                        this.dispatchLoading({
                            loadingState: LoadingState.LOADED,
                            loader: Loader.CHART
                        })
                    )
                );
            })
        );
    });

    readonly dispatchLoading = this.updater(
        (state, action: { loadingState: string; loader: string }): DotCDNState => {
            switch (action.loader) {
                case Loader.CHART:
                    return {
                        ...state,
                        isChartLoading: action.loadingState === LoadingState.LOADING
                    };
                case Loader.PURGE_URLS:
                    return {
                        ...state,
                        isPurgeUrlsLoading: action.loadingState === LoadingState.LOADING
                    };
                case Loader.PURGE_PULL_ZONE:
                    return {
                        ...state,
                        isPurgeZoneLoading: action.loadingState === LoadingState.LOADING
                    };
                default:
                    return state;
            }
        }
    );

    purgeCDNCache(urls: string[]): Observable<PurgeReturnData> {
        const loading$ = of(
            this.dispatchLoading({
                loadingState: LoadingState.LOADING,
                loader: Loader.PURGE_URLS
            })
        );

        return loading$.pipe(
            switchMap(() =>
                this.dotCdnService.purgeCache(urls).pipe(
                    // The server answers HTTP 200 with success:false when any URL failed to purge.
                    mergeMap((purgeResult: PurgeReturnData) => {
                        if (purgeResult.success) {
                            return of(purgeResult);
                        }

                        this.httpErrorManager.handle(
                            new HttpErrorResponse({
                                status: 500,
                                error: { message: 'One or more URLs could not be purged' }
                            })
                        );

                        return EMPTY;
                    }),
                    catchError((error: HttpErrorResponse) => {
                        this.httpErrorManager.handle(error);

                        return EMPTY;
                    }),
                    finalize(() =>
                        this.dispatchLoading({
                            loadingState: LoadingState.LOADED,
                            loader: Loader.PURGE_URLS
                        })
                    )
                )
            )
        );
    }

    readonly purgeCDNCacheAll = this.effect<void>((trigger$: Observable<void>) => {
        return trigger$.pipe(
            switchMap(() => {
                this.dispatchLoading({
                    loadingState: LoadingState.LOADING,
                    loader: Loader.PURGE_PULL_ZONE
                });

                return this.dotCdnService.purgeCacheAll().pipe(
                    tapResponse({
                        next: () => undefined,
                        error: (error: HttpErrorResponse) => this.httpErrorManager.handle(error)
                    }),
                    finalize(() =>
                        this.dispatchLoading({
                            loadingState: LoadingState.LOADED,
                            loader: Loader.PURGE_PULL_ZONE
                        })
                    )
                );
            })
        );
    });

    private getChartStatsData({ stats }: DotCDNStats, hourly: boolean) {
        const bandwidthValues = Object.values(stats.bandwidthUsedChart);
        const { divisor, unit } = DotCDNStore.pickBandwidthUnit(bandwidthValues);
        const labelFormatter = hourly ? DotCDNStore.formatHourLabel : DotCDNStore.formatDayLabel;

        const chartBandwidthData: ChartData = {
            labels: Object.keys(stats.bandwidthUsedChart).map(labelFormatter),
            datasets: [
                {
                    label: `Bandwidth (${unit})`,
                    data: bandwidthValues.map((v) => (v / divisor).toFixed(2).toString()),
                    borderColor: '#6f5fa3',
                    fill: false
                }
            ]
        };

        const chartRequestsData: ChartData = {
            labels: Object.keys(stats.requestsServedChart).map(labelFormatter),
            datasets: [
                {
                    label: 'Requests Served',
                    data: Object.values(stats.requestsServedChart).map((value: number): string =>
                        value.toString()
                    ),
                    borderColor: '#FFA726',
                    fill: false
                }
            ]
        };

        const cacheHitKeys = Object.keys(stats.cacheHitRateChart || {});
        const chartCacheHitRateData: ChartData = {
            labels: cacheHitKeys.map(labelFormatter),
            datasets: [
                {
                    label: 'Cache Hit Rate (%)',
                    data: Object.values(stats.cacheHitRateChart || {}).map((v: number): string =>
                        v.toFixed(2)
                    ),
                    borderColor: '#1ea97c',
                    fill: false
                }
            ]
        };

        // The two series can cover different time buckets, so both are plotted against the union
        // of their keys, in time order, with 0 where a series has no bucket.
        const error4xx = stats.error4xxChart || {};
        const error5xx = stats.error5xxChart || {};
        const errorKeys = [...new Set([...Object.keys(error4xx), ...Object.keys(error5xx)])].sort();
        const chartErrorData: ChartData = {
            labels: errorKeys.map(labelFormatter),
            datasets: [
                {
                    label: '4xx Errors',
                    data: errorKeys.map((key) => (error4xx[key] ?? 0).toString()),
                    borderColor: '#FFA726',
                    fill: false
                },
                {
                    label: '5xx Errors',
                    data: errorKeys.map((key) => (error5xx[key] ?? 0).toString()),
                    borderColor: '#f65446',
                    fill: false
                }
            ]
        };

        const statsData: DotChartStats[] = [
            {
                label: 'Bandwidth Used',
                value: stats.bandwidthPretty,
                icon: 'insert_chart_outlined'
            },
            {
                label: 'Requests Served',
                value: DotCDNStore.formatNumber(stats.totalRequestsServed),
                icon: 'file_download'
            },
            {
                label: 'Cache Hit Rate',
                value: `${stats.cacheHitRate.toFixed(2)}%`,
                icon: 'speed'
            },
            {
                label: 'Avg Origin Response',
                value:
                    stats.averageOriginResponseTime != null
                        ? `${stats.averageOriginResponseTime}ms`
                        : 'N/A',
                icon: 'timer'
            }
        ];

        return {
            chartBandwidthData,
            chartRequestsData,
            chartCacheHitRateData,
            chartErrorData,
            statsData,
            cdnDomain: stats.cdnDomain
        };
    }

    private static pickBandwidthUnit(values: number[]): { divisor: number; unit: string } {
        const max = values.reduce((a, b) => Math.max(a, b), 0);
        if (max >= 1e9) {
            return { divisor: 1e9, unit: 'GB' };
        } else if (max >= 1e6) {
            return { divisor: 1e6, unit: 'MB' };
        } else if (max >= 1e3) {
            return { divisor: 1e3, unit: 'KB' };
        }

        return { divisor: 1, unit: 'B' };
    }

    private static formatNumber(value: number): string {
        return value.toLocaleString('en-US');
    }

    /**
     * Format for hourly data: "Apr 1 2pm"
     */
    private static formatHourLabel(key: string): string {
        const date = new Date(key);

        return (
            date.toLocaleDateString('en-US', { month: 'short', day: 'numeric' }) +
            ' ' +
            date.toLocaleTimeString('en-US', { hour: 'numeric', hour12: true })
        );
    }

    /**
     * Format for daily data: "Apr 1". Daily buckets start at UTC midnight, so they are read in
     * UTC; in local time a viewer west of UTC would see every day labelled as the one before.
     */
    private static formatDayLabel(key: string): string {
        return new Date(key).toLocaleDateString('en-US', {
            month: 'short',
            day: 'numeric',
            timeZone: 'UTC'
        });
    }
}
