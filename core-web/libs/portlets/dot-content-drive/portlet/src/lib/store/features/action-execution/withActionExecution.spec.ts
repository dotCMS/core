import { patchState, signalStore, withState } from '@ngrx/signals';
import { unprotected } from '@ngrx/signals/testing';
import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { Observable, of, Subject, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import {
    AddToBundleService,
    DotBulkRefreshService,
    DotContentImportService,
    DotEventsSocket,
    DotFolderBulkDeleteService,
    DotFolderBulkDuplicateService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotSystemEventType,
    DotWorkflowActionsFireService,
    PushPublishService
} from '@dotcms/data-access';
import {
    DotBulkRefreshCompletedEvent,
    DotBulkUploadCompletedEvent,
    DotFolderBulkDeleteSubmitResponse,
    DotFolderBulkDuplicateCompletedEvent,
    DotImportCompletedEvent,
    DotJobState
} from '@dotcms/dotcms-models';

import { withActionExecution } from './withActionExecution';
import { IMPORT_POLL_MS } from './withImportRuns';

import {
    DEFAULT_PAGE,
    DEFAULT_PAGINATION,
    DEFAULT_PATH,
    DEFAULT_SORT,
    DEFAULT_TREE_EXPANDED
} from '../../../shared/constants';
import { DotContentDriveState, DotContentDriveStatus } from '../../../shared/models';

/**
 * Characterisation spec — describes what this feature does **today**.
 *
 * Written before the run registry is reworked (#37166 Phases 4–5, tasks T037/T055): the single
 * `actionExecution` slot becomes a keyed collection so an upload cannot block a selection action.
 * That rework touches every method here, and this file had no test of any kind, so these tests
 * exist to define what must survive it rather than to describe a desired design.
 *
 * Two things are deliberately pinned even though they look incidental, because they are the
 * behaviours most likely to be lost in a rewrite:
 *
 * 1. **Counts come from the response, never from the number of items submitted.** Every endpoint
 *    here answers 200 with per-item failures inside, so substituting `inodes.length` would turn a
 *    refusal into a reported success.
 * 2. **Refresh deliberately does not set `actionExecution`.** It reads like an oversight and is not:
 *    the field drives an "Applying …" indicator and locks the Action Center, and neither fits a job
 *    that runs for minutes. A rework that "fixes" this by treating every action alike would
 *    regress it.
 */

/**
 * Mirrors the store's own initial state, using the same shared constants rather than literals.
 *
 * Deliberate: the sibling feature specs hand-rolled this and have since gone stale — they still
 * carry a `totalItems` field the state no longer has and omit `pagination.page`, which it now
 * requires. Jest transpiles without typechecking so they stay green while being wrong. Sourcing
 * the defaults from `shared/constants` keeps this file honest for longer.
 */
const initialState: DotContentDriveState = {
    currentSite: undefined,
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
    currentUserIsAdmin: false
};

const actionExecutionStoreMock = signalStore(
    withState<DotContentDriveState>(initialState),
    withActionExecution()
);

describe('withActionExecution', () => {
    let spectator: SpectatorService<InstanceType<typeof actionExecutionStoreMock>>;
    let store: InstanceType<typeof actionExecutionStoreMock>;

    const readImportOutcome = vi.fn();
    const fireDefaultAction = vi.fn();
    const bulkFire = vi.fn();
    const addToBundle = vi.fn();
    const pushPublishAssets = vi.fn();
    const refresh = vi.fn();
    /**
     * Left pending by default: the guard tests need the run still in flight.
     *
     * The return type is annotated rather than inferred. Inferring it from the default pins the mock
     * to `Subject`, and a test that hands it an `of(...)` — which is what a settled submission looks
     * like — is then rejected for lacking `next`/`error`/`complete` it never needed.
     */
    const submitFolderBulkDelete = vi.fn(
        (): Observable<DotFolderBulkDeleteSubmitResponse> =>
            new Subject<DotFolderBulkDeleteSubmitResponse>()
    );
    const duplicate = vi.fn();
    const handle = vi.fn();

    /** Lets a test push a completion event onto the socket the feature subscribes to on init. */
    let socketEvents: Subject<DotBulkRefreshCompletedEvent>;
    /**
     * Its own stream, because the shared one reaches every subscription: main's folder delete
     * handler reports completions it is not tracking, so a duplication pushed there would come back
     * as a delete result and a test could pass for the wrong reason.
     */
    let duplicateSocketEvents: Subject<DotFolderBulkDuplicateCompletedEvent>;
    /** Imports get their own stream too, for the same reason as duplication (#37896). */
    let importSocketEvents: Subject<DotImportCompletedEvent>;

    const createService = createServiceFactory({
        service: actionExecutionStoreMock,
        providers: [
            mockProvider(DotWorkflowActionsFireService, { fireDefaultAction, bulkFire }),
            mockProvider(AddToBundleService, { addToBundle }),
            mockProvider(PushPublishService, { pushPublishAssets }),
            mockProvider(DotBulkRefreshService, { refresh }),
            mockProvider(DotFolderBulkDeleteService, { submit: submitFolderBulkDelete }),
            mockProvider(DotFolderBulkDuplicateService, { duplicate }),
            mockProvider(DotHttpErrorManagerService, { handle }),
            mockProvider(DotMessageService, { get: (key: string) => key }),
            mockProvider(DotContentImportService, { readImportOutcome }),
            mockProvider(DotEventsSocket, {
                on: (type: DotSystemEventType) =>
                    type === DotSystemEventType.BULK_FOLDER_DUPLICATE_COMPLETED
                        ? duplicateSocketEvents.asObservable()
                        : type === DotSystemEventType.IMPORT_CONTENTLETS_COMPLETED
                          ? importSocketEvents.asObservable()
                          : socketEvents.asObservable()
            })
        ]
    });

    const build = () => {
        socketEvents = new Subject<DotBulkRefreshCompletedEvent>();
        duplicateSocketEvents = new Subject<DotFolderBulkDuplicateCompletedEvent>();
        importSocketEvents = new Subject<DotImportCompletedEvent>();
        spectator = createService();
        store = spectator.service;
    };

    beforeEach(() => {
        readImportOutcome.mockReset();
        readImportOutcome.mockReturnValue(of(null));
        fireDefaultAction.mockReset();
        bulkFire.mockReset();
        addToBundle.mockReset();
        pushPublishAssets.mockReset();
        refresh.mockReset();
        submitFolderBulkDelete.mockReset();
        submitFolderBulkDelete.mockImplementation(() => new Subject());
        duplicate.mockReset();
        handle.mockReset();
    });

    describe('initial state', () => {
        it('should start with nothing running and nothing to report', () => {
            build();

            expect(store.actionExecution()).toBeUndefined();
            expect(store.actionExecutionResult()).toBeUndefined();
        });
    });

    describe('executeQuickAction', () => {
        it('should mark the run in flight with the action name and the item count', () => {
            build();
            // Never settles, so the in-flight state stays observable.
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1', 'inode-2']);

            // `objectContaining`: a run now also carries its id, operation and targets. The two
            // fields the indicator reads are what this pins.
            expect(store.actionExecution()).toEqual(
                expect.objectContaining({ operation: 'lock-id', total: 2 })
            );
        });

        it('should report the counts the server returned, not the number of inodes submitted', () => {
            build();
            // Two submitted, one refused server-side: the distinction this assertion protects.
            fireDefaultAction.mockReturnValue(of({ summary: { successCount: 1, failCount: 1 } }));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1', 'inode-2']);

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Lock',
                    successCount: 1,
                    skippedCount: 0,
                    failedCount: 1
                })
            );
        });

        it('should clear the in-flight marker once the run settles', () => {
            build();
            fireDefaultAction.mockReturnValue(of({ summary: { successCount: 2, failCount: 0 } }));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1', 'inode-2']);

            expect(store.actionExecution()).toBeUndefined();
        });

        it('should refuse the same action fired again over the same item', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            expect(fireDefaultAction).toHaveBeenCalledTimes(1);
            expect(store.actionExecution()).toEqual(
                expect.objectContaining({ operation: 'lock-id', total: 1 })
            );
        });

        it('should allow a different action while one is in flight', () => {
            // **Deliberate change.** The guard used to be global, so any run blocked every other.
            // That was tolerable when actions took a second and unacceptable once one of them is an
            // upload running for minutes (FR-015). It is now scoped to this operation over these
            // items (FR-016).
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            store.executeQuickAction('unlock-id', 'Unlock', ['inode-2']);

            expect(fireDefaultAction).toHaveBeenCalledTimes(2);
            expect(store.activeRunCount()).toBe(2);
        });

        it('should name no single run while several are in flight', () => {
            // Naming one of several arbitrarily would be worse than naming none; the indicator
            // falls back to a count (FR-017).
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            store.executeQuickAction('unlock-id', 'Unlock', ['inode-2']);

            expect(store.actionExecution()).toBeUndefined();
        });

        it('should keep a run over rows off the toolbar', () => {
            // The rows dim in front of the author, so a toolbar line saying the same thing is the
            // duplication this set out to remove. `actionExecution` still reports it, because the
            // Action Center reads that to gate itself — only the *presentation* signal is narrowed.
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            expect(store.actionExecution()).toBeDefined();
            expect(store.toolbarRun()).toBeUndefined();
            expect(store.toolbarRunCount()).toBe(0);
        });

        it('should expose the items every in-flight run is touching', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1', 'inode-2']);
            store.executeQuickAction('unlock-id', 'Unlock', ['inode-3']);

            expect(store.busyRows()).toEqual(['inode-1', 'inode-2', 'inode-3']);
        });

        it('should refuse a run that overlaps items another run is already touching', () => {
            // The key is now `operation:targets`, so Publish on [a,b] and Publish on [a] are
            // different keys. A key match alone would let the second one through and act on `a`
            // twice at once — the exact thing the guard exists to stop. Busy rows are
            // non-interactive in the UI, but a disabled control is an affordance, not a lock.
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeQuickAction('lock-id', 'Lock', ['inode-1', 'inode-2']);
            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            expect(fireDefaultAction).toHaveBeenCalledTimes(1);
        });

        it('should do nothing when there are no inodes', () => {
            build();

            store.executeQuickAction('lock-id', 'Lock', []);

            expect(fireDefaultAction).not.toHaveBeenCalled();
            expect(store.actionExecution()).toBeUndefined();
        });

        it('should route a transport failure to the error handler and clear the marker', () => {
            build();
            fireDefaultAction.mockReturnValue(throwError(() => new Error('boom')));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            expect(handle).toHaveBeenCalled();
            expect(store.actionExecution()).toBeUndefined();
            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should treat a 200 carrying no summary as an error rather than a success', () => {
            build();
            // Reachable: the endpoint streams results then summary, and the writer swallows a
            // mid-stream IOException. There is no honest count to report, so none is invented.
            fireDefaultAction.mockReturnValue(of({}));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            expect(handle).toHaveBeenCalled();
            expect(store.actionExecutionResult()).toBeUndefined();
        });
    });

    describe('executeWorkflowAction', () => {
        it('should carry skips through to the result, distinct from failures', () => {
            build();
            // A mixed-type selection skips items whose scheme does not own the action.
            bulkFire.mockReturnValue(
                of({ successCount: 3, skippedCount: 2, fails: [{ inode: 'x' }] })
            );

            store.executeWorkflowAction('wf-1', 'Publish', ['a', 'b', 'c', 'd', 'e', 'f']);

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Publish',
                    successCount: 3,
                    skippedCount: 2,
                    failedCount: 1
                })
            );
        });

        it('should refuse the same workflow action fired again over the same items', () => {
            build();
            bulkFire.mockReturnValue(new Subject());

            store.executeWorkflowAction('wf-1', 'Publish', ['a']);
            store.executeWorkflowAction('wf-1', 'Publish', ['a']);

            expect(bulkFire).toHaveBeenCalledTimes(1);
        });
    });

    describe('executeAddToBundle', () => {
        it('should report the server total minus its error count, not the identifiers submitted', () => {
            build();
            addToBundle.mockReturnValue(of({ total: 5, errors: 2 }));

            store.executeAddToBundle('Add to Bundle', { id: 'b1', name: 'B1' }, ['i1', 'i2', 'i3']);

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Add to Bundle',
                    successCount: 3,
                    skippedCount: 0,
                    failedCount: 2
                })
            );
        });

        it('should ask for its success to be confirmed', () => {
            // Bundling changes nothing in the listing, so the "silent on success" rule would leave
            // the author with no sign at all - the same complaint that started this. Push Publish
            // shares this path for the same reason.
            build();
            addToBundle.mockReturnValue(of({ total: 2, errors: 0 }));

            store.executeAddToBundle('Add to Bundle', { id: 'b1', name: 'B1' }, ['i1', 'i2']);

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ confirmSuccess: true })
            );
        });

        it('should treat a non-numeric errors field as a failure, not a success', () => {
            build();
            // The servlet answers 200 for its own failures, writing {"errors": "<message>"} with
            // no total. Reported as a success it would render NaN.
            addToBundle.mockReturnValue(of({ errors: 'DotPublisherException' }));

            store.executeAddToBundle('Add to Bundle', { id: 'b1', name: 'B1' }, ['i1']);

            expect(handle).toHaveBeenCalled();
            expect(store.actionExecutionResult()).toBeUndefined();
            expect(store.actionExecution()).toBeUndefined();
        });
    });

    describe('executeRefresh', () => {
        it('should NOT mark the run in flight — deliberate, see the file comment', () => {
            build();
            refresh.mockReturnValue(of({ jobId: 'job-1' }));

            store.executeRefresh('Refresh', ['inode-1']);

            expect(store.actionExecution()).toBeUndefined();
        });

        it('should not be blocked by another action already running', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());
            refresh.mockReturnValue(of({ jobId: 'job-1' }));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            store.executeRefresh('Refresh', ['inode-2']);

            expect(refresh).toHaveBeenCalledTimes(1);
        });

        it('should report a submission failure, since no completion event is coming', () => {
            build();
            refresh.mockReturnValue(throwError(() => new Error('boom')));

            store.executeRefresh('Refresh', ['inode-1']);

            expect(handle).toHaveBeenCalled();
        });
    });

    describe('executeDuplicate', () => {
        const ALPHA = '//demo.dotcms.com/blogs/alpha/';
        const BETA = '//demo.dotcms.com/blogs/beta/';
        const accepted = (jobId: string) =>
            of({ jobId, statusUrl: `/api/v1/jobs/${jobId}/status`, submitted: 1 });

        it('should submit the folder paths and track the run by its job id', () => {
            build();
            duplicate.mockReturnValue(accepted('job-1'));

            store.executeDuplicate('Duplicate', [ALPHA, BETA]);

            expect(duplicate).toHaveBeenCalledWith([ALPHA, BETA]);
            // The parent is where the duplicates land, so it is what a completion refreshes.
            expect(store.duplicateJobs()).toEqual({
                'job-1': expect.objectContaining({ affectedFolders: ['//demo.dotcms.com/blogs'] })
            });
        });

        it('should mark nothing busy and leave the portlet unlocked', () => {
            // A folder being duplicated stays fully usable, unlike one being deleted (FR-014).
            build();
            duplicate.mockReturnValue(accepted('job-1'));

            store.executeDuplicate('Duplicate', [ALPHA]);

            expect(store.busyRows()).toEqual([]);
            expect(store.blockingRunCount()).toBe(0);
            expect(store.toolbarBlockingRunCount()).toBe(0);
        });

        /**
         * The run is reported on the status indicator while it lasts (developer decision,
         * 2026-09-28): without it, nothing on screen said a duplicate was under way.
         */
        describe('the status indicator', () => {
            it('should report the run, counting the folders sent until the server answers', () => {
                build();
                duplicate.mockReturnValue(new Subject());

                store.executeDuplicate('Duplicate', [ALPHA, BETA]);

                expect(store.toolbarRun()).toEqual(
                    expect.objectContaining({
                        labelKey: 'content-drive.duplicate.indicator',
                        total: 2
                    })
                );
            });

            it('should end both reports when the restore on load placed the run before the server answered', () => {
                // The restore can read the queue after the server created the job and before the
                // submission's answer arrives. The answer must not replace the restored run's
                // entry, or the completion ends only one report and the other stays on screen.
                build();
                const answer = new Subject<{
                    jobId: string;
                    statusUrl: string;
                    submitted: number;
                }>();
                duplicate.mockReturnValue(answer);

                store.executeDuplicate('Duplicate', [ALPHA]);
                store.restoreDuplicateRuns([{ id: 'job-1', userId: 'me', assetPaths: [ALPHA] }]);
                answer.next({
                    jobId: 'job-1',
                    statusUrl: '/api/v1/jobs/job-1/status',
                    submitted: 1
                });
                answer.complete();

                store.reportDuplicateCompleted('Duplicate', {
                    jobId: 'job-1',
                    state: 'SUCCESS',
                    total: 1,
                    successCount: 1,
                    failedCount: 0,
                    skippedCount: 0,
                    results: [{ key: ALPHA, status: 'SUCCESS' }]
                });

                expect(store.toolbarRunCount()).toBe(0);
            });

            it("should take the server's count once it accepts the run", () => {
                // The server collapses repeated and nested paths, so it can accept fewer folders
                // than were sent, and the report has to agree with the outcome that follows.
                build();
                duplicate.mockReturnValue(accepted('job-1'));

                store.executeDuplicate('Duplicate', [ALPHA, BETA]);

                expect(store.toolbarRun()).toEqual(
                    expect.objectContaining({
                        labelKey: 'content-drive.duplicate.indicator.one',
                        total: 1
                    })
                );
            });

            it('should name a single folder in the singular', () => {
                build();
                duplicate.mockReturnValue(accepted('job-1'));

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.toolbarRun()?.labelKey).toBe('content-drive.duplicate.indicator.one');
            });

            it('should report two duplicates at once as two runs', () => {
                // Each needs its own key: with no rows to mark they would otherwise share one, and
                // the first to finish would end the other's report too.
                build();
                duplicate.mockReturnValue(new Subject());

                store.executeDuplicate('Duplicate', [ALPHA]);
                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.toolbarRunCount()).toBe(2);
            });

            it('should end the report when the completion arrives', () => {
                build();
                duplicate.mockReturnValue(accepted('job-1'));
                store.executeDuplicate('Duplicate', [ALPHA]);

                store.reportDuplicateCompleted('Duplicate', {
                    jobId: 'job-1',
                    state: 'SUCCESS',
                    total: 1,
                    successCount: 1,
                    failedCount: 0,
                    skippedCount: 0,
                    results: [{ key: ALPHA, status: 'SUCCESS' }]
                });

                expect(store.toolbarRunCount()).toBe(0);
            });

            it('should end the report when the completion arrives before the server answers', () => {
                // A small job can finish, and its completion be pushed, before the 202 that
                // accepted it reaches the page. The completion finds nothing tracked yet, and the
                // late answer must not start tracking a run that is already over.
                build();
                const answer = new Subject<{
                    jobId: string;
                    statusUrl: string;
                    submitted: number;
                }>();
                duplicate.mockReturnValue(answer);
                store.executeDuplicate('Duplicate', [ALPHA]);

                store.reportDuplicateCompleted('Duplicate', {
                    jobId: 'job-1',
                    state: 'SUCCESS',
                    total: 1,
                    successCount: 1,
                    failedCount: 0,
                    skippedCount: 0,
                    results: [{ key: ALPHA, status: 'SUCCESS' }]
                });
                answer.next({
                    jobId: 'job-1',
                    statusUrl: '/api/v1/jobs/job-1/status',
                    submitted: 1
                });
                answer.complete();

                expect(store.toolbarRunCount()).toBe(0);
                expect(store.duplicateJobs()).toEqual({});
            });

            it('should end the report when the server refuses the run', () => {
                // So a refusal is never on screen beside a report saying the run is going.
                build();
                duplicate.mockReturnValue(
                    throwError(() => ({ kind: 'OVER_MAX_PATHS', message: 'prose' }))
                );

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.toolbarRunCount()).toBe(0);
            });

            it('should end the report when the submission fails', () => {
                build();
                duplicate.mockReturnValue(throwError(() => new Error('boom')));

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.toolbarRunCount()).toBe(0);
            });
        });

        it('should report a submission failure and track nothing, since no completion is coming', () => {
            build();
            duplicate.mockReturnValue(throwError(() => new Error('boom')));

            store.executeDuplicate('Duplicate', [ALPHA]);

            expect(store.folderDuplicateRefusal()).toBe('UNCLASSIFIED');
            expect(store.duplicateJobs()).toEqual({});
        });

        /**
         * Refusals, told apart the way a bulk folder delete's are (developer decision, 2026-09-28):
         * the store holds the kind, and the shell picks the words.
         */
        describe('refusals', () => {
            const refuseWith = (kind: string, status = 400) => {
                duplicate.mockReturnValue(
                    throwError(() => ({
                        kind,
                        message: 'server prose, never rendered',
                        response: new HttpErrorResponse({ status })
                    }))
                );
            };

            it.each(['EMPTY_SELECTION', 'OVER_MAX_PATHS', 'NOT_ENTITLED'])(
                'should surface %s as itself, not as a generic error',
                (kind) => {
                    build();
                    refuseWith(kind);

                    store.executeDuplicate('Duplicate', [ALPHA]);

                    expect(store.folderDuplicateRefusal()).toBe(kind);
                    expect(handle).not.toHaveBeenCalled();
                }
            );

            it("should say an unclassified refusal in its own words, not the server's", () => {
                // The generic handler renders the server's message, which is written for a log
                // (FR-024).
                build();
                refuseWith('UNCLASSIFIED', 500);

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.folderDuplicateRefusal()).toBe('UNCLASSIFIED');
                expect(handle).not.toHaveBeenCalled();
            });

            it('should still hand a 401 to the HTTP error manager', () => {
                // It signs the author back in, which a sentence cannot. A 403 never arrives here:
                // the service reads every one as not entitled.
                build();
                refuseWith('UNCLASSIFIED', 401);

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.folderDuplicateRefusal()).toBeUndefined();
                expect(handle).toHaveBeenCalled();
            });

            it('should track nothing for a refused submission, since no run exists', () => {
                build();
                refuseWith('OVER_MAX_PATHS');

                store.executeDuplicate('Duplicate', [ALPHA]);

                expect(store.duplicateJobs()).toEqual({});
            });

            it('should consume the refusal once it has been said', () => {
                build();
                refuseWith('OVER_MAX_PATHS');
                store.executeDuplicate('Duplicate', [ALPHA]);

                store.clearFolderDuplicateRefusal();

                expect(store.folderDuplicateRefusal()).toBeUndefined();
            });
        });

        it('should not submit anything for an empty selection', () => {
            build();

            store.executeDuplicate('Duplicate', []);

            expect(duplicate).not.toHaveBeenCalled();
        });

        it("should submit the same folders again when asked, since a second duplicate is the author's choice", () => {
            // Duplicating twice is legitimate and the server names each duplicate apart, so nothing
            // here second-guesses a repeat (developer decision, 2026-09-25).
            build();
            duplicate.mockReturnValue(accepted('job-1'));

            store.executeDuplicate('Duplicate', [ALPHA]);
            store.executeDuplicate('Duplicate', [ALPHA]);

            expect(duplicate).toHaveBeenCalledTimes(2);
        });

        it('should submit different folders alongside a run in flight', () => {
            build();
            duplicate.mockReturnValue(new Subject());

            store.executeDuplicate('Duplicate', [ALPHA]);
            store.executeDuplicate('Duplicate', [BETA]);

            expect(duplicate).toHaveBeenCalledTimes(2);
        });

        it('should not be blocked by another action already running', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());
            duplicate.mockReturnValue(accepted('job-1'));

            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            store.executeDuplicate('Duplicate', [ALPHA]);

            expect(duplicate).toHaveBeenCalledTimes(1);
        });
    });

    /**
     * Reports a finished duplication the way bulk folder delete reports a finished delete
     * (developer decision, 2026-09-28): ownership is the server's answer, a run from before a reload
     * is still reported, and a redelivered completion is reported once.
     */
    describe('reportDuplicateCompleted', () => {
        const ALPHA = '//demo.dotcms.com/blogs/alpha/';
        const BETA = '//demo.dotcms.com/blogs/beta/';
        const GAMMA = '//demo.dotcms.com/blogs/gamma/';

        const completed = (
            overrides: Partial<DotFolderBulkDuplicateCompletedEvent> = {}
        ): DotFolderBulkDuplicateCompletedEvent => ({
            jobId: 'job-1',
            state: 'SUCCESS',
            total: 3,
            successCount: 2,
            failedCount: 1,
            skippedCount: 0,
            results: [
                { key: ALPHA, status: 'SUCCESS' },
                { key: BETA, status: 'FAILED', reason: 'PERMISSION_DENIED', message: 'diagnostic' },
                { key: GAMMA, status: 'SUCCESS' }
            ],
            ...overrides
        });

        /** Submits a duplication so `job-1` is tracked, as a real run would be. */
        const submitted = () => {
            build();
            duplicate.mockReturnValue(
                of({ jobId: 'job-1', statusUrl: '/api/v1/jobs/job-1/status', submitted: 3 })
            );
            store.executeDuplicate('Duplicate', [ALPHA, BETA, GAMMA]);
        };

        it('should report the pushed completion of a run this store submitted', () => {
            submitted();

            duplicateSocketEvents.next(completed());

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    outcomeKind: 'folderDuplicate',
                    successCount: 2,
                    failedCount: 1
                })
            );
        });

        it('should still report the run after the author has navigated to another folder', () => {
            // Tracking lives in the portlet store, not in the dialog that started the run, so
            // closing the Action Center and browsing elsewhere loses nothing (#37062 US4). Where the
            // duplicates landed is kept too, so the shell can decide whether to reload what is on
            // screen now.
            submitted();
            patchState(unprotected(store), { path: '/somewhere/else/' });

            duplicateSocketEvents.next(completed());

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    successCount: 2,
                    affectedFolders: ['//demo.dotcms.com/blogs']
                })
            );
        });

        it("should report the server's counts and the parent the duplicates landed in", () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.actionExecutionResults()).toEqual([
                expect.objectContaining({
                    actionName: 'Duplicate',
                    successCount: 2,
                    failedCount: 1,
                    skippedCount: 0,
                    affectedFolders: ['//demo.dotcms.com/blogs'],
                    backgrounded: true
                })
            ]);
        });

        it("should explain a shortfall in a folder's terms, not a workflow step's", () => {
            // Skipped means covered by a selected parent or not reached after a cancel, never a
            // workflow step, which is what the default sentence says (QA).
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.actionExecutionResult()?.partialDetailKey).toBe(
                'content-drive.duplicate.toast.partial'
            );
        });

        it('should say a stopped run was cancelled, even when every folder it reached succeeded', () => {
            // Matches the bell, which says the duplicate was cancelled whatever the counts are.
            submitted();

            store.reportDuplicateCompleted(
                'Duplicate',
                completed({ state: 'CANCELED', total: 1, successCount: 1, failedCount: 0 })
            );

            expect(store.actionExecutionResult()?.cancelled).toBe(true);
        });

        it('should not call a finished run cancelled', () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.actionExecutionResult()?.cancelled).toBeFalsy();
        });

        it('should carry the records that did not succeed, keyed by the submitted folder path', () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.actionExecutionResult()?.failures).toEqual([
                expect.objectContaining({
                    key: BETA,
                    status: 'FAILED',
                    reason: 'PERMISSION_DENIED'
                })
            ]);
        });

        it('should stop tracking the run once it is reported', () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.duplicateJobs()).toEqual({});
        });

        it('should report a completion for a run this page did not submit', () => {
            // A reload empties the map, and the completion is addressed to this author either way.
            // Leaving it unreported meant a duplicate appeared with no word that the run finished.
            build();

            store.reportDuplicateCompleted('Duplicate', completed({ jobId: 'before-the-reload' }));

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ successCount: 2, failedCount: 1 })
            );
        });

        it('should leave the affected folders open for a run this page did not submit', () => {
            // Nothing here remembers where it landed, and "unknown" must mean "reload", not "none".
            build();

            store.reportDuplicateCompleted('Duplicate', completed({ jobId: 'before-the-reload' }));

            expect(store.actionExecutionResult()?.affectedFolders).toBeUndefined();
        });

        it('should report a completion once, however many times it is delivered', () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed());
            store.reportDuplicateCompleted('Duplicate', completed());

            expect(store.actionExecutionResults()).toHaveLength(1);
        });

        it('should ignore a completion carrying no job id', () => {
            submitted();

            store.reportDuplicateCompleted('Duplicate', completed({ jobId: undefined }));

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should report a cancelled run as an outcome rather than a fault', () => {
            submitted();

            store.reportDuplicateCompleted(
                'Duplicate',
                completed({
                    state: 'CANCELED',
                    successCount: 1,
                    failedCount: 0,
                    skippedCount: 2,
                    results: [
                        { key: ALPHA, status: 'SUCCESS' },
                        { key: BETA, status: 'SKIPPED' },
                        { key: GAMMA, status: 'SKIPPED' }
                    ]
                })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ successCount: 1, skippedCount: 2 })
            );
            expect(handle).not.toHaveBeenCalled();
        });

        it.each<[DotJobState]>([['FAILED_PERMANENTLY'], ['ABANDONED_PERMANENTLY']])(
            'should report a %s run as an error and record no result',
            (state) => {
                submitted();

                store.reportDuplicateCompleted('Duplicate', completed({ state }));

                expect(store.actionExecutionResult()).toBeUndefined();
                expect(handle).toHaveBeenCalled();
            }
        );

        it('should report counts that do not account for every folder as an error', () => {
            submitted();

            store.reportDuplicateCompleted(
                'Duplicate',
                completed({ total: 5, successCount: 2, failedCount: 1, skippedCount: 0 })
            );

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(handle).toHaveBeenCalled();
        });
    });

    /**
     * Runs still going when the page loads (developer decision, 2026-09-28: FR-015 amended). The
     * status indicator was lost on a reload while the run carried on; it is put back from the
     * queues' active listings, and the completion that follows ends it.
     */
    /**
     * #37896: a CSV import runs in the background. The status toast shows it while it runs and
     * reports a summary — created, updated, failed — when its completion event arrives. The Drive
     * never polls for it.
     */
    describe('a CSV import', () => {
        const importCompleted = (
            overrides: Partial<DotImportCompletedEvent> = {}
        ): DotImportCompletedEvent => ({
            jobId: 'import-1',
            state: 'SUCCESS',
            cmd: 'publish',
            created: 3,
            updated: 1,
            failed: 2,
            ...overrides
        });

        it('should be reported on the status indicator without locking anything', () => {
            build();

            store.startImportRun('import-1', 'blogs.csv');

            expect(store.toolbarRun()).toEqual(
                expect.objectContaining({ labelKey: 'content-drive.import.indicator' })
            );
            expect(store.blockingRunCount()).toBe(0);
        });

        it('should end the report and state the counts when its completion arrives', () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');

            importSocketEvents.next(importCompleted());

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'blogs.csv',
                    outcomeKind: 'import',
                    createdCount: 3,
                    updatedCount: 1,
                    successCount: 4,
                    failedCount: 2,
                    backgrounded: true
                })
            );
        });

        it('should report a job only once, however many times its completion arrives', () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');
            importSocketEvents.next(importCompleted({ state: 'FAILED' }));
            store.clearActionExecutionResult();

            importSocketEvents.next(importCompleted({ state: 'FAILED_PERMANENTLY' }));

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should ignore previews, which belong to the import dialog', () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');

            importSocketEvents.next(importCompleted({ cmd: 'preview' }));

            expect(store.toolbarRunCount()).toBe(1);
            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it("should carry the server's reason when the import failed outright (US5)", () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');

            importSocketEvents.next({
                jobId: 'import-1',
                state: 'FAILED_PERMANENTLY',
                cmd: 'publish',
                message: 'Content type [Blog] not found'
            });

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    outcomeKind: 'import',
                    successCount: 0,
                    failedCount: 0,
                    message: 'Content type [Blog] not found'
                })
            );
        });

        it('should ignore imports this page is not tracking', () => {
            build();

            importSocketEvents.next(importCompleted({ jobId: 'someone-else' }));

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should come back on the indicator after a reload, and settle as before', () => {
            build();

            store.restoreImportRuns([{ id: 'import-7', fileName: 'news.csv' }]);
            expect(store.toolbarRun()).toEqual(
                expect.objectContaining({ labelKey: 'content-drive.import.indicator' })
            );

            importSocketEvents.next(importCompleted({ jobId: 'import-7' }));

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ actionName: 'news.csv', outcomeKind: 'import' })
            );
        });

        /**
         * PR #38054 review: after a reload the active imports are read, then restored. An import
         * that ends in between reports its completion before it is tracked. It must not come back
         * as running (nothing would end it), and its outcome is still the author's to see.
         */
        it('should report an import that ended before its restore, instead of restoring it as running', () => {
            build();

            importSocketEvents.next(importCompleted({ jobId: 'import-7' }));
            store.restoreImportRuns([{ id: 'import-7', fileName: 'news.csv' }]);

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'news.csv',
                    outcomeKind: 'import',
                    createdCount: 3,
                    updatedCount: 1,
                    failedCount: 2
                })
            );
        });

        /**
         * PR #38054 review (nicobytes): the import's job id reaches the dialog over HTTP, and its
         * completion over the websocket. For a small CSV the completion can land first, long
         * after the restore on load. It must still end the run the dialog then starts.
         */
        it('should settle an import whose completion arrives before the dialog starts its run', () => {
            build();
            store.restoreImportRuns([]);

            importSocketEvents.next(importCompleted({ jobId: 'import-9' }));
            store.startImportRun('import-9', 'fast.csv');

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'fast.csv',
                    outcomeKind: 'import',
                    createdCount: 3,
                    updatedCount: 1,
                    failedCount: 2
                })
            );
        });

        it('should hold only the most recent early completions', () => {
            build();
            store.restoreImportRuns([]);

            // Other tabs' imports keep arriving; only a bounded number is held for a claim.
            for (let index = 0; index <= 20; index++) {
                importSocketEvents.next(importCompleted({ jobId: `other-${index}` }));
            }
            store.startImportRun('other-0', 'oldest.csv');

            // The oldest was dropped, so its run starts as running.
            expect(store.toolbarRunCount()).toBe(1);
            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should not report an early completion that no restore claims', () => {
            build();

            importSocketEvents.next(importCompleted({ jobId: 'someone-else' }));
            store.restoreImportRuns([{ id: 'import-7', fileName: 'news.csv' }]);

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(store.toolbarRunCount()).toBe(1);
        });
    });

    /**
     * PR #38054 review: the completion event can be missed (the socket reconnecting, the job
     * ending on another node), so tracked imports are also read every few seconds.
     */
    describe('a CSV import whose completion event is missed', () => {
        const finished: DotImportCompletedEvent = {
            jobId: 'import-1',
            state: 'SUCCESS',
            cmd: 'publish',
            created: 3,
            updated: 1,
            failed: 2
        };

        beforeEach(() => vi.useFakeTimers());
        afterEach(() => vi.useRealTimers());

        it('should end the report from a read of the job', () => {
            build();
            readImportOutcome.mockReturnValue(of(finished));
            store.startImportRun('import-1', 'blogs.csv');

            vi.advanceTimersByTime(IMPORT_POLL_MS);

            expect(readImportOutcome).toHaveBeenCalledWith('import-1');
            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'blogs.csv',
                    createdCount: 3,
                    failedCount: 2
                })
            );
        });

        it('should keep the report while the job still runs', () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');

            vi.advanceTimersByTime(IMPORT_POLL_MS);

            expect(store.toolbarRunCount()).toBe(1);
        });

        it('should not read anything while no import is tracked', () => {
            build();

            vi.advanceTimersByTime(IMPORT_POLL_MS * 2);

            expect(readImportOutcome).not.toHaveBeenCalled();
        });

        /** PR #38054 bot review: the list of reported imports must not grow without end. */
        it('should keep only the most recent reported imports', () => {
            build();

            Array.from({ length: 80 }, (_, index) => `import-${index}`).forEach((jobId) => {
                store.startImportRun(jobId, 'blogs.csv');
                importSocketEvents.next({ ...finished, jobId });
            });

            expect(store.settledImportJobs().length).toBeLessThanOrEqual(50);
            expect(store.settledImportJobs()).toContain('import-79');
        });

        it('should stop reading a job once its completion arrived', () => {
            build();
            store.startImportRun('import-1', 'blogs.csv');
            importSocketEvents.next(finished);

            vi.advanceTimersByTime(IMPORT_POLL_MS);

            expect(readImportOutcome).not.toHaveBeenCalled();
        });
    });

    describe('restoring runs in progress after a reload', () => {
        const ALPHA = '//demo.dotcms.com/blogs/alpha/';
        const BETA = '//demo.dotcms.com/blogs/beta/';

        const duplicateCompleted = (jobId: string): DotFolderBulkDuplicateCompletedEvent => ({
            jobId,
            state: 'SUCCESS',
            total: 2,
            successCount: 2,
            failedCount: 0,
            skippedCount: 0,
            results: [
                { key: ALPHA, status: 'SUCCESS' },
                { key: BETA, status: 'SUCCESS' }
            ]
        });

        const uploadCompleted = (jobId: string): DotBulkUploadCompletedEvent =>
            ({
                jobId,
                state: 'SUCCESS',
                total: 3,
                processed: 3,
                successCount: 3,
                failedCount: 0,
                skippedCount: 0
            }) as DotBulkUploadCompletedEvent;

        describe('a duplicate', () => {
            it('should be reported on the indicator again, without locking anything', () => {
                build();

                store.restoreDuplicateRuns([{ id: 'job-9', assetPaths: [ALPHA, BETA] }]);

                expect(store.toolbarRun()).toEqual(
                    expect.objectContaining({
                        labelKey: 'content-drive.duplicate.indicator',
                        total: 2
                    })
                );
                expect(store.blockingRunCount()).toBe(0);
            });

            it('should end the report and state the outcome when its completion arrives', () => {
                build();
                store.restoreDuplicateRuns([{ id: 'job-9', assetPaths: [ALPHA, BETA] }]);

                duplicateSocketEvents.next(duplicateCompleted('job-9'));

                expect(store.toolbarRunCount()).toBe(0);
                expect(store.actionExecutionResult()).toEqual(
                    expect.objectContaining({ affectedFolders: ['//demo.dotcms.com/blogs'] })
                );
            });

            it('should not restore a run whose completion has already arrived', () => {
                // It can finish between the listing being read and being applied; restoring it
                // then would leave a report that nothing is left to end.
                build();
                store.reportDuplicateCompleted('Duplicate', duplicateCompleted('job-9'));

                store.restoreDuplicateRuns([{ id: 'job-9', assetPaths: [ALPHA, BETA] }]);

                expect(store.toolbarRunCount()).toBe(0);
            });

            it('should not report a run this page is already tracking a second time', () => {
                build();
                duplicate.mockReturnValue(
                    of({ jobId: 'job-1', statusUrl: '/api/v1/jobs/job-1/status', submitted: 1 })
                );
                store.executeDuplicate('Duplicate', [ALPHA]);

                store.restoreDuplicateRuns([{ id: 'job-1', assetPaths: [ALPHA] }]);

                expect(store.toolbarRunCount()).toBe(1);
            });
        });

        describe('an upload', () => {
            it('should be reported on the indicator again, as its background run is', () => {
                build();

                store.restoreUploadRuns([{ id: 'up-9', fileCount: 3, baseType: 'DOTASSET' }]);

                expect(store.toolbarRun()).toEqual(
                    expect.objectContaining({
                        labelKey: 'content-drive.upload.indicator.background',
                        total: 3
                    })
                );
            });

            it('should end the report and state the outcome when its completion arrives', () => {
                build();
                store.restoreUploadRuns([{ id: 'up-9', fileCount: 3, baseType: 'DOTASSET' }]);

                store.reportUploadCompleted('Upload', uploadCompleted('up-9'));

                expect(store.toolbarRunCount()).toBe(0);
                expect(store.actionExecutionResult()).toEqual(
                    expect.objectContaining({ successCount: 3, backgrounded: true })
                );
            });

            it('should not restore a batch whose completion has already arrived', () => {
                build();
                store.reportUploadCompleted('Upload', uploadCompleted('up-9'));

                store.restoreUploadRuns([{ id: 'up-9', fileCount: 3, baseType: 'DOTASSET' }]);

                expect(store.toolbarRunCount()).toBe(0);
            });

            it('should report a batch whose completion arrived before it was restored', () => {
                // The completion can land while the active listing is still being read. Untracked
                // then, it was ignored, and the restore skipped it as settled: the author's batch
                // finished with no outcome and no refresh (review finding).
                build();
                store.reportUploadCompleted('Upload', uploadCompleted('up-9'));

                store.restoreUploadRuns([{ id: 'up-9', fileCount: 3, baseType: 'DOTASSET' }]);

                expect(store.actionExecutionResult()).toEqual(
                    expect.objectContaining({ successCount: 3, backgrounded: true })
                );
                expect(store.toolbarRunCount()).toBe(0);
            });

            it('should drop what the restore left unclaimed, since nothing else can claim it', () => {
                // Another tab's batch: held only for the restore, which runs once on load.
                build();
                store.reportUploadCompleted('Upload', uploadCompleted('other-tab'));

                store.restoreUploadRuns([]);

                expect(store.unclaimedUploadCompletions()).toEqual({});
            });

            it('should hold only the most recent untracked completions after the restore', () => {
                // Held after it too, for a batch whose answer is still on its way; bounded, so
                // other tabs' batches cannot accumulate for the portlet's lifetime.
                build();
                store.restoreUploadRuns([]);

                for (let index = 0; index <= 20; index++) {
                    store.reportUploadCompleted('Upload', uploadCompleted(`other-${index}`));
                }

                expect(Object.keys(store.unclaimedUploadCompletions())).toHaveLength(20);
                expect(store.unclaimedUploadCompletions()).not.toHaveProperty('other-0');
            });

            it('should not report a batch this page is already tracking a second time', () => {
                build();
                store.trackUploadJob('up-1');

                store.restoreUploadRuns([{ id: 'up-1', fileCount: 3, baseType: 'DOTASSET' }]);

                expect(store.toolbarRunCount()).toBe(0);
            });
        });
    });

    describe('reportUploadCompleted', () => {
        const completed = (
            overrides: Partial<DotBulkUploadCompletedEvent> = {}
        ): DotBulkUploadCompletedEvent =>
            ({
                jobId: 'upload-1',
                state: 'SUCCESS',
                total: 3,
                processed: 3,
                successCount: 3,
                failedCount: 0,
                skippedCount: 0,
                ...overrides
            }) as DotBulkUploadCompletedEvent;

        it('should publish a result for a batch this store submitted', () => {
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted('Upload', completed());

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Upload',
                    successCount: 3,
                    // Arrives unprompted, minutes after the author moved on, so it must announce
                    // itself and must not disturb whatever they are doing.
                    backgrounded: true
                })
            );
        });

        it('should drop a redelivered completion for a batch it already reported', () => {
            // Redelivery is the only reason to see one twice. Held as unclaimed, it would wait
            // for a restore that has nothing left to claim.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted('Upload', completed());
            store.reportUploadCompleted('Upload', completed());

            expect(store.unclaimedUploadCompletions()).toEqual({});
        });

        it('should ignore a batch it never submitted', () => {
            // The event is scoped to the user, not the tab, so another window's upload reaches this
            // store too. Reporting it would toast counts for files this grid never sent.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted('Upload', completed({ jobId: 'someone-elses' }));

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it.each([['FAILED_PERMANENTLY'], ['ABANDONED_PERMANENTLY']])(
            'should report a %s run as an error even when its counters add up',
            (state) => {
                // A run that gave up still records the counters it reached, and those can close
                // over `total` perfectly well. Publishing them would tell the author their batch
                // finished — the counts cannot distinguish "done" from "gave up", only the state
                // can.
                build();
                store.trackUploadJob('upload-1');

                store.reportUploadCompleted('Upload', completed({ state } as never));

                expect(store.actionExecutionResult()).toBeUndefined();
                expect(handle).toHaveBeenCalled();
            }
        );

        it('should publish a cancelled run, which is an outcome rather than a failure', () => {
            // Cancelling is a thing the author did, and the counts then say how far it got before
            // they stopped it — including the files it never reached.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted(
                'Upload',
                completed({
                    state: 'CANCELED',
                    total: 3,
                    successCount: 1,
                    failedCount: 0,
                    skippedCount: 2
                })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ successCount: 1, skippedCount: 2 })
            );
        });

        it('should report an unusable outcome as an error rather than a clean run', () => {
            // A finished run carrying no counters is indistinguishable from a run over nothing if
            // the zeros are trusted, so the absence is treated as the failure it is.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted('Upload', {
                jobId: 'upload-1',
                state: 'SUCCESS'
            } as DotBulkUploadCompletedEvent);

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(handle).toHaveBeenCalled();
        });

        it('should report counts that do not account for every file as an error', () => {
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted(
                'Upload',
                completed({ total: 5, successCount: 1, failedCount: 0, skippedCount: 0 })
            );

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(handle).toHaveBeenCalled();
        });

        it('should report a recognised resubmission as already uploaded, not as total failure', () => {
            // The retry promise. Under the collision branch a retry that worked collides on every
            // file, so the counts read as "50 of 50 failed — already in this folder". Only the flag
            // tells that apart from a batch whose files genuinely all collided, and without it the
            // author deletes and re-uploads files that were already there.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted(
                'Upload',
                completed({
                    total: 3,
                    processed: 3,
                    successCount: 0,
                    failedCount: 3,
                    skippedCount: 0,
                    duplicateSubmission: true
                })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ duplicateSubmission: true })
            );
        });

        it('should carry the base type, because what a duplicate means depends on it', () => {
            // FR-040b: a FILEASSET resubmission is refused a second copy by the unique index, while
            // a DOTASSET one *creates* one and reports clean success. Same flag, opposite facts, so
            // the outcome cannot be described without knowing which base type ran.
            build();
            store.trackUploadJob('upload-1', [], undefined, 'DOTASSET');

            store.reportUploadCompleted(
                'Upload',
                completed({ total: 1, successCount: 1, failedCount: 0, skippedCount: 0 })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ baseType: 'DOTASSET' })
            );
        });

        it('should not flag an ordinary all-collided batch as a resubmission', () => {
            // Same counts, different cause: these files really were already there, and the author
            // does need to deal with them.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted(
                'Upload',
                completed({
                    total: 3,
                    processed: 3,
                    successCount: 0,
                    failedCount: 3,
                    skippedCount: 0
                })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ duplicateSubmission: undefined })
            );
        });

        it('should explain a partial upload in upload terms, not workflow terms', () => {
            // Without its own key the outcome falls back to the workflow copy, which explains a
            // shortfall as "you may not have permission, or the content is locked by another user"
            // and "this action is not on their workflow step". None of that is true of an upload,
            // and all of it sends the author somewhere useless.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted(
                'Upload',
                completed({ total: 3, successCount: 1, failedCount: 2, skippedCount: 0 })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    partialDetailKey: 'content-drive.upload.toast.partial'
                })
            );
        });

        it('should carry the per-file failures so the author learns which files and why', () => {
            // Counts alone tell an author three files failed and nothing they can act on. The names
            // and reasons are the whole point of a partial outcome.
            build();
            store.trackUploadJob('upload-1');

            const results = [
                { key: 'a.png', status: 'SUCCESS' as const },
                {
                    key: 'huge.mov',
                    status: 'FAILED' as const,
                    reason: 'OVER_SIZE_LIMIT' as const
                }
            ];

            store.reportUploadCompleted(
                'Upload',
                completed({ total: 2, successCount: 1, failedCount: 1, skippedCount: 0, results })
            );

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ failures: results })
            );
        });

        it('should carry the destination so the listing only reloads where it can show it', () => {
            build();
            store.trackUploadJob('upload-1', ['//demo.com/images']);

            store.reportUploadCompleted('Upload', completed());

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ affectedFolders: ['//demo.com/images'] })
            );
        });

        it('should settle the run the batch was still being reported by', () => {
            // The server phase's run outlives the request, so nothing in the shell is left to end
            // it: the completion event is the only thing that knows the batch is over.
            build();
            const runId = store.startExternalRun({
                operation: 'upload:1',
                total: 1,
                targets: [] as string[]
            });
            store.trackUploadJob('upload-1', [], runId);

            expect(store.toolbarRunCount()).toBe(1);

            store.reportUploadCompleted('Upload', completed());

            expect(store.toolbarRunCount()).toBe(0);
        });

        it('should report a batch whose completion arrived before the server answered', () => {
            // A small batch can finish, and its completion be pushed, before the answer that
            // accepted it reaches the page. Untracked then, it was dropped: no outcome, and the
            // background run never ended (#37896, CI E2E "the folder's own rule refused the file").
            build();
            store.restoreUploadRuns([]);
            store.reportUploadCompleted('Upload', completed());

            const runId = store.startExternalRun({
                operation: 'upload:upload-1',
                total: 1,
                targets: [] as string[]
            });
            store.trackUploadJob('upload-1', ['//demo.com/images'], runId, 'FILEASSET');

            expect(store.toolbarRunCount()).toBe(0);
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Upload',
                    successCount: 3,
                    affectedFolders: ['//demo.com/images'],
                    baseType: 'FILEASSET'
                })
            );
            expect(store.unclaimedUploadCompletions()).toEqual({});
        });

        it('should still ignore an untracked batch that this page never claims', () => {
            build();
            store.restoreUploadRuns([]);

            store.reportUploadCompleted('Upload', completed({ jobId: 'someone-elses' }));
            store.trackUploadJob('upload-1');

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should settle a batch only once', () => {
            // A resumed run must not report twice, and the same event can be delivered again.
            build();
            store.trackUploadJob('upload-1');

            store.reportUploadCompleted('Upload', completed());
            store.clearActionExecutionResult();
            store.reportUploadCompleted('Upload', completed());

            expect(store.actionExecutionResult()).toBeUndefined();
        });
    });

    describe('reportRefreshCompleted', () => {
        const completed = (
            overrides: Partial<DotBulkRefreshCompletedEvent> = {}
        ): DotBulkRefreshCompletedEvent =>
            ({
                jobId: 'job-1',
                state: 'SUCCESS',
                total: 2,
                successCount: 2,
                failedCount: 0,
                skippedCount: 0,
                ...overrides
            }) as DotBulkRefreshCompletedEvent;

        const submitRefresh = () => {
            refresh.mockReturnValue(of({ jobId: 'job-1' }));
            store.executeRefresh('Refresh', ['inode-1']);
        };

        it('should report a run whose completion arrived before the server answered', () => {
            // A reindex over a few rows can finish before its 202 reaches the page. Untracked
            // then, the completion was dropped and the author never heard the run ended.
            build();
            const answer = new Subject<{ jobId: string }>();
            refresh.mockReturnValue(answer);
            store.executeRefresh('Refresh', ['inode-1']);

            store.reportRefreshCompleted('Refresh', completed());
            answer.next({ jobId: 'job-1' });
            answer.complete();

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ actionName: 'Refresh', successCount: 2 })
            );
            expect(store.refreshJobIds()).toEqual([]);
        });

        it('should still ignore a run it never submitted', () => {
            build();

            store.reportRefreshCompleted('Refresh', completed({ jobId: 'someone-elses' }));
            submitRefresh();

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should publish a result for a run this store submitted', () => {
            build();
            submitRefresh();

            store.reportRefreshCompleted('Refresh', completed());

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({
                    actionName: 'Refresh',
                    successCount: 2,
                    backgrounded: true
                })
            );
        });

        it('should ignore an event for a run it did not submit', () => {
            build();
            // The event is scoped to the user, so another tab's run arrives here too. Silent by
            // design: an error toast would blame this user for somebody else's run.
            store.reportRefreshCompleted('Refresh', completed({ jobId: 'someone-elses' }));

            expect(store.actionExecutionResult()).toBeUndefined();
            expect(handle).not.toHaveBeenCalled();
        });

        it('should treat a non-terminal state as an error, not a green result', () => {
            build();
            submitRefresh();

            store.reportRefreshCompleted('Refresh', completed({ state: 'FAILED' }));

            expect(handle).toHaveBeenCalled();
            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should treat counters that do not close over total as an error', () => {
            build();
            submitRefresh();

            // 1 + 0 + 0 !== 2: the shortfall is unexplained, so no number is invented.
            store.reportRefreshCompleted('Refresh', completed({ successCount: 1 }));

            expect(handle).toHaveBeenCalled();
            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should not clear an unrelated action that is still running', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());
            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);
            submitRefresh();

            store.reportRefreshCompleted('Refresh', completed());

            // Was a real hazard when there was one slot to wipe. Keying runs by id removes it by
            // construction, so this now guards the property rather than the workaround.
            expect(store.actionExecution()).toEqual(
                expect.objectContaining({ operation: 'lock-id', total: 1 })
            );
        });

        it('should settle only once for the same run', () => {
            build();
            submitRefresh();

            store.reportRefreshCompleted('Refresh', completed());
            store.clearActionExecutionResult();
            store.reportRefreshCompleted('Refresh', completed());

            expect(store.actionExecutionResult()).toBeUndefined();
        });
    });

    describe('two runs settling together', () => {
        it('should present both outcomes, in the order they finished', () => {
            // The whole premise of the run registry is that several runs are legitimate at once, and
            // the shell drains outcomes from an `effect()`, which flushes on the next
            // change-detection pass rather than synchronously. A single slot therefore loses one:
            // the second write lands before the effect has read the first, and the first outcome is
            // never shown at all. A silently dropped shortfall is the defect this feature exists to
            // close, so it fails in exactly the way it was built to prevent.
            build();

            store.reportExternalResult({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 2
            });
            store.reportExternalResult({
                actionName: 'Reindex',
                successCount: 3,
                skippedCount: 0,
                failedCount: 0
            });

            // First finished, first presented: the one that would have been overwritten.
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ actionName: 'Upload', failedCount: 2 })
            );

            store.clearActionExecutionResult();

            // And the second still arrives, rather than having been consumed by the first's drain.
            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ actionName: 'Reindex', successCount: 3 })
            );

            store.clearActionExecutionResult();

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should not drop a pending outcome when a new run starts', () => {
            // Starting a run used to clear the slot so a stale result could not sit beside it. With
            // a queue that would throw away an outcome that has not been shown yet, which is the
            // same silent drop by another route — and starting a second run while one is settling
            // is ordinary here.
            build();

            store.reportExternalResult({
                actionName: 'Upload',
                successCount: 1,
                skippedCount: 0,
                failedCount: 1
            });
            store.startExternalRun({
                operation: 'move:1',
                actionName: 'Move',
                total: 1,
                targets: ['inode-9']
            });

            expect(store.actionExecutionResult()).toEqual(
                expect.objectContaining({ actionName: 'Upload' })
            );
        });
    });

    describe('clearActionExecutionResult', () => {
        it('should drop the result once it has been presented', () => {
            build();
            fireDefaultAction.mockReturnValue(of({ summary: { successCount: 1, failCount: 0 } }));
            store.executeQuickAction('lock-id', 'Lock', ['inode-1']);

            store.clearActionExecutionResult();

            expect(store.actionExecutionResult()).toBeUndefined();
        });
    });

    /**
     * Bulk folder delete (#37063 US1) — the store's half.
     *
     * Written before `executeFolderBulkDelete` exists (T010/T011 before T019). Two things are pinned
     * here rather than in a component spec, because this is where they are actually decided: what the
     * run is marked with, and how wide the guard is.
     */
    describe('executeFolderBulkDelete (#37063)', () => {
        const PATH_A = '//demo.dotcms.com/old-a/';
        const PATH_B = '//demo.dotcms.com/old-b/';

        /**
         * **FR-041 — refusals must be told apart.** "an empty selection, too many folders, and no
         * entitlement MUST NOT all read the same." The service derives a `kind` for exactly this;
         * for a while nothing read it and every refusal went to `DotHttpErrorManagerService`, so
         * the author got one generic HTTP error whichever of them happened.
         */
        describe('refusals', () => {
            const refuseWith = (kind: string, status = 400) => {
                submitFolderBulkDelete.mockReturnValue(
                    throwError(() => ({
                        kind,
                        message: 'server prose, never rendered',
                        response: new HttpErrorResponse({ status })
                    }))
                );
            };

            it.each(['EMPTY_SELECTION', 'OVER_MAX_PATHS', 'NOT_ENTITLED', 'OVERLAPPING_RUN'])(
                'should surface %s as itself, not as a generic error',
                (kind) => {
                    build();
                    refuseWith(kind);

                    store.executeFolderBulkDelete([PATH_A], ['inode-a']);

                    expect(store.folderDeleteRefusal()).toBe(kind);
                    // The generic path would have swallowed the distinction.
                    expect(handle).not.toHaveBeenCalled();
                }
            );

            it("should say an unclassified refusal in its own words, not the server's", () => {
                // Not a refusal the endpoint reasoned about: a transport failure, or a body with no
                // code. The generic handler would render the server's message (FR-024).
                build();
                refuseWith('UNCLASSIFIED', 500);

                store.executeFolderBulkDelete([PATH_A], ['inode-a']);

                expect(store.folderDeleteRefusal()).toBe('UNCLASSIFIED');
                expect(handle).not.toHaveBeenCalled();
            });

            it('should still hand a 401 to the HTTP error manager', () => {
                // It signs the author back in, which a sentence cannot. A 403 never arrives here:
                // the service reads every one as not entitled.
                build();
                refuseWith('UNCLASSIFIED', 401);

                store.executeFolderBulkDelete([PATH_A], ['inode-a']);

                expect(store.folderDeleteRefusal()).toBeUndefined();
                expect(handle).toHaveBeenCalled();
            });

            it('should end the run a refusal killed', () => {
                // No run exists server-side, so nothing will ever arrive to settle this one.
                build();
                refuseWith('OVERLAPPING_RUN');

                store.executeFolderBulkDelete([PATH_A], ['inode-a']);

                expect(store.activeRunCount()).toBe(0);
            });

            it('should consume the refusal once it has been said', () => {
                build();
                refuseWith('OVERLAPPING_RUN');
                store.executeFolderBulkDelete([PATH_A], ['inode-a']);

                store.clearFolderDeleteRefusal();

                expect(store.folderDeleteRefusal()).toBeUndefined();
            });
        });

        it('should mark both the inode and the identifier of every folder', () => {
            build();

            // Neither field is reliably the key the row carries — the search service only backfills
            // `inode` from `identifier` when the API returned none — so a run that targets one of them
            // leaves half the selection looking untouched.
            store.executeFolderBulkDelete([PATH_A], ['inode-a', 'id-a']);

            expect(store.busyRows()).toEqual(['inode-a', 'id-a']);
        });

        it('should report the total the SERVER accepted, not the number of rows selected', () => {
            build();

            // The two disagree whenever the server drops a duplicate or a nested path. Substituting the
            // selection size turns a partially-accepted submission into a report that overstates it
            // (FR-025, CR-03) — the same trap every other action in this file already avoids.
            store.executeFolderBulkDelete([PATH_A, PATH_B], ['inode-a', 'inode-b']);

            expect(store.actionExecution()?.total).toBe(2);
        });

        it('should refuse a repeat of the same delete over the same folders', () => {
            build();

            store.executeFolderBulkDelete([PATH_A], ['inode-a']);
            store.executeFolderBulkDelete([PATH_A], ['inode-a']);

            expect(store.activeRunCount()).toBe(1);
        });

        it('should allow a second delete over DIFFERENT folders', () => {
            build();

            // A run lasts minutes. A guard that stopped this would freeze the portlet for the length of
            // the operation that was made asynchronous precisely so the author could keep working.
            store.executeFolderBulkDelete([PATH_A], ['inode-a']);
            store.executeFolderBulkDelete([PATH_B], ['inode-b']);

            expect(store.activeRunCount()).toBe(2);
        });

        it('should not block an unrelated action, nor be blocked by one', () => {
            build();
            fireDefaultAction.mockReturnValue(new Subject());

            store.executeFolderBulkDelete([PATH_A], ['inode-a']);
            store.executeQuickAction('lock-id', 'Lock', ['inode-z']);

            expect(fireDefaultAction).toHaveBeenCalledTimes(1);
            expect(store.activeRunCount()).toBe(2);
        });

        it('should do nothing when there are no paths to delete', () => {
            build();

            store.executeFolderBulkDelete([], []);

            expect(store.activeRunCount()).toBe(0);
        });
    });

    /**
     * Reporting a finished bulk folder delete (#37063 US4).
     *
     * The counts the author reads come from the SERVER. Every other action in this file already
     * follows that rule for the same reason: substituting the number submitted turns a refusal into
     * a reported success.
     */
    describe('reportFolderDeleteCompleted (#37063)', () => {
        const completed = (overrides = {}) =>
            ({
                state: 'SUCCESS',
                jobId: 'job-1',
                total: 3,
                processed: 3,
                successCount: 2,
                failedCount: 1,
                skippedCount: 0,
                results: [
                    { key: '//d/a/', status: 'SUCCESS' },
                    { key: '//d/b/', status: 'FAILED', reason: 'PERMISSION_DENIED' }
                ],
                ...overrides
            }) as never;

        const submitAndTrack = () => {
            submitFolderBulkDelete.mockReturnValue(
                of({ jobId: 'job-1', statusUrl: '/api/v1/jobs/job-1/status', submitted: 3 })
            );
            store.executeFolderBulkDelete(['//d/a/', '//d/b/', '//d/c/'], ['inode-a']);
        };

        it('should end the run when the completion arrived before the server answered', () => {
            // A delete of a few empty folders can finish before its 202 reaches the page. The
            // completion is reported either way; the late answer must not start tracking a run
            // that is already over, or the folders stay marked in flight for good.
            build();
            const answer = new Subject<DotFolderBulkDeleteSubmitResponse>();
            submitFolderBulkDelete.mockReturnValue(answer);
            store.executeFolderBulkDelete(['//d/a/', '//d/b/', '//d/c/'], ['inode-a']);

            store.reportFolderDeleteCompleted('Delete', completed());
            answer.next({ jobId: 'job-1', statusUrl: '/api/v1/jobs/job-1/status', submitted: 3 });
            answer.complete();

            expect(store.runs()).toEqual({});
            expect(store.folderDeleteJobs()).toEqual({});
            expect(store.actionExecutionResult()?.successCount).toBe(2);
        });

        it('should report the SERVER’s counts, not the number submitted', () => {
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', completed());

            const result = store.actionExecutionResult();

            expect(result?.successCount).toBe(2);
            expect(result?.failedCount).toBe(1);
        });

        it("should explain a shortfall in a folder's terms, not a workflow step's", () => {
            // A skipped folder was deleted with a selected parent or not reached after a cancel.
            // The default sentence blames workflow steps, which a folder does not have (QA).
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', completed());

            expect(store.actionExecutionResult()?.partialDetailKey).toBe(
                'content-drive.delete.toast.partial'
            );
        });

        it('should say a stopped run was cancelled, as the bell says it', () => {
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted(
                'Delete',
                completed({ state: 'CANCELED', total: 1, successCount: 1, failedCount: 0 })
            );

            expect(store.actionExecutionResult()?.cancelled).toBe(true);
        });

        it('should carry the per-folder records, not just the counts', () => {
            // Counts alone tell an author one folder failed and nothing they can act on. The names
            // and reasons are the point of a partial outcome (FR-026).
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', completed());

            expect(store.actionExecutionResult()?.failures?.length).toBeGreaterThan(0);
        });

        it('should end the run it belongs to', () => {
            build();
            submitAndTrack();
            expect(store.activeRunCount()).toBe(1);

            store.reportFolderDeleteCompleted('Delete', completed());

            expect(store.activeRunCount()).toBe(0);
        });

        /**
         * **Reversed deliberately.** This used to assert the opposite — that a completion for a run
         * this store did not submit was ignored — on the reasoning that it would "toast counts for
         * folders this grid never selected".
         *
         * That reasoning mistook which question the jobId map answers. The server pushes this
         * completion with `Visibility.USER` addressed to the submitter, and `UserVerifier` delivers
         * it only to sessions whose user matches, so every completion that arrives is already this
         * author's own run. The map only says whether *this page* submitted it.
         *
         * Requiring that is what made a delete started before a reload settle in silence: the map
         * is store state, the reload emptied it, and the author was left with the folder gone from
         * the listing, still sitting in the sidebar tree, and no word that their delete had
         * finished. The outcome is also what triggers the tree reload in the shell, so the silence
         * cost FR-036 as well as FR-024.
         */
        it('should report a completion for a run this page did not submit', () => {
            // A page that has just reloaded: the run is in flight on the server and this store has
            // never heard of it.
            build();

            store.reportFolderDeleteCompleted('Delete', completed({ jobId: 'before-the-reload' }));

            expect(store.actionExecutionResult()?.successCount).toBe(2);
        });

        it('should not try to end a run when the reload left none', () => {
            build();
            expect(store.activeRunCount()).toBe(0);

            store.reportFolderDeleteCompleted('Delete', completed({ jobId: 'before-the-reload' }));

            expect(store.activeRunCount()).toBe(0);
        });

        it('should report a completion once, however many times it is delivered', () => {
            // Removing the job from the map used to make this idempotent for free. It cannot any
            // more, because the reload case reports from an empty map — and a pushed event can be
            // delivered again on a socket reconnect.
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', completed());
            store.reportFolderDeleteCompleted('Delete', completed());

            expect(store.actionExecutionResults().length).toBe(1);
        });

        it('should ignore a completion carrying no job id', () => {
            build();

            store.reportFolderDeleteCompleted('Delete', completed({ jobId: undefined }));

            expect(store.actionExecutionResult()).toBeUndefined();
        });

        it('should report a cancelled run without reading as a fault', () => {
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted(
                'Delete',
                completed({ state: 'CANCELED', successCount: 1, failedCount: 0, skippedCount: 2 })
            );

            const result = store.actionExecutionResult();

            expect(result?.failedCount).toBe(0);
            expect(result?.skippedCount).toBe(2);
        });

        it('should refuse to invent counts for a run that recorded no outcome', () => {
            // A run that finished without recording one carries only `state`. Substituting zeros
            // would claim a clean run over nothing; substituting the submitted count would claim
            // every folder succeeded.
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', {
                state: 'FAILED',
                jobId: 'job-1'
            } as never);

            expect(store.actionExecutionResult()?.successCount).not.toBe(3);
        });

        it('should report an outcome once, not once per surface', () => {
            build();
            submitAndTrack();

            store.reportFolderDeleteCompleted('Delete', completed());
            store.reportFolderDeleteCompleted('Delete', completed());

            // The second is for a job already settled and dropped from tracking.
            expect(store.actionExecutionResults().length).toBe(1);
        });
    });

    /**
     * Leaving does not lose the run, nor its outcome (#37063 US5).
     *
     * Holding the run here rather than in the dialog is what makes surviving a close a deliberate
     * property rather than an accident — the store outlives every dialog, so nothing silently
     * aborts when one is destroyed.
     */
    describe('a folder delete outlives what started it (#37063)', () => {
        const PATH_A = '//demo.dotcms.com/old-a/';

        it('should keep the run in flight until its OWN completion arrives', () => {
            build();
            submitFolderBulkDelete.mockReturnValue(
                of({ jobId: 'job-1', statusUrl: '/s', submitted: 1 })
            );

            store.executeFolderBulkDelete([PATH_A], ['inode-a']);

            // Nothing else settles it: not another action finishing, not a different run's event.
            store.reportFolderDeleteCompleted('Delete', {
                state: 'SUCCESS',
                jobId: 'someone-elses',
                total: 1,
                successCount: 1,
                failedCount: 0,
                skippedCount: 0
            } as never);

            expect(store.activeRunCount()).toBe(1);
        });

        it('should mark the outcome as backgrounded, so it is announced at all', () => {
            // By the time it settles the author may be looking somewhere else entirely, so nothing
            // on screen reflects it. Staying silent would mean a run finished and they never
            // learned (FR-024).
            build();
            submitFolderBulkDelete.mockReturnValue(
                of({ jobId: 'job-1', statusUrl: '/s', submitted: 1 })
            );
            store.executeFolderBulkDelete([PATH_A], ['inode-a']);

            store.reportFolderDeleteCompleted('Delete', {
                state: 'SUCCESS',
                jobId: 'job-1',
                total: 1,
                successCount: 1,
                failedCount: 0,
                skippedCount: 0
            } as never);

            expect(store.actionExecutionResult()?.backgrounded).toBe(true);
        });
    });
});
