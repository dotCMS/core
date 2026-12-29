import { patchState } from '@ngrx/signals';
import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { Subject, of, throwError } from 'rxjs';
import { Mock, MockInstance, Mocked, vi } from 'vitest';

import { ConfirmationService, MessageService } from 'primeng/api';
import { Button } from 'primeng/button';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { Table } from 'primeng/table';
import { Toast } from 'primeng/toast';

/* eslint-disable @nx/enforce-module-boundaries */

import { DotPushPublishFormComponent } from '@components/_common/forms/dot-push-publish-form/dot-push-publish-form.component';
import {
    DotContentChangeService,
    DotContentTypeService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingQueueService,
    DotPushPublishFiltersService,
    PushPublishService
} from '@dotcms/data-access';
import { DotcmsConfigService } from '@dotcms/dotcms-js';
import { ComponentStatus, DotCMSContentlet } from '@dotcms/dotcms-models';
import { DotEditContentOpenerService, DotEditContentOpenOptions } from '@dotcms/edit-content';
import { DotSidePanelRef } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';
import { DotParseHtmlService } from '@services/dot-parse-html/dot-parse-html.service';

import { DotPublishingQueueSetupBundleDialogComponent } from './dot-publishing-queue-setup-bundle-dialog.component';

/** The options each `open` of the side panel was given, in order. */
const openedWith: DotEditContentOpenOptions[] = [];

const MOCK_ASSETS = [
    { asset: 'a1', title: 'Spring Sale Landing', type: 'contentlet' },
    { asset: 'a2', title: 'hero-spring.jpg', type: 'contentlet' }
];

const PUSH_RESULT = {
    bundleId: 'bundle-1',
    operation: 'publish',
    publishDate: null,
    expireDate: null,
    environments: ['env-1'],
    filterKey: 'default.yml'
};

// Mock the blob-download helper so the click side-effect is observable in tests.
const mockAnchorClick = vi.fn();
vi.mock('@dotcms/utils', async () => {
    const actual = await vi.importActual('@dotcms/utils');
    return {
        ...actual,
        getDownloadLink: vi.fn(() => ({ click: mockAnchorClick }) as unknown as HTMLAnchorElement)
    };
});

/** The PrimeNG buttons rendered with the given `data-testid`. */
const buttonsByTestId = (
    spectator: Spectator<DotPublishingQueueSetupBundleDialogComponent>,
    testId: string
): Button[] =>
    spectator
        .queryAll(Button)
        .filter((button) => button.el.nativeElement.dataset.testid === testId);

/** Clicks the native `<button>` inside a `<p-button>` host — `(onClick)` is bound there. */
const clickButton = (
    spectator: Spectator<DotPublishingQueueSetupBundleDialogComponent>,
    testId: string
): void => {
    const host = spectator.query(byTestId(testId));
    spectator.click((host?.querySelector('button') ?? host) as HTMLElement);
};

const DEFAULT_DIALOG_DATA = { bundleId: 'bundle-1', bundleName: 'Spring campaign refresh' };
let dialogData = DEFAULT_DIALOG_DATA;

describe('DotPublishingQueueSetupBundleDialogComponent', () => {
    let spectator: Spectator<DotPublishingQueueSetupBundleDialogComponent>;
    let service: Mocked<DotPublishingQueueService>;
    let confirmationService: Mocked<ConfirmationService>;
    let dialogRef: Mocked<DynamicDialogRef>;
    let httpErrorManager: Mocked<DotHttpErrorManagerService>;

    const createComponent = createComponentFactory({
        component: DotPublishingQueueSetupBundleDialogComponent,
        providers: [
            // Stands in for a MessageService an ancestor would provide.
            MessageService,
            mockProvider(DotPublishingQueueService, {
                getBundleAssets: vi.fn().mockReturnValue(of(MOCK_ASSETS)),
                removeAssetsFromBundle: vi
                    .fn()
                    .mockReturnValue(of([{ assetId: 'a1', success: true, message: 'ok' }])),
                deleteBundle: vi.fn().mockReturnValue(of({ message: 'ok' })),
                pushBundle: vi.fn().mockReturnValue(of(PUSH_RESULT)),
                generateBundle: vi
                    .fn()
                    .mockReturnValue(of({ blob: new Blob(['x']), filename: 'bundle.tar.gz' }))
            }),
            {
                provide: DynamicDialogConfig,
                // Getter so a test can swap the data before creating its own component.
                useValue: {
                    get data() {
                        return dialogData;
                    }
                }
            },
            mockProvider(DotHttpErrorManagerService, { handle: vi.fn() }),
            mockProvider(DotContentTypeService, {
                getContentType: vi.fn().mockReturnValue(of({}))
            }),
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            // The dialog provides DotPushPublishFiltersService at the component
            // level (mirrors the legacy DotPushPublishDialogComponent). Both the
            // embedded <dot-push-publish-form> AND the inline Download menu call
            // .get() on it during ngOnInit.
            mockProvider(DotPushPublishFiltersService, {
                get: vi.fn().mockReturnValue(
                    of([
                        {
                            key: 'ForcePush.yml',
                            title: 'Force Push Everything',
                            defaultFilter: false
                        },
                        {
                            key: 'OnlySelected.yml',
                            title: 'Only Selected Items',
                            defaultFilter: false
                        },
                        {
                            key: 'ContentDeps.yml',
                            title: 'Content, Assets and Pages',
                            defaultFilter: true
                        }
                    ])
                )
            }),
            // The form also calls DotcmsConfigService.getTimeZones() during ngOnInit.
            mockProvider(DotcmsConfigService, {
                getTimeZones: vi.fn().mockReturnValue(of([]))
            }),
            // The form injects DotParseHtmlService (only used when `customCode` is in
            // data; we don't pass that, but the DI lookup happens unconditionally).
            mockProvider(DotParseHtmlService, { parse: vi.fn() }),
            // PushPublishEnvSelectorComponent (rendered inside the embedded form)
            // injects PushPublishService for the "remember last push" env list.
            mockProvider(PushPublishService, {
                getEnvironments: vi.fn().mockReturnValue(of([])),
                pushPublishContent: vi.fn().mockReturnValue(of({}))
            }),
            { provide: DotMessageService, useValue: new MockDotMessageService({}) },
            mockProvider(DotEditContentOpenerService, {
                open: vi.fn((_request: unknown, options: DotEditContentOpenOptions) => {
                    openedWith.push(options);

                    return new DotSidePanelRef(() => undefined);
                })
            })
        ],
        // Swap the embedded push-publish form for a minimal stub. The real
        // component lives in apps/dotcms-ui and drives an internal reactive form
        // we don't exercise here — mocking it lets a misspelled selector, wrong
        // data-testid or missing import actually fail a test.
        overrideComponents: [
            [
                DotPublishingQueueSetupBundleDialogComponent,
                {
                    remove: { imports: [DotPushPublishFormComponent] },
                    add: { imports: [MockComponent(DotPushPublishFormComponent)] }
                }
            ]
        ]
    });

    beforeEach(() => {
        dialogData = DEFAULT_DIALOG_DATA;
        mockAnchorClick.mockClear();
        spectator = createComponent();
        service = spectator.inject(DotPublishingQueueService) as Mocked<DotPublishingQueueService>;
        dialogRef = spectator.inject(DynamicDialogRef) as Mocked<DynamicDialogRef>;
        httpErrorManager = spectator.inject(
            DotHttpErrorManagerService
        ) as Mocked<DotHttpErrorManagerService>;
        confirmationService = spectator.inject(
            ConfirmationService,
            true
        ) as Mocked<ConfirmationService>;
        vi.spyOn(confirmationService, 'confirm').mockImplementation((cfg) => {
            cfg.accept?.();
            return confirmationService;
        });
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('init', () => {
        it("loads the bundle's items and starts on the items step", () => {
            expect(service.getBundleAssets).toHaveBeenCalledWith('bundle-1');
            expect(spectator.component.$step()).toBe('items');
            expect(spectator.queryAll(byTestId('pq-setup-bundle-asset-row')).length).toBe(2);
        });

        it('shows the bundle name, item count and id in the header', () => {
            expect(spectator.query(byTestId('pq-setup-bundle-title'))).toHaveText(
                'Spring campaign refresh'
            );
            expect(spectator.query(byTestId('pq-setup-bundle-count'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-setup-bundle-id'))).toHaveText('bundle-1');
        });

        it('falls back to the bundle id when the bundle has no name', () => {
            dialogData = { bundleId: 'bundle-9', bundleName: '' };
            spectator = createComponent();
            expect(spectator.component.bundleName).toBe('bundle-9');
        });

        it('renders the empty state when the bundle has no items', () => {
            (service.getBundleAssets as Mock).mockReturnValueOnce(of([]));
            spectator = createComponent();
            expect(spectator.query(byTestId('pq-setup-bundle-asset-empty'))).toBeTruthy();
        });

        it('hands a failed item load to the error manager', () => {
            const error = new Error('boom');
            (service.getBundleAssets as Mock).mockReturnValueOnce(throwError(() => error));
            spectator = createComponent();
            httpErrorManager = spectator.inject(
                DotHttpErrorManagerService
            ) as Mocked<DotHttpErrorManagerService>;
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(spectator.component.$assetsState.status()).toBe(ComponentStatus.ERROR);
        });

        // A failed load is not an empty bundle: saying "no items" would suggest there is nothing to push.
        it('shows a failed item load as an error, not as an empty bundle', () => {
            (service.getBundleAssets as Mock).mockReturnValueOnce(
                throwError(() => new Error('boom'))
            );
            spectator = createComponent();

            expect(spectator.query(byTestId('pq-setup-bundle-asset-error'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-setup-bundle-asset-empty'))).toBeFalsy();
        });

        it('loads the items again from the error state', () => {
            (service.getBundleAssets as Mock).mockReturnValueOnce(
                throwError(() => new Error('boom'))
            );
            spectator = createComponent();
            (service.getBundleAssets as Mock).mockClear();

            const retry = spectator.query(byTestId('pq-setup-bundle-asset-retry')) as HTMLElement;
            spectator.click(
                retry.matches('button') ? retry : (retry.querySelector('button') ?? retry)
            );

            expect(service.getBundleAssets).toHaveBeenCalledWith('bundle-1');
            expect(spectator.query(byTestId('pq-setup-bundle-asset-error'))).toBeFalsy();
        });
    });

    describe('items pagination: the compact paginator of the other portlets', () => {
        /** `count` items, named Item 1 to Item `count`. */
        const manyAssets = (count: number) =>
            Array.from({ length: count }, (_, i) => ({
                asset: `a${i + 1}`,
                title: `Item ${i + 1}`,
                type: 'contentlet'
            }));
        const rowNames = () =>
            spectator
                .queryAll(byTestId('pq-setup-bundle-asset-name'))
                .map((el) => el.textContent?.trim());
        const paginator = () => spectator.query('.p-paginator') as HTMLElement;

        beforeEach(() => {
            (service.getBundleAssets as Mock).mockReturnValue(of(manyAssets(12)));
            spectator = createComponent();
            service = spectator.inject(
                DotPublishingQueueService
            ) as Mocked<DotPublishingQueueService>;
            confirmationService = spectator.inject(
                ConfirmationService,
                true
            ) as Mocked<ConfirmationService>;
            vi.spyOn(confirmationService, 'confirm').mockImplementation((cfg) => {
                cfg.accept?.();
                return confirmationService;
            });
        });

        afterEach(() => {
            (service.getBundleAssets as Mock).mockReturnValue(of(MOCK_ASSETS));
        });

        /** Clicks the delete button of the row that shows `name`, as the user would. */
        const clickRowDelete = (name: string): void => {
            const row = spectator
                .queryAll(byTestId('pq-setup-bundle-asset-row'))
                .find(
                    (r) =>
                        r
                            .querySelector('[data-testid="pq-setup-bundle-asset-name"]')
                            ?.textContent?.trim() === name
                );
            const host = row?.querySelector('[data-testid="pq-setup-bundle-asset-delete"]');
            spectator.click((host?.querySelector('button') ?? host) as HTMLElement);
        };

        it("uses the table's own paginator: page report and arrows, no page links or first and last", () => {
            expect(paginator()).toBeTruthy();
            expect(paginator().querySelector('.p-paginator-current')?.textContent?.trim()).toBe(
                'Page 1'
            );
            expect(paginator().querySelector('.p-paginator-next')).toBeTruthy();
            expect(paginator().querySelector('.p-paginator-pages')).toBeFalsy();
            expect(paginator().querySelector('.p-paginator-first')).toBeFalsy();
            expect(paginator().querySelector('.p-paginator-last')).toBeFalsy();
            expect(spectator.query(byTestId('pq-setup-bundle-asset-prev'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-setup-bundle-asset-next'))).toBeFalsy();
        });

        it('offers 10, 20 or 40 items per page, starting at 10', () => {
            const table = spectator.query(Table) as Table;

            expect(table.rows).toBe(10);
            expect(table.rowsPerPageOptions).toEqual([10, 20, 40]);
            expect(rowNames().length).toBe(10);
        });

        it('shows the next items on the next page', () => {
            spectator.click(paginator().querySelector('.p-paginator-next') as HTMLElement);

            expect(rowNames()).toEqual(['Item 11', 'Item 12']);
            expect(paginator().querySelector('.p-paginator-current')?.textContent?.trim()).toBe(
                'Page 2'
            );
        });

        it('shows more items when more are asked per page', () => {
            spectator.triggerEventHandler(Table, 'onPage', { first: 0, rows: 20 });
            spectator.detectChanges();

            expect(rowNames().length).toBe(12);
        });

        it('stays on its page when an item is removed and the items reload', () => {
            spectator.click(paginator().querySelector('.p-paginator-next') as HTMLElement);
            (service.getBundleAssets as Mock).mockReturnValue(
                of(manyAssets(12).filter((asset) => asset.asset !== 'a12'))
            );

            clickRowDelete('Item 12');
            spectator.detectChanges();

            expect(service.removeAssetsFromBundle).toHaveBeenCalledWith('bundle-1', ['a12']);
            expect(rowNames()).toEqual(['Item 11']);
        });

        it('moves back a page when removing the only item of the last page leaves it empty', () => {
            (service.getBundleAssets as Mock).mockReturnValue(of(manyAssets(11)));
            spectator = createComponent();
            confirmationService = spectator.inject(
                ConfirmationService,
                true
            ) as Mocked<ConfirmationService>;
            vi.spyOn(confirmationService, 'confirm').mockImplementation((cfg) => {
                cfg.accept?.();
                return confirmationService;
            });
            spectator.click(paginator().querySelector('.p-paginator-next') as HTMLElement);
            (service.getBundleAssets as Mock).mockReturnValue(of(manyAssets(10)));

            clickRowDelete('Item 11');
            spectator.detectChanges();

            expect(service.removeAssetsFromBundle).toHaveBeenCalledWith('bundle-1', ['a11']);
            expect(rowNames().length).toBe(10);
            expect(paginator().querySelector('.p-paginator-current')?.textContent?.trim()).toBe(
                'Page 1'
            );
        });
    });

    describe('type icon', () => {
        it('maps known asset types to Material Symbol names', () => {
            expect(spectator.component.typeIcon('contentlet')).toBe('description');
            expect(spectator.component.typeIcon('template')).toBe('open_in_new');
        });

        it('falls back to a generic icon for unknown types', () => {
            expect(spectator.component.typeIcon('weird-type')).toBe('description');
        });
    });

    /**
     * #38303 (R12) — a contentlet row opens the side panel over this dialog, in whichever editor its
     * type uses; closing the panel returns to the dialog on the same row. Every save, and the close,
     * reload the active bundle's assets (FR-017).
     */
    describe('asset row click → opens content editor', () => {
        /**
         * A contentlet row and a template row, as `/api/bundle/{id}/assets` returns them. The
         * type's display name is not its variable: the opener looks the type up by its variable.
         */
        const ROW_ASSETS = [
            {
                asset: 'a1',
                title: 'Spring Sale Landing',
                type: 'contentlet',
                inode: 'i1',
                content_type_name: 'Blog Post',
                content_type_variable: 'Blog'
            },
            { asset: 't1', title: 'Main template', type: 'template' }
        ];

        let windowOpen: MockInstance;

        /** The opener's `open`, as the mock records it. */
        const opened = () => spectator.inject(DotEditContentOpenerService).open as Mock;

        /** The options the dialog handed the opener, on its only `open`. */
        const openOptions = (): DotEditContentOpenOptions => {
            expect(opened(), 'the row opens one panel').toHaveBeenCalledTimes(1);

            return openedWith[openedWith.length - 1];
        };

        /** Clicks the asset row at `index`, as the author does. */
        const clickRow = (index: number): void =>
            spectator.click(spectator.queryAll(byTestId('pq-setup-bundle-asset-row'))[index]);

        beforeEach(() => {
            windowOpen = vi.spyOn(window, 'open').mockImplementation(() => null);
            // The bundle loaded on mount; show these rows for it. A once-value on
            // `getBundleAssets` here would be consumed by the next test's mount instead.
            patchState(spectator.component.$assetsState, { assets: ROW_ASSETS });
            spectator.detectChanges();
            opened().mockClear();
            openedWith.length = 0;
        });

        afterEach(() => windowOpen.mockRestore());

        /**
         * FR-039: closing the panel puts the author back on the row it opened from. The close
         * reloads the assets, which empties the table and renders new rows, so the focus lands on
         * the new row for the same asset once the reload has rendered.
         */
        it('returns focus to the row the panel opened from once the assets have reloaded', () => {
            const before = spectator.queryAll<HTMLElement>(
                byTestId('pq-setup-bundle-asset-row')
            )[0];
            service.getBundleAssets.mockReturnValue(of(ROW_ASSETS.map((asset) => ({ ...asset }))));
            clickRow(0);
            // The panel holds focus while it is open.
            (document.activeElement as HTMLElement | null)?.blur();

            openOptions().editorResolved?.('legacy');
            openOptions().closed?.();
            spectator.detectChanges();

            const row = spectator.queryAll<HTMLElement>(byTestId('pq-setup-bundle-asset-row'))[0];
            expect(service.getBundleAssets).toHaveBeenCalled();
            expect(row === before, 'the reload rendered a new row').toBe(false);
            expect(document.activeElement === row, 'the reloaded row has focus').toBe(true);
        });

        it('lets the keyboard reach a contentlet row and open it with Enter', () => {
            const row = spectator.queryAll<HTMLElement>(byTestId('pq-setup-bundle-asset-row'))[0];

            // A native event, as the browser sends it: the row checks it is the event's target.
            row.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));

            expect(row.getAttribute('tabindex')).toBe('0');
            expect(opened(), 'Enter opens the row').toHaveBeenCalledTimes(1);
        });

        it('opens a contentlet row in the side panel, naming the Publishing Queue', () => {
            clickRow(0);

            expect(opened(), 'the row opens one panel').toHaveBeenCalledTimes(1);
            expect(opened()).toHaveBeenCalledWith(
                {
                    mode: 'edit',
                    inode: 'i1',
                    contentType: 'Blog',
                    portletId: 'publishing-queue'
                },
                expect.anything()
            );
        });

        // The panel then closes with the dialog, not with the portlet.
        it("opens it with the dialog's injector", () => {
            clickRow(0);

            // Compared by identity: printing an injector runs the worker out of memory.
            expect(
                openOptions().injector.get(DotPublishingQueueSetupBundleDialogComponent, null) ===
                    spectator.component
            ).toBe(true);
        });

        // The admin root provides none (it would shadow the page editor's), so the panel's editor
        // toasts through this one.
        it('opens it with an injector that resolves a MessageService of its own', () => {
            clickRow(0);
            const own = spectator.inject(MessageService, true);

            // Compared by identity: printing a MessageService on failure floods the output.
            expect(own === spectator.inject(MessageService), 'the dialog provides one').toBe(false);
            expect(openOptions().injector.get(MessageService, null) === own).toBe(true);
        });

        it("renders a toast for the panel's messages", () => {
            expect(spectator.query(Toast)).not.toBeNull();
        });

        // #38303, T174: through the content change notification, at any depth.
        it("reloads the active bundle's assets on every content change, at any depth", () => {
            clickRow(0);
            (service.getBundleAssets as Mock).mockClear();

            spectator.inject(DotContentChangeService).notify({
                kind: 'saved',
                contentlet: { inode: 'related' } as DotCMSContentlet,
                depth: 1
            });

            expect(openOptions().saved).toBeUndefined();
            expect(service.getBundleAssets).toHaveBeenCalledTimes(1);
            expect(service.getBundleAssets).toHaveBeenCalledWith('bundle-1');
        });

        // A lock is not an edit: the listing stays as it is (#38379).
        it("does not reload the bundle's assets when content is locked or unlocked in a panel", () => {
            clickRow(0);
            (service.getBundleAssets as Mock).mockClear();

            spectator.inject(DotContentChangeService).notify({
                kind: 'locked',
                contentlet: { inode: 'related' } as DotCMSContentlet,
                depth: 0
            });

            expect(service.getBundleAssets).not.toHaveBeenCalled();
        });

        // The safety net for workflow actions in the legacy editor, which report nothing.
        it("reloads the active bundle's assets when a legacy editor panel closes", () => {
            clickRow(0);
            openOptions().editorResolved?.('legacy');
            (service.getBundleAssets as Mock).mockClear();

            openOptions().closed?.();

            expect(service.getBundleAssets).toHaveBeenCalledWith('bundle-1');
        });

        // The new editor reports every save and delete through the notification, which already
        // reloaded the assets (stack review L7-7).
        it('reloads nothing when a new editor panel closes', () => {
            clickRow(0);
            openOptions().editorResolved?.('new');
            (service.getBundleAssets as Mock).mockClear();

            openOptions().closed?.();

            expect(service.getBundleAssets).not.toHaveBeenCalled();
        });

        // The opener writes the panel to the portlet's URL; on load the portlet reopens it over the
        // list, without the dialog (#38303, FR-044).
        it('asks the opener to write the panel to the URL', () => {
            clickRow(0);

            expect(openOptions().url).toEqual({});
        });

        it('never opens a new tab', () => {
            clickRow(0);

            expect(windowOpen).not.toHaveBeenCalled();
        });

        it('does nothing for a non-contentlet row', () => {
            clickRow(1);

            expect(opened()).not.toHaveBeenCalled();
            expect(windowOpen).not.toHaveBeenCalled();
        });

        it('renders the asset name as plain text, not as an anchor', () => {
            const name = spectator.query(byTestId('pq-setup-bundle-asset-name'));
            // The element tag must not be <a> — the row, not the name, is the
            // clickable surface now.
            expect(name?.tagName.toLowerCase()).not.toBe('a');
        });
    });

    describe('remove asset', () => {
        it('renders the per-row delete icon with the neutral secondary severity, not danger', () => {
            const buttons = buttonsByTestId(spectator, 'pq-setup-bundle-asset-delete');
            expect(buttons.length).toBe(2);
            buttons.forEach((button) => expect(button.severity).toBe('secondary'));
        });

        it('confirms then calls removeAssetsFromBundle and reloads the items', () => {
            (service.getBundleAssets as Mock).mockClear();

            spectator.component.onRemoveAsset(MOCK_ASSETS[0]);

            expect(confirmationService.confirm).toHaveBeenCalled();
            expect(service.removeAssetsFromBundle).toHaveBeenCalledWith('bundle-1', ['a1']);
            expect(service.getBundleAssets).toHaveBeenCalledWith('bundle-1');
        });

        it('on service error: hands off to httpErrorManager', () => {
            const error = new Error('boom');
            (service.removeAssetsFromBundle as Mock).mockReturnValueOnce(throwError(() => error));
            spectator.component.onRemoveAsset(MOCK_ASSETS[0]);
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
        });
    });

    describe('remove bundle', () => {
        it('confirms, deletes the bundle and closes the dialog', () => {
            clickButton(spectator, 'pq-setup-bundle-remove-btn');

            expect(confirmationService.confirm).toHaveBeenCalled();
            expect(service.deleteBundle).toHaveBeenCalledWith('bundle-1');
            expect(dialogRef.close).toHaveBeenCalled();
        });

        it('keeps the dialog open and reports the error when the delete fails', () => {
            const error = new Error('boom');
            (service.deleteBundle as Mock).mockReturnValueOnce(throwError(() => error));

            spectator.component.onRemoveBundle();

            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(dialogRef.close).not.toHaveBeenCalled();
        });
    });

    describe('download step', () => {
        const validForm = {
            bundleId: 'bundle-1',
            operation: '0' as const,
            filterKey: 'ForcePush.yml'
        };

        function primeDownloadableState() {
            spectator.component.onOpenDownloadStep();
            spectator.component.onDownloadFormValue(validForm);
            spectator.component.onDownloadFormValid(true);
        }

        it('Download → moves to the download step', () => {
            clickButton(spectator, 'pq-setup-bundle-download-btn');
            expect(spectator.component.$step()).toBe('download');
        });

        it('onDownload calls generateBundle for this bundle and clicks the download link', () => {
            primeDownloadableState();
            spectator.component.onDownload();
            expect(service.generateBundle).toHaveBeenCalledWith('bundle-1', '0', 'ForcePush.yml');
            expect(mockAnchorClick).toHaveBeenCalled();
        });

        it('onDownload returns to the items step on success', () => {
            primeDownloadableState();
            spectator.component.onDownload();
            expect(spectator.component.$step()).toBe('items');
        });

        it('toggles isDownloading around the network call', () => {
            const subject = new Subject<{ blob: Blob; filename: string }>();
            (service.generateBundle as Mock).mockReturnValueOnce(subject.asObservable());
            primeDownloadableState();

            spectator.component.onDownload();
            expect(spectator.component.$isDownloading()).toBe(true);
            subject.next({ blob: new Blob(['x']), filename: 'bundle-1.tar.gz' });
            subject.complete();
            expect(spectator.component.$isDownloading()).toBe(false);
        });

        it('hands errors off to DotHttpErrorManagerService and releases isDownloading', () => {
            const error = new Error('boom');
            (service.generateBundle as Mock).mockReturnValueOnce(throwError(() => error));
            primeDownloadableState();
            spectator.component.onDownload();
            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(spectator.component.$isDownloading()).toBe(false);
            expect(mockAnchorClick).not.toHaveBeenCalled();
        });

        it('is a no-op when the form is invalid', () => {
            spectator.component.onOpenDownloadStep();
            spectator.component.onDownload();
            expect(service.generateBundle).not.toHaveBeenCalled();
        });

        it('does not re-fire while a download is already in flight', () => {
            const pending = new Subject<{ blob: Blob; filename: string }>();
            (service.generateBundle as Mock).mockReturnValueOnce(pending.asObservable());
            primeDownloadableState();

            spectator.component.onDownload();
            (service.generateBundle as Mock).mockClear();
            spectator.component.onDownload();
            expect(service.generateBundle).not.toHaveBeenCalled();
        });
    });

    describe('configure step', () => {
        const validForm = {
            pushActionSelected: 'publish',
            publishDate: new Date('2026-07-01T10:00:00Z').toString(),
            expireDate: new Date('2026-08-01T10:00:00Z').toString(),
            environment: ['env-1'],
            filterKey: 'default.yml',
            timezoneId: 'UTC'
        };

        function primeSendableState() {
            spectator.component.onOpenConfigureStep();
            spectator.component.onConfigureFormValue(validForm as never);
            spectator.component.onConfigureFormValid(true);
        }

        it('Configure → moves to the configure step and renders the form, title and footer', () => {
            clickButton(spectator, 'pq-setup-bundle-configure-btn');
            spectator.detectChanges();

            expect(spectator.component.$step()).toBe('configure');
            expect(spectator.query(byTestId('pq-setup-bundle-configure-title'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-setup-bundle-configure-body'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-setup-bundle-configure-footer'))).toBeTruthy();
        });

        it('feeds the push-publish form this bundle as a bundle push', () => {
            expect(spectator.component.configureFormData).toEqual({
                assetIdentifier: 'bundle-1',
                title: 'Spring campaign refresh',
                isBundle: true
            });
        });

        it('Back to items → returns to the items step', () => {
            spectator.component.onOpenConfigureStep();
            spectator.component.onBackToItems();
            expect(spectator.component.$step()).toBe('items');
        });

        it('Send with an incomplete form surfaces a warning instead of pushing', () => {
            spectator.component.onOpenConfigureStep();
            spectator.detectChanges();

            spectator.component.onSend();
            spectator.detectChanges();

            expect(service.pushBundle).not.toHaveBeenCalled();
            expect(spectator.query(byTestId('pq-setup-bundle-configure-warning'))).toBeTruthy();
        });

        it('clears the form-invalid warning once the form reports valid', () => {
            spectator.component.onOpenConfigureStep();
            spectator.component.onSend();
            expect(spectator.component.$validationWarningKey()).toBe(
                'publishing-queue.setup-bundle.warning.form-invalid'
            );
            spectator.component.onConfigureFormValid(true);
            expect(spectator.component.$validationWarningKey()).toBeNull();
        });

        // Pushing a bundle with no items makes it vanish from the queue (neither New nor sent).
        it('refuses to send a bundle with no items, and says so', () => {
            (service.getBundleAssets as Mock).mockReturnValueOnce(of([]));
            spectator = createComponent();
            service = spectator.inject(
                DotPublishingQueueService
            ) as Mocked<DotPublishingQueueService>;
            primeSendableState();

            spectator.component.onSend();
            spectator.detectChanges();

            expect(service.pushBundle).not.toHaveBeenCalled();
            expect(spectator.component.$validationWarningKey()).toBe(
                'publishing-queue.setup-bundle.warning.no-items'
            );
            expect(spectator.query(byTestId('pq-setup-bundle-configure-warning'))).toBeTruthy();
        });

        /** A valid Publish & Expire form with the given dates. */
        function primePublishExpire(publishDate: string, expireDate: string) {
            spectator.component.onOpenConfigureStep();
            spectator.component.onConfigureFormValue({
                ...validForm,
                pushActionSelected: 'publishexpire',
                publishDate,
                expireDate
            } as never);
            spectator.component.onConfigureFormValid(true);
        }

        // An expire before the publish would run first and remove nothing, and the content would
        // then be published for good.
        it('refuses Publish & Expire with the expire date before the publish date', () => {
            primePublishExpire(
                new Date('2026-07-03T10:00:00Z').toString(),
                new Date('2026-07-02T10:00:00Z').toString()
            );

            spectator.component.onSend();
            spectator.detectChanges();

            expect(service.pushBundle).not.toHaveBeenCalled();
            expect(spectator.component.$validationWarningKey()).toBe(
                'publishing-queue.setup-bundle.warning.expire-before-publish'
            );
            expect(spectator.query(byTestId('pq-setup-bundle-configure-warning'))).toBeTruthy();
        });

        it('refuses Publish & Expire with the same publish and expire date', () => {
            const sameDate = new Date('2026-07-03T10:00:00Z').toString();
            primePublishExpire(sameDate, sameDate);

            spectator.component.onSend();

            expect(service.pushBundle).not.toHaveBeenCalled();
            expect(spectator.component.$validationWarningKey()).toBe(
                'publishing-queue.setup-bundle.warning.expire-before-publish'
            );
        });

        it('drops the date warning once the dates change', () => {
            primePublishExpire(
                new Date('2026-07-03T10:00:00Z').toString(),
                new Date('2026-07-02T10:00:00Z').toString()
            );
            spectator.component.onSend();

            spectator.component.onConfigureFormValue({
                ...validForm,
                pushActionSelected: 'publishexpire',
                publishDate: new Date('2026-07-03T10:00:00Z').toString(),
                expireDate: new Date('2026-07-04T10:00:00Z').toString()
            } as never);

            expect(spectator.component.$validationWarningKey()).toBeNull();
        });

        // Only Publish & Expire sends both dates; a stale expire date on a Publish is not sent.
        it('sends a Publish whatever the hidden expire date says', () => {
            spectator.component.onOpenConfigureStep();
            spectator.component.onConfigureFormValue({
                ...validForm,
                publishDate: new Date('2026-07-03T10:00:00Z').toString(),
                expireDate: new Date('2026-07-02T10:00:00Z').toString()
            } as never);
            spectator.component.onConfigureFormValid(true);

            spectator.component.onSend();

            expect(service.pushBundle).toHaveBeenCalledTimes(1);
        });

        it('pushes this bundle with the form values and closes the dialog on success', () => {
            primeSendableState();

            spectator.component.onSend();

            expect(service.pushBundle).toHaveBeenCalledTimes(1);
            expect(service.pushBundle).toHaveBeenCalledWith(
                'bundle-1',
                expect.objectContaining({
                    operation: 'publish',
                    environments: ['env-1'],
                    filterKey: 'default.yml'
                })
            );
            expect(dialogRef.close).toHaveBeenCalled();
        });

        // The form empties the filter on a Remove. Sending the default filter, which the server
        // uses for an empty one anyway, keeps the push valid for every server version.
        it('sends a Remove with the default filter, which the form leaves empty', () => {
            spectator.component.onOpenConfigureStep();
            spectator.component.onConfigureFormValue({
                ...validForm,
                pushActionSelected: 'expire',
                filterKey: ''
            } as never);
            spectator.component.onConfigureFormValid(true);

            spectator.component.onSend();

            expect(service.pushBundle).toHaveBeenCalledWith(
                'bundle-1',
                expect.objectContaining({ operation: 'expire', filterKey: 'ContentDeps.yml' })
            );
            expect(dialogRef.close).toHaveBeenCalled();
        });

        it('keeps the dialog open and reports the error when the push fails', () => {
            const error = new Error('boom');
            (service.pushBundle as Mock).mockReturnValueOnce(throwError(() => error));
            primeSendableState();

            spectator.component.onSend();

            expect(httpErrorManager.handle).toHaveBeenCalledWith(error);
            expect(dialogRef.close).not.toHaveBeenCalled();
            expect(spectator.component.$isSending()).toBe(false);
        });

        it('toggles isSending around the network call', () => {
            const subject = new Subject<unknown>();
            (service.pushBundle as Mock).mockReturnValueOnce(subject.asObservable());
            primeSendableState();

            spectator.component.onSend();
            expect(spectator.component.$isSending()).toBe(true);
            subject.next(PUSH_RESULT);
            subject.complete();
            expect(spectator.component.$isSending()).toBe(false);
        });
    });

    it('names the icon-only buttons on the button itself, not only on its host', () => {
        const button = (testId: string) =>
            spectator.queryAll(byTestId(testId))[0]?.querySelector('button');

        expect(button('pq-setup-bundle-close-btn')).toHaveAttribute(
            'aria-label',
            'publishing-queue.close'
        );
        expect(button('pq-setup-bundle-asset-delete')).toHaveAttribute(
            'aria-label',
            'publishing-queue.delete-from-bundle'
        );
    });

    it('the header X closes the dialog', () => {
        clickButton(spectator, 'pq-setup-bundle-close-btn');
        expect(dialogRef.close).toHaveBeenCalled();
    });
});
