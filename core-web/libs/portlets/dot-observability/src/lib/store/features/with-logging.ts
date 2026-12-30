import { tapResponse } from '@ngrx/operators';
import { patchState, signalStoreFeature, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, Observable, of, pipe, throwError } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';

import { catchError, exhaustMap, finalize, map, mergeMap, switchMap } from 'rxjs/operators';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus } from '@dotcms/dotcms-models';

import {
    OBSERVABILITY_LOGGING_ERROR_CODES,
    ObservabilityActiveChanges,
    ObservabilityChangeRecordEntry,
    ObservabilityLoggerState,
    ObservabilityLoggingChange,
    ObservabilityLogProfile
} from '../../models/observability.models';
import { DotObservabilityService } from '../../services/dot-observability.service';

/** What the live region says after one of this user's own actions, with the change it is about. */
export interface LoggingAnnouncement {
    key: 'observability.logging.announce.on' | 'observability.logging.announce.off';
    change: ObservabilityLoggingChange;
}

export interface LoggingState {
    loggingActive: ObservabilityLoggingChange[];
    /** LOADING until the first answer, then LOADED; ERROR only when there is nothing to show. */
    loggingActiveStatus: ComponentStatus;
    /** True when the last read failed and the changes on screen are from an earlier one. */
    loggingActiveStale: boolean;
    /** Server time of the last answer that loaded, shown with the out-of-date notice. */
    loggingActiveUpdatedAt: string | null;
    /** Server time minus browser time, from the last answer; added to the browser clock to count down. */
    loggingClockOffsetMs: number;
    loggingProfiles: ObservabilityLogProfile[];
    loggingProfilesStatus: ComponentStatus;
    /** True while a turn-on, extend or turn-off waits for the nodes to confirm. */
    loggingSaving: boolean;
    /** The answer to the last write or recheck, with its confirmations. */
    loggingLastChange: ObservabilityLoggingChange | null;
    /** Message key of the last refusal, mapped from its error code; never the server's text. */
    loggingErrorKey: string | null;
    /** Message key of the last refused turn-off from the notice above the sections. */
    loggingNoticeErrorKey: string | null;
    /** The change that refused turn-off was for; the refusal's text names it, and a read without it clears it. */
    loggingNoticeErrorChangeId: string | null;
    /** Ids of the changes whose turn-off is waiting for an answer. */
    loggingTurningOff: string[];
    /** The change that already holds the profile, when turning on was refused for that reason. */
    loggingConflict: ObservabilityLoggingChange | null;
    loggingAnnouncement: LoggingAnnouncement | null;
    /** One page of the logger search; INIT until the first search. */
    loggers: ObservabilityLoggerState[];
    loggersStatus: ComponentStatus;
    loggersFilter: string;
    loggersPage: number;
    loggersTotal: number;
    /** How many logger searches have been answered, loaded or failed; a view tells its own read's end by it. */
    loggersAnswers: number;
    /**
     * The last level change made here, or its Undo, with its confirmations. It stays until the
     * next level change or a dismissal, never on a timer, so Undo stays available (FR-031).
     */
    levelNotice: ObservabilityLoggingChange | null;
    /** Message key of a refused Undo from the level notice; other refusals show where they were made. */
    levelNoticeErrorKey: string | null;
    /** The notes the server sent with the level change the notice shows; they stay through rechecks. */
    levelNoticeMessages: string[];
    /** The change whose Undo from the level notice waits for an answer; kept apart from the dialogs' saving state. */
    levelUndoing: string | null;
    /** One page of the record of changes; INIT until it is first shown. */
    history: ObservabilityChangeRecordEntry[];
    historyStatus: ComponentStatus;
    historyPage: number;
    historyTotal: number;
    /** How many reads of the record have been answered, loaded or failed. */
    historyAnswers: number;
    /** The page last asked for; historyPage changes only once it loads, so Try again repeats this one. */
    historyRequestedPage: number;
}

const initialState: LoggingState = {
    loggingActive: [],
    loggingActiveStatus: ComponentStatus.LOADING,
    loggingActiveStale: false,
    loggingActiveUpdatedAt: null,
    loggingClockOffsetMs: 0,
    loggingProfiles: [],
    loggingProfilesStatus: ComponentStatus.INIT,
    loggingSaving: false,
    loggingLastChange: null,
    loggingErrorKey: null,
    loggingNoticeErrorKey: null,
    loggingNoticeErrorChangeId: null,
    loggingTurningOff: [],
    loggingConflict: null,
    loggingAnnouncement: null,
    loggers: [],
    loggersStatus: ComponentStatus.INIT,
    loggersFilter: '',
    loggersPage: 1,
    loggersTotal: 0,
    loggersAnswers: 0,
    levelNotice: null,
    levelNoticeErrorKey: null,
    levelNoticeMessages: [],
    levelUndoing: null,
    history: [],
    historyStatus: ComponentStatus.INIT,
    historyPage: 1,
    historyTotal: 0,
    historyAnswers: 0,
    historyRequestedPage: 1
};

const GENERIC_ERROR_KEY = 'observability.logging.error.generic';

/** The first error code of a refusal, if it is one the portlet knows. */
function errorCode(error: HttpErrorResponse): string | null {
    const code = error.error?.errors?.[0]?.errorCode;

    return (OBSERVABILITY_LOGGING_ERROR_CODES as readonly string[]).includes(code) ? code : null;
}

/**
 * The logging area: the active changes (read with every refresh, on every section, so the notice
 * above the sections stays current), the profiles (read when the profile list or dialog opens), the
 * logger search and the record of changes (read when the Logging section shows them, and the record
 * again after each change made here, never on a timer), and the turn-on, extend, turn-off,
 * set-level and Undo actions. Refusals are shown inline from their error code, so only a 401 goes
 * to the shared error handler.
 */
export function withLogging() {
    return signalStoreFeature(
        withState<LoggingState>(initialState),
        withMethods((store) => {
            const service = inject(DotObservabilityService);
            const httpErrorManager = inject(DotHttpErrorManagerService);

            const reportUnauthorized = (error: HttpErrorResponse): void => {
                if (error.status === 401) {
                    httpErrorManager.handle(error);
                }
            };

            const withoutChange = (changeId: string) =>
                store.loggingActive().filter((change) => change.changeId !== changeId);

            // Moves each time an Undo starts and each time the notice's change is known to have
            // ended. A recheck of the level notice that began before it is dropped, because its
            // answer can still describe the change as active.
            let levelUndoGeneration = 0;

            /**
             * Shows the level notice's change as ended, so it no longer offers Undo, and drops the
             * confirmations of the level change, which no longer describe anything in force. A
             * recheck still on its way is dropped.
             */
            const endLevelNotice = (changeId: string): void => {
                const notice = store.levelNotice();
                if (notice?.changeId !== changeId || notice.state !== 'ACTIVE') {
                    return;
                }

                levelUndoGeneration++;
                const serverNow = Date.now() + store.loggingClockOffsetMs();
                const byTime = notice.endsAt !== null && Date.parse(notice.endsAt) <= serverNow;
                patchState(store, {
                    levelNotice: {
                        ...notice,
                        state: byTime ? 'ENDED_BY_TIME' : 'TURNED_OFF',
                        confirmation: null
                    }
                });
            };

            // Moves on with every successful write. A read that started before the latest write is
            // dropped and made again, whether it answered or failed, so an older answer never replaces
            // what the write put on screen and an older failure never hides the write's own refresh.
            let writeGeneration = 0;

            const readActive = (): Observable<ObservabilityActiveChanges> => {
                const generation = writeGeneration;

                return service.getActiveChanges().pipe(
                    switchMap((answer) =>
                        generation === writeGeneration ? of(answer) : readActive()
                    ),
                    catchError((error: HttpErrorResponse) =>
                        generation === writeGeneration ? throwError(() => error) : readActive()
                    )
                );
            };

            /** Reads the active changes. A call while a read is in flight is ignored. */
            const loadActiveChanges = rxMethod<void>(
                pipe(
                    exhaustMap(() =>
                        readActive().pipe(
                            tapResponse({
                                next: ({ changes, generatedAt }) => {
                                    // A change that ended by time or was made in another tab
                                    // moves levels the logger table shows.
                                    const shown = new Set(
                                        store.loggingActive().map((change) => change.changeId)
                                    );
                                    const moved =
                                        shown.size !== changes.length ||
                                        changes.some((change) => !shown.has(change.changeId));
                                    patchState(store, {
                                        loggingActive: changes,
                                        loggingActiveStatus: ComponentStatus.LOADED,
                                        loggingActiveStale: false,
                                        loggingActiveUpdatedAt: generatedAt ?? null,
                                        loggingClockOffsetMs: generatedAt
                                            ? Date.parse(generatedAt) - Date.now()
                                            : 0
                                    });
                                    const refused = store.loggingNoticeErrorChangeId();
                                    if (
                                        refused &&
                                        !changes.some((change) => change.changeId === refused)
                                    ) {
                                        patchState(store, {
                                            loggingNoticeErrorKey: null,
                                            loggingNoticeErrorChangeId: null
                                        });
                                    }
                                    const notice = store.levelNotice();
                                    if (
                                        notice &&
                                        !changes.some(
                                            (change) => change.changeId === notice.changeId
                                        )
                                    ) {
                                        endLevelNotice(notice.changeId);
                                    }
                                    if (moved) {
                                        searchLoggersAgain();
                                    }
                                },
                                error: (error: HttpErrorResponse) => {
                                    reportUnauthorized(error);
                                    // Until a read has succeeded there is nothing to mark out of date.
                                    const neverLoaded =
                                        store.loggingActiveStatus() === ComponentStatus.LOADING ||
                                        store.loggingActiveStatus() === ComponentStatus.ERROR;
                                    patchState(
                                        store,
                                        neverLoaded
                                            ? { loggingActiveStatus: ComponentStatus.ERROR }
                                            : { loggingActiveStale: true }
                                    );
                                }
                            })
                        )
                    )
                )
            );

            /** Reads one page of the record of changes; entries on screen stay while it loads. */
            const loadHistory = rxMethod<number>(
                pipe(
                    switchMap((page) => {
                        patchState(store, { historyRequestedPage: page });
                        if (store.history().length === 0) {
                            patchState(store, { historyStatus: ComponentStatus.LOADING });
                        }

                        return service.getHistory(page).pipe(
                            tapResponse({
                                next: ({ items, totalEntries }) =>
                                    patchState(store, {
                                        history: items,
                                        historyTotal: totalEntries,
                                        historyPage: page,
                                        historyStatus: ComponentStatus.LOADED,
                                        historyAnswers: store.historyAnswers() + 1
                                    }),
                                error: (error: HttpErrorResponse) => {
                                    reportUnauthorized(error);
                                    patchState(store, {
                                        historyStatus: ComponentStatus.ERROR,
                                        historyAnswers: store.historyAnswers() + 1
                                    });
                                }
                            })
                        );
                    })
                )
            );

            /** Reads one page of the loggers matching a filter; only the latest answer is kept. */
            const searchLoggers = rxMethod<{ filter: string; page: number }>(
                pipe(
                    switchMap(({ filter, page }) => {
                        // Rows stay only while the same search is read again; rows of another
                        // search or page would offer actions on loggers it may not list.
                        const sameSearch =
                            filter === store.loggersFilter() && page === store.loggersPage();
                        if (!sameSearch) {
                            patchState(store, { loggers: [] });
                        }
                        patchState(store, { loggersFilter: filter, loggersPage: page });
                        if (store.loggers().length === 0) {
                            patchState(store, { loggersStatus: ComponentStatus.LOADING });
                        }

                        return service.getLoggers(filter, page).pipe(
                            tapResponse({
                                next: ({ items, totalEntries }) =>
                                    patchState(store, {
                                        loggers: items,
                                        loggersTotal: totalEntries,
                                        loggersStatus: ComponentStatus.LOADED,
                                        loggersAnswers: store.loggersAnswers() + 1
                                    }),
                                error: (error: HttpErrorResponse) => {
                                    reportUnauthorized(error);
                                    patchState(store, {
                                        loggersStatus: ComponentStatus.ERROR,
                                        loggersAnswers: store.loggersAnswers() + 1
                                    });
                                }
                            })
                        );
                    })
                )
            );

            /** Shows the loggers again with the same filter and page, once they have been shown. */
            const searchLoggersAgain = (): void => {
                if (store.loggersStatus() !== ComponentStatus.INIT) {
                    searchLoggers({ filter: store.loggersFilter(), page: store.loggersPage() });
                }
            };

            // Moves each time the dialogs' result is cleared. An answer to a request sent before
            // that is not shown, because the dialog may now be open for something else.
            let dialogGeneration = 0;

            /**
             * Runs a write and reads the active changes again after it. A dialog write shows its progress,
             * result and refusal in the dialog's state; a write from the notice (dialog false) leaves that
             * state alone and only hands the refusal's message key to onRefused. A dialog write whose result
             * was cleared while it waited still updates the active changes, but shows no result or refusal.
             */
            const write = (
                request: Observable<ObservabilityLoggingChange>,
                onDone: (change: ObservabilityLoggingChange) => void,
                onRefused: (
                    code: string | null,
                    error: HttpErrorResponse,
                    errorKey: string
                ) => void = () => undefined,
                dialog = true
            ) => {
                if (dialog) {
                    patchState(store, {
                        loggingSaving: true,
                        loggingLastChange: null,
                        loggingErrorKey: null,
                        loggingConflict: null
                    });
                }

                const generation = dialogGeneration;

                return request.pipe(
                    tapResponse({
                        next: (change) => {
                            if (dialog && generation === dialogGeneration) {
                                patchState(store, { loggingLastChange: change });
                            }
                            onDone(change);
                            writeGeneration++;
                            loadActiveChanges();
                            // Any change can move a logger's level or source, and adds an entry
                            // to the record: both are read again once they have been shown.
                            if (store.loggersStatus() !== ComponentStatus.INIT) {
                                searchLoggers({
                                    filter: store.loggersFilter(),
                                    page: store.loggersPage()
                                });
                            }
                            if (store.historyStatus() !== ComponentStatus.INIT) {
                                loadHistory(1);
                            }
                        },
                        error: (error: HttpErrorResponse) => {
                            reportUnauthorized(error);
                            const code = errorCode(error);
                            const errorKey = code
                                ? `observability.error.${code}`
                                : GENERIC_ERROR_KEY;
                            if (dialog) {
                                if (generation !== dialogGeneration) {
                                    return;
                                }
                                patchState(store, { loggingErrorKey: errorKey });
                            }
                            onRefused(code, error, errorKey);
                        },
                        finalize: () => {
                            if (dialog) {
                                patchState(store, { loggingSaving: false });
                            }
                        }
                    })
                );
            };

            return {
                loadActiveChanges,
                searchLoggers,
                loadHistory,
                /** Sets a logger's level; the notice shows the change with its confirmations and Undo. */
                setLevel: rxMethod<{ name: string; level: string; durationMinutes: number | null }>(
                    pipe(
                        exhaustMap(({ name, level, durationMinutes }) => {
                            let messages: string[] = [];

                            return write(
                                service.setLevel(name, level, durationMinutes).pipe(
                                    map((result) => {
                                        messages = result.messages;

                                        return result.change;
                                    })
                                ),
                                (change) =>
                                    patchState(store, {
                                        loggingActive: [...withoutChange(change.changeId), change],
                                        levelNotice: change,
                                        levelNoticeErrorKey: null,
                                        levelNoticeMessages: messages
                                    })
                            );
                        })
                    )
                ),
                /**
                 * Undoes a level change on every node; the notice then reports the Undo's confirmations.
                 * The dialogs' progress, result and refusal are left alone; a refusal is held for the notice.
                 */
                undoLevel: rxMethod<string>(
                    pipe(
                        exhaustMap((changeId) => {
                            levelUndoGeneration++;
                            patchState(store, { levelUndoing: changeId });

                            return write(
                                service.turnOffChange(changeId),
                                (change) => {
                                    patchState(store, { loggingActive: withoutChange(changeId) });
                                    // A newer level change may have taken the notice meanwhile.
                                    if (store.levelNotice()?.changeId === changeId) {
                                        // A recheck begun while the Undo ran may have read before it
                                        // took effect: drop it, as the start of the Undo does.
                                        levelUndoGeneration++;
                                        patchState(store, {
                                            levelNotice: change,
                                            levelNoticeErrorKey: null
                                        });
                                    }
                                },
                                (code, _error, errorKey) => {
                                    if (store.levelNotice()?.changeId === changeId) {
                                        patchState(store, { levelNoticeErrorKey: errorKey });
                                    }
                                    // The change had already ended: say so, without Undo.
                                    if (
                                        code === 'CHANGE_NOT_ACTIVE' ||
                                        code === 'CHANGE_NOT_FOUND'
                                    ) {
                                        patchState(store, {
                                            loggingActive: withoutChange(changeId)
                                        });
                                        endLevelNotice(changeId);
                                        searchLoggersAgain();
                                    }
                                },
                                false
                            ).pipe(finalize(() => patchState(store, { levelUndoing: null })));
                        })
                    )
                ),
                /** Takes the level-change notice away. */
                dismissLevelNotice(): void {
                    patchState(store, {
                        levelNotice: null,
                        levelNoticeErrorKey: null,
                        levelNoticeMessages: []
                    });
                },
                /** Reads the profiles. Profiles already on screen stay there while they reload and if that fails. */
                loadProfiles: rxMethod<void>(
                    pipe(
                        switchMap(() => {
                            const hasProfiles = store.loggingProfiles().length > 0;
                            if (!hasProfiles) {
                                patchState(store, {
                                    loggingProfilesStatus: ComponentStatus.LOADING
                                });
                            }

                            return service.getLogProfiles().pipe(
                                tapResponse({
                                    next: (loggingProfiles) =>
                                        patchState(store, {
                                            loggingProfiles,
                                            loggingProfilesStatus: ComponentStatus.LOADED
                                        }),
                                    error: (error: HttpErrorResponse) => {
                                        reportUnauthorized(error);
                                        if (!hasProfiles) {
                                            patchState(store, {
                                                loggingProfilesStatus: ComponentStatus.ERROR
                                            });
                                        }
                                    }
                                })
                            );
                        })
                    )
                ),
                /** Turns a profile on; a refusal because it is already on offers the change to extend. */
                turnOnProfile: rxMethod<{ profileId: string; durationMinutes: number }>(
                    pipe(
                        exhaustMap(({ profileId, durationMinutes }) =>
                            write(
                                service.turnOnProfile(profileId, durationMinutes),
                                (change) =>
                                    patchState(store, {
                                        loggingActive: [...withoutChange(change.changeId), change],
                                        loggingAnnouncement: {
                                            key: 'observability.logging.announce.on',
                                            change
                                        }
                                    }),
                                (code, error) => {
                                    if (code === 'PROFILE_ALREADY_ACTIVE' && error.error?.entity) {
                                        patchState(store, { loggingConflict: error.error.entity });
                                    }
                                }
                            )
                        )
                    )
                ),
                /** Moves the end of an active change later. */
                extendChange: rxMethod<{ changeId: string; extendByMinutes: number }>(
                    pipe(
                        exhaustMap(({ changeId, extendByMinutes }) =>
                            write(service.extendChange(changeId, extendByMinutes), (change) =>
                                patchState(store, {
                                    loggingActive: store
                                        .loggingActive()
                                        .map((active) =>
                                            active.changeId === change.changeId ? change : active
                                        )
                                })
                            )
                        )
                    )
                ),
                /**
                 * Turns a change off; one that has already ended leaves the screen as well. Each row's
                 * turn-off is sent even while another one waits, a repeat for a change whose turn-off
                 * is still waiting is ignored, and a refusal is held for the notice. The dialog's progress,
                 * result and refusal are left alone.
                 */
                turnOffChange: rxMethod<string>(
                    pipe(
                        mergeMap((changeId) => {
                            if (store.loggingTurningOff().includes(changeId)) {
                                return EMPTY;
                            }
                            patchState(store, {
                                loggingNoticeErrorKey: null,
                                loggingNoticeErrorChangeId: null,
                                loggingTurningOff: [...store.loggingTurningOff(), changeId]
                            });

                            return write(
                                service.turnOffChange(changeId),
                                (change) => {
                                    const onNotice = store.levelNotice()?.changeId === changeId;
                                    if (onNotice) {
                                        levelUndoGeneration++;
                                    }
                                    patchState(store, {
                                        loggingActive: withoutChange(changeId),
                                        loggingAnnouncement: {
                                            key: 'observability.logging.announce.off',
                                            change
                                        },
                                        // A level notice on this change says it ended, without Undo.
                                        levelNotice: onNotice ? change : store.levelNotice()
                                    });
                                },
                                (code, _error, errorKey) => {
                                    patchState(store, {
                                        loggingNoticeErrorKey: errorKey,
                                        loggingNoticeErrorChangeId: changeId
                                    });
                                    if (
                                        code === 'CHANGE_NOT_ACTIVE' ||
                                        code === 'CHANGE_NOT_FOUND'
                                    ) {
                                        patchState(store, {
                                            loggingActive: withoutChange(changeId)
                                        });
                                        endLevelNotice(changeId);
                                        searchLoggersAgain();
                                    }
                                },
                                false
                            ).pipe(
                                finalize(() =>
                                    patchState(store, {
                                        loggingTurningOff: store
                                            .loggingTurningOff()
                                            .filter((id) => id !== changeId)
                                    })
                                )
                            );
                        })
                    )
                ),
                /** Reads a change again to see whether more nodes have confirmed it. */
                recheckConfirmations: rxMethod<string>(
                    pipe(
                        switchMap((changeId) => {
                            const generation = dialogGeneration;

                            return service.getChange(changeId).pipe(
                                tapResponse({
                                    next: (change) => {
                                        if (generation === dialogGeneration) {
                                            patchState(store, { loggingLastChange: change });
                                        }
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        reportUnauthorized(error);
                                        if (generation === dialogGeneration) {
                                            const code = errorCode(error);
                                            patchState(store, {
                                                loggingErrorKey: code
                                                    ? `observability.error.${code}`
                                                    : GENERIC_ERROR_KEY
                                            });
                                        }
                                    }
                                })
                            );
                        })
                    )
                ),
                /**
                 * Reads the change of the level notice again to see whether more nodes have confirmed
                 * it. The answer goes to the notice, not to the dialogs' result, and is dropped when a
                 * newer change has taken the notice's place meanwhile or an Undo has started since the
                 * read began.
                 */
                recheckLevelNotice: rxMethod<string>(
                    pipe(
                        switchMap((changeId) => {
                            const undoGeneration = levelUndoGeneration;
                            const current = () =>
                                undoGeneration === levelUndoGeneration &&
                                store.levelNotice()?.changeId === changeId;

                            return service.getChange(changeId).pipe(
                                tapResponse({
                                    next: (change) => {
                                        if (current()) {
                                            patchState(store, {
                                                levelNotice: change,
                                                levelNoticeErrorKey: null
                                            });
                                        }
                                    },
                                    error: (error: HttpErrorResponse) => {
                                        reportUnauthorized(error);
                                        if (current()) {
                                            const code = errorCode(error);
                                            patchState(store, {
                                                levelNoticeErrorKey: code
                                                    ? `observability.error.${code}`
                                                    : GENERIC_ERROR_KEY
                                            });
                                        }
                                    }
                                })
                            );
                        })
                    )
                ),
                /** Forgets the last result, refusal and offer to extend, as when the dialog opens. */
                clearLoggingResult(): void {
                    dialogGeneration++;
                    patchState(store, {
                        loggingLastChange: null,
                        loggingErrorKey: null,
                        loggingConflict: null
                    });
                }
            };
        })
    );
}
