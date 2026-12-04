import { tapResponse } from '@ngrx/operators';
import {
    patchState,
    signalStoreFeature,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, Observable, of, pipe, race, timer } from 'rxjs';

import { computed, inject } from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';

import { catchError, filter, map, startWith, switchMap, take, tap } from 'rxjs/operators';

import { DotMessageService, DotSystemConfigService } from '@dotcms/data-access';
import { Auth, LoginService } from '@dotcms/dotcms-js';
import { DotSystemConfig } from '@dotcms/dotcms-models';

/**
 * How long the first render waits for configuration and translations together, counted from when
 * the configuration request is sent. Past it the UI renders with whatever messages are installed
 * and the user menu re-translates itself when the bundle arrives (#37993).
 */
export const SESSION_READY_TIMEOUT_MS = 2500;

/**
 * State interface for the System feature.
 * Contains the system configuration data from the DotCMS server.
 */
export interface SystemState {
    /**
     * The system configuration data from the server.
     *
     * Contains essential server configuration including logos, colors, release info,
     * system timezone, available languages, license information, and cluster data.
     * Set to `null` when not loaded yet.
     */
    systemConfig: DotSystemConfig | null;
    /** Errors permit authenticated entry with available labels and are retried on navigation. */
    _sessionStatus: 'idle' | 'loading' | 'ready' | 'error';
    /** Epoch ms after which navigation stops waiting for the current load; null when not loading. */
    _sessionDeadline: number | null;
}

/**
 * Initial state for the System feature.
 */
const initialSystemState: SystemState = {
    systemConfig: null,
    _sessionStatus: 'idle',
    _sessionDeadline: null
};

/**
 * Custom Store Feature for managing DotCMS system configuration.
 *
 * This feature provides state management for system-level configuration data
 * including logos, colors, release information, timezone, languages, license,
 * and cluster information. It loads configuration and translations after authentication
 * and provides convenient computed selectors for accessing specific parts of the config.
 *
 * ## Features
 * - Refreshes configuration and translations on authentication changes
 * - Provides typed access to system configuration data
 * - Includes computed selectors for common use cases (colors, license, languages)
 * - Modern HttpClient-based service (no deprecated dependencies)
 * - Full TypeScript support with strict typing
 *
 */
export function withSystem() {
    return signalStoreFeature(
        withState(initialSystemState),
        withMethods(
            (
                store,
                systemConfigService = inject(DotSystemConfigService),
                messages = inject(DotMessageService),
                loginService = inject(LoginService)
            ) => ({
                _loadSession: rxMethod<Auth | null>(
                    pipe(
                        switchMap((auth) => {
                            messages.invalidatePendingSession(
                                auth?.loginAsUser?.userId || auth?.user?.userId || null
                            );
                            if (!auth?.user) {
                                patchState(store, {
                                    systemConfig: null,
                                    _sessionStatus: 'idle',
                                    _sessionDeadline: null
                                });

                                return EMPTY;
                            }

                            const language =
                                auth.loginAsUser?.languageId ||
                                loginService.currentUserLanguageId ||
                                auth.sessionLanguageId ||
                                'default';
                            patchState(store, {
                                _sessionStatus: 'loading',
                                _sessionDeadline: Date.now() + SESSION_READY_TIMEOUT_MS
                            });

                            return systemConfigService.getSystemConfig().pipe(
                                take(1),
                                catchError((error) => {
                                    console.warn(
                                        'Unable to load configuration; fetching uncached translations.',
                                        error
                                    );

                                    return of(null);
                                }),
                                tap((systemConfig) => {
                                    if (systemConfig) patchState(store, { systemConfig });
                                }),
                                switchMap((config) =>
                                    messages
                                        .init({
                                            language,
                                            languageBundleVersion: config?.languageBundleVersion,
                                            userId: auth.loginAsUser?.userId || auth.user.userId
                                        })
                                        .pipe(map(() => config != null))
                                ),
                                tapResponse({
                                    next: (configured) =>
                                        patchState(store, {
                                            _sessionStatus: configured ? 'ready' : 'error'
                                        }),
                                    error: (error) => {
                                        console.error(
                                            'Unable to load translations; continuing with available messages.',
                                            error
                                        );
                                        patchState(store, { _sessionStatus: 'error' });
                                    }
                                })
                            );
                        })
                    )
                )
            })
        ),
        withMethods((store, loginService = inject(LoginService)) => {
            const status$ = toObservable(store._sessionStatus);
            // One console warning per load, however many guards hit the same timeout.
            let warnedDeadline: number | null = null;
            const isSettled = () =>
                store._sessionStatus() === 'ready' || store._sessionStatus() === 'error';

            return {
                /** Refreshes configuration and the versioned translations for the current session. */
                loadSystemConfig(): void {
                    store._loadSession(loginService.auth);
                },
                /**
                 * Waits for post-login loading, retrying a previous failure on later navigation.
                 * Stops waiting {@link SESSION_READY_TIMEOUT_MS} after the configuration request was
                 * sent, so a slow translations request cannot hold the UI on an empty screen; the
                 * load keeps running and installs the bundle when it arrives.
                 */
                waitForSessionReady(): Observable<void> {
                    if (store._sessionStatus() === 'idle' || store._sessionStatus() === 'error') {
                        store._loadSession(loginService.auth);
                    }

                    const settled$ = status$.pipe(
                        // Check current state: toObservable may still replay readiness from the previous session.
                        filter(isSettled),
                        take(1),
                        map(() => void 0)
                    );
                    const deadline = store._sessionDeadline();
                    if (store._sessionStatus() !== 'loading' || deadline === null) {
                        return settled$;
                    }

                    // Always emits once: race() also passes on a completion, so a timeout branch
                    // that completed without a value would hand the guard an empty observable.
                    const timeoutAt = (at: number): Observable<void> => {
                        const remaining = at - Date.now();

                        return (remaining > 0 ? timer(remaining) : of(0)).pipe(
                            switchMap(() => {
                                const current = store._sessionDeadline();
                                // A newer load restarted the clock: wait for its deadline instead.
                                if (!isSettled() && current !== null && current !== at) {
                                    return timeoutAt(current);
                                }

                                if (!isSettled() && warnedDeadline !== at) {
                                    warnedDeadline = at;
                                    console.warn(
                                        `Translations not available within ${SESSION_READY_TIMEOUT_MS} ms; rendering with available messages.`
                                    );
                                }

                                return of(void 0);
                            })
                        );
                    };

                    return race(settled$, timeoutAt(deadline)).pipe(take(1));
                }
            };
        }),
        withComputed(({ systemConfig }) => ({
            /**
             * Computed signal indicating whether the system configuration is loaded.
             *
             * @returns `true` if system configuration is loaded, `false` otherwise
             */
            isSystemConfigLoaded: computed(() => systemConfig() != null),

            /**
             * Computed signal that returns the current system colors.
             *
             * @returns The UI colors configuration or null if not loaded
             */
            systemColors: computed(() => systemConfig()?.colors ?? null),

            /**
             * Computed signal that returns the system license information.
             *
             * @returns The license information or null if not loaded
             */
            systemLicense: computed(() => systemConfig()?.license ?? null),

            /**
             * Computed signal that returns the available system languages.
             *
             * @returns Array of available languages or empty array if not loaded
             */
            systemLanguages: computed(() => systemConfig()?.languages ?? []),

            /**
             * Computed signal that returns the system logos configuration.
             *
             * @returns The logos configuration or null if not loaded
             */
            systemLogos: computed(() => systemConfig()?.logos ?? null),

            /**
             * Computed signal that returns the system release information.
             *
             * @returns The release information or null if not loaded
             */
            systemReleaseInfo: computed(() => systemConfig()?.releaseInfo ?? null),

            /**
             * Computed signal that returns the bulk-upload ceilings the server advertises.
             *
             * Null both when the configuration has not loaded and when the instance is older than
             * the field, which callers must treat the same way: no readable ceiling, so leave the
             * refusing to the server.
             *
             * @returns The ceilings or null if not available
             */
            systemBulkUpload: computed(() => systemConfig()?.bulkUpload ?? null),

            /**
             * The bulk folder delete ceiling the server advertises, or null when it advertises none.
             *
             * Null for the same two reasons as {@link systemBulkUpload}, treated the same way: no
             * readable ceiling, so leave the refusing to the server.
             */
            systemFolderBulkDelete: computed(() => systemConfig()?.folderBulkDelete ?? null),

            /**
             * The bulk folder duplicate ceiling the server advertises, or null when it advertises
             * none. Same reading as {@link systemFolderBulkDelete}.
             */
            systemFolderBulkDuplicate: computed(() => systemConfig()?.folderBulkDuplicate ?? null),

            /**
             * Computed signal that returns the system timezone configuration.
             *
             * @returns The system timezone or null if not loaded
             */
            systemTimezone: computed(() => systemConfig()?.systemTimezone ?? null),

            /**
             * Computed signal that returns every time zone the server accepts.
             *
             * @returns The available time zones or an empty array if not loaded
             */
            systemTimezones: computed(() => systemConfig()?.timezones ?? []),

            /**
             * Computed signal that returns the cluster information.
             *
             * @returns The cluster information or null if not loaded
             */
            systemCluster: computed(() => systemConfig()?.cluster ?? null)
        })),
        withHooks({
            onInit(store) {
                const loginService = inject(LoginService);
                // Every auth change matters: the principal ID alone misses locale and login-as changes.
                store._loadSession(loginService.auth$.pipe(startWith(loginService.auth)));
            }
        })
    );
}
