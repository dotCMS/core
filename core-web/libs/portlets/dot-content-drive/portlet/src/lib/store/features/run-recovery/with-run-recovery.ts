import {
    patchState,
    signalStoreFeature,
    type,
    watchState,
    withHooks,
    withMethods,
    withState
} from '@ngrx/signals';
import { from } from 'rxjs';

import { DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { filter, mergeMap, pairwise, tap } from 'rxjs/operators';

import {
    DotActiveImport,
    DotBulkUploadJobParameters,
    DotEventsSocket,
    DotFolderBulkDeleteJobParameters,
    DotFolderBulkDuplicateJobParameters,
    DotJobQueueService,
    DotMessageService,
    isDotStorageLoginAs,
    settlesBulkUpload,
    settlesFolderDelete,
    settlesFolderDuplicate,
    settlesImport,
    toActiveImport,
    toBulkUploadActiveRun,
    toBulkUploadCompletedEvent,
    toFolderDeleteCompletedEvent,
    toFolderDuplicateActiveRun,
    toFolderDuplicateCompletedEvent,
    toImportCompletedEvent
} from '@dotcms/data-access';
import {
    DotBulkUploadActiveRun,
    DotBulkUploadCompletedEvent,
    DotDriveRunType,
    DotFolderBulkDeleteCompletedEvent,
    DotFolderBulkDuplicateCompletedEvent,
    DotFolderDuplicateActiveRun,
    DotImportCompletedEvent,
    DotImportJobParameters,
    DotJob,
    DotJobStatusAnswer,
    isJobInProgress
} from '@dotcms/dotcms-models';

import { forgetDriveRuns, readDriveRuns } from '../../../utils/drive-run-records';

/** At most this many status reads at once, so a long list of records never floods the server. */
const MAX_CONCURRENT_STATUS_READS = 4;

/**
 * What this feature needs from the run tracking in `withActionExecution` and `withImportRuns`.
 * Type aliases rather than interfaces: NgRx matches them against index signatures, which an
 * interface never satisfies.
 */
type RunTrackingState = {
    uploadJobs: Record<string, unknown>;
    folderDeleteJobs: Record<string, string>;
    duplicateJobs: Record<string, unknown>;
    importJobs: Record<string, unknown>;
    settledUploadJobs: string[];
    settledFolderDeleteJobs: string[];
    settledDuplicateJobs: string[];
    settledImportJobs: string[];
};

type RunTrackingMethods = {
    trackUploadJob: (
        jobId: string,
        affectedFolders?: string[],
        runId?: string,
        baseType?: string
    ) => void;
    putBackUploadRuns: (runs: DotBulkUploadActiveRun[]) => void;
    restoreDuplicateRuns: (runs: DotFolderDuplicateActiveRun[]) => void;
    restoreImportRuns: (runs: DotActiveImport[]) => void;
    reportUploadCompleted: (actionName: string, event: DotBulkUploadCompletedEvent) => void;
    reportFolderDeleteCompleted: (
        actionName: string,
        event: DotFolderBulkDeleteCompletedEvent
    ) => void;
    reportDuplicateCompleted: (
        actionName: string,
        event: DotFolderBulkDuplicateCompletedEvent
    ) => void;
    reportImportCompleted: (event: DotImportCompletedEvent) => void;
    dropVanishedRun: (type: 'upload' | 'delete' | 'duplicate', jobId: string) => void;
    dropVanishedImportRun: (jobId: string) => void;
};

/**
 * Recovers the outcome of a Content Drive run whose completion event never reached this page
 * (#38378): one that finished while the page was reloading, or while the events socket was down.
 *
 * The Drive remembers each run it starts (`rememberDriveRun`). On load, a remembered run the
 * active reads did not return gets one status read. When the events socket comes back after a
 * drop, every run this page tracks or remembers gets one, since any of their completion events
 * may have been sent while it was down. Each answer goes through the same restore and report
 * methods the active reads and the socket events use, so a run is reported once whichever path
 * gets there first, and a record is forgotten as soon as its run lands in one of the
 * already-reported lists. Nothing here runs on a timer.
 *
 * Composed last inside `withActionExecution`, whose tracking and report methods it reuses.
 */
export function withRunRecovery() {
    return signalStoreFeature(
        {
            state: type<RunTrackingState>(),
            methods: type<RunTrackingMethods>()
        },
        withState<{
            /**
             * This author's folder deletes the load read found running, by job id. They mark
             * folders busy like any other author's, but only the author is sent their completion,
             * so a reconnect reads their status. Those started in another browser have no record.
             */
            restoredDeleteJobs: string[];
        }>({ restoredDeleteJobs: [] }),
        withMethods((store) => {
            const jobQueueService = inject(DotJobQueueService);
            const dotMessageService = inject(DotMessageService);
            const destroyRef = inject(DestroyRef);

            const isTracked = (type: DotDriveRunType, jobId: string): boolean => {
                const tracking = {
                    upload: store.uploadJobs(),
                    delete: store.folderDeleteJobs(),
                    duplicate: store.duplicateJobs(),
                    import: store.importJobs()
                }[type];

                return Object.hasOwn(tracking, jobId);
            };

            /**
             * Reports a finished upload, labelled as the upload's own completion handler labels it.
             * Skips one its event already reported while this read was out: tracking it again
             * would record it again, and nothing would forget that record.
             */
            const settleUpload = (job: DotJob<DotBulkUploadJobParameters>): void => {
                if (store.settledUploadJobs().includes(job.id)) {
                    return;
                }

                if (!isTracked('upload', job.id)) {
                    store.trackUploadJob(job.id, [], undefined, job.parameters?.baseType);
                }

                store.reportUploadCompleted(
                    dotMessageService.get('content-drive.upload'),
                    toBulkUploadCompletedEvent(job)
                );
            };

            const settleImport = (job: DotJob<DotImportJobParameters>): void => {
                const run = toActiveImport(job);

                if (!run) {
                    return;
                }

                if (!isTracked('import', job.id)) {
                    store.restoreImportRuns([run]);
                }

                store.reportImportCompleted(toImportCompletedEvent(job));
            };

            /** Puts back a run that is still going, or between attempts, if this page lost it. */
            const trackStillRunning = (type: DotDriveRunType, job: DotJob<unknown>): void => {
                if (isTracked(type, job.id)) {
                    return;
                }

                if (type === 'upload') {
                    // Not `restoreUploadRuns`: that drops every held completion, which is right
                    // once on load but would lose another batch's early one here.
                    store.putBackUploadRuns([
                        toBulkUploadActiveRun(job as DotJob<DotBulkUploadJobParameters>)
                    ]);
                } else if (type === 'duplicate') {
                    store.restoreDuplicateRuns([
                        toFolderDuplicateActiveRun(
                            job as DotJob<DotFolderBulkDuplicateJobParameters>
                        )
                    ]);
                } else if (type === 'import') {
                    const run = toActiveImport(job as DotJob<DotImportJobParameters>);

                    if (run) {
                        store.restoreImportRuns([run]);
                    }
                }
                // A delete still running needs nothing: its folders are marked from the delete
                // read, for every author, and its completion is reported from an empty map.
            };

            const SETTLES: Record<DotDriveRunType, (job: DotJob<unknown>) => boolean> = {
                upload: (job) => settlesBulkUpload(job.state),
                delete: (job) => settlesFolderDelete(job.state),
                duplicate: (job) => settlesFolderDuplicate(job.state),
                import: (job) => settlesImport(job.state)
            };

            const settle = (type: DotDriveRunType, job: DotJob<unknown>): void => {
                switch (type) {
                    case 'upload':
                        settleUpload(job as DotJob<DotBulkUploadJobParameters>);
                        break;
                    case 'delete':
                        store.reportFolderDeleteCompleted(
                            dotMessageService.get('content-drive.context-menu.delete-folder'),
                            toFolderDeleteCompletedEvent(
                                job as DotJob<DotFolderBulkDeleteJobParameters>
                            )
                        );
                        break;
                    case 'duplicate':
                        store.reportDuplicateCompleted(
                            dotMessageService.get('content-drive.action-center.duplicate'),
                            toFolderDuplicateCompletedEvent(
                                job as DotJob<DotFolderBulkDuplicateJobParameters>
                            )
                        );
                        break;
                    case 'import':
                        settleImport(job as DotJob<DotImportJobParameters>);
                        break;
                }
            };

            /**
             * Handles one status answer (plan D5): settle a run its completion event is sent for,
             * keep tracking one still going or between attempts, forget one the server no longer
             * knows and end its run quietly, and leave the record for next time on any other
             * failure.
             */
            const handleAnswer = (
                type: DotDriveRunType,
                jobId: string,
                answer: DotJobStatusAnswer<unknown>
            ): void => {
                if (answer.kind === 'gone') {
                    forgetDriveRuns([jobId]);
                    // No completion will come for a job the server no longer knows, so a run
                    // this page shows for it ends here, with no outcome: there is none to show.
                    if (type === 'import') {
                        store.dropVanishedImportRun(jobId);
                    } else {
                        store.dropVanishedRun(type, jobId);
                    }

                    return;
                }

                if (answer.kind === 'error') {
                    return;
                }

                if (SETTLES[type](answer.job)) {
                    settle(type, answer.job);
                } else if (
                    isJobInProgress(answer.job.state) ||
                    answer.job.state === 'FAILED' ||
                    answer.job.state === 'ABANDONED'
                ) {
                    trackStillRunning(type, answer.job);
                }
            };

            /** Reads the status of each run, a few at a time, and handles each answer. */
            const readStatuses = (runs: { jobId: string; type: DotDriveRunType }[]): void => {
                from(runs)
                    .pipe(
                        mergeMap(
                            ({ jobId, type }) =>
                                jobQueueService
                                    .readJobStatus<unknown>(jobId)
                                    .pipe(tap((answer) => handleAnswer(type, jobId, answer))),
                            MAX_CONCURRENT_STATUS_READS
                        ),
                        takeUntilDestroyed(destroyRef)
                    )
                    .subscribe();
            };

            /**
             * The runs this author remembered. None during Login As: the shared storage then hands
             * back the administrator's own records. Asked of the storage itself, so records are
             * read exactly when they would be saved.
             */
            const recordedRuns = (): { jobId: string; type: DotDriveRunType }[] =>
                isDotStorageLoginAs()
                    ? []
                    : Object.entries(readDriveRuns()).map(([jobId, { type }]) => ({ jobId, type }));

            /** Every run this page tracks, by job id, with the kind of run each is. */
            const trackedRuns = (): { jobId: string; type: DotDriveRunType }[] => {
                const restoredDeletes = Object.fromEntries(
                    store
                        .restoredDeleteJobs()
                        .filter((jobId) => !store.settledFolderDeleteJobs().includes(jobId))
                        .map((jobId) => [jobId, true])
                );
                const tracking: Record<DotDriveRunType, Record<string, unknown>> = {
                    upload: store.uploadJobs(),
                    delete: { ...restoredDeletes, ...store.folderDeleteJobs() },
                    duplicate: store.duplicateJobs(),
                    import: store.importJobs()
                };

                return (Object.keys(tracking) as DotDriveRunType[]).flatMap((type) =>
                    Object.keys(tracking[type]).map((jobId) => ({ jobId, type }))
                );
            };

            return {
                /**
                 * Keeps this author's folder deletes the load read found running, so a reconnect
                 * reads their status. Only the author's own: another author's job answers 404 here,
                 * which would end their run on this page.
                 */
                trackRestoredDeletes(jobIds: string[]): void {
                    patchState(store, { restoredDeleteJobs: jobIds });
                },

                /**
                 * After the socket comes back from a drop: reads the status of every run this
                 * page tracks and every remembered one, once each. Records are skipped during
                 * Login As, as on load; the runs this page tracks are still read.
                 */
                _recoverAfterReconnect(): void {
                    const runs = new Map<string, DotDriveRunType>();

                    [...trackedRuns(), ...recordedRuns()].forEach(({ jobId, type }) => {
                        if (!runs.has(jobId)) {
                            runs.set(jobId, type);
                        }
                    });

                    readStatuses([...runs].map(([jobId, type]) => ({ jobId, type })));
                },
                /**
                 * On load, once the active reads have answered: reads the status of each
                 * remembered run they did not return. A run they did return is already restored
                 * as running and needs no request.
                 *
                 * Nothing is read during Login As (see `recordedRuns`).
                 *
                 * @param activeJobIds every job id the active reads returned, any author
                 */
                recoverRuns(activeJobIds: readonly string[]): void {
                    const active = new Set(activeJobIds);

                    readStatuses(recordedRuns().filter(({ jobId }) => !active.has(jobId)));
                }
            };
        }),
        withHooks({
            onInit(store) {
                // A `connected` right after `reconnecting` or `closed` is a socket that came back
                // from a drop. The first connection, and the value replayed on subscribe, are not:
                // the load reads already cover them.
                inject(DotEventsSocket)
                    .status$()
                    .pipe(
                        pairwise(),
                        filter(
                            ([previous, current]) =>
                                current === 'connected' &&
                                (previous === 'reconnecting' || previous === 'closed')
                        ),
                        takeUntilDestroyed(inject(DestroyRef))
                    )
                    .subscribe(() => store._recoverAfterReconnect());

                // Forget a run's record the moment its outcome is reported, whichever path
                // reported it: the socket event, or a status read above. Synchronous, so a reload
                // straight after the toast never shows the outcome twice. The settled lists are
                // only ever replaced, so the same four references mean no run settled and storage
                // is left alone: the store changes far more often (search, selection, progress).
                let previous: readonly string[][] = [];

                watchState(store, () => {
                    const settled = [
                        store.settledUploadJobs(),
                        store.settledFolderDeleteJobs(),
                        store.settledDuplicateJobs(),
                        store.settledImportJobs()
                    ];

                    if (settled.every((list, index) => list === previous[index])) {
                        return;
                    }

                    previous = settled;
                    forgetDriveRuns(settled.flat());
                });
            }
        })
    );
}
