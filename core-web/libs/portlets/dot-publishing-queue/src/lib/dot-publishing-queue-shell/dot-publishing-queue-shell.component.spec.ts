import { createComponentFactory, mockProvider, Spectator } from '@openng/spectator/vitest';
import { Subject, of } from 'rxjs';
import { Mock, Mocked, vi } from 'vitest';

import { CUSTOM_ELEMENTS_SCHEMA, NO_ERRORS_SCHEMA } from '@angular/core';
import { ActivatedRoute, Params } from '@angular/router';

import { ConfirmationService, MessageService } from 'primeng/api';
import { DialogService, DynamicDialogRef } from 'primeng/dynamicdialog';
import { Tabs } from 'primeng/tabs';
import { Toast } from 'primeng/toast';

/* eslint-disable @nx/enforce-module-boundaries */

import {
    DotContentChangeService,
    DotCurrentUserService,
    DotFormatDateService,
    DotGlobalMessageService,
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService,
    DotPublishingQueueService
} from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import { PublishAuditStatus, PublishingJobView } from '@dotcms/dotcms-models';
import {
    DotEditContentOpenerService,
    DotEditContentOpenOptions,
    DotPanelUrlStateService
} from '@dotcms/edit-content';
import { DotSidePanelRef } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';
import { DotDownloadBundleDialogService } from '@services/dot-download-bundle-dialog/dot-download-bundle-dialog.service';

import { DotPublishingQueueShellComponent } from './dot-publishing-queue-shell.component';

import { DotPublishingQueueToolbarComponent } from '../components/dot-publishing-queue-toolbar/dot-publishing-queue-toolbar.component';
import { DotPublishingEnvironmentsDialogComponent } from '../dialogs/dot-publishing-environments-dialog/dot-publishing-environments-dialog.component';
import { DotPublishingQueueSetupBundleDialogComponent } from '../dialogs/dot-publishing-queue-setup-bundle-dialog/dot-publishing-queue-setup-bundle-dialog.component';
import { DotPublishingQueueTableComponent } from '../dot-publishing-queue-table/dot-publishing-queue-table.component';
import { DotPublishingQueueStore } from '../store/dot-publishing-queue.store';

/** What the shell, its store and the table it renders need, mocked. */

/** The options each `open` of the side panel was given, in order. */
const openedWith: DotEditContentOpenOptions[] = [];

const shellProviders = () => [
    mockProvider(DotPublishingQueueService, {
        listPublishingJobs: vi.fn().mockReturnValue(
            of({
                entity: [],
                pagination: { currentPage: 1, perPage: 10, totalEntries: 0 }
            })
        ),
        getBundleAssets: vi.fn().mockReturnValue(of([])),
        getPublishingJobDetails: vi.fn().mockReturnValue(of({})),
        probeBundleDownload: vi.fn().mockReturnValue(of(true)),
        probeBundleManifest: vi.fn().mockReturnValue(of(true)),
        getUnsendBundles: vi.fn().mockReturnValue(
            of({
                identifier: 'id',
                label: 'name',
                items: [{ id: 'N-1', name: 'Draft 1' }],
                numRows: 1
            })
        )
    }),
    mockProvider(DotCurrentUserService, {
        getCurrentUser: vi.fn().mockReturnValue(of({ userId: 'user-1' })),
        hasAccessToPortlet: vi.fn().mockReturnValue(of(true))
    }),
    mockProvider(DotHttpErrorManagerService),
    mockProvider(DotFormatDateService),
    mockProvider(DotGlobalMessageService, { error: vi.fn() }),
    mockProvider(DotMessageDisplayService, { push: vi.fn() }),
    mockProvider(DotPushPublishDialogService, { open: vi.fn() }),
    mockProvider(DotDownloadBundleDialogService, { open: vi.fn() }),
    {
        provide: DotMessageService,
        useValue: new MockDotMessageService({
            'publishing-environments.saved.summary': 'Publishing Environments',
            'publishing-environments.saved.detail': '{0} changes saved',
            'publishing-environments.saved.warning': '{0} was saved with a warning'
        })
    },
    mockProvider(DotEditContentOpenerService, {
        open: vi.fn((_request: unknown, options: DotEditContentOpenOptions) => {
            openedWith.push(options);

            return new DotSidePanelRef(() => undefined);
        })
    }),
    mockProvider(DotPanelUrlStateService, { clear: vi.fn(), refuse: vi.fn(), register: vi.fn() })
];

describe('DotPublishingQueueShellComponent', () => {
    let spectator: Spectator<DotPublishingQueueShellComponent>;
    let dialogService: Mocked<DialogService>;
    let confirmationService: Mocked<ConfirmationService>;
    let store: InstanceType<typeof DotPublishingQueueStore>;

    let onCloseSubject = new Subject<unknown>();
    const dialogRef = {
        close: vi.fn(),
        get onClose() {
            return onCloseSubject;
        }
    } as unknown as DynamicDialogRef;

    const createComponent = createComponentFactory({
        component: DotPublishingQueueShellComponent,
        componentProviders: [
            DotPublishingQueueStore,
            ConfirmationService,
            // The shell's own, for a panel reopened from the URL; its describe below checks it.
            MessageService,
            mockProvider(DialogService, { open: vi.fn().mockReturnValue(dialogRef) })
        ],
        providers: [
            ...shellProviders(),
            // A URL that names no panel (#38303); the load-time cases have their own describe.
            { provide: ActivatedRoute, useValue: { snapshot: { queryParams: {} } } }
        ],
        schemas: [CUSTOM_ELEMENTS_SCHEMA, NO_ERRORS_SCHEMA]
    });

    beforeEach(() => {
        vi.clearAllMocks();
        onCloseSubject = new Subject<unknown>();
        spectator = createComponent();
        dialogService = spectator.inject(DialogService, true) as Mocked<DialogService>;
        confirmationService = spectator.inject(
            ConfirmationService,
            true
        ) as Mocked<ConfirmationService>;
        vi.spyOn(confirmationService, 'confirm');
        store = spectator.inject(DotPublishingQueueStore, true);
    });

    it('renders the toolbar', () => {
        expect(spectator.query(DotPublishingQueueToolbarComponent)).toBeTruthy();
    });

    it('renders the single bundles table (no tabs)', () => {
        expect(spectator.query(DotPublishingQueueTableComponent)).toBeTruthy();
        expect(spectator.query(Tabs)).toBeFalsy();
    });

    describe('asset list dialog sync', () => {
        it('opens dialog when selectedBundleId becomes set', () => {
            store.openAssetList('B-1');
            spectator.detectChanges();
            expect(dialogService.open).toHaveBeenCalled();
        });

        it('calls store.closeAssetList when dialog closes', () => {
            store.openAssetList('B-1');
            spectator.detectChanges();
            onCloseSubject.next(undefined);
            expect(store.selectedBundleId()).toBeNull();
        });

        describe('allowRemove per bundle status', () => {
            function openAssetListFor(status: PublishAuditStatus | null): void {
                const row: PublishingJobView = {
                    bundleId: 'B-1',
                    bundleName: 'Bundle 1',
                    status,
                    filterName: null,
                    filterKey: null,
                    assetCount: 2,
                    assetPreview: [],
                    environmentCount: 1,
                    createDate: '2026-01-01T00:00:00Z',
                    statusUpdated: null,
                    numTries: 0,
                    pushedBy: null,
                    createdBy: null,
                    direction: null,
                    originHost: null
                };
                const service = spectator.inject(DotPublishingQueueService);
                vi.mocked(service.listPublishingJobs).mockReturnValue(
                    of({
                        entity: [row],
                        pagination: { currentPage: 1, perPage: 10, totalEntries: 1 }
                    })
                );
                store.loadBundles();
                store.openAssetList('B-1');
                spectator.detectChanges();
            }

            /** Checks the last dialog opened lets the user remove assets, or not. */
            function expectLastOpenAllowsRemove(allowRemove: boolean): void {
                expect(dialogService.open).toHaveBeenLastCalledWith(
                    expect.anything(),
                    expect.objectContaining({ data: expect.objectContaining({ allowRemove }) })
                );
            }

            it.each([
                PublishAuditStatus.PUBLISHING_BUNDLE,
                PublishAuditStatus.BUNDLING,
                PublishAuditStatus.SENDING_TO_ENDPOINTS
            ])('opens the asset list read-only for a %s bundle', (status) => {
                openAssetListFor(status);
                expectLastOpenAllowsRemove(false);
            });

            it.each([
                PublishAuditStatus.BUNDLE_REQUESTED,
                PublishAuditStatus.WAITING_FOR_PUBLISHING,
                PublishAuditStatus.SCHEDULED,
                null
            ])('allows removing assets for a %s bundle', (status) => {
                openAssetListFor(status);
                expectLastOpenAllowsRemove(true);
            });
        });
    });

    /**
     * #38303 (R12) — a contentlet row in either dialog opens the side panel over the dialog. A
     * PrimeNG dialog traps focus by default, which would keep the panel's editor from taking
     * keystrokes, so the two dialogs that open content turn the trap off.
     */
    describe('dialogs that open content in the side panel', () => {
        /** Checks the last dialog the shell opened has no focus trap. */
        const expectNoFocusTrap = (): void =>
            expect(dialogService.open).toHaveBeenLastCalledWith(
                expect.anything(),
                expect.objectContaining({ focusTrap: false })
            );

        it('opens the asset list without a focus trap', () => {
            store.openAssetList('B-1');
            spectator.detectChanges();

            expectNoFocusTrap();
        });

        it('opens the Set Up dialog without a focus trap', () => {
            store.openSetup('N-1');
            spectator.detectChanges();

            expectNoFocusTrap();
        });
    });

    describe('detail dialog sync', () => {
        it('opens dialog when detailBundleId becomes set', () => {
            store.openDetail('B-2');
            spectator.detectChanges();
            expect(dialogService.open).toHaveBeenCalled();
        });
    });

    describe('setup dialog sync', () => {
        it('opens the Set Up dialog with the bundle id and name when setupBundleId becomes set', () => {
            store.openSetup('N-1');
            spectator.detectChanges();

            expect(dialogService.open).toHaveBeenCalledWith(
                DotPublishingQueueSetupBundleDialogComponent,
                expect.objectContaining({
                    closable: true,
                    closeOnEscape: true,
                    data: { bundleId: 'N-1', bundleName: 'Draft 1' }
                })
            );
        });

        it('clears setupBundleId and refreshes the table when the dialog closes', () => {
            store.openSetup('N-1');
            spectator.detectChanges();
            const service = spectator.inject(DotPublishingQueueService);
            vi.mocked(service.listPublishingJobs).mockClear();
            vi.mocked(service.getUnsendBundles).mockClear();

            onCloseSubject.next(undefined);

            expect(store.setupBundleId()).toBeNull();
            expect(service.listPublishingJobs).toHaveBeenCalled();
            expect(service.getUnsendBundles).toHaveBeenCalled();
        });
    });

    describe('upload', () => {
        it('opens dialog when openUpload is called', () => {
            spectator.component.openUpload();
            expect(dialogService.open).toHaveBeenCalled();
        });
    });

    describe('Publishing Environments', () => {
        it('opens the Publishing Environments dialog when the toolbar asks for it', () => {
            spectator.triggerEventHandler(
                'dot-publishing-queue-toolbar',
                'environmentsClick',
                undefined
            );

            expect(dialogService.open).toHaveBeenCalledTimes(1);
            // The dialog handles Escape itself, to ask before discarding unsaved changes (FR-026).
            expect(dialogService.open).toHaveBeenCalledWith(
                DotPublishingEnvironmentsDialogComponent,
                expect.objectContaining({ closable: true, closeOnEscape: false })
            );
        });

        it('opens it only once while it is open', () => {
            spectator.component.openEnvironments();
            spectator.component.openEnvironments();

            expect(dialogService.open).toHaveBeenCalledTimes(1);
        });

        it('can open it again after it closes', () => {
            spectator.component.openEnvironments();
            onCloseSubject.next(undefined);
            spectator.component.openEnvironments();

            expect(dialogService.open).toHaveBeenCalledTimes(2);
        });

        // FR-027: a Save in which every change succeeded closes the dialog and is confirmed.
        it('confirms the save when the dialog closes after saving', () => {
            const messages = spectator.inject(MessageService, true);
            vi.spyOn(messages, 'add');
            spectator.component.openEnvironments();

            onCloseSubject.next({ saved: 3 });

            expect(messages.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'success', detail: '3 changes saved' })
            );
        });

        it('warns about each endpoint the dialog saved with a warning, besides confirming the save', () => {
            const messages = spectator.inject(MessageService, true);
            vi.spyOn(messages, 'add');
            spectator.component.openEnvironments();

            onCloseSubject.next({
                saved: 1,
                warnings: [{ endpointName: 'S3', message: 'AWS denied access (AccessDenied).' }]
            });

            expect(messages.add).toHaveBeenCalledWith(
                expect.objectContaining({ severity: 'success' })
            );
            expect(messages.add).toHaveBeenCalledWith(
                expect.objectContaining({
                    severity: 'warn',
                    summary: 'S3 was saved with a warning',
                    detail: 'AWS denied access (AccessDenied).'
                })
            );
        });

        it('confirms nothing when the dialog closes without saving', () => {
            const messages = spectator.inject(MessageService, true);
            vi.spyOn(messages, 'add');
            spectator.component.openEnvironments();

            onCloseSubject.next(undefined);

            expect(messages.add).not.toHaveBeenCalled();
        });

        // FR-014: closing the dialog leaves the queue as it was.
        it('leaves search, filter, selection and page as they were when it closes', () => {
            store.setSearch('news');
            store.setStatusFilter([PublishAuditStatus.SUCCESS], true);
            store.setBundlesSelection(['b1']);
            store.setBundlesPage(2);
            spectator.component.openEnvironments();

            onCloseSubject.next(undefined);

            expect(store.search()).toBe('news');
            expect(store.statusFilter()).toEqual([PublishAuditStatus.SUCCESS]);
            expect(store.newFilter()).toBe(true);
            expect(store.bundlesSelectedIds()).toEqual(['b1']);
            expect(store.bundlesPage()).toBe(2);
        });
    });

    describe('confirmDeleteBundles', () => {
        it('does nothing when there is no selection (defensive guard)', () => {
            vi.spyOn(store, 'deleteBundlesBulk');
            spectator.component.confirmDeleteBundles();
            expect(confirmationService.confirm).not.toHaveBeenCalled();
            expect(store.deleteBundlesBulk).not.toHaveBeenCalled();
        });

        it('opens a ConfirmDialog when there is a selection', () => {
            store.setBundlesSelection(['b1', 'b2']);
            spectator.component.confirmDeleteBundles();
            expect(confirmationService.confirm).toHaveBeenCalled();
        });

        it('calls store.deleteBundlesBulk with the selected ids on accept', () => {
            store.setBundlesSelection(['b1', 'b2']);
            const spy = vi.spyOn(store, 'deleteBundlesBulk').mockReturnValue(undefined);
            confirmationService.confirm.mockImplementation((cfg) => {
                cfg.accept?.();
                return confirmationService;
            });
            spectator.component.confirmDeleteBundles();
            expect(spy).toHaveBeenCalledWith(['b1', 'b2']);
        });

        // Unlike Retry, bulk Delete keeps New rows: deleting an unsent bundle is useful (FR-009).
        it('includes selected New rows when deleting', () => {
            store.setBundlesSelection(['N-1', 'b1']);
            const spy = vi.spyOn(store, 'deleteBundlesBulk').mockReturnValue(undefined);
            confirmationService.confirm.mockImplementation((cfg) => {
                cfg.accept?.();
                return confirmationService;
            });
            spectator.component.confirmDeleteBundles();
            expect(spy).toHaveBeenCalledWith(['N-1', 'b1']);
        });

        it('does NOT delete on reject', () => {
            store.setBundlesSelection(['b1']);
            const spy = vi.spyOn(store, 'deleteBundlesBulk').mockReturnValue(undefined);
            confirmationService.confirm.mockImplementation((cfg) => {
                cfg.reject?.();
                return confirmationService;
            });
            spectator.component.confirmDeleteBundles();
            expect(spy).not.toHaveBeenCalled();
        });
    });
});

/**
 * #38303 (FR-049) — a row opened from the asset list or the bundle wizard writes its panel to the
 * portlet's URL. On load the shell reopens that panel over the list, under its own injector, without
 * the dialog it came from; saves and the close reload the list.
 */
describe('DotPublishingQueueShellComponent — the panel named in the URL', () => {
    const IDENTIFIER = '3f0c8e5a-7b2d-4c1e-9a6f-0d4b8e2c1a57';

    let spectator: Spectator<DotPublishingQueueShellComponent>;
    let dialogOpen: Mock;

    const createComponent = createComponentFactory({
        component: DotPublishingQueueShellComponent,
        // No `componentProviders`: the shell's own providers apply, its MessageService among them.
        providers: shellProviders(),
        schemas: [CUSTOM_ELEMENTS_SCHEMA, NO_ERRORS_SCHEMA],
        detectChanges: false
    });

    /** Builds the portlet on a URL with these query params. */
    const mount = (queryParams: Params): void => {
        dialogOpen = vi.fn();
        spectator = createComponent({
            providers: [
                { provide: ActivatedRoute, useValue: { snapshot: { queryParams } } },
                mockProvider(DialogService, { open: dialogOpen })
            ]
        });
        spectator.detectChanges();
    };

    const opened = () => spectator.inject(DotEditContentOpenerService).open as Mock;

    /** The options the shell handed the opener, on its only `open`. */
    const openOptions = (): DotEditContentOpenOptions => {
        expect(opened(), 'the shell opens one panel').toHaveBeenCalledTimes(1);

        return openedWith[openedWith.length - 1];
    };

    beforeEach(() => {
        vi.clearAllMocks();
        openedWith.length = 0;
    });

    it('reopens the version the URL names over the list, by identifier and language', () => {
        mount({ editContent: IDENTIFIER, editContentLang: '2' });

        expect(opened(), 'the shell opens one panel').toHaveBeenCalledTimes(1);
        expect(opened()).toHaveBeenCalledWith(
            {
                mode: 'edit',
                identifier: IDENTIFIER,
                languageId: 2,
                portletId: 'publishing-queue'
            },
            expect.anything()
        );
        expect(openOptions().url).toEqual({});
        // Over the list: the dialog the row was in is not reopened.
        expect(dialogOpen).not.toHaveBeenCalled();
    });

    it("opens it under the shell's injector", () => {
        mount({ editContent: IDENTIFIER });

        // Compared by identity: printing an injector runs the worker out of memory.
        expect(
            openOptions().injector.get(DotPublishingQueueShellComponent, null) ===
                spectator.component
        ).toBe(true);
    });

    // A create is never written here, but a link may name one; it opens like anywhere else.
    it('opens a create of the content type the URL names', () => {
        mount({ createContent: 'Blog' });

        expect(opened()).toHaveBeenCalledWith(
            {
                mode: 'new',
                contentType: 'Blog',
                portletId: 'publishing-queue'
            },
            expect.anything()
        );
    });

    /**
     * #38303, T174: every save and delete in a side panel, at any depth, reloads the list through
     * the content change notification, once each; the panel only reloads it on its own close.
     */
    it('reloads the list on every content change and when the panel closes', () => {
        mount({ editContent: IDENTIFIER, editContentLang: '2' });
        const refresh = vi.spyOn(spectator.inject(DotPublishingQueueStore, true), 'refresh');
        const changes = spectator.inject(DotContentChangeService);

        changes.notify({ kind: 'saved', contentlet: { inode: 'saved' } as never, depth: 0 });
        changes.notify({ kind: 'saved', contentlet: { inode: 'related' } as never, depth: 1 });
        openOptions().closed?.();

        expect(openOptions().saved).toBeUndefined();
        expect(refresh).toHaveBeenCalledTimes(3);
    });

    // A lock is not an edit: the listing stays as it is (#38379).
    it('does not reload the list when content is locked or unlocked in a panel', () => {
        mount({ editContent: IDENTIFIER, editContentLang: '2' });
        const refresh = vi.spyOn(spectator.inject(DotPublishingQueueStore, true), 'refresh');

        spectator
            .inject(DotContentChangeService)
            .notify({ kind: 'locked', contentlet: { inode: 'locked' } as never, depth: 0 });

        expect(refresh).not.toHaveBeenCalled();
    });

    /**
     * A save in a panel over one of the dialogs changes no bundle row; the dialog reloads its own
     * list. So while a dialog is open the bundle list is left alone (stack review L7-7).
     */
    it.each([
        [
            'the asset list',
            (
                shell: DotPublishingQueueShellComponent,
                store: { openAssetList: (id: string) => void }
            ) => store.openAssetList('B-1')
        ],
        [
            'the Set Up dialog',
            (shell: DotPublishingQueueShellComponent, store: { openSetup: (id: string) => void }) =>
                store.openSetup('N-1')
        ]
    ])(
        'leaves the bundle list alone on a content change while %s is open',
        (_label, openDialog) => {
            mount({});
            dialogOpen.mockReturnValue({ onClose: new Subject() });
            const store = spectator.inject(DotPublishingQueueStore, true);
            openDialog(spectator.component, store);
            const refresh = vi.spyOn(store, 'refresh');

            spectator
                .inject(DotContentChangeService)
                .notify({ kind: 'saved', contentlet: { inode: 'saved' } as never, depth: 0 });

            expect(refresh).not.toHaveBeenCalled();
        }
    );

    it('opens nothing for a URL that names no panel', () => {
        mount({});

        expect(opened()).not.toHaveBeenCalled();
        expect(spectator.inject(DotPanelUrlStateService).clear).not.toHaveBeenCalled();
        expect(spectator.inject(DotPanelUrlStateService).refuse).not.toHaveBeenCalled();
    });

    // A link the author cannot have meant opens nothing, tells them, and loses its params (T172).
    it.each([
        ['names two panels', { editContent: IDENTIFIER, createContent: 'Blog' }],
        ['names content by a malformed identifier', { editContent: 'wrong-identifier' }]
    ])('refuses a URL that %s', (_label, queryParams) => {
        mount(queryParams);

        expect(opened()).not.toHaveBeenCalled();
        expect(spectator.inject(DotPanelUrlStateService).refuse).toHaveBeenCalledTimes(1);
    });

    /**
     * The dialogs bring their own MessageService and toast for the panels they open; a panel opened
     * over the list toasts through the shell's. The admin root provides none (one there would hide
     * the page editor's).
     */
    it('provides a MessageService of its own and renders its toast', () => {
        mount({ editContent: IDENTIFIER });
        const own = spectator.inject(MessageService, true);

        expect(own).toBeTruthy();
        expect(openOptions().injector.get(MessageService, null) === own).toBe(true);
        expect(spectator.query(Toast)).not.toBeNull();
    });
});
