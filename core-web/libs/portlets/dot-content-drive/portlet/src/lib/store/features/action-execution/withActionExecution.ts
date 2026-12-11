import {
    patchState,
    signalStoreFeature,
    type,
    withComputed,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { EMPTY, Observable } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import { computed, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { catchError, take } from 'rxjs/operators';

import {
    AddToBundleService,
    DotBulkRefreshService,
    DotFolderBulkDuplicateRefusal,
    DotFolderBulkDuplicateRefusalKind,
    DotFolderBulkDuplicateService,
    DotEventsSocket,
    DotFolderBulkDeleteRefusal,
    DotFolderBulkDeleteRefusalKind,
    DotFolderBulkDeleteService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSystemEventType,
    DotWorkflowActionsFireService,
    PushPublishService
} from '@dotcms/data-access';
import {
    DotActionBulkRequestOptions,
    DotAjaxActionResponseView,
    DotBulkRefreshCompletedEvent,
    DotFolderBulkDeleteCompletedEvent,
    DotBulkUploadCompletedEvent,
    DotBulkUploadActiveRun,
    DotBundle,
    DotFolderBulkDuplicateCompletedEvent,
    DotFolderBulkDuplicateSubmitResponse,
    DotFolderDuplicateActiveRun,
    DotWorkflowPushPublishValue
} from '@dotcms/dotcms-models';

import { withImportRuns } from './withImportRuns';

import {
    DELETE_FOLDER_OPERATION,
    DUPLICATE_FOLDER_OPERATION,
    UPLOAD_BATCH_OPERATION
} from '../../../shared/constants';
import {
    OUTCOME_KIND,
    DotContentDriveActionExecution,
    DotContentDriveActionExecutionResult,
    DotContentDriveRun,
    DotContentDriveUploadJob,
    DotContentDriveState
} from '../../../shared/models';
import { toParentFolderRefs } from '../../../utils/action-center';
import { rememberDriveRun } from '../../../utils/drive-run-records';
import { browsedFolderRef, normalizeFolderRef, uploadIndicatorKey } from '../../../utils/functions';
import { withRunRecovery } from '../run-recovery/with-run-recovery';

/**
 * How many completions this page holds for a job it is not tracking yet. A small job can finish,
 * and its completion be pushed, before the answer that queued it arrives; the answer claims it.
 * Bounded, because another tab's completions arrive here too and nothing ever claims those.
 */
const MAX_UNCLAIMED_COMPLETIONS = 20;

/**
 * Adds an unclaimed completion, keeping only the most recent {@link MAX_UNCLAIMED_COMPLETIONS}.
 */
const holdUnclaimed = <T>(held: Record<string, T>, jobId: string, entry: T): Record<string, T> =>
    Object.fromEntries(
        [...Object.entries(held).filter(([id]) => id !== jobId), [jobId, entry] as const].slice(
            -MAX_UNCLAIMED_COMPLETIONS
        )
    );

/** The status indicator's wording for a duplicate of this many folders. */
const duplicateIndicatorKey = (count: number): string =>
    count === 1 ? 'content-drive.duplicate.indicator.one' : 'content-drive.duplicate.indicator';

interface WithActionExecutionState {
    /**
     * Every run currently in flight, keyed by its client-allocated id.
     *
     * Was a single slot, which made one long operation block every other one. An upload runs for
     * minutes, so "one at a time" stopped being a reasonable guard and became a freeze (FR-015).
     */
    runs: Record<string, DotContentDriveRun>;
    /**
     * Outcomes awaiting presentation, oldest first. The shell consumes the head and calls
     * {@link clearActionExecutionResult}; the store never shows the toast itself.
     *
     * A queue rather than a slot because several runs are legitimate at once and the shell drains
     * from an `effect()`, which flushes on the next change-detection pass rather than synchronously.
     * Two outcomes landing in the same tick therefore met one slot and the first was overwritten
     * before anything read it — reported nowhere, which is the silent shortfall this feature exists
     * to remove.
     */
    actionExecutionResults: DotContentDriveActionExecutionResult[];
    /**
     * Ids of the reindex jobs this store submitted and has not yet settled.
     *
     * `BULK_REFRESH_COMPLETED` is scoped to the submitting *user*, so this store also receives runs
     * fired from another tab, another window, or a Login-As session. Reporting those would toast
     * counts for content this grid never selected. Only ids in here are acted on.
     *
     * Not persisted: a page reload loses them, and a run submitted before the reload settles silently.
     * The notification bell still records it, and that is the better trade against reacting to
     * somebody else's run.
     */
    refreshJobIds: string[];
    /**
     * Batches this store submitted, and where each one landed.
     *
     * Same reasoning as {@link refreshJobIds} — the completion event is scoped to the submitting
     * user, so another tab's upload reaches this store too and only ids in here are acted on. The
     * folders come along because the outcome decides whether the listing can show what changed, and
     * by the time the event lands the author may be looking somewhere else entirely.
     */
    uploadJobs: Record<string, DotContentDriveUploadJob>;
    /**
     * Bulk folder deletes this store submitted, by job id, valued by the run they belong to.
     *
     * Same reasoning as {@link uploadJobs}: the completion is scoped to the submitting *user*, so a
     * run fired from another tab or a Login-As session reaches this store too, and only ids in here
     * are reported. Not persisted — a reload loses them and that run settles silently, which the
     * durable record still covers.
     */
    folderDeleteJobs: Record<string, string>;
    /**
     * Bulk folder deletes this page has already reported, by job id.
     *
     * Kept because {@link folderDeleteJobs} no longer answers "have we settled this?" on its own.
     * A run submitted before a reload is reported from an empty map, so removal from that map
     * cannot be what makes reporting idempotent any more — and the completion is a pushed event,
     * which a socket reconnect can deliver again.
     */
    settledFolderDeleteJobs: string[];
    /**
     * A bulk folder delete the server refused, as the kind it refused it for.
     *
     * The **kind**, not a sentence: which words go on screen is the shell's decision, the way it
     * already is for an upload's own submission refusal. Held in state rather than toasted from
     * here because the store never touches the UI — the shell drains this exactly as it drains
     * {@link actionExecutionResults}.
     *
     * `UNCLASSIFIED` lands here too, for a transport failure or a body with no code, so the author
     * reads a sentence rather than the server's message (FR-024). A 401 still goes through
     * `DotHttpErrorManagerService`, which signs the author back in.
     */
    folderDeleteRefusal: DotFolderBulkDeleteRefusalKind | undefined;
    /**
     * Folder duplications this store submitted, keyed by job id, with the parents the duplicates land
     * in.
     *
     * Same reasoning as {@link refreshJobIds}: the completion event is scoped to the submitting user,
     * so only ids in here are acted on. Never registered as a run, because a folder being duplicated
     * stays fully usable and must not read as busy.
     */
    duplicateJobs: Record<string, { affectedFolders: string[]; runId?: string }>;
    /**
     * Folder duplications this page has already reported, by job id.
     *
     * Same reason as {@link settledFolderDeleteJobs}: a run from before a reload is reported from an
     * empty {@link duplicateJobs}, so removal from that map cannot be what stops a redelivered
     * completion being reported twice.
     */
    settledDuplicateJobs: string[];
    /**
     * Upload batches whose completion this page has seen, tracked or not, by job id.
     *
     * So a batch restored after a reload is not restored once its completion has already arrived:
     * it can finish between the active listing being read and being applied, and a report
     * restored then would have nothing left to end it.
     */
    settledUploadJobs: string[];
    /**
     * Upload completions this page could not place, by job id: batches it was not tracking when
     * their completion arrived.
     *
     * Usually another tab's, and left alone. But a batch of this author's that finishes while the
     * active listing is still being read arrives here too, and the restore reports it from here
     * once the listing shows it is theirs, rather than losing its outcome and its refresh.
     *
     * And a batch whose completion outruns the answer that accepted it lands here as well, and
     * {@link trackUploadJob} reports it from here once that answer arrives.
     *
     * The restore drops what it left; later completions are still held, a bounded number of them,
     * for the answer still on its way.
     */
    unclaimedUploadCompletions: Record<
        string,
        { actionName: string; event: DotBulkUploadCompletedEvent }
    >;
    /**
     * Reindex completions this page was not tracking when they arrived, by job id: another tab's,
     * or one of this page's that finished before the answer that queued it. That answer claims it.
     * A bounded number, as {@link unclaimedUploadCompletions}.
     */
    unclaimedRefreshCompletions: Record<
        string,
        { actionName: string; event: DotBulkRefreshCompletedEvent }
    >;
    /**
     * A folder duplication the server refused, as the kind it refused it for.
     *
     * Same split as {@link folderDeleteRefusal}: the store holds the kind, the shell picks the words.
     * `UNCLASSIFIED` lands here as well; only a 401 goes to `DotHttpErrorManagerService`.
     */
    folderDuplicateRefusal: DotFolderBulkDuplicateRefusalKind | undefined;
}

/**
 * Owns the firing of workflow actions over the current selection.
 *
 * **Why this lives in the store and not in the Action Center dialog.** The dialog is rendered inside
 * the shell's `@switch`, so closing it destroys the component. An execution owned by that component
 * would either be cancelled on close (if correctly tied to its lifecycle) or leak (if not) — and it
 * previously leaked, which made "closing the dialog does not abort the action" true only by accident.
 * Holding the subscription here makes surviving the close a deliberate property: the store outlives
 * every dialog, so `takeUntilDestroyed` in the dialog stays correct and nothing silently aborts.
 *
 * It also gives a reopened dialog a truthful state. Because {@link actionExecution} is store state
 * rather than a component signal, reopening mid-flight still reports the run as in progress, which is
 * what stops the same action being fired twice over the same rows.
 */
export function withActionExecution() {
    return signalStoreFeature(
        {
            state: type<DotContentDriveState>()
        },
        withRunExecution(),
        // CSV imports (#37896) in their own feature, on top of the public run methods.
        withImportRuns(),
        // Outcomes the page missed (#38378): last, so it can reuse every restore and report
        // method above. Here rather than in the store, which is at `signalStore`'s feature limit.
        withRunRecovery()
    );
}

/**
 * The runs, their status indicator and their outcomes, shared by every operation. Kept apart from
 * {@link withActionExecution} so a feature such as {@link withImportRuns} can be composed on top of
 * its public methods: chained in one feature, the methods type widens and cannot be required.
 */
function withRunExecution() {
    return signalStoreFeature(
        {
            state: type<DotContentDriveState>()
        },
        withState<WithActionExecutionState>({
            runs: {},
            actionExecutionResults: [],
            refreshJobIds: [],
            uploadJobs: {},
            folderDeleteJobs: {},
            settledFolderDeleteJobs: [],
            folderDeleteRefusal: undefined,
            duplicateJobs: {},
            settledDuplicateJobs: [],
            settledUploadJobs: [],
            unclaimedUploadCompletions: {},
            unclaimedRefreshCompletions: {},
            folderDuplicateRefusal: undefined
        }),
        withComputed(({ runs, actionExecutionResults }) => ({
            /**
             * The outcome waiting to be presented, or `undefined` when none is.
             *
             * The head of the queue, not a slot of its own: every consumer wants "the next thing to
             * show", and draining is what advances it. Keeping the singular name means the shell and
             * the dialog read exactly what they always did, while the queue behind it stops a second
             * outcome landing in the same tick from overwriting this one.
             */
            actionExecutionResult: computed(() => actionExecutionResults()[0]),
            /** Runs in flight, in insertion order. */
            activeRuns: computed(() => Object.values(runs())),
            /**
             * Runs the toolbar indicator speaks for: the ones with nothing to mark.
             *
             * A run over rows is already reported by those rows dimming, so a toolbar line saying
             * the same thing is the duplication this feature set out to remove. A run with no
             * targets has no other surface at all — an upload's content does not exist until the run
             * creates it — so the indicator is the only place it can be seen.
             */
            unmarkedRuns: computed(() =>
                Object.values(runs()).filter((run) => run.targets.length === 0)
            ),
            /**
             * The run the indicator names when there is exactly one.
             *
             * Kept as a single value so every existing consumer reads unchanged; with several runs
             * it is `undefined` and the indicator falls back to a count (FR-017). Naming one of
             * several arbitrarily would be worse than naming none.
             */
            actionExecution: computed<DotContentDriveActionExecution | undefined>(() => {
                const active = Object.values(runs());

                return active.length === 1 ? active[0] : undefined;
            }),
            /** How many runs are in flight, of any kind. */
            activeRunCount: computed(() => Object.keys(runs()).length),
            /**
             * The run the toolbar names, when exactly one has nothing to mark.
             *
             * Separate from `actionExecution` on purpose: that is the general "is something
             * running" signal, read by the Action Center to gate itself. This one is presentation —
             * which runs the *indicator* should speak for — and the answer is only those the rows
             * cannot speak for themselves.
             */
            toolbarRun: computed<DotContentDriveActionExecution | undefined>(() => {
                const unmarked = Object.values(runs()).filter((run) => run.targets.length === 0);

                return unmarked.length === 1 ? unmarked[0] : undefined;
            }),
            /** How many runs the indicator speaks for. */
            toolbarRunCount: computed(
                () => Object.values(runs()).filter((run) => run.targets.length === 0).length
            ),
            /**
             * How many runs lock the Action Center dialog while they last.
             *
             * A backgrounded run is left out: it is reported, but what it acts on stays usable.
             */
            blockingRunCount: computed(
                () => Object.values(runs()).filter((run) => !run.backgrounded).length
            ),
            /** The indicator's runs that also refuse opening the Action Center from the toolbar. */
            toolbarBlockingRunCount: computed(
                () =>
                    Object.values(runs()).filter(
                        (run) => run.targets.length === 0 && !run.backgrounded
                    ).length
            ),
            /**
             * Every inode any in-flight run is acting on.
             *
             * Keyed by inode, not identifier: the language filter is multi-select, so one identifier
             * can legitimately occupy several rows and marking by identifier would mark siblings
             * that nothing is happening to.
             */
            busyRows: computed(() => Object.values(runs()).flatMap((run) => run.targets))
        })),
        withMethods(
            (
                store,
                workflowActionsFireService = inject(DotWorkflowActionsFireService),
                httpErrorManagerService = inject(DotHttpErrorManagerService),
                addToBundleService = inject(AddToBundleService),
                pushPublishService = inject(PushPublishService),
                bulkRefreshService = inject(DotBulkRefreshService),
                folderBulkDeleteService = inject(DotFolderBulkDeleteService),
                folderBulkDuplicateService = inject(DotFolderBulkDuplicateService),
                destroyRef = inject(DestroyRef)
            ) => {
                /**
                 * The key a run is stored under: what it is, and what it is about.
                 *
                 * Natural rather than generated. It has to be unique, and this already is: a second
                 * run with the same key is exactly what {@link isRunning} refuses, so a collision
                 * cannot arise. It also makes the guard a single lookup instead of a scan over every
                 * live run intersecting target arrays, and leaves callers holding something readable
                 * rather than an opaque token.
                 *
                 * Caveat worth knowing: a target containing the separator could in principle collide.
                 * The colliding case is "same operation, same items", which the guard refuses anyway,
                 * so it fails safe.
                 */
                const runKey = (operation: string, targets: string[]): string =>
                    `${operation}:${targets.join(',')}`;

                /** Tells duplicates apart, which share an operation and mark no rows. */
                let duplicateSequence = 0;

                /**
                 * Registers a run and returns its key.
                 *
                 * Also clears any pending outcome, so a stale result cannot sit next to a new run.
                 */
                const startRun = (run: Omit<DotContentDriveRun, 'runId'>): string => {
                    const runId = runKey(run.operation, run.targets);

                    // The queue is deliberately left alone. This used to clear it so a stale result
                    // could not sit beside a new run, but with several runs in flight that discards
                    // an outcome nobody has seen yet — and starting one run while another settles is
                    // ordinary now. Presentation drains the queue; starting work does not.
                    patchState(store, {
                        runs: { ...store.runs(), [runId]: { ...run, runId } }
                    });

                    return runId;
                };

                /** Removes one run. Safe for a key already gone. */
                const endRun = (runId: string): void => {
                    const remaining = { ...store.runs() };
                    delete remaining[runId];

                    patchState(store, { runs: remaining });
                };

                /**
                 * Whether this exact operation is already running over these items.
                 *
                 * Scoped to the operation *and* its targets (FR-016): firing Publish twice on the
                 * same row is refused, locking a row while an upload runs is not.
                 */
                const isRunning = (operation: string, targets: string[]): boolean => {
                    const active = Object.values(store.runs());

                    // Two checks, because the natural key alone is not enough. Publish on [a,b] and
                    // Publish on [a] are *different* keys, so a key match would let the second
                    // through and act on row `a` twice at once. Busy rows are non-interactive in the
                    // UI, but a disabled control is an affordance, not a lock on the store.
                    //
                    // The overlap check is also stronger than the operation-scoped one it replaces:
                    // it refuses *any* run over an item another run is already touching, which is
                    // what the row marks already tell the author. The key check is what still covers
                    // a run with no item targets at all, such as an upload.
                    return (
                        runKey(operation, targets) in store.runs() ||
                        active.some((run) => run.targets.some((target) => targets.includes(target)))
                    );
                };

                /**
                 * Settles a finished run by publishing its result for the shell to present.
                 *
                 * Refreshing the grid is deliberately *not* done here. `loadItems` belongs to the base
                 * store's own `withMethods`, and a feature cannot reach it: the accumulated methods
                 * type at this point in the composition widens to `MethodsDictionary`, so declaring it
                 * via `methods: type<...>()` does not compile. It would also be redundant — `loadItems`
                 * already sets `LOADING` and clears the selection itself. The shell reloads when it
                 * consumes the result, which is where the rest of the post-run UI work already lives.
                 */
                const onSettled = (
                    runId: string,
                    result: DotContentDriveActionExecutionResult
                ): void => {
                    endRun(runId);
                    patchState(store, {
                        actionExecutionResults: [...store.actionExecutionResults(), result]
                    });
                };

                /**
                 * Abandons a run whose outcome cannot be known, routing it through the same error
                 * path as a transport failure.
                 *
                 * The multi-contentlet endpoint streams `results` and then `summary`, and the writer
                 * swallows an `IOException` mid-stream — so a 200 whose body has no `summary` is
                 * reachable. There is no honest count to report in that case: substituting
                 * `inodes.length` claims every item succeeded, and substituting `0` claims a total
                 * failure. Both invent a number the server never sent, and the first does it in the
                 * reassuring direction. Publishing no result at all leaves the user with an error
                 * rather than a fabricated success.
                 */
                const onUnknownOutcome = (runId: string): void => {
                    endRun(runId);
                    httpErrorManagerService.handle(
                        new HttpErrorResponse({
                            status: 500,
                            statusText: 'The action response carried no summary'
                        })
                    );
                };

                /**
                 * Runs one of the legacy `RemotePublishAjaxAction` bulk operations.
                 *
                 * Add to Bundle and Push Publish differ only in which servlet command they call and
                 * in what to say when it answers with nothing usable. Everything else — the replay
                 * guard, the in-flight marker, the error routing and the count arithmetic — is the
                 * *servlet's* response contract rather than either action's own logic, so it belongs
                 * in one place. A third command should be a call, not another copy.
                 *
                 * Deliberately not `onUnknownOutcome`, which serves the `bulkFire` path: that
                 * endpoint answers with a `summary` object, so "no honest count" is a different
                 * shape and a different message from the servlet's non-numeric `errors`.
                 *
                 * @param actionName Shown in the toolbar indicator and the result toast
                 * @param identifiers Asset identifiers — the servlet splits `assetIdentifier` on ","
                 * @param request Built lazily, so nothing is posted when the guards refuse the run
                 * @param noResultMessage Reported when the response carries no numeric `errors`
                 */
                const fireLegacyServletBulk = (
                    actionName: string,
                    identifiers: string[],
                    request: () => Observable<DotAjaxActionResponseView>,
                    noResultMessage: string,
                    rowTargets: string[] = []
                ): void => {
                    // Falls back to the identifiers when a caller has no rows to name. Defaulting
                    // to an empty list instead would key every run of this action to the same
                    // string, so bundling one asset would refuse to bundle a different one — the
                    // exact repeat-fire collision the key exists to make impossible.
                    const targets = rowTargets.length ? rowTargets : identifiers;

                    if (!identifiers.length || isRunning(actionName, targets)) {
                        return;
                    }

                    const runId = startRun({
                        operation: actionName,
                        // Counted in identifiers, because that is what the server queues: language
                        // versions of one contentlet are one asset.
                        total: identifiers.length,
                        // Targeted by inode, because that is what a *row* is. These two actions are
                        // the only ones whose request vocabulary differs from the listing's, and
                        // registering the run under identifiers meant it marked no row and could
                        // not overlap with an inode-keyed run over the same content.
                        targets
                    });

                    request()
                        .pipe(
                            take(1),
                            catchError((error) => {
                                endRun(runId);
                                httpErrorManagerService.handle(error);

                                return EMPTY;
                            })
                        )
                        .subscribe((result) => {
                            // The servlet answers 200 for its own failures too: on a
                            // `DotPublisherException` it writes `{"errors": "<message>"}` with no
                            // `total`, and when the publisher returns nothing it writes no body at
                            // all. Either shape would arrive here as a "success" — the first
                            // producing `NaN` from `total - "<message>"`, the second reporting zero
                            // of everything on what may well have worked. Neither is a result worth
                            // showing, so both go to the error handler instead.
                            if (typeof result?.errors !== 'number') {
                                endRun(runId);
                                httpErrorManagerService.handle(
                                    new HttpErrorResponse({
                                        status: 500,
                                        statusText:
                                            typeof result?.errors === 'string'
                                                ? result.errors
                                                : noResultMessage
                                    })
                                );

                                return;
                            }

                            onSettled(runId, {
                                actionName,
                                // `total` counts everything queued, failures included, so the
                                // successes are what is left after removing them.
                                successCount: Math.max((result.total ?? 0) - result.errors, 0),
                                skippedCount: 0,
                                failedCount: result.errors,
                                // Both consumers of this path — Add to Bundle and Push Publish —
                                // change nothing in the listing, so their success has to be said out
                                // loud or the author gets no sign at all. The row-based operations
                                // stay silent precisely because their rows *do* change.
                                confirmSuccess: true
                            });
                        });
                };

                /**
                 * Remembers a batch this store submitted, so its completion can be told from
                 * another tab's.
                 *
                 * @param affectedFolders where the batch landed, as `//hostname/path` refs
                 */
                const trackUploadJob = (
                    jobId: string,
                    affectedFolders: string[] = [],
                    runId?: string,
                    baseType?: string
                ): void => {
                    patchState(store, {
                        uploadJobs: {
                            ...store.uploadJobs(),
                            [jobId]: { affectedFolders, runId, baseType }
                        }
                    });
                };

                /** Whether this page submitted, or restored, the upload batch with this job id. */
                const isTrackedUpload = (jobId: string): boolean =>
                    Object.hasOwn(store.uploadJobs(), jobId);

                /**
                 * Publishes a finished batch's outcome, or reports that it cannot be trusted.
                 *
                 * Mirrors {@link reportRefreshCompleted} deliberately: same correlation, same
                 * refusal to invent numbers. What differs is that an upload's outcome carries
                 * the folders it changed, so the shell can decide whether the listing it is
                 * showing can display the result at all.
                 */
                const reportUploadCompleted = (
                    actionName: string,
                    event: DotBulkUploadCompletedEvent
                ): void => {
                    const tracked = store.uploadJobs();

                    // Redelivery is the only reason to see one twice.
                    if (!event.jobId || store.settledUploadJobs().includes(event.jobId)) {
                        return;
                    }

                    if (!isTrackedUpload(event.jobId)) {
                        // Not ours, as far as this page knows: another tab's batch, or one of
                        // this author's finishing before the restore, or the answer that accepted
                        // it, has placed it. Silent by design — an error here would blame this
                        // author for someone else's — and held, so either can still report it.
                        patchState(store, {
                            unclaimedUploadCompletions: holdUnclaimed(
                                store.unclaimedUploadCompletions(),
                                event.jobId,
                                { actionName, event }
                            )
                        });

                        return;
                    }

                    patchState(store, {
                        settledUploadJobs: [...store.settledUploadJobs(), event.jobId]
                    });

                    const { affectedFolders, runId, baseType } = tracked[event.jobId];
                    const remaining = { ...tracked };
                    delete remaining[event.jobId];
                    patchState(store, { uploadJobs: remaining });

                    // The run reporting the server phase outlives the request that started it,
                    // so this event is the only thing left that knows the batch is over. Ended
                    // before the outcome is published, so the indicator is already quiet when
                    // the message about it appears.
                    if (runId) {
                        endRun(runId);
                    }

                    // The state first, because the counters cannot answer this. A run that
                    // gave up still records the counters it reached, and those can close over
                    // `total` perfectly well — publishing them would tell the author their
                    // batch finished when it was abandoned. Only SUCCESS and CANCELED are
                    // outcomes worth reporting; a cancellation is something the author did, and
                    // its counts say how far it got before they stopped it.
                    if ('SUCCESS' !== event.state && 'CANCELED' !== event.state) {
                        httpErrorManagerService.handle(
                            new HttpErrorResponse({
                                status: 500,
                                statusText: `The upload did not report a usable outcome (state: ${event.state})`
                            })
                        );

                        return;
                    }

                    const closes =
                        undefined !== event.total &&
                        (event.successCount ?? 0) +
                            (event.failedCount ?? 0) +
                            (event.skippedCount ?? 0) ===
                            event.total;

                    if (!closes) {
                        // Either no counters at all, or counters that do not account for every
                        // file. Both are unusable: trusting the zeros would report a run over
                        // nothing, and the author would believe their files were never sent.
                        httpErrorManagerService.handle(
                            new HttpErrorResponse({
                                status: 500,
                                statusText: 'The upload did not report an outcome for every file'
                            })
                        );

                        return;
                    }

                    patchState(store, {
                        actionExecutionResults: [
                            ...store.actionExecutionResults(),
                            {
                                actionName,
                                successCount: event.successCount ?? 0,
                                skippedCount: event.skippedCount ?? 0,
                                failedCount: event.failedCount ?? 0,
                                affectedFolders,
                                // An upload's shortfall needs its own sentence. The default is the
                                // workflow one, which explains failures as missing permissions or
                                // content locked by another user, and skips as the action not being
                                // on the item's workflow step — none of which an upload can mean.
                                partialDetailKey: 'content-drive.upload.toast.partial',
                                // Carried whole rather than summarised here: turning results into
                                // copy is the shell's business, and the store has no message
                                // service to do it with.
                                failures: event.results,
                                duplicateSubmission: event.duplicateSubmission,
                                // Carried because the flag alone does not say what happened to the
                                // folder: see FR-040b.
                                baseType,
                                // It arrives unprompted, long after the click, so it announces
                                // itself and must not interrupt whatever is happening now.
                                backgrounded: true
                            }
                        ]
                    });
                };

                /** Whether this page is tracking the duplication with this job id. */
                const isTrackedDuplicate = (jobId: string): boolean =>
                    Object.hasOwn(store.duplicateJobs(), jobId);

                /** Whether this page already knows the duplication: still tracked, or reported. */
                const isKnownDuplicate = (jobId: string): boolean =>
                    isTrackedDuplicate(jobId) || store.settledDuplicateJobs().includes(jobId);

                /**
                 * Registers the status run for a duplication. Backgrounded, because a folder being
                 * duplicated stays fully usable.
                 *
                 * @param discriminator keeps the key unique: with no rows to mark, two duplicates
                 * would otherwise share one, and the first to finish would end both reports
                 */
                const startDuplicateRun = (
                    discriminator: string | number,
                    folderCount: number
                ): string =>
                    startRun({
                        operation: `${DUPLICATE_FOLDER_OPERATION}:${discriminator}`,
                        total: folderCount,
                        targets: [],
                        labelKey: duplicateIndicatorKey(folderCount),
                        backgrounded: true
                    });

                /** Remembers a duplication, so its completion can end its run and name its folders. */
                const trackDuplicateJob = (
                    jobId: string,
                    affectedFolders: string[],
                    runId: string
                ): void => {
                    patchState(store, {
                        duplicateJobs: {
                            ...store.duplicateJobs(),
                            [jobId]: { affectedFolders, runId }
                        }
                    });
                };

                /**
                 * Shows the server's folder count on the run instead of the one sent: the server
                 * collapses repeated and nested paths, and the report has to agree with the outcome
                 * that follows. Left as sent when the instance is older than the field.
                 */
                const applySubmittedCount = (
                    runId: string,
                    submitted: number | undefined
                ): void => {
                    const run = store.runs()[runId];

                    if (!run || submitted === undefined) {
                        return;
                    }

                    patchState(store, {
                        runs: {
                            ...store.runs(),
                            [runId]: {
                                ...run,
                                total: submitted,
                                labelKey: duplicateIndicatorKey(submitted)
                            }
                        }
                    });
                };

                /**
                 * Handles a duplication the server refused. No job was created, so no completion is
                 * coming and the run ends here.
                 */
                const onDuplicateRefused = (
                    runId: string,
                    refusal: DotFolderBulkDuplicateRefusal
                ): Observable<never> => {
                    endRun(runId);

                    const kind = refusal?.kind ?? 'UNCLASSIFIED';
                    const response = refusal?.response;

                    // A 401 signs the author back in, which only the HTTP error manager does. A 403
                    // never reaches here: the service reads every one as not entitled.
                    if ('UNCLASSIFIED' === kind && 401 === response?.status) {
                        httpErrorManagerService.handle(response);

                        return EMPTY;
                    }

                    // Everything else gets our own words, a transport failure included. The
                    // server's sentence is logged, not shown: it is not localised (FR-024).
                    console.warn(
                        'UNCLASSIFIED' === kind
                            ? 'Content drive folder duplicate refused'
                            : `Content drive folder duplicate refused: ${kind}`,
                        refusal?.message
                    );
                    patchState(store, { folderDuplicateRefusal: kind });

                    return EMPTY;
                };

                /**
                 * Tracks an accepted duplication, or ends its run when the page already knows it.
                 *
                 * A small job can finish, and its completion be pushed, before this answer arrives.
                 * That completion found nothing tracked and could not end the run, so it ends here.
                 * The restore on load may also have placed the job already; its report stands, and
                 * replacing that entry would leave one report unending. Either way an unreported
                 * job is remembered, so its outcome survives a reload.
                 */
                const onDuplicateAccepted = (
                    runId: string,
                    affectedFolders: string[],
                    response: DotFolderBulkDuplicateSubmitResponse | null
                ): void => {
                    // Remembered so its outcome survives a reload or a lost socket (#38378). Also
                    // when the load read restored it first: that run is this page's, and only a
                    // run already reported has nothing left to remember.
                    if (response?.jobId && !store.settledDuplicateJobs().includes(response.jobId)) {
                        rememberDriveRun(response.jobId, 'duplicate');
                    }

                    if (!response?.jobId || isKnownDuplicate(response.jobId)) {
                        endRun(runId);

                        return;
                    }

                    trackDuplicateJob(response.jobId, affectedFolders, runId);
                    applySubmittedCount(runId, response.submitted);
                };

                /**
                 * Stops tracking a finished duplication and ends its run, whatever the outcome.
                 *
                 * @returns where the duplicates landed, or `undefined` for a run from before a reload
                 */
                const settleDuplicateJob = (jobId: string): string[] | undefined => {
                    const trackedJob = isTrackedDuplicate(jobId)
                        ? store.duplicateJobs()[jobId]
                        : undefined;

                    if (trackedJob?.runId) {
                        endRun(trackedJob.runId);
                    }

                    const remaining = { ...store.duplicateJobs() };
                    delete remaining[jobId];
                    patchState(store, {
                        duplicateJobs: remaining,
                        settledDuplicateJobs: [...store.settledDuplicateJobs(), jobId]
                    });

                    return trackedJob?.affectedFolders;
                };

                /**
                 * Why a duplication's completion cannot be reported, or `undefined` when it can.
                 *
                 * A run that died still carries the counters it reached, so the state is checked
                 * first. Counters that do not close over `total` are unusable too: trusting the
                 * zeros would report a run over nothing, and substituting the number submitted
                 * would claim every folder was duplicated.
                 */
                const unusableDuplicateOutcome = (
                    event: DotFolderBulkDuplicateCompletedEvent
                ): string | undefined => {
                    if ('SUCCESS' !== event.state && 'CANCELED' !== event.state) {
                        return `The duplication did not report a usable outcome (state: ${event.state})`;
                    }

                    const closes =
                        undefined !== event.total &&
                        (event.successCount ?? 0) +
                            (event.failedCount ?? 0) +
                            (event.skippedCount ?? 0) ===
                            event.total;

                    return closes
                        ? undefined
                        : 'The duplication did not report an outcome for every folder';
                };

                /** The toast-ready outcome of a usable duplication completion. */
                const buildDuplicateOutcome = (
                    actionName: string,
                    event: DotFolderBulkDuplicateCompletedEvent,
                    affectedFolders: string[] | undefined
                ): DotContentDriveActionExecutionResult => ({
                    actionName,
                    successCount: event.successCount ?? 0,
                    failedCount: event.failedCount ?? 0,
                    skippedCount: event.skippedCount ?? 0,
                    // The names and reasons are the point of a partial outcome.
                    failures: (event.results ?? []).filter((item) => 'SUCCESS' !== item.status),
                    outcomeKind: OUTCOME_KIND.FOLDER_DUPLICATE,
                    // Same reason as delete's: skipped means covered by a selected parent or not
                    // reached after a cancel, never a workflow step.
                    partialDetailKey: 'content-drive.duplicate.toast.partial',
                    // Said as cancelled whatever the counts, as the bell says it.
                    cancelled: 'CANCELED' === event.state,
                    // Absent for a run from before a reload, which means "reload regardless"
                    // rather than "nothing changed".
                    ...(affectedFolders ? { affectedFolders } : {}),
                    backgrounded: true
                });

                /** Whether a duplicate from the active listing still needs its status put back. */
                const isRestorableDuplicate = (run: DotFolderDuplicateActiveRun): boolean =>
                    run.assetPaths.length > 0 && !isKnownDuplicate(run.id);

                /** Puts back one running duplicate's status, tracked as a fresh submission is. */
                const restoreDuplicateRun = (run: DotFolderDuplicateActiveRun): void => {
                    const runId = startDuplicateRun(run.id, run.assetPaths.length);

                    trackDuplicateJob(run.id, toParentFolderRefs(run.assetPaths), runId);
                };

                /**
                 * Reports a batch that finished while the active listing was being read, now that
                 * the listing shows it is this author's, instead of restoring a status nothing
                 * would end.
                 */
                const reportEarlyUploadCompletion = (run: DotBulkUploadActiveRun): void => {
                    const unclaimed = store.unclaimedUploadCompletions();

                    if (!Object.hasOwn(unclaimed, run.id)) {
                        return;
                    }

                    const { actionName, event } = unclaimed[run.id];
                    const remaining = { ...unclaimed };
                    delete remaining[run.id];
                    patchState(store, { unclaimedUploadCompletions: remaining });

                    trackUploadJob(run.id, [], undefined, run.baseType);
                    reportUploadCompleted(actionName, event);
                };

                /** Whether a batch from the active listing still needs its status put back. */
                const isRestorableUpload = (run: DotBulkUploadActiveRun): boolean =>
                    run.fileCount > 0 &&
                    !isTrackedUpload(run.id) &&
                    !store.settledUploadJobs().includes(run.id);

                /** Puts back one running batch's status, tracked as an accepted batch is. */
                const restoreUploadRun = (run: DotBulkUploadActiveRun): void => {
                    const runId = startRun({
                        operation: `${UPLOAD_BATCH_OPERATION}:${run.id}`,
                        labelKey: uploadIndicatorKey(run.fileCount, { backgrounded: true }),
                        total: run.fileCount,
                        targets: []
                    });

                    trackUploadJob(run.id, [], runId, run.baseType);
                };

                /**
                 * Drops the completions the restore did not claim, which belong to other tabs or
                 * other authors.
                 */
                const dropUnclaimedUploadCompletions = (): void => {
                    patchState(store, { unclaimedUploadCompletions: {} });
                };

                /**
                 * Reports a finished bulk refresh, from the pushed completion event.
                 *
                 * Feeds the same {@link onSettled} path as every other action, so the toast copy,
                 * severity, grid reload and selection clear all behave identically — with its own
                 * partial-outcome wording, because a reindex falls short for different reasons than a
                 * workflow fire.
                 *
                 * Three ways a run can arrive with nothing honest to report, all of which would
                 * otherwise render as a green success toast:
                 *
                 * 1. No counters at all.
                 * 2. A state whose counters describe only how far the job got before dying — a
                 *    permanently failed job still carries the counters it had reached, so an all-zero
                 *    result is indistinguishable from a clean run over nothing unless state is checked.
                 * 3. Counters that do not close over `total`, meaning the run did not account for
                 *    every item and the shortfall is unexplained.
                 */
                const reportRefreshCompleted = (
                    actionName: string,
                    event: DotBulkRefreshCompletedEvent
                ): void => {
                    if (!event.jobId) {
                        return;
                    }

                    if (!store.refreshJobIds().includes(event.jobId)) {
                        // Not ours as far as this page knows: another tab's run, or one of this
                        // page's that finished before its answer arrived. Silent by design - an
                        // error toast here would blame the user for somebody else's event - and
                        // held, so that answer can still report it.
                        patchState(store, {
                            unclaimedRefreshCompletions: holdUnclaimed(
                                store.unclaimedRefreshCompletions(),
                                event.jobId,
                                { actionName, event }
                            )
                        });

                        return;
                    }

                    patchState(store, {
                        refreshJobIds: store.refreshJobIds().filter((id) => id !== event.jobId)
                    });

                    const closes =
                        undefined !== event.total &&
                        (event.successCount ?? 0) +
                            (event.failedCount ?? 0) +
                            (event.skippedCount ?? 0) ===
                            event.total;

                    if ('SUCCESS' !== event.state && 'CANCELED' !== event.state) {
                        // Note what is not touched: actionExecution. It may belong to a different
                        // action that is still running - a reindex no longer locks the dialog, so
                        // that is an ordinary situation, and clearing it here would un-gate that
                        // action early.
                        httpErrorManagerService.handle(
                            new HttpErrorResponse({
                                status: 500,
                                statusText: `The reindex did not report a usable outcome (state: ${event.state})`
                            })
                        );

                        return;
                    }

                    if (!closes) {
                        httpErrorManagerService.handle(
                            new HttpErrorResponse({
                                status: 500,
                                statusText: 'The reindex counters did not account for every item'
                            })
                        );

                        return;
                    }

                    // Still not onSettled, but for a smaller reason now: a reindex never
                    // registered a run, so there is nothing to settle. Before the registry this
                    // also had to avoid wiping a *different* action's slot; keying runs by id
                    // removed that hazard.
                    patchState(store, {
                        actionExecutionResults: [
                            ...store.actionExecutionResults(),
                            {
                                actionName,
                                successCount: event.successCount ?? 0,
                                skippedCount: event.skippedCount ?? 0,
                                failedCount: event.failedCount ?? 0,
                                partialDetailKey:
                                    'content-drive.action-center.toast.refreshed-partial',
                                backgrounded: true
                            }
                        ]
                    });
                };

                return {
                    /**
                     * Fires a quick action (lock, unlock) over the given inodes.
                     *
                     * Counts come from the response rather than `inodes.length`: the endpoint answers
                     * 200 with per-item failures inside, so a lock held by another user or a
                     * permission the row state could not see would otherwise read as a success.
                     */
                    executeQuickAction: (
                        actionId: string,
                        actionName: string,
                        inodes: string[]
                    ): void => {
                        if (!inodes.length || isRunning(actionId, inodes)) {
                            return;
                        }

                        const runId = startRun({
                            operation: actionId,
                            total: inodes.length,
                            targets: inodes
                        });

                        workflowActionsFireService
                            .fireDefaultAction({ action: actionId, inodes })
                            .pipe(
                                take(1),
                                catchError((error) => {
                                    endRun(runId);
                                    httpErrorManagerService.handle(error);

                                    return EMPTY;
                                })
                            )
                            .subscribe((result) => {
                                const summary = result?.summary;

                                if (!summary) {
                                    onUnknownOutcome(runId);

                                    return;
                                }

                                onSettled(runId, {
                                    actionName,
                                    successCount: summary.successCount,
                                    skippedCount: 0,
                                    failedCount: summary.failCount
                                });
                            });
                    },

                    /**
                     * Submits folders to be duplicated in place, and remembers the job so its pushed
                     * outcome can be reported.
                     *
                     * Submit and stop, like {@link executeRefresh}: nothing waits and no deadline is
                     * started. The run is reported on the status indicator until its completion or
                     * a refusal ends it, but it is backgrounded: duplicating a folder leaves it fully
                     * usable, so nothing is marked busy and nothing is locked. No repeat is refused
                     * either; asking for the same folders twice is the author's choice, and the
                     * server names each duplicate apart.
                     *
                     * @param actionName label for the outcome, kept for the completion report
                     * @param assetPaths site-qualified folder paths, such as `//demo.dotcms.com/blogs/`
                     */
                    executeDuplicate: (_actionName: string, assetPaths: string[]): void => {
                        // `_actionName` is kept for symmetry with the other submits; the completion
                        // resolves its own label, since a run can outlive the page that named it.
                        if (!assetPaths.length) {
                            return;
                        }

                        const affectedFolders = toParentFolderRefs(assetPaths);
                        const runId = startDuplicateRun(
                            (duplicateSequence += 1),
                            assetPaths.length
                        );

                        folderBulkDuplicateService
                            .duplicate(assetPaths)
                            .pipe(
                                take(1),
                                catchError((refusal: DotFolderBulkDuplicateRefusal) =>
                                    onDuplicateRefused(runId, refusal)
                                ),
                                takeUntilDestroyed(destroyRef)
                            )
                            .subscribe((response) =>
                                onDuplicateAccepted(runId, affectedFolders, response)
                            );
                    },

                    /**
                     * Reports a finished duplication, from the pushed completion event.
                     *
                     * Mirrors {@link reportFolderDeleteCompleted}, so the two folder operations
                     * settle the same way. Ownership is the server's answer: the completion is
                     * addressed to the submitter only, so every one that arrives belongs to this
                     * author. What {@link duplicateJobs} adds is where the duplicates landed, which
                     * a run from before a reload no longer knows, and then the listing reloads
                     * whatever folder is on screen.
                     *
                     * Only SUCCESS and CANCELED are outcomes, and only when the counters close over
                     * `total`. A run that died still carries the counters it reached, and reporting
                     * those would read as a finished duplication.
                     */
                    reportDuplicateCompleted: (
                        actionName: string,
                        event: DotFolderBulkDuplicateCompletedEvent
                    ): void => {
                        // The only reason to see one twice is redelivery.
                        if (!event.jobId || store.settledDuplicateJobs().includes(event.jobId)) {
                            return;
                        }

                        const affectedFolders = settleDuplicateJob(event.jobId);
                        const unusable = unusableDuplicateOutcome(event);

                        if (unusable) {
                            httpErrorManagerService.handle(
                                new HttpErrorResponse({ status: 500, statusText: unusable })
                            );

                            return;
                        }

                        patchState(store, {
                            actionExecutionResults: [
                                ...store.actionExecutionResults(),
                                buildDuplicateOutcome(actionName, event, affectedFolders)
                            ]
                        });
                    },

                    /**
                     * Reindexes the given contentlet inodes.
                     *
                     * Submit-and-forget: the endpoint answers 202 and nothing here waits or guards. A
                     * second reindex is allowed to be fired — firing clears the selection, so it takes a
                     * deliberate re-selection, and reindexing the same rows again is wasteful rather
                     * than wrong.
                     *
                     * Reported through the same {@link onSettled} path as everything else, with its own
                     * partial-outcome copy: a failure here is content that could not be read or indexed
                     * and a skip is a cancelled run, neither of which is what the default copy blames.
                     *
                     * Only SUCCESS and CANCELED are reported as outcomes, and only when the counters
                     * close over `total`. A job that died mid-run still carries counters describing how
                     * far it got, and reporting those as a result would turn a failure into a green
                     * toast - the exact misleading success this endpoint exists to remove.
                     */
                    executeRefresh: (actionName: string, inodes: string[]): void => {
                        if (!inodes.length) {
                            return;
                        }

                        // Note what is NOT set: actionExecution. That field shows an "Applying …"
                        // indicator and locks the Action Center, and neither fits a job that runs for
                        // minutes and cannot report progress. The user is told at trigger that this is
                        // backgrounded, and told again when it finishes.
                        //
                        // Note also what is not started: a completion deadline. Nothing on screen is
                        // waiting, so there is nothing for one to unblock - and a client that gave up
                        // after N minutes would be reporting a failure it has no evidence of, over a
                        // run the server records in the notification bell either way.

                        // Submit and stop. The endpoint answers 202 and the reindex continues in the
                        // background; the outcome arrives on the socket subscription below rather than
                        // by asking for it. Nothing here waits.
                        bulkRefreshService
                            .refresh(inodes)
                            .pipe(
                                take(1),
                                catchError((error) => {
                                    // The only reindex failure a client sees directly: no job was
                                    // created, so no completion event is coming for it either.
                                    httpErrorManagerService.handle(error);

                                    return EMPTY;
                                }),
                                takeUntilDestroyed(destroyRef)
                            )
                            .subscribe((response) => {
                                if (!response?.jobId) {
                                    return;
                                }

                                // Remember the run so its completion event can be told apart from
                                // every other one this user's session receives.
                                patchState(store, {
                                    refreshJobIds: [...store.refreshJobIds(), response.jobId]
                                });

                                // A run over a few rows can finish before this answer arrives; its
                                // completion was held, and is reported now.
                                const held = store.unclaimedRefreshCompletions();

                                if (Object.hasOwn(held, response.jobId)) {
                                    const { actionName: heldName, event } = held[response.jobId];
                                    const remaining = { ...held };
                                    delete remaining[response.jobId];
                                    patchState(store, { unclaimedRefreshCompletions: remaining });
                                    reportRefreshCompleted(heldName, event);
                                }
                            });
                    },

                    reportRefreshCompleted,

                    /**
                     * Fires the selected workflow action over the given contentlet inodes.
                     *
                     * Contentlets whose scheme does not own the action are skipped server-side and
                     * reported in `skippedCount`, so a mixed-type selection partially skips by
                     * design — the result carries that through to the toast.
                     *
                     * `inputs` carries whatever the action declared it needs — a move destination in the
                     * `//hostname/path` form the actionlet reads, an assignee and comment, push publish
                     * settings. Each is ignored by an action that did not ask for it, which is why they
                     * stay optional on one method rather than becoming three: the request shape is
                     * identical either way, and only the filled-in parts are read server-side.
                     */
                    executeWorkflowAction: (
                        workflowActionId: string,
                        actionName: string,
                        contentletIds: string[],
                        inputs?: {
                            pathToMove?: string;
                            assignComment?: { assign: string; comment: string };
                            pushPublish?: DotActionBulkRequestOptions['additionalParams']['pushPublish'];
                        }
                    ): void => {
                        if (!contentletIds.length || isRunning(workflowActionId, contentletIds)) {
                            return;
                        }

                        // A move changes two folders: the one the rows leave and the one they
                        // arrive in. Every other workflow action changes rows where they already
                        // are, so the browsed folder is the only one affected.
                        const browsedFolder = browsedFolderRef(
                            store.currentSite()?.hostname,
                            store.path()
                        );
                        const affectedFolders = inputs?.pathToMove
                            ? [browsedFolder, normalizeFolderRef(inputs.pathToMove)]
                            : [browsedFolder];

                        const runId = startRun({
                            operation: workflowActionId,
                            total: contentletIds.length,
                            targets: contentletIds
                        });

                        const request: DotActionBulkRequestOptions = {
                            workflowActionId,
                            contentletIds,
                            additionalParams: {
                                assignComment: inputs?.assignComment ?? {
                                    assign: '',
                                    comment: ''
                                },
                                pushPublish: inputs?.pushPublish ?? {},
                                additionalParamsMap: {
                                    _path_to_move: inputs?.pathToMove ?? ''
                                }
                            }
                        };

                        workflowActionsFireService
                            .bulkFire(request)
                            .pipe(
                                take(1),
                                catchError((error) => {
                                    endRun(runId);
                                    httpErrorManagerService.handle(error);

                                    return EMPTY;
                                })
                            )
                            .subscribe((result) =>
                                onSettled(runId, {
                                    actionName,
                                    successCount: result?.successCount ?? 0,
                                    skippedCount: result?.skippedCount ?? 0,
                                    failedCount: result?.fails?.length ?? 0,
                                    affectedFolders
                                })
                            );
                    },

                    /**
                     * Adds the given contentlets to a bundle.
                     *
                     * Separate from the other two because it is not a workflow action at all: no
                     * actionlet, no step transition, and it posts form-encoded to the legacy
                     * `/DotAjaxDirector/…/addToBundle` servlet rather than a workflow endpoint. It
                     * shares the execution *state* so the toolbar indicator, the "one at a time" guard
                     * and the result toast all behave identically.
                     *
                     * Takes **identifiers**, not inodes — the one action here that does. A bundle holds
                     * one entry per identifier, so language versions of a contentlet are one asset.
                     *
                     * `total` is the server's count of assets actually queued, already deduped and with
                     * anything already in the bundle removed. It is reported rather than
                     * `identifiers.length` so the toast cannot claim more than was added.
                     */
                    executeAddToBundle: (
                        actionName: string,
                        bundle: DotBundle,
                        identifiers: string[],
                        inodes: string[] = []
                    ): void =>
                        fireLegacyServletBulk(
                            actionName,
                            identifiers,
                            // Comma-joined: the servlet splits `assetIdentifier` on "," and has
                            // always accepted several ids that way, so bulk needs no new endpoint.
                            () => addToBundleService.addToBundle(identifiers.join(','), bundle),
                            'Adding to the bundle returned no result',
                            inodes
                        ),

                    /**
                     * Push publishes the given identifiers to the chosen environments.
                     *
                     * Identifiers, not inodes: push publish sends the *asset*, so every language
                     * version of a contentlet is one entry — the same collapse Add to Bundle makes.
                     *
                     * Shares the legacy servlet's response shape with Add to Bundle, and the same
                     * caveat: it answers 200 for its own failures, so a body without a numeric
                     * `errors` is routed to the error handler rather than reported as a success.
                     *
                     * Known under-report on `publishexpire`. `RemotePublishAjaxAction.publish`
                     * creates one bundle for the publish half and a second for the expire half, and
                     * the second `responseMap` overwrites the first — so the counts that come back
                     * describe the expire half alone and the toast reports fewer items than were
                     * actually queued. Not a regression here: `PushPublishActionlet.doPushPublish`
                     * splits the same way, so the workflow path reports it identically.
                     */
                    executePushPublish: (
                        actionName: string,
                        identifiers: string[],
                        settings: DotWorkflowPushPublishValue,
                        inodes: string[] = []
                    ): void =>
                        fireLegacyServletBulk(
                            actionName,
                            identifiers,
                            () =>
                                pushPublishService.pushPublishAssets(
                                    identifiers.join(','),
                                    settings
                                ),
                            'The push publish returned no result',
                            inodes
                        ),

                    /**
                     * Registers a run this store did not fire itself, returning its id.
                     *
                     * The context menu and the drag-and-drop move own their own service calls and
                     * present their own outcomes, but the *in-flight* half belongs on the shared
                     * indicator like every other operation (FR-007). Without this the context menu
                     * had one way to say "working": blanking the whole listing.
                     */
                    startExternalRun: (run: Omit<DotContentDriveRun, 'runId'>): string =>
                        startRun(run),

                    /** Settles a run registered with {@link startExternalRun}. */
                    endExternalRun: (runId: string): void => endRun(runId),

                    /**
                     * Submits a bulk folder delete and marks the folders it accepted (#37063 US1).
                     *
                     * Two separate identities, deliberately:
                     *
                     * - `assetPaths` is what the **server** works in — site-qualified folder paths,
                     *   the same form the shipped single delete accepts. The caller builds them,
                     *   because it is the one that knows the site.
                     * - `targets` is what the **listing** marks by, and must carry **both** a
                     *   folder's `inode` and its `identifier`: the search service only backfills
                     *   `inode` from `identifier` when the API returned none, so neither is reliably
                     *   the key the row actually carries.
                     *
                     * The guard is the shared one — this operation over these folders — so a delete
                     * running for minutes never blocks an unrelated action, or a delete of different
                     * folders (FR-018).
                     */
                    executeFolderBulkDelete: (assetPaths: string[], targets: string[]): void => {
                        if (!assetPaths.length || isRunning(DELETE_FOLDER_OPERATION, targets)) {
                            return;
                        }

                        // No resolved label travels with the run: a run names itself through
                        // `operation` and an optional `labelKey`, and the toolbar only ever surfaces
                        // *unmarked* runs (`targets.length === 0`). This one is marked by
                        // construction, so a label on it could never reach a screen. The outcome
                        // toast has its own, resolved where that event is handled.
                        const runId = startRun({
                            operation: DELETE_FOLDER_OPERATION,
                            total: assetPaths.length,
                            targets
                        });

                        folderBulkDeleteService
                            .submit(assetPaths)
                            .pipe(
                                take(1),
                                catchError((refusal: DotFolderBulkDeleteRefusal) => {
                                    // A refusal means no run exists server-side, so nothing will
                                    // ever arrive to settle this one.
                                    endRun(runId);

                                    const kind = refusal?.kind ?? 'UNCLASSIFIED';

                                    // The kinds the endpoint reasoned about get their own words
                                    // (FR-041): an empty selection, too many folders and no
                                    // entitlement must not all read alike, and an overlap — the one
                                    // refusal an ordinary author can actually provoke — is
                                    // actionable where a generic failure is not.
                                    //
                                    // The server's own `message` is deliberately not rendered. It is
                                    // English the server generated, so it is not localised; it is
                                    // logged instead.
                                    if ('UNCLASSIFIED' !== kind) {
                                        console.warn(
                                            `Content drive folder delete refused: ${kind}`,
                                            refusal?.message
                                        );
                                        patchState(store, { folderDeleteRefusal: kind });

                                        return EMPTY;
                                    }

                                    // A 401 signs the author back in, which only the HTTP error
                                    // manager does. A 403 never reaches here: the service reads
                                    // every one as not entitled.
                                    const response = refusal?.response;

                                    if (401 === response?.status) {
                                        httpErrorManagerService.handle(response);

                                        return EMPTY;
                                    }

                                    // Not a refusal the endpoint reasoned about: a transport
                                    // failure, or an instance whose body carried no code. It gets
                                    // our own sentence, since that handler would show the server's
                                    // message, which is written for a log (FR-024).
                                    console.warn(
                                        'Content drive folder delete refused',
                                        refusal?.message
                                    );
                                    patchState(store, { folderDeleteRefusal: kind });

                                    return EMPTY;
                                })
                            )
                            .subscribe((handle) => {
                                // A delete of a few folders can finish, and its completion be
                                // reported, before this answer arrives. Tracking it now would
                                // leave its folders marked in flight with nothing left to end it.
                                if (store.settledFolderDeleteJobs().includes(handle.jobId)) {
                                    endRun(runId);

                                    return;
                                }

                                // The server's count, not the caller's. The two disagree whenever a
                                // duplicate or a nested path is dropped, and the first screen has to
                                // agree with the last (CR-03). Left as submitted when the instance
                                // is older than the field, which is the honest fallback.
                                const run = store.runs()[runId];

                                patchState(store, {
                                    // Remembered so the pushed completion can find its run. The
                                    // event is scoped to the submitting *user*, so another tab's
                                    // run reaches this store too and only ids in here are reported.
                                    folderDeleteJobs: {
                                        ...store.folderDeleteJobs(),
                                        [handle.jobId]: runId
                                    },
                                    ...(run && handle.submitted !== undefined
                                        ? {
                                              runs: {
                                                  ...store.runs(),
                                                  [runId]: { ...run, total: handle.submitted }
                                              }
                                          }
                                        : {})
                                });
                                rememberDriveRun(handle.jobId, 'delete');
                            });
                    },

                    /**
                     * Publishes a finished delete's outcome, or reports that it cannot be trusted.
                     *
                     * Mirrors {@link reportUploadCompleted} deliberately: same correlation, same
                     * refusal to invent numbers. What differs is only the vocabulary of the
                     * failures it carries.
                     */
                    reportFolderDeleteCompleted: (
                        actionName: string,
                        event: DotFolderBulkDeleteCompletedEvent
                    ): void => {
                        if (!event.jobId) {
                            return;
                        }

                        // Already reported here. The only reason to see one twice is redelivery.
                        if (store.settledFolderDeleteJobs().includes(event.jobId)) {
                            return;
                        }

                        const tracked = store.folderDeleteJobs();

                        // **Ownership is the server's answer, not this map's.** The completion is
                        // pushed with `Visibility.USER` addressed to the submitter, and
                        // `UserVerifier` delivers it only to sessions whose user matches — so every
                        // completion that arrives here belongs to this author by construction.
                        //
                        // What the map answers is narrower: whether *this page* submitted the run.
                        // Requiring that was why a delete started before a reload settled in
                        // silence — the map is store state and the reload emptied it, so the event
                        // arrived about a run nothing here remembered. The author was left with a
                        // folder gone from the listing, still sitting in the sidebar tree, and no
                        // word that their delete had finished (FR-024, FR-036).
                        const isLocalRun = Object.hasOwn(tracked, event.jobId);
                        const runId = isLocalRun ? tracked[event.jobId] : undefined;

                        const remaining = { ...tracked };
                        delete remaining[event.jobId];
                        patchState(store, {
                            folderDeleteJobs: remaining,
                            settledFolderDeleteJobs: [
                                ...store.settledFolderDeleteJobs(),
                                event.jobId
                            ]
                        });

                        // Only when this page has a run to end. A reload left none, and the
                        // indicator it would have quietened went with it.
                        //
                        // Ended before the outcome is published, so the indicator is already quiet
                        // when the message about it appears.
                        if (undefined !== runId) {
                            endRun(runId);
                        }

                        // The state first, because the counters cannot answer this. An abandoned
                        // run still records the counters it reached, and publishing them would tell
                        // the author their delete finished when it did not. A cancellation IS worth
                        // reporting: the author did it, and its counts say how far it got.
                        if ('SUCCESS' !== event.state && 'CANCELED' !== event.state) {
                            httpErrorManagerService.handle(
                                new HttpErrorResponse({
                                    status: 500,
                                    statusText: `The delete did not report a usable outcome (state: ${event.state})`
                                })
                            );

                            return;
                        }

                        const closes =
                            undefined !== event.total &&
                            (event.successCount ?? 0) +
                                (event.failedCount ?? 0) +
                                (event.skippedCount ?? 0) ===
                                event.total;

                        if (!closes) {
                            // Either no counters at all, or counters that do not account for every
                            // folder. Both are unusable: trusting the zeros would report a run over
                            // nothing, and substituting the number submitted would claim every
                            // folder was deleted.
                            httpErrorManagerService.handle(
                                new HttpErrorResponse({
                                    status: 500,
                                    statusText:
                                        'The delete did not report an outcome for every folder'
                                })
                            );

                            return;
                        }

                        patchState(store, {
                            actionExecutionResults: [
                                ...store.actionExecutionResults(),
                                {
                                    actionName,
                                    successCount: event.successCount ?? 0,
                                    failedCount: event.failedCount ?? 0,
                                    skippedCount: event.skippedCount ?? 0,
                                    // Counts alone tell an author a folder failed and nothing they
                                    // can act on. The names and reasons are the point of a partial
                                    // outcome (FR-026).
                                    failures: (event.results ?? []).filter(
                                        (item) => 'SUCCESS' !== item.status
                                    ),
                                    outcomeKind: OUTCOME_KIND.FOLDER_DELETE,
                                    // A skipped folder went with a selected parent or was not
                                    // reached after a cancel; the default sentence blames
                                    // workflow steps, which a folder does not have.
                                    partialDetailKey: 'content-drive.delete.toast.partial',
                                    // Said as cancelled whatever the counts, as the bell says it.
                                    cancelled: 'CANCELED' === event.state,
                                    // Arrived unprompted, possibly minutes after the author moved
                                    // on, so nothing on screen reflects it — the notification is
                                    // the only way they learn (FR-024).
                                    backgrounded: true
                                }
                            ]
                        });
                    },

                    /** Consumes a duplication refusal once the shell has said it. */
                    clearFolderDuplicateRefusal: (): void => {
                        patchState(store, { folderDuplicateRefusal: undefined });
                    },

                    /** Consumes the refusal once the shell has said it. */
                    clearFolderDeleteRefusal: (): void => {
                        patchState(store, { folderDeleteRefusal: undefined });
                    },

                    /**
                     * Puts back the status of this author's duplicates still running when the
                     * page loaded (FR-015 as amended, #37062).
                     *
                     * Each is registered as the run a fresh submission registers, backgrounded,
                     * and tracked by its job id, so the completion that follows ends it and is
                     * reported. Skipped: a run this page already tracks, and one whose completion
                     * has already arrived.
                     *
                     * @param runs the author's own runs from the queue's active listing
                     */
                    restoreDuplicateRuns: (runs: DotFolderDuplicateActiveRun[]): void => {
                        runs.filter(isRestorableDuplicate).forEach(restoreDuplicateRun);
                    },

                    /**
                     * Puts back the status of this author's upload batches still being processed
                     * when the page loaded (#37062).
                     *
                     * Each is registered as the background run an accepted batch registers, and
                     * tracked by its job id, so the completion that follows ends it and is
                     * reported. The folder it landed in is not known from the listing, so the
                     * listing reloads regardless when it ends. Skipped: a batch this page already
                     * tracks, and one whose completion has already arrived.
                     *
                     * @param runs the author's own batches from the queue's active listing
                     */
                    restoreUploadRuns: (runs: DotBulkUploadActiveRun[]): void => {
                        runs.forEach(reportEarlyUploadCompletion);
                        runs.filter(isRestorableUpload).forEach(restoreUploadRun);
                        dropUnclaimedUploadCompletions();
                    },

                    /**
                     * Puts back upload batches a status read found still running (#38378), as
                     * {@link restoreUploadRuns} does, but keeps the completions held for other
                     * batches: one may belong to a batch whose accepting answer is still on its
                     * way, and dropping it would leave that batch's status running for good.
                     *
                     * @param runs this author's own batches, read one by one
                     */
                    putBackUploadRuns: (runs: DotBulkUploadActiveRun[]): void => {
                        runs.forEach(reportEarlyUploadCompletion);
                        runs.filter(isRestorableUpload).forEach(restoreUploadRun);
                    },

                    /**
                     * Remembers a batch this page submitted, so its completion can be told from
                     * another tab's, and reports it right away when that completion has already
                     * arrived: a small batch can finish before the answer that accepted it. A
                     * batch already reported is left alone, and its run ended.
                     *
                     * @param affectedFolders where the batch landed, as `//hostname/path` refs
                     */
                    trackUploadJob: (
                        jobId: string,
                        affectedFolders: string[] = [],
                        runId?: string,
                        baseType?: string
                    ): void => {
                        // Already reported: the load read restored it and its completion arrived
                        // before the answer that accepted it. Tracked again, nothing would end it.
                        if (store.settledUploadJobs().includes(jobId)) {
                            if (runId) {
                                endRun(runId);
                            }

                            return;
                        }

                        trackUploadJob(jobId, affectedFolders, runId, baseType);
                        // Remembered so its outcome survives a reload or a lost socket (#38378).
                        rememberDriveRun(jobId, 'upload');

                        const held = store.unclaimedUploadCompletions();

                        if (!Object.hasOwn(held, jobId)) {
                            return;
                        }

                        const { actionName, event } = held[jobId];
                        const remaining = { ...held };
                        delete remaining[jobId];
                        patchState(store, { unclaimedUploadCompletions: remaining });
                        reportUploadCompleted(actionName, event);
                    },

                    reportUploadCompleted,

                    /**
                     * Ends, with no outcome, the run of an upload, folder delete or duplicate the
                     * server no longer knows: its status read answered 404, so no completion will
                     * come to end it (#38378). Marked as reported, so a folder delete's busy marks
                     * lift and nothing tracks the job again. A job already reported is left alone.
                     */
                    dropVanishedRun: (
                        type: 'upload' | 'delete' | 'duplicate',
                        jobId: string
                    ): void => {
                        if (type === 'duplicate') {
                            if (!store.settledDuplicateJobs().includes(jobId)) {
                                settleDuplicateJob(jobId);
                            }

                            return;
                        }

                        if (type === 'upload') {
                            if (store.settledUploadJobs().includes(jobId)) {
                                return;
                            }

                            const runId = store.uploadJobs()[jobId]?.runId;
                            const remaining = { ...store.uploadJobs() };
                            delete remaining[jobId];
                            patchState(store, {
                                uploadJobs: remaining,
                                settledUploadJobs: [...store.settledUploadJobs(), jobId]
                            });

                            if (runId) {
                                endRun(runId);
                            }

                            return;
                        }

                        if (store.settledFolderDeleteJobs().includes(jobId)) {
                            return;
                        }

                        const runId = store.folderDeleteJobs()[jobId];
                        const remaining = { ...store.folderDeleteJobs() };
                        delete remaining[jobId];
                        patchState(store, {
                            folderDeleteJobs: remaining,
                            settledFolderDeleteJobs: [...store.settledFolderDeleteJobs(), jobId]
                        });

                        if (runId) {
                            endRun(runId);
                        }
                    },

                    /**
                     * Publishes an outcome for a run this store did not fire itself.
                     *
                     * Add to Bundle and Push Publish from the row context menu hand off to shared
                     * dialogs that own their own request. Fired from the Workflow Center the same
                     * two operations settle through `onSettled` and are reported by the shell with
                     * one wording; fired from the context menu they used to report nothing at all.
                     *
                     * Rather than give the context menu its own copy, it publishes here and the
                     * shell's existing effect renders it — so the same operation reads the same way
                     * whichever surface started it, and the reload behaviour matches too.
                     */
                    reportExternalResult: (result: DotContentDriveActionExecutionResult): void => {
                        patchState(store, {
                            actionExecutionResults: [...store.actionExecutionResults(), result]
                        });
                    },

                    /** Called by the shell once the result has been presented. */
                    clearActionExecutionResult: (): void => {
                        // Shifts one, rather than emptying: anything queued behind it has not been
                        // presented yet and is the next thing the shell will read.
                        patchState(store, {
                            actionExecutionResults: store.actionExecutionResults().slice(1)
                        });
                    }
                };
            }
        ),
        withHooks({
            onInit(store) {
                const eventsSocket = inject(DotEventsSocket);
                const dotMessageService = inject(DotMessageService);
                const destroyRef = inject(DestroyRef);

                // The socket is already open app-wide, so subscribing costs nothing. This is what
                // replaced polling: the run reports itself when it settles instead of being asked.
                eventsSocket
                    .on<DotBulkRefreshCompletedEvent>(DotSystemEventType.BULK_REFRESH_COMPLETED)
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe((event) => {
                        // Resolve the label here rather than server-side: the backend should not be
                        // composing user-facing copy, and this keeps the wording with the rest of the
                        // Action Center's i18n.
                        store.reportRefreshCompleted(dotMessageService.get('Refresh'), event);
                    });

                // Same seam for the upload: the run reports itself when it settles, which is what
                // lets the author walk away. Nothing here polls.
                eventsSocket
                    .on<DotBulkUploadCompletedEvent>(DotSystemEventType.BULK_UPLOAD_COMPLETED)
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe((event) => {
                        store.reportUploadCompleted(
                            dotMessageService.get('content-drive.upload'),
                            event
                        );
                    });

                // And the same again for a bulk folder delete. Three operations, one seam: the run
                // reports itself when it settles, so walking away never loses the outcome.
                eventsSocket
                    .on<DotFolderBulkDeleteCompletedEvent>(
                        DotSystemEventType.BULK_FOLDER_DELETE_COMPLETED
                    )
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe((event) => {
                        store.reportFolderDeleteCompleted(
                            dotMessageService.get('content-drive.context-menu.delete-folder'),
                            event
                        );
                    });

                // Duplication reports the same way: the run settles itself, nothing here polls.
                eventsSocket
                    .on<DotFolderBulkDuplicateCompletedEvent>(
                        DotSystemEventType.BULK_FOLDER_DUPLICATE_COMPLETED
                    )
                    .pipe(takeUntilDestroyed(destroyRef))
                    .subscribe((event) => {
                        store.reportDuplicateCompleted(
                            dotMessageService.get('content-drive.action-center.duplicate'),
                            event
                        );
                    });
            }
        })
    );
}
