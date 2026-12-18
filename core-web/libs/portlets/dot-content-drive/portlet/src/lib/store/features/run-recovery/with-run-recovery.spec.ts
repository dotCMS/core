import { signalStore, withState } from '@ngrx/signals';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { BehaviorSubject, EMPTY, Observable, of, Subject } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
    AddToBundleService,
    DOT_STORAGE,
    DotBulkRefreshService,
    DotEventsSocket,
    DotFolderBulkDeleteService,
    DotFolderBulkDuplicateService,
    DotHttpErrorManagerService,
    DotJobQueueService,
    DotMessageService,
    DotSystemEventType,
    DotWorkflowActionsFireService,
    PushPublishService,
    dotStorage,
    setDotStorageContext
} from '@dotcms/data-access';
import {
    DotDriveRunType,
    DotFolderBulkDeleteSubmitResponse,
    DotJob,
    DotJobStatusAnswer
} from '@dotcms/dotcms-models';

import {
    DEFAULT_PAGE,
    DEFAULT_PAGINATION,
    DEFAULT_PATH,
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED,
    DEFAULT_VIEW_TYPE,
    SYSTEM_HOST
} from '../../../shared/constants';
import { DotContentDriveState, DotContentDriveStatus } from '../../../shared/models';
import { viewTypeScreen } from '../../../utils/view-type';
import { withActionExecution } from '../action-execution/withActionExecution';

const initialState: DotContentDriveState = {
    currentSite: SYSTEM_HOST,
    path: DEFAULT_PATH,
    filters: {},
    items: [],
    selectedItems: [],
    status: DotContentDriveStatus.LOADING,
    pagination: DEFAULT_PAGINATION,
    sort: DEFAULT_SORT,
    isTreeExpanded: DEFAULT_TREE_EXPANDED,
    isTreeForceCollapsed: false,
    pages: [DEFAULT_PAGE],
    userSearchableFields: [],
    userSearchableActive: [],
    userSearchableFieldsLoaded: false,
    showInListFields: [],
    languages: [],
    defaultLanguageId: undefined,
    defaultLanguageLoaded: false,
    currentUserIsAdmin: false,
    viewType: DEFAULT_VIEW_TYPE,
    viewTypeScreen: viewTypeScreen('')
};

/** `withActionExecution` composes `withRunRecovery` last, as the Drive store gets it. */
const runRecoveryStoreMock = signalStore(
    withState<DotContentDriveState>(initialState),
    withActionExecution()
);

type Answer = DotJobStatusAnswer<Record<string, unknown>>;

const finished = (overrides: Partial<DotJob<Record<string, unknown>>>): Answer => ({
    kind: 'job',
    job: { id: 'job-1', state: 'SUCCESS', ...overrides }
});

describe('run recovery', () => {
    let spectator: SpectatorService<InstanceType<typeof runRecoveryStoreMock>>;
    let store: InstanceType<typeof runRecoveryStoreMock>;

    /** Answers per job id; a read for a job with no answer here completes without one. */
    let answers: Record<string, Answer>;
    const readJobStatus = vi.fn(
        (jobId: string): Observable<Answer> => (answers[jobId] ? of(answers[jobId]) : EMPTY)
    );
    const submitFolderBulkDelete = vi.fn(
        (): Observable<DotFolderBulkDeleteSubmitResponse> =>
            of({ jobId: 'job-d', statusUrl: '/api/v1/jobs/job-d/status', submitted: 1 })
    );
    const duplicate = vi.fn(() =>
        of({ jobId: 'job-dup', statusUrl: '/api/v1/jobs/job-dup/status', submitted: 1 })
    );
    let socketStatus: BehaviorSubject<'connecting' | 'reconnecting' | 'connected' | 'closed'>;
    let completions: Subject<unknown>;

    const createService = createServiceFactory({
        service: runRecoveryStoreMock,
        providers: [
            mockProvider(DotWorkflowActionsFireService),
            mockProvider(AddToBundleService),
            mockProvider(PushPublishService),
            mockProvider(DotBulkRefreshService),
            mockProvider(DotFolderBulkDeleteService, { submit: submitFolderBulkDelete }),
            mockProvider(DotFolderBulkDuplicateService, { duplicate }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(DotMessageService, { get: (key: string) => key }),
            mockProvider(DotJobQueueService, { readJobStatus }),
            {
                provide: DotEventsSocket,
                useFactory: () => ({
                    // Only imports are pushed here: the folder delete handler reports any
                    // completion it receives, so a shared stream would report this one twice.
                    on: (type: DotSystemEventType) =>
                        type === DotSystemEventType.IMPORT_CONTENTLETS_COMPLETED
                            ? completions.asObservable()
                            : new Subject().asObservable(),
                    status$: () => socketStatus.asObservable()
                })
            }
        ]
    });

    const build = (
        initialStatus: 'connecting' | 'reconnecting' | 'connected' | 'closed' = 'connected'
    ) => {
        socketStatus = new BehaviorSubject<'connecting' | 'reconnecting' | 'connected' | 'closed'>(
            initialStatus
        );
        completions = new Subject();
        spectator = createService();
        store = spectator.service;
    };

    const records = () => dotStorage.get(DOT_STORAGE.contentDrive.runs);
    const remember = (jobId: string, type: DotDriveRunType) =>
        dotStorage.set(DOT_STORAGE.contentDrive.runs, { ...records(), [jobId]: { type } });

    beforeEach(() => {
        localStorage.clear();
        // A page load: it starts from no user (a switch within the page keeps writes in memory).
        setDotStorageContext({ userId: null, loginAs: false });
        setDotStorageContext({ userId: 'u1', loginAs: false });
        answers = {};
        readJobStatus.mockClear();
    });

    afterEach(() => {
        localStorage.clear();
        vi.useRealTimers();
    });

    describe('recording runs', () => {
        it('should record an upload once the server accepts it', () => {
            build();

            store.trackUploadJob('job-u', ['//demo/a/'], undefined, 'FILEASSET');

            expect(records()).toEqual({ 'job-u': { type: 'upload' } });
        });

        it('should record a folder delete once the server accepts it', () => {
            build();

            store.executeFolderBulkDelete(['//demo/a/'], ['folder-a']);

            expect(records()).toEqual({ 'job-d': { type: 'delete' } });
        });

        it('should record a folder duplicate once the server accepts it', () => {
            build();

            store.executeDuplicate('Duplicate', ['//demo/a/']);

            expect(records()).toEqual({ 'job-dup': { type: 'duplicate' } });
        });

        it('should record a CSV import once its run starts', () => {
            build();

            store.startImportRun('job-i', 'posts.csv');

            expect(records()).toEqual({ 'job-i': { type: 'import' } });
        });

        it('should leave no record of an import whose completion arrived before its run started', () => {
            build();
            completions.next({ jobId: 'job-i', state: 'SUCCESS', cmd: 'publish', created: 1 });

            store.startImportRun('job-i', 'posts.csv');

            expect(store.actionExecutionResults()).toHaveLength(1);
            expect(records()).toEqual({});
        });

        it('should record a duplicate the load read restored before its submission was answered', () => {
            build();
            store.restoreDuplicateRuns([{ id: 'job-dup', assetPaths: ['//demo/a/'] }]);

            store.executeDuplicate('Duplicate', ['//demo/a/']);

            expect(records()).toEqual({ 'job-dup': { type: 'duplicate' } });
        });

        it('should leave no record of an import the load read restored and settled before its run started', () => {
            build();
            store.restoreImportRuns([{ id: 'job-i', userId: 'u1', fileName: 'posts.csv' }]);
            completions.next({ jobId: 'job-i', state: 'SUCCESS', cmd: 'publish', created: 1 });

            store.startImportRun('job-i', 'posts.csv');

            expect(store.actionExecutionResults()).toHaveLength(1);
            expect(records()).toEqual({});
        });

        it('should neither track nor record an upload the load read restored and settled before its submission was answered', () => {
            build();
            store.restoreUploadRuns([{ id: 'job-u', fileCount: 1, baseType: 'FILEASSET' }]);
            store.reportUploadCompleted('Upload', {
                jobId: 'job-u',
                state: 'SUCCESS',
                total: 1,
                processed: 1,
                successCount: 1,
                failedCount: 0,
                skippedCount: 0,
                results: []
            });
            const runId = store.startExternalRun({
                operation: 'upload:job-u',
                labelKey: 'content-drive.upload',
                total: 1,
                targets: []
            });

            store.trackUploadJob('job-u', ['//demo/a/'], runId, 'FILEASSET');

            expect(store.actionExecutionResults()).toHaveLength(1);
            expect(store.uploadJobs()).toEqual({});
            expect(store.runs()).toEqual({});
            expect(records()).toEqual({});
        });

        it('should record nothing during Login As', () => {
            setDotStorageContext({ userId: 'u1', loginAs: true });
            build();

            store.startImportRun('job-i', 'posts.csv');
            setDotStorageContext({ userId: 'u1', loginAs: false });

            expect(records()).toEqual({});
        });

        it("should remove a run's record once its outcome is reported", () => {
            build();
            store.startImportRun('job-i', 'posts.csv');

            completions.next({ jobId: 'job-i', state: 'SUCCESS', cmd: 'publish', created: 1 });

            expect(records()).toEqual({});
        });
    });

    describe('forgetting records', () => {
        it('should not read storage on a state change that settles no run', () => {
            build();
            const getItem = vi.spyOn(localStorage, 'getItem');

            store.clearActionExecutionResult();

            expect(getItem).not.toHaveBeenCalled();
            getItem.mockRestore();
        });
    });

    describe('on load', () => {
        it('should not read the status of a recorded run the active reads returned', () => {
            remember('job-1', 'upload');
            build();

            store.recoverRuns(['job-1']);

            expect(readJobStatus).not.toHaveBeenCalled();
            expect(records()).toEqual({ 'job-1': { type: 'upload' } });
        });

        it('should show the outcome of a recorded import that finished meanwhile, and forget it', () => {
            remember('job-1', 'import');
            answers['job-1'] = finished({
                state: 'SUCCESS',
                parameters: { cmd: 'publish', userId: 'u1', fileName: 'posts.csv' },
                result: { metadata: { data: { summary: { created: 3, updated: 1, failed: 2 } } } }
            });
            build();

            store.recoverRuns([]);

            expect(readJobStatus).toHaveBeenCalledWith('job-1');
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'posts.csv',
                    outcomeKind: 'import',
                    createdCount: 3,
                    updatedCount: 1,
                    failedCount: 2
                })
            );
            expect(records()).toEqual({});
        });

        it('should show the outcome of a recorded upload that finished meanwhile, and forget it', () => {
            remember('job-1', 'upload');
            answers['job-1'] = finished({
                state: 'SUCCESS',
                parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}, {}] },
                result: {
                    metadata: {
                        total: 2,
                        processed: 2,
                        successCount: 2,
                        failedCount: 0,
                        skippedCount: 0,
                        results: []
                    }
                }
            });
            build();

            store.recoverRuns([]);

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ successCount: 2, failedCount: 0 })
            );
            expect(records()).toEqual({});
        });

        it.each<[DotDriveRunType]>([['delete'], ['duplicate']])(
            'should show the outcome of a recorded folder %s that finished meanwhile, and forget it',
            (type) => {
                remember('job-1', type);
                answers['job-1'] = finished({
                    state: 'SUCCESS',
                    parameters: { userId: 'u1', paths: [], assetPaths: [] },
                    result: {
                        metadata: {
                            total: 1,
                            processed: 1,
                            successCount: 1,
                            failedCount: 0,
                            skippedCount: 0,
                            results: []
                        }
                    }
                });
                build();

                store.recoverRuns([]);

                expect(store.actionExecutionResult()).toEqual(
                    expect.objectContaining({ successCount: 1 })
                );
                expect(records()).toEqual({});
            }
        );

        it('should track a recorded run still in progress, and keep its record', () => {
            remember('job-1', 'import');
            answers['job-1'] = finished({
                state: 'RUNNING',
                parameters: { cmd: 'publish', userId: 'u1', fileName: 'posts.csv' }
            });
            build();

            store.recoverRuns([]);

            expect(store.toolbarRun()).toEqual(
                expect.objectContaining({ labelKey: 'content-drive.import.indicator' })
            );
            expect(store.actionExecutionResult()).toBeUndefined();
            expect(records()).toEqual({ 'job-1': { type: 'import' } });
        });

        it('should track an upload between attempts, so its final event shows the error', () => {
            remember('job-1', 'upload');
            answers['job-1'] = finished({
                state: 'FAILED',
                parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}] }
            });
            build();

            store.recoverRuns([]);

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(Object.keys(store.uploadJobs())).toEqual(['job-1']);
            expect(records()).toEqual({ 'job-1': { type: 'upload' } });

            store.reportUploadCompleted('content-drive.upload', {
                jobId: 'job-1',
                state: 'FAILED_PERMANENTLY'
            });

            // A failed upload is surfaced through the error manager, not as a result.
            expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledTimes(1);
            expect(store.uploadJobs()).toEqual({});
            expect(records()).toEqual({});
        });

        it('should forget a run the server no longer knows', () => {
            remember('job-1', 'upload');
            answers['job-1'] = { kind: 'gone' };
            build();

            store.recoverRuns([]);

            expect(records()).toEqual({});
        });

        it('should keep the record when the status read fails', () => {
            remember('job-1', 'upload');
            answers['job-1'] = { kind: 'error' };
            build();

            store.recoverRuns([]);

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(records()).toEqual({ 'job-1': { type: 'upload' } });
        });

        it('should read every record when the active reads returned nothing', () => {
            remember('job-1', 'upload');
            remember('job-2', 'delete');
            build();

            store.recoverRuns([]);

            expect(readJobStatus).toHaveBeenCalledTimes(2);
            expect(readJobStatus).toHaveBeenCalledWith('job-1');
            expect(readJobStatus).toHaveBeenCalledWith('job-2');
        });

        it('should not record an active run that has no record', () => {
            build();

            store.recoverRuns(['job-x']);

            expect(readJobStatus).not.toHaveBeenCalled();
            expect(records()).toEqual({});
        });

        it('should read no record during Login As', () => {
            remember('job-1', 'upload');
            setDotStorageContext({ userId: 'u1', loginAs: true });
            build();

            store.recoverRuns([]);

            expect(readJobStatus).not.toHaveBeenCalled();
        });

        it("should never read another user's records", () => {
            remember('job-1', 'upload');
            setDotStorageContext({ userId: 'u2', loginAs: false });
            build();

            store.recoverRuns([]);

            expect(readJobStatus).not.toHaveBeenCalled();
        });
    });
    describe('on reconnect', () => {
        /** The socket drops the way `drop` says, then comes back. */
        const reconnect = (drop: 'reconnecting' | 'closed' = 'reconnecting') => {
            socketStatus.next(drop);
            socketStatus.next('connected');
        };

        it('should read nothing on the first connection', () => {
            remember('job-1', 'upload');
            build('connecting');
            store.recoverRuns(['job-1']);

            socketStatus.next('connected');

            expect(readJobStatus).not.toHaveBeenCalled();
        });

        it('should read nothing for the connected state replayed on subscribe', () => {
            remember('job-1', 'upload');
            build('connected');

            store.recoverRuns(['job-1']);

            expect(readJobStatus).not.toHaveBeenCalled();
        });

        it.each<['reconnecting' | 'closed']>([['reconnecting'], ['closed']])(
            'should read every tracked and recorded run once when the socket is back from %s',
            (drop) => {
                remember('job-r', 'upload');
                build();
                store.recoverRuns(['job-r']);
                store.trackUploadJob('job-u', ['//demo/a/'], undefined, 'FILEASSET');
                store.executeFolderBulkDelete(['//demo/a/'], ['folder-a']);
                store.executeDuplicate('Duplicate', ['//demo/a/']);
                store.startImportRun('job-i', 'posts.csv');

                reconnect(drop);

                expect(readJobStatus).toHaveBeenCalledTimes(5);
                ['job-d', 'job-dup', 'job-i', 'job-r', 'job-u'].forEach((jobId) =>
                    expect(readJobStatus).toHaveBeenCalledWith(jobId)
                );
            }
        );

        it('should read tracked runs but no record during Login As', () => {
            remember('job-r', 'upload');
            setDotStorageContext({ userId: 'u1', loginAs: true });
            build();
            store.recoverRuns([]);
            store.trackUploadJob('job-u', ['//demo/a/'], undefined, 'FILEASSET');

            reconnect();

            expect(readJobStatus).toHaveBeenCalledTimes(1);
            expect(readJobStatus).toHaveBeenCalledWith('job-u');
        });

        it("should read this author's deletes the load read restored without a record", () => {
            build();
            store.trackRestoredDeletes(['job-x']);

            reconnect();

            expect(readJobStatus).toHaveBeenCalledTimes(1);
            expect(readJobStatus).toHaveBeenCalledWith('job-x');
        });

        it('should not read a restored delete already reported', () => {
            build();
            store.trackRestoredDeletes(['job-x']);
            store.reportFolderDeleteCompleted('Delete', { jobId: 'job-x', state: 'SUCCESS' });

            reconnect();

            expect(readJobStatus).not.toHaveBeenCalled();
        });

        it('should end, with no outcome, every tracked run the server no longer knows', () => {
            build();
            const uploadRun = store.startExternalRun({
                operation: 'upload:job-u',
                labelKey: 'content-drive.upload',
                total: 1,
                targets: []
            });
            store.trackUploadJob('job-u', ['//demo/a/'], uploadRun, 'FILEASSET');
            store.executeFolderBulkDelete(['//demo/a/'], ['folder-a']);
            store.executeDuplicate('Duplicate', ['//demo/a/']);
            store.startImportRun('job-i', 'posts.csv');
            ['job-u', 'job-d', 'job-dup', 'job-i'].forEach((jobId) => {
                answers[jobId] = { kind: 'gone' };
            });
            expect(Object.keys(store.runs())).toHaveLength(4);

            reconnect();

            expect(store.runs()).toEqual({});
            expect(store.uploadJobs()).toEqual({});
            expect(store.folderDeleteJobs()).toEqual({});
            expect(store.duplicateJobs()).toEqual({});
            expect(store.importJobs()).toEqual({});
            expect(store.actionExecutionResults()).toEqual([]);
            expect(records()).toEqual({});
        });

        it('should report a run settled by a status read once, when its late event arrives', () => {
            remember('job-1', 'import');
            answers['job-1'] = finished({
                state: 'SUCCESS',
                parameters: { cmd: 'publish', userId: 'u1', fileName: 'posts.csv' },
                result: { metadata: { data: { summary: { created: 3, updated: 0, failed: 0 } } } }
            });
            build();
            store.recoverRuns([]);

            completions.next({ jobId: 'job-1', state: 'SUCCESS', cmd: 'publish', created: 3 });

            expect(store.actionExecutionResults()).toHaveLength(1);
        });

        it("should keep another upload's early completion when a status read puts back a running one", () => {
            remember('job-a', 'upload');
            answers['job-a'] = finished({
                id: 'job-a',
                state: 'RUNNING',
                parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}] }
            });
            build();
            // Upload B finished before the answer that accepted it, so its completion is held.
            store.reportUploadCompleted('Upload', {
                jobId: 'job-b',
                state: 'SUCCESS',
                total: 1,
                processed: 1,
                successCount: 1,
                failedCount: 0,
                skippedCount: 0,
                results: []
            });

            reconnect();
            store.trackUploadJob('job-b', ['//demo/a/'], undefined, 'FILEASSET');

            expect(Object.keys(store.uploadJobs())).toEqual(['job-a']);
            expect(store.actionExecutionResults()).toHaveLength(1);
        });

        it('should leave no record of an upload its event settled while its status read was out', () => {
            const statusRead = new Subject<Answer>();
            readJobStatus.mockImplementationOnce(() => statusRead.asObservable());
            build();
            store.trackUploadJob('job-u', ['//demo/a/'], undefined, 'FILEASSET');
            reconnect();

            store.reportUploadCompleted('Upload', {
                jobId: 'job-u',
                state: 'SUCCESS',
                total: 1,
                processed: 1,
                successCount: 1,
                failedCount: 0,
                skippedCount: 0,
                results: []
            });
            statusRead.next(
                finished({
                    id: 'job-u',
                    state: 'SUCCESS',
                    parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}] },
                    result: {
                        metadata: {
                            total: 1,
                            processed: 1,
                            successCount: 1,
                            failedCount: 0,
                            skippedCount: 0,
                            results: []
                        }
                    }
                })
            );

            expect(store.actionExecutionResults()).toHaveLength(1);
            expect(store.uploadJobs()).toEqual({});
            expect(records()).toEqual({});
        });

        it('should report a repeated completion event once', () => {
            build();
            store.startImportRun('job-i', 'posts.csv');

            completions.next({ jobId: 'job-i', state: 'SUCCESS', cmd: 'publish', created: 1 });
            completions.next({ jobId: 'job-i', state: 'SUCCESS', cmd: 'publish', created: 1 });

            expect(store.actionExecutionResults()).toHaveLength(1);
        });

        it('should settle a restored run that has no record, and leave no record behind', () => {
            build();
            store.restoreImportRuns([{ id: 'job-i', userId: 'u1', fileName: 'posts.csv' }]);
            store.recoverRuns(['job-i']);
            answers['job-i'] = finished({
                id: 'job-i',
                state: 'SUCCESS',
                parameters: { cmd: 'publish', userId: 'u1', fileName: 'posts.csv' },
                result: { metadata: { data: { summary: { created: 1, updated: 0, failed: 0 } } } }
            });

            reconnect();

            expect(store.actionExecutionResults()).toHaveLength(1);
            expect(records()).toEqual({});
        });

        it('should read nothing on a timer, only when the socket comes back', () => {
            vi.useFakeTimers();
            remember('job-1', 'upload');
            answers['job-1'] = finished({
                state: 'RUNNING',
                parameters: { userId: 'u1', baseType: 'FILEASSET', stagedFiles: [{}] }
            });
            build();
            store.recoverRuns([]);
            expect(readJobStatus).toHaveBeenCalledTimes(1);

            vi.advanceTimersByTime(10 * 60 * 1000);

            expect(readJobStatus).toHaveBeenCalledTimes(1);

            reconnect();

            expect(readJobStatus).toHaveBeenCalledTimes(2);
        });
    });
});
