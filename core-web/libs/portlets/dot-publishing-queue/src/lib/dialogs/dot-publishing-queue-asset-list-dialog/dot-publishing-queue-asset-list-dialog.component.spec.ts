import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { Mock, MockInstance, Mocked, vi } from 'vitest';

import { signal } from '@angular/core';

import { ConfirmationService, MessageService } from 'primeng/api';
import { Button } from 'primeng/button';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { Toast } from 'primeng/toast';

import {
    DotContentChangeService,
    DotContentletEditUrlService,
    DotMessageService
} from '@dotcms/data-access';
import { BundleAssetView, ComponentStatus, DotCMSContentlet } from '@dotcms/dotcms-models';
import { DotEditContentOpenerService, DotEditContentOpenOptions } from '@dotcms/edit-content';
import { DotSidePanelRef } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingQueueAssetListDialogComponent } from './dot-publishing-queue-asset-list-dialog.component';

import { DotPublishingQueueStore } from '../../store/dot-publishing-queue.store';

/** Whether anything resolved `DotContentletEditUrlService` while the dialog was mounted. */
let editUrlServiceInjected: boolean;

// A type whose display name is not its variable: the opener looks the type up by its variable,
// and a lookup by name finds nothing and falls back to the legacy editor.

/** The options each `open` of the side panel was given, in order. */
const openedWith: DotEditContentOpenOptions[] = [];

const ASSETS: BundleAssetView[] = [
    {
        asset: 'a1',
        title: 'Asset 1',
        type: 'contentlet',
        inode: 'i1',
        content_type_name: 'Blog Post',
        content_type_variable: 'Blog'
    },
    { asset: 'a2', title: 'Asset 2', type: 'template' }
];

describe('DotPublishingQueueAssetListDialogComponent', () => {
    let spectator: Spectator<DotPublishingQueueAssetListDialogComponent>;
    let store: ReturnType<typeof storeStub>;
    let confirmationService: Mocked<ConfirmationService>;
    let dialogRef: Mocked<DynamicDialogRef>;

    const selectedAssets = signal<BundleAssetView[]>([]);
    const assetListStatus = signal<ComponentStatus>(ComponentStatus.LOADING);
    const selectedBundleId = signal<string | null>(null);

    function storeStub() {
        return {
            selectedAssets,
            assetListStatus,
            selectedBundleId,
            removeBundleAsset: vi.fn(),
            loadAssets: vi.fn()
        };
    }

    const createComponent = createComponentFactory({
        component: DotPublishingQueueAssetListDialogComponent,
        // The store comes from the portlet, above the dialog. Not `componentProviders`: that would
        // replace the dialog's own providers (ConfirmationService, MessageService) under test.
        providers: [
            mockProvider(DotPublishingQueueStore, storeStub()),
            // Stands in for a MessageService an ancestor would provide.
            MessageService,
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            // Records whether the dialog asked for it at all: it no longer resolves URLs (#38303).
            {
                provide: DotContentletEditUrlService,
                useFactory: () => {
                    editUrlServiceInjected = true;

                    return {
                        resolveEditUrl: vi.fn().mockReturnValue(of('/dotAdmin/#/edit/inode/i1'))
                    };
                }
            },
            mockProvider(DotEditContentOpenerService, {
                open: vi.fn((_request: unknown, options: DotEditContentOpenOptions) => {
                    openedWith.push(options);

                    return new DotSidePanelRef(() => undefined);
                })
            }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'publishing-queue.column.name': 'Name',
                    'publishing-queue.column.type': 'Type',
                    'publishing-queue.asset-list.empty': 'No items',
                    'publishing-queue.delete-from-bundle': 'Delete from bundle',
                    'publishing-queue.asset-list.remove-confirm.header':
                        'Remove asset from bundle?',
                    'publishing-queue.asset-list.remove-confirm.message':
                        'Are you sure you want to remove "{0}" from this bundle?',
                    'publishing-queue.detail.search-assets': 'Search assets',
                    'publishing-queue.detail.assets-no-matches': 'No assets match your search.',
                    'publishing-queue.remove': 'Remove',
                    'publishing-queue.cancel': 'Cancel',
                    'publishing-queue.close': 'Close'
                })
            }
        ]
    });

    beforeEach(() => {
        editUrlServiceInjected = false;
        selectedAssets.set([]);
        assetListStatus.set(ComponentStatus.LOADING);
        selectedBundleId.set(null);
        spectator = createComponent();
        store = spectator.inject(DotPublishingQueueStore, true) as unknown as ReturnType<
            typeof storeStub
        >;
        confirmationService = spectator.inject(
            ConfirmationService,
            true
        ) as Mocked<ConfirmationService>;
        dialogRef = spectator.inject(DynamicDialogRef) as Mocked<DynamicDialogRef>;
        vi.spyOn(confirmationService, 'confirm').mockImplementation((cfg) => {
            cfg.accept?.();
            return confirmationService;
        });
        vi.clearAllMocks();
    });

    it('reserves a fixed-height shell + always-mounted table header (no resize jank)', () => {
        // Shell + table render in every state so the dialog doesn't shrink/expand.
        expect(spectator.query(byTestId('pq-asset-list-shell'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-asset-list-table'))).toBeTruthy();
    });

    it('shows skeleton rows when status is loading', () => {
        const skeletons = spectator.queryAll(byTestId('pq-asset-list-skeleton'));
        expect(skeletons.length).toBe(8);
        expect(spectator.query(byTestId('pq-asset-list-row'))).toBeFalsy();
        expect(spectator.query(byTestId('pq-asset-list-empty'))).toBeFalsy();
    });

    it('shows empty state inside the table when loaded with no assets', () => {
        assetListStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        expect(spectator.query(byTestId('pq-asset-list-empty'))).toBeTruthy();
        expect(spectator.query(byTestId('pq-asset-list-row'))).toBeFalsy();
    });

    it('renders rows when assets are present', () => {
        selectedAssets.set(ASSETS);
        assetListStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        const rows = spectator.queryAll(byTestId('pq-asset-list-row'));
        expect(rows.length).toBe(2);
        expect(spectator.query(byTestId('pq-asset-list-skeleton'))).toBeFalsy();
    });

    it('renders Name + Type columns plus an action column for the trash button', () => {
        selectedAssets.set(ASSETS);
        assetListStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        const headers = spectator.queryAll(byTestId('pq-asset-list-header'));
        // 2 visible (Name, Type) + 1 empty (action column for the trash icon) = 3
        expect(headers.length).toBe(3);
    });

    /**
     * #38303 (R12) — a contentlet row opens the side panel over this dialog, in whichever editor its
     * type uses; closing the panel returns to the dialog on the same row. Every save, and the close,
     * reload the dialog's asset list (FR-017).
     */
    describe('row click → open editor', () => {
        let windowOpen: MockInstance;

        /** The opener's `open`, as the mock records it. */
        const opened = () => spectator.inject(DotEditContentOpenerService).open as Mock;

        /** The options the dialog handed the opener, on its only `open`. */
        const openOptions = (): DotEditContentOpenOptions => {
            expect(opened(), 'the row opens one panel').toHaveBeenCalledTimes(1);

            return openedWith[openedWith.length - 1];
        };

        /** Clicks the row at `index`, as the author does. */
        const clickRow = (index: number): void =>
            spectator.click(spectator.queryAll(byTestId('pq-asset-list-row'))[index]);

        beforeEach(() => {
            windowOpen = vi.spyOn(window, 'open').mockReturnValue(null);
            selectedAssets.set(ASSETS);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
        });

        afterEach(() => windowOpen.mockRestore());

        /**
         * FR-039: closing the panel puts the author back on the row it opened from. The close
         * reloads the list, which empties the table and renders new rows, so the focus lands on
         * the new row for the same asset once the reload has rendered.
         */
        it('returns focus to the row the panel opened from once the list has reloaded', () => {
            const before = spectator.queryAll<HTMLElement>(byTestId('pq-asset-list-row'))[0];
            clickRow(0);
            // The panel holds focus while it is open.
            (document.activeElement as HTMLElement | null)?.blur();

            openOptions().editorResolved?.('legacy');
            openOptions().closed?.();
            // The reload, as the store runs it: the list empties, then the assets come back.
            selectedAssets.set([]);
            assetListStatus.set(ComponentStatus.LOADING);
            spectator.detectChanges();
            selectedAssets.set(ASSETS.map((asset) => ({ ...asset })));
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            const row = spectator.queryAll<HTMLElement>(byTestId('pq-asset-list-row'))[0];
            expect(store.loadAssets).toHaveBeenCalled();
            expect(row === before, 'the reload rendered a new row').toBe(false);
            expect(document.activeElement === row, 'the reloaded row has focus').toBe(true);
        });

        it('lets the keyboard reach a contentlet row and open it with Enter', () => {
            const row = spectator.queryAll<HTMLElement>(byTestId('pq-asset-list-row'))[0];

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
                openOptions().injector.get(DotPublishingQueueAssetListDialogComponent, null) ===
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

        // #38303, T174: through the content change notification, at any depth, once each.
        it('reloads the asset list on every content change, at any depth', () => {
            clickRow(0);
            const changes = spectator.inject(DotContentChangeService);

            changes.notify({
                kind: 'saved',
                contentlet: { inode: 'i1-saved' } as DotCMSContentlet,
                depth: 0
            });
            changes.notify({
                kind: 'saved',
                contentlet: { inode: 'related' } as DotCMSContentlet,
                depth: 1
            });

            expect(openOptions().saved).toBeUndefined();
            expect(store.loadAssets).toHaveBeenCalledTimes(2);
        });

        // A lock is not an edit: the listing stays as it is (#38379).
        it('does not reload the asset list when content is locked or unlocked in a panel', () => {
            clickRow(0);

            spectator.inject(DotContentChangeService).notify({
                kind: 'locked',
                contentlet: { inode: 'i1' } as DotCMSContentlet,
                depth: 0
            });

            expect(store.loadAssets).not.toHaveBeenCalled();
        });

        // The safety net for workflow actions in the legacy editor, which report nothing.
        it('reloads the asset list when a legacy editor panel closes', () => {
            clickRow(0);
            openOptions().editorResolved?.('legacy');

            openOptions().closed?.();

            expect(store.loadAssets).toHaveBeenCalledTimes(1);
        });

        // The new editor reports every save and delete through the notification, which already
        // reloaded the list (stack review L7-7).
        it('reloads nothing when a new editor panel closes', () => {
            clickRow(0);
            openOptions().editorResolved?.('new');

            openOptions().closed?.();

            expect(store.loadAssets).not.toHaveBeenCalled();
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

        // The opener picks the editor per content type, so no URL is resolved ahead of a click.
        it('resolves no edit URLs', () => {
            expect(editUrlServiceInjected).toBe(false);
            expect('$assetEditUrls' in spectator.component).toBe(false);
        });

        it('marks contentlet rows as clickable via cursor-pointer', () => {
            const rows = spectator.queryAll(byTestId('pq-asset-list-row'));
            // Contentlet row (a1) gets cursor-pointer; template row (a2) does not.
            expect(rows[0].classList.contains('cursor-pointer')).toBe(true);
            expect(rows[1].classList.contains('cursor-pointer')).toBe(false);
        });
    });

    describe('close button', () => {
        it('renders a Close button in the footer', () => {
            selectedAssets.set(ASSETS);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-asset-list-close-btn'))).toBeTruthy();
        });

        it('closes the dialog when clicked', () => {
            spectator.component.closeDialog();
            expect(dialogRef.close).toHaveBeenCalled();
        });
    });

    describe('per-row remove asset', () => {
        beforeEach(() => {
            selectedAssets.set(ASSETS);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
        });

        it('renders a trash button per row', () => {
            const buttons = spectator.queryAll(byTestId('pq-asset-remove-btn'));
            expect(buttons.length).toBe(2);
        });

        it('renders the trash button with the neutral secondary severity, not danger', () => {
            const buttons = spectator
                .queryAll(Button)
                .filter(
                    (button) => button.el.nativeElement.dataset.testid === 'pq-asset-remove-btn'
                );

            expect(buttons.length).toBe(2);
            buttons.forEach((button) => expect(button.severity).toBe('secondary'));
        });

        it('labels the trash button like the Select Bundle dialog ("Delete from bundle")', () => {
            const [host] = spectator.queryAll(byTestId('pq-asset-remove-btn'));
            // The name goes on the button itself: a screen reader reads the <button>, not its host.
            expect(host.querySelector('button')).toHaveAttribute(
                'aria-label',
                'Delete from bundle'
            );
        });

        it('confirms before removing, then calls store.removeBundleAsset with the asset id', () => {
            spectator.component.onRemoveAsset(ASSETS[0]);
            expect(confirmationService.confirm).toHaveBeenCalled();
            expect(store.removeBundleAsset).toHaveBeenCalledWith('a1');
        });
    });

    describe('search (visible only when selectedAssets.length > 10)', () => {
        const manyAssets: BundleAssetView[] = Array.from({ length: 15 }, (_, i) => ({
            asset: `a${i}`,
            title: i % 2 === 0 ? `Homepage ${i}` : `Template ${i}`,
            type: i % 2 === 0 ? 'contentlet' : 'template'
        }));

        it('hides the search input when there are 10 or fewer assets', () => {
            selectedAssets.set(ASSETS);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-asset-list-search'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-asset-list-search-bar'))).toBeFalsy();
        });

        it('renders the search input when there are more than 10 assets', () => {
            selectedAssets.set(manyAssets);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-asset-list-search-bar'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-asset-list-search'))).toBeTruthy();
        });

        it('filters rows by title or type when search is set', () => {
            vi.useFakeTimers();
            try {
                selectedAssets.set(manyAssets);
                assetListStatus.set(ComponentStatus.LOADED);
                spectator.detectChanges();
                expect(spectator.queryAll(byTestId('pq-asset-list-row')).length).toBe(15);

                spectator.component.onSearch('template');
                vi.advanceTimersByTime(300);
                spectator.detectChanges();

                // Half the assets have type 'template' (every odd index) — 7 of 15
                const rows = spectator.queryAll(byTestId('pq-asset-list-row'));
                expect(rows.length).toBe(7);
            } finally {
                vi.useRealTimers();
            }
        });

        it('shows the "no matches" message when search returns zero but bundle has assets', () => {
            selectedAssets.set(manyAssets);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            spectator.component.$assetSearch.set('something-that-doesnt-exist');
            spectator.detectChanges();

            expect(spectator.query(byTestId('pq-asset-list-no-matches'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-asset-list-empty'))).toBeFalsy();
        });

        it('resets search when the dialog is reused for a different bundle', () => {
            selectedBundleId.set('A');
            selectedAssets.set(manyAssets);
            assetListStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            spectator.component.$assetSearch.set('homepage');
            spectator.detectChanges();
            expect(spectator.component.$assetSearch()).toBe('homepage');

            selectedBundleId.set('B');
            spectator.detectChanges();
            expect(spectator.component.$assetSearch()).toBe('');
        });
    });
});

describe('DotPublishingQueueAssetListDialogComponent — read-only (allowRemove=false)', () => {
    let spectator: Spectator<DotPublishingQueueAssetListDialogComponent>;

    const selectedAssets = signal<BundleAssetView[]>(ASSETS);
    const assetListStatus = signal<ComponentStatus>(ComponentStatus.LOADED);
    const selectedBundleId = signal<string | null>('B-1');

    const createComponent = createComponentFactory({
        component: DotPublishingQueueAssetListDialogComponent,
        // The store comes from the portlet, above the dialog; the dialog keeps its own providers.
        providers: [
            mockProvider(DotPublishingQueueStore, {
                selectedAssets,
                assetListStatus,
                selectedBundleId,
                removeBundleAsset: vi.fn()
            }),
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            mockProvider(DotContentletEditUrlService, {
                resolveEditUrl: vi.fn().mockReturnValue(of('/dotAdmin/#/edit/inode/i1'))
            }),
            mockProvider(DotEditContentOpenerService, {
                open: vi.fn((_request: unknown, options: DotEditContentOpenOptions) => {
                    openedWith.push(options);

                    return new DotSidePanelRef(() => undefined);
                })
            }),
            { provide: DynamicDialogConfig, useValue: { data: { allowRemove: false } } },
            { provide: DotMessageService, useValue: new MockDotMessageService({}) }
        ]
    });

    beforeEach(() => {
        selectedAssets.set(ASSETS);
        assetListStatus.set(ComponentStatus.LOADED);
        selectedBundleId.set('B-1');
        spectator = createComponent();
    });

    it('reads allowRemove=false from DynamicDialogConfig.data', () => {
        expect(spectator.component.allowRemove).toBe(false);
    });

    it('renders only Name + Type columns (no trash action column)', () => {
        const headers = spectator.queryAll(byTestId('pq-asset-list-header'));
        expect(headers.length).toBe(2);
    });

    it('does NOT render any trash buttons in rows', () => {
        expect(spectator.query(byTestId('pq-asset-remove-btn'))).toBeFalsy();
        expect(spectator.queryAll(byTestId('pq-asset-list-row')).length).toBe(2);
    });
});
