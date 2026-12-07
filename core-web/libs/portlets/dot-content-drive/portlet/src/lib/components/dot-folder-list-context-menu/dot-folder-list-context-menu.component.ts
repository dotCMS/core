import { lastValueFrom } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import {
    afterNextRender,
    ChangeDetectionStrategy,
    Component,
    effect,
    inject,
    Injector,
    signal,
    untracked,
    viewChild
} from '@angular/core';

import { MenuItem, MessageService } from 'primeng/api';
import { ContextMenu, ContextMenuModule } from 'primeng/contextmenu';
import { DialogService } from 'primeng/dynamicdialog';

import { take } from 'rxjs/operators';

import {
    DotAlertConfirmService,
    DotContentletService,
    DotFolderService,
    DotHttpErrorManagerService,
    DotMessageService,
    DotRenderMode,
    DotWizardService,
    DotWorkflowActionsFireService,
    DotWorkflowEventHandlerService,
    DotWorkflowsActionsService
} from '@dotcms/data-access';
import { DotPushPublishDialogService } from '@dotcms/dotcms-js';
import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentlet,
    DotCMSWorkflowAction,
    DotContentDriveActionableFolder,
    DotContentletCanLock,
    DotProcessedWorkflowPayload,
    DotWorkflowPayload,
    PERMISSIONS_TYPE
} from '@dotcms/dotcms-models';
import { toSourceEditorRequest } from '@dotcms/edit-content';
import { DotJspIframeDialogComponent, DotJspIframeDialogData } from '@dotcms/ui';

import {
    DIALOG_TYPE,
    ERROR_MESSAGE_LIFE,
    MOVE_TO_FOLDER_WORKFLOW_ACTION_ID,
    ROOT_PATH
} from '../../shared/constants';
import { DotContentDriveContextMenu } from '../../shared/models';
import { DotContentDriveNavigationService } from '../../shared/services';
import { DotContentDriveStore } from '../../store/dot-content-drive.store';
import { toFolderAssetPaths } from '../../utils/action-center';
import { isFolder } from '../../utils/functions';

/**
 * Caption treatment for a context-menu group label.
 *
 * `p-menu-submenu-label` is PrimeNG's own class for exactly this, so the caption picks up the
 * theme's `menu.submenu.label.*` tokens rather than a hand-tuned approximation of them. It lives on
 * `p-menu` rather than `p-contextMenu`, which has no group-label class at all — the toolbar's
 * `p-menu` is what loads the rule on this page.
 *
 * The three utilities that follow it each cancel one thing the surrounding context-menu styles would
 * otherwise impose:
 * - `p-0!` drops the label's own padding, so the caption lines up on `.p-contextmenu-item-link`'s
 *   padding and sits flush with the items it names instead of being inset twice.
 * - `pointer-events-none` stops it taking a click, which would close the menu, or a hover highlight,
 *   which would make it look clickable. `disabled` alone does not do this: the theme overrides
 *   `.p-disabled` to `opacity: 1` and never sets `pointer-events`.
 * - `text-inherit` on the content wrapper lets the label's colour through; `.p-contextmenu-item-content`
 *   sets `color` on a descendant and would otherwise win.
 */
/** Names the group of built-in entries, on both a folder and a contentlet. */
const ACTIONS_LABEL_KEY = 'content-drive.context-menu.actions';

const GROUP_LABEL_STYLE_CLASS =
    'p-menu-submenu-label p-0! pointer-events-none [&_.p-contextmenu-item-content]:text-inherit';

/**
 * Content rows carry their permissions as the server's numeric bits, unlike folders, which carry
 * names. Only the bits the content menu reads are listed.
 */
const CONTENT_PERMISSION = {
    WRITE: 2,
    PUBLISH: 4
} as const;

/**
 * Whether a content row allows `bit`. A row without `permissions` reads as allowed: the search did
 * not send them, and refusing would hide entries users had before (#37903, FR-011).
 *
 * @param contentlet the content row
 * @param bit the permission bit to check
 */
const contentAllows = (contentlet: DotCMSContentlet, bit: number): boolean => {
    const permissions = contentlet['permissions'] as unknown as number[] | undefined;

    return !permissions || permissions.includes(bit);
};

/**
 * The row context menu.
 *
 * **None of these actions announce success.** The listing shows the result, so a notification
 * would repeat what the author is already looking at; failures still speak, because nothing else
 * reports those. Stated here once rather than at each call site, since four copies of one policy
 * drift the first time the policy changes.
 */
@Component({
    selector: 'dot-folder-list-context-menu',
    templateUrl: './dot-folder-list-context-menu.component.html',
    imports: [ContextMenuModule],
    providers: [DotContentletService, DialogService],
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'relative' }
})
export class DotFolderListViewContextMenuComponent {
    contextMenu = viewChild<ContextMenu>('contextMenu');

    readonly #injector = inject(Injector);

    #dotMessageService = inject(DotMessageService);
    #workflowsActionsService = inject(DotWorkflowsActionsService);
    #workflowActionsFireService = inject(DotWorkflowActionsFireService);
    #dotWorkflowEventHandlerService = inject(DotWorkflowEventHandlerService);
    #store = inject(DotContentDriveStore);
    #navigationService = inject(DotContentDriveNavigationService);
    #messageService = inject(MessageService);
    #dotWizardService = inject(DotWizardService);
    #dotContentletService = inject(DotContentletService);
    #dialogService = inject(DialogService);
    #dotPushPublishDialogService = inject(DotPushPublishDialogService);
    #dotAlertConfirmService = inject(DotAlertConfirmService);
    #dotFolderService = inject(DotFolderService);
    #httpErrorManagerService = inject(DotHttpErrorManagerService);

    /** The menu items for the context menu. */
    $items = signal<MenuItem[]>([]);

    /** The memoized menu items for the context menu.
     * Helps to avoid fetching the menu items multiple times.
     * */
    $memoizedMenuItems = signal<Record<string, MenuItem[]>>({});

    /**
     * The latest right-click. Each one replaces it, so the answer to an earlier one, arriving late,
     * is dropped instead of replacing the newer menu. The listing's own reset (scroll, drag) clears
     * it; the menu's `onHide` does not, since it can fire while the next right-click is already
     * being answered.
     */
    #currentTrigger: Event | null = null;

    /** The context menu data for the store. */
    $contextMenuData = this.#store.contextMenu;

    /**
     * Effect that handles right-click context menu events.
     * When context menu data is available and the menu is not currently visible,
     * it triggers fetching and displaying the menu items.
     */
    readonly rightClickEffect = effect(() => {
        const contextMenuData = this.$contextMenuData();

        // Untracked: building the menu reads the selection and the memo, and a change to either
        // would otherwise rebuild it under the same right-click. Only a new right-click may.
        if (contextMenuData) {
            untracked(() => this.getMenuItems(contextMenuData));
        }
    });

    /**
     * Effect that clears the memoized menu items when loading state is detected.
     * This ensures the context menu items are regenerated when new content is being loaded.
     * The memoized items are cleared to force a refresh of the menu options.
     */
    readonly statusEffect = effect(() => {
        // Read for their dependencies alone, and neither is consulted: the effect re-runs on
        // either, and every run clears. Read up front on principle — a guard placed before a read
        // drops that signal as a dependency — even though nothing guards here any more.
        this.#store.status();
        this.#store.items();

        // `items` is the load-agnostic trigger, and it is the one that matters. The memo used to be
        // dropped only on LOADING, which held while every reload blanked the listing. A reload that
        // settles an action is now quiet and never sets LOADING, so the cache outlived the data and
        // the menu went on offering the workflow actions for the step the item was on *before* the
        // action ran.
        //
        // Keying the memo by inode does not save it: publishing does not change the working inode,
        // so the same key comes back pointing at a stale menu. Dropping the memo when the rows
        // themselves arrive is the honest trigger, since that is exactly when what the menu was
        // built from stopped being true.
        // Cleared unconditionally, which is what the reasoning above actually describes. Both
        // signals are still read, because the effect has to re-run on either — but the old
        // `status === LOADING || items` could not gate anything: `items` is an array signal and an
        // empty array is truthy, so the second half always held and the status check only looked
        // like it still decided something.
        this.$memoizedMenuItems.set({});
    });

    /**
     * Drops the memo when the push publish environments lookup settles.
     *
     * The Push Publish item's label and `disabled` are computed when the menu is *built*, and menus
     * are memoized per folder. The lookup is one-shot at portlet init, so if it lands after a menu
     * was cached that folder would keep saying "(no environment)" while the Action Center, which
     * reads the signal reactively, already shows it enabled.
     *
     * The signal is read before anything else so it stays a dependency of this effect.
     */
    readonly pushPublishEnvironmentsEffect = effect(() => {
        this.#store.hasPushPublishEnvironments();

        this.$memoizedMenuItems.set({});
    });

    /**
     * Drops the memo when the add-children answer for the browsed folder changes.
     *
     * Duplicate is offered only where its copy may land, and that answer is decided when the menu is
     * built. The site lookup is asynchronous and reads as allowed until it settles, so a menu cached
     * before it would go on offering a duplicate the server then refuses.
     *
     * The signal is read before anything else so it stays a dependency of this effect.
     */
    readonly canAddChildrenEffect = effect(() => {
        this.#store.$canDuplicateHere();

        this.$memoizedMenuItems.set({});
    });

    readonly closeOnContextMenuReset = effect(() => {
        const data = this.#store.contextMenu();

        if (!data?.contentlet) {
            // The listing dismissed the menu (scroll, drag): an answer still pending for it must
            // not reopen it.
            this.#currentTrigger = null;

            if (this.contextMenu()?.visible()) {
                this.contextMenu()?.hide();
            }
        }
    });

    /**
     * Hides the context menu by clearing the triggered event.
     */
    hideContextMenu() {
        this.#store.patchContextMenu({ triggeredEvent: null });
    }

    /**
     * Opens the menu once the items just set are rendered, then places it again once its items are
     * on screen. The menu measures its own height to decide whether it fits below the click or must
     * open upward, but it takes that measure as its panel is created, before the items inside it are
     * drawn. Near the bottom of the page it then sees an almost empty panel, opens downward and grows
     * past the page, overflowing the document. Placing it again after it rendered measures the full
     * list, so it flips upward when it does not fit.
     *
     * @param triggeredEvent The event the menu opens at.
     */
    #showWhenRendered(triggeredEvent: Event): void {
        afterNextRender(
            () => {
                // A newer click, or the listing's reset, while waiting: this menu is stale
                if (this.#currentTrigger !== triggeredEvent) {
                    return;
                }

                this.contextMenu()?.show(triggeredEvent);
                afterNextRender(() => this.contextMenu()?.position(), {
                    injector: this.#injector
                });
            },
            { injector: this.#injector }
        );
    }

    /**
     * Retrieves and displays the context menu items for a given contentlet.
     * It checks if the menu has already been memoized and displays it if available.
     * Otherwise, it fetches the workflow actions and builds the menu.
     */
    async getMenuItems({ triggeredEvent, contentlet }: DotContentDriveContextMenu) {
        if (!triggeredEvent || !contentlet) {
            return;
        }

        this.#currentTrigger = triggeredEvent;

        this.$items.set([]);
        const memoizedMenuItems = this.$memoizedMenuItems();

        // The side panel edits one item, so when the clicked row is one of several selected, the
        // entries that open one in it read as if all of them would open (#38379). A row outside
        // the selection keeps them: its menu acts on it alone. That menu is built fresh each time
        // and never memoized, so neither menu is ever served for the other.
        const opensOneItem = this.#opensOneItem(contentlet);
        const key = isFolder(contentlet) ? contentlet.identifier : contentlet.inode;

        if (opensOneItem && memoizedMenuItems[key]) {
            this.$items.set(memoizedMenuItems[key]);
            this.#showWhenRendered(triggeredEvent);
            return;
        }

        if (isFolder(contentlet)) {
            const folderMenuItems = [];

            // Optional chaining is deliberate: a folder can reach here without `permissions` if it
            // came from a source that did not resolve them (an older backend, or a search that did
            // not opt into `includePermissions`). Gating must degrade to "no actions", never throw.
            if (contentlet.permissions?.includes(PERMISSIONS_TYPE.EDIT)) {
                folderMenuItems.push({
                    label: this.#dotMessageService.get('content-drive.context-menu.edit-folder'),
                    command: () => {
                        this.#store.setDialog({
                            type: DIALOG_TYPE.FOLDER,
                            header: this.#dotMessageService.get(
                                'content-drive.dialog.folder.header.edit'
                            ),
                            payload: contentlet
                        });
                    }
                });
            }

            // Duplicating needs READ on the folder and add-children where its duplicate lands: the
            // folder being browsed, or, in all site content, the folder's own parent, which the
            // server checks (#37062). Right after Folder Settings: it makes something new from the
            // folder rather than configuring or publishing it.
            if (
                contentlet.permissions?.includes(PERMISSIONS_TYPE.READ) &&
                this.#store.$canDuplicateHere()
            ) {
                folderMenuItems.push({
                    label: this.#dotMessageService.get('content-drive.action-center.duplicate'),
                    command: () => this.#duplicateFolder(contentlet)
                });
            }

            const canEditPermissions = contentlet.permissions?.includes(
                PERMISSIONS_TYPE.EDIT_PERMISSIONS
            );

            if (canEditPermissions) {
                folderMenuItems.push({
                    label: this.#dotMessageService.get('Edit-Permissions'),
                    // Through the store, like the other folder dialogs, so the URL can name it
                    // while it is open; the shell opens the permissions JSP (#37759, FR-030).
                    command: () =>
                        this.#store.setDialog({
                            type: DIALOG_TYPE.FOLDER_PERMISSIONS,
                            header: this.#dotMessageService.get('Edit-Permissions'),
                            payload: { identifier: contentlet.identifier }
                        })
                });
            }

            // Both push actions resolve the folder server-side and enforce PUBLISH there
            // (`PublisherAPIImpl`), reporting a denial as a per-asset error rather than throwing.
            // Gating here keeps the menu honest rather than offering an action that will be refused.
            if (contentlet.permissions?.includes(PERMISSIONS_TYPE.PUBLISH)) {
                folderMenuItems.push(this.#buildPushPublishItem(contentlet.identifier));

                folderMenuItems.push({
                    label: this.#dotMessageService.get('contenttypes.content.add_to_bundle'),
                    command: () => this.#store.setShowAddToBundle(true)
                });
            }

            // Gated on EDIT_PERMISSIONS like the Permissions item, matching the legacy folder editor
            // where both tabs sat behind the same check, but ordered after the push group rather than
            // beside Permissions: it is read-only audit data, so it reads last.
            if (canEditPermissions) {
                folderMenuItems.push({
                    label: this.#dotMessageService.get('content-drive.context-menu.push-history'),
                    command: () => this.#openPushHistoryDialog(contentlet.identifier)
                });
            }

            // Last, and gated on **both** permissions, because `FolderAPIImpl.delete` enforces both:
            // EDIT at `:438` and EDIT_PERMISSIONS at `:456`. Gating on EDIT alone offered Delete to
            // a contributor who would confirm the destructive dialog and only then be refused.
            // Ordered after everything else because it is the one entry here that destroys something.
            if (contentlet.permissions?.includes(PERMISSIONS_TYPE.EDIT) && canEditPermissions) {
                // Separated rather than merely last, matching how the destructive workflow actions
                // are split off on a contentlet: the separator is what stops Delete being clicked by
                // momentum after the item above it. Never a leading separator — Delete's gate is
                // strictly narrower than Edit Folder's, so Edit Folder is always already in the list.
                folderMenuItems.push(
                    { separator: true },
                    {
                        label: this.#dotMessageService.get(
                            'content-drive.context-menu.delete-folder'
                        ),
                        command: () => this.#confirmDeleteFolder(contentlet)
                    }
                );
            }

            if (!folderMenuItems.length) {
                // `$items` was cleared above, so a menu still open from a previous right-click would
                // otherwise sit there empty rather than closing.
                this.contextMenu()?.hide();

                return;
            }

            // Named after the fact rather than pushed first: every entry above is conditional, so
            // this is the only point where the group is known to have something in it. A caption
            // over an empty group would be worse than no caption.
            folderMenuItems.unshift(this.#buildGroupLabel(ACTIONS_LABEL_KEY));

            this.$items.set(folderMenuItems);
            this.$memoizedMenuItems.set({
                ...this.$memoizedMenuItems(),
                [key]: folderMenuItems
            });
            this.#showWhenRendered(triggeredEvent);
            return;
        }

        const canLockData = await lastValueFrom(
            this.#dotContentletService.canLock(contentlet.inode)
        );

        const workflowActions = await lastValueFrom(
            this.#workflowsActionsService.getByInode(contentlet.inode, DotRenderMode.LISTING)
        );

        // Another right-click, or the listing's reset, while the requests were pending: this late
        // answer would replace the newer menu, or reopen a dismissed one.
        if (this.#currentTrigger !== triggeredEvent) {
            return;
        }

        // Read again once both requests answer: a row selected meanwhile counts, or an answer that
        // arrives after it would bring the single-item editor entries back.
        const opensOneItemNow = this.#opensOneItem(contentlet);

        const isPage = contentlet.baseType === DotCMSBaseTypesContentTypes.HTMLPAGE;
        // Without WRITE the entries still open the item, read as View, as in Content Search
        // (#37903, FR-010).
        const verb = contentAllows(contentlet, CONTENT_PERMISSION.WRITE) ? 'edit' : 'view';

        // The built-in entries are a group like any other, so they get named too. The label is
        // added once the group is known to hold something: with several items selected the
        // entries that open one item in an editor are left out (#38379).
        const builtIn: MenuItem[] = [];

        if (opensOneItemNow) {
            builtIn.push({
                label: this.#dotMessageService.get(
                    `content-drive.context-menu.${verb}-${isPage ? 'page' : 'content'}`
                ),
                command: () => {
                    this.#navigationService.editContent(contentlet);
                }
            });

            // A page also opens its fields, in the same side-panel form Edit Content uses elsewhere.
            if (isPage) {
                builtIn.push({
                    label: this.#dotMessageService.get(
                        `content-drive.context-menu.${verb}-properties`
                    ),
                    command: () => {
                        this.#navigationService.editPageProperties(contentlet);
                    }
                });
            }

            // The file's source in a code editor, for developers. Same rule as the page editor's
            // VTL menu, from `toSourceEditorRequest`: a file type it handles, and a lock the user
            // can take.
            const sourceEditorRequest = toSourceEditorRequest(contentlet, canLockData);

            if (sourceEditorRequest) {
                builtIn.push({
                    label: this.#dotMessageService.get('content-drive.context-menu.edit-code'),
                    command: () => this.#store.openSourceEditor(sourceEditorRequest)
                });
            }
        }

        if (canLockData.canLock) {
            builtIn.push({
                label: canLockData.locked
                    ? this.#dotMessageService.get('content-drive.context-menu.unlock')
                    : this.#dotMessageService.get('content-drive.context-menu.lock'),
                command: () => {
                    this.#resolveLockAction(contentlet, canLockData);
                }
            });
        }

        // The push group, ordered the same way as on a folder: Push Publish then Add to Bundle.
        // Push Publish is what the old content search offered outside its workflow dropdown, so it
        // belongs here rather than among the workflow actions, which are scheme-driven.
        // Gated on PUBLISH like the folder branch, so a read-only row offers neither (FR-011).
        if (contentAllows(contentlet, CONTENT_PERMISSION.PUBLISH)) {
            builtIn.push(this.#buildPushPublishItem(contentlet.identifier));

            builtIn.push({
                label: this.#dotMessageService.get('contenttypes.content.add_to_bundle'),
                command: () => {
                    this.#store.setShowAddToBundle(true);
                }
            });
        }

        // Workflow actions get a labelled section rather than a flyout. "Workflows" is a real
        // dotCMS concept, so it reads as a name rather than an invented category — which matters
        // because the actions themselves carry no groupable intent: the API exposes no actionlet
        // class names, no category and no tag, `order` is a within-scheme sort index and `icon` is
        // admin-authored free text. Any finer grouping would be guesswork that breaks on custom
        // schemes.
        //
        // The destructive ones are split off below.
        const selectableActions = workflowActions.filter(
            (action) => action.name !== 'Move' || action.id !== MOVE_TO_FOLDER_WORKFLOW_ACTION_ID
        );

        // Split on the action's actual sub-actionlets, not on its name, so a scheme's "Retire this
        // blog" or "Purge" still lands in the destructive group. Name- and locale-independent,
        // which a label match or a hardcoded id would not be.
        const isDestructive = (action: DotCMSWorkflowAction) =>
            action.hasArchiveActionlet || action.hasDeleteActionlet || action.hasDestroyActionlet;

        const destructiveActions = selectableActions.filter(isDestructive);
        const otherActions = selectableActions.filter((action) => !isDestructive(action));

        const toMenuItem = (action: DotCMSWorkflowAction): MenuItem => ({
            label: this.#dotMessageService.get(action.name),
            command: () => this.#executeWorkflowActions(action, contentlet)
        });

        const actionsMenu: MenuItem[] = builtIn.length
            ? [this.#buildGroupLabel(ACTIONS_LABEL_KEY), ...builtIn]
            : [];

        // The separator earns its place here as a boundary rather than a guard: the caption alone
        // read as if it belonged to the item above it. With several items selected the built-in
        // group can be empty, and a menu never opens on a separator.
        if (otherActions.length) {
            actionsMenu.push(
                ...(actionsMenu.length ? [{ separator: true }] : []),
                this.#buildGroupLabel('content-drive.context-menu.workflows'),
                ...otherActions.map(toMenuItem)
            );
        }

        // Separated rather than merely last: these are the entries that destroy something, and the
        // separator is what stops one being clicked by momentum after the action above it.
        if (destructiveActions.length) {
            actionsMenu.push(
                ...(actionsMenu.length ? [{ separator: true }] : []),
                ...destructiveActions.map(toMenuItem)
            );
        }

        if (!actionsMenu.length) {
            // Same as the folder branch: close rather than leave an emptied menu on screen.
            this.contextMenu()?.hide();

            return;
        }

        this.$items.set(actionsMenu);

        if (opensOneItemNow) {
            this.$memoizedMenuItems.set({
                ...this.$memoizedMenuItems(),
                [key]: this.$items()
            });
        }

        this.#showWhenRendered(triggeredEvent);
    }

    /**
     * Whether the row's menu may offer the entries that open one item in the side panel: not when
     * the row is one of several selected, since the panel edits one item and the entry would read
     * as if all of them would open (#38379). A row outside the selection keeps them: its menu acts
     * on it alone.
     *
     * @param contentlet The row the menu is for.
     * @returns `true` when the single-item editor entries belong in its menu.
     */
    #opensOneItem(contentlet: { identifier: string; inode?: string }): boolean {
        const selected = this.#store.selectedItems();

        return (
            selected.length <= 1 ||
            !selected.some(
                (item) =>
                    item.identifier === contentlet.identifier && item.inode === contentlet.inode
            )
        );
    }

    #executeWorkflowActions(workflowAction: DotCMSWorkflowAction, contentlet: DotCMSContentlet) {
        if (workflowAction.actionInputs?.length > 0) {
            this.#openWizard(workflowAction, contentlet);
        } else {
            this.#fireWorkflowAction({
                contentletInode: contentlet.inode,
                actionId: workflowAction.id,
                actionName: workflowAction.name,
                itemTitle: contentlet.title
            });
        }
    }

    #openWizard(workflowAction: DotCMSWorkflowAction, contentlet: DotCMSContentlet) {
        this.#dotWizardService
            .open<DotWorkflowPayload>(
                this.#dotWorkflowEventHandlerService.setWizardInput(
                    workflowAction,
                    this.#dotMessageService.get('Workflow-Action')
                )
            )
            .pipe(take(1))
            .subscribe((data: DotWorkflowPayload) => {
                const payload = this.#dotWorkflowEventHandlerService.processWorkflowPayload(
                    data,
                    workflowAction.actionInputs
                );

                this.#fireWorkflowAction({
                    contentletInode: contentlet.inode,
                    actionId: workflowAction.id,
                    actionName: workflowAction.name,
                    itemTitle: contentlet.title,
                    payload
                });
            });
    }

    #fireWorkflowAction({
        contentletInode,
        actionId,
        actionName,
        itemTitle,
        payload
    }: {
        contentletInode: string;
        actionId: string;
        /** Already-resolved action label, so the outcome can name what ran. */
        actionName: string;
        /** What it ran on. Both halves are needed: "Workflow Executed" told the author neither. */
        itemTitle: string;
        payload?: DotProcessedWorkflowPayload;
    }) {
        // Reports on the toolbar indicator rather than blanking the listing: the author needs to
        // keep seeing the row they acted on, and the listing's own loading state means "fetching
        // the listing" and nothing else (FR-007, FR-009).
        const runId = this.#store.startExternalRun({
            operation: actionId,
            total: 1,
            targets: [contentletInode]
        });
        this.#workflowActionsFireService
            .fireTo({ actionId, inode: contentletInode, data: payload })
            .subscribe({
                next: () => {
                    this.#store.endExternalRun(runId);
                    // Quiet: this row was marked busy, so the skeleton would be a second load right
                    // after the first and would read as a jump.
                    this.#store.reloadContentDrive({ quiet: true });

                    // Silent on success: see the note on this class.
                },
                error: (error) => {
                    this.#messageService.add({
                        severity: 'error',
                        summary: this.#dotMessageService.get('content-drive.toast.workflow-error'),
                        detail: this.#dotMessageService.get(
                            'content-drive.toast.workflow-error-detail',
                            actionName,
                            itemTitle
                        ),
                        life: ERROR_MESSAGE_LIFE
                    });
                    this.#store.endExternalRun(runId);
                    console.error('Error firing workflow action', error);
                }
            });
    }

    #resolveLockAction(contentlet: DotCMSContentlet, canLockData: DotContentletCanLock) {
        // Registered like every other operation, so the same Lock reads the same way whether it was
        // fired from here or from the Workflow Center (FR-007). It used to report nothing at all
        // until its toast, which was the last place this inconsistency survived.
        //
        // The request stays this component's own: the Workflow Center locks through the default
        // workflow action, this locks through the contentlet service. Only the *reporting* is shared.
        const runId = this.#store.startExternalRun({
            operation: canLockData.locked ? 'UNLOCK' : 'LOCK',
            total: 1,
            targets: [contentlet.inode]
        });

        if (canLockData.locked) {
            this.#dotContentletService
                .unlockContent(contentlet.inode)
                .pipe(take(1))
                .subscribe({
                    next: () => {
                        this.#store.endExternalRun(runId);
                        // Silent on success: see the note on this class.

                        // Quiet: the row was marked busy, so a skeleton here is a second load
                        // straight after the first and reads as the table blinking.
                        this.#store.reloadContentDrive({ quiet: true });
                    },
                    error: (error) => {
                        this.#store.endExternalRun(runId);
                        console.error('Error unlocking content', error);
                        this.#messageService.add({
                            severity: 'error',
                            summary: this.#dotMessageService.get(
                                'content-drive.toast.unlock-error'
                            ),
                            detail: this.#dotMessageService.get(
                                'content-drive.toast.unlock-error-detail',
                                contentlet.title
                            ),
                            life: ERROR_MESSAGE_LIFE
                        });
                        console.error('Error unlocking content', error);
                    }
                });
        } else {
            this.#dotContentletService
                .lockContent(contentlet.inode)
                .pipe(take(1))
                .subscribe({
                    next: () => {
                        this.#store.endExternalRun(runId);
                        // Silent on success: see the note on this class.
                        // Quiet: the row was marked busy, so a skeleton here is a second load
                        // straight after the first and reads as the table blinking.
                        this.#store.reloadContentDrive({ quiet: true });
                    },
                    error: (error) => {
                        this.#store.endExternalRun(runId);
                        console.error('Error locking content', error);
                        this.#messageService.add({
                            severity: 'error',
                            summary: this.#dotMessageService.get('content-drive.toast.lock-error'),
                            detail: this.#dotMessageService.get(
                                'content-drive.toast.lock-error-detail',
                                contentlet.title
                            ),
                            life: ERROR_MESSAGE_LIFE
                        });
                    }
                });
        }
    }

    #openPushHistoryDialog(identifier: string): void {
        this.#dialogService.open(DotJspIframeDialogComponent, {
            header: this.#dotMessageService.get('content-drive.context-menu.push-history'),
            width: 'min(92vw, 75rem)',
            contentStyle: { overflow: 'hidden' },
            data: {
                url: this.#buildPushHistoryUrl(identifier),
                titleKey: 'publisher_push_history',
                emptyKey: 'dot.push-history.iframe.dialog.no-asset',
                testIdPrefix: 'push-history'
            } satisfies DotJspIframeDialogData,
            modal: true,
            appendTo: 'body',
            closable: true,
            closeOnEscape: true,
            draggable: false,
            resizable: false,
            position: 'center'
        });
    }

    /**
     * The Push Publish item, shared by the folder and contentlet branches.
     *
     * Offered but **disabled** when no environment is reachable, rather than hidden: nothing is
     * missing from dotCMS, something is missing from the configuration, and the fix is an
     * administrator's. An unresolved lookup reads as disabled too, so the item never enables and
     * then retracts.
     *
     * The reason sits in the **label**, not a tooltip. A disabled context menu item computes
     * `pointer-events: none` (measured in the browser), so no hover ever reaches it and no tooltip
     * can fire, whichever of PrimeNG's tooltip inputs it carries — and ContextMenu binds `pTooltip`
     * from `tooltipOptions` alone, so a plain `tooltip` is ignored on top of that. A suffixed label
     * needs neither hover nor click.
     */
    /**
     * Builds a non-interactive caption that names the group of items following it.
     *
     * `p-contextMenu` has no submenu-header template — only `p-menu` does — so the caption is a
     * regular item made inert two ways: `disabled` keeps it out of keyboard navigation
     * (PrimeNG's `isValidItem` skips disabled items), and `pointer-events-none` stops it taking a
     * click, which would otherwise close the menu, or a hover highlight, which would make it look
     * clickable.
     */
    #buildGroupLabel(messageKey: string): MenuItem {
        return {
            label: this.#dotMessageService.get(messageKey),
            disabled: true,
            styleClass: GROUP_LABEL_STYLE_CLASS
        };
    }

    #buildPushPublishItem(identifier: string): MenuItem {
        const hasEnvironments = this.#store.hasPushPublishEnvironments();
        const label = this.#dotMessageService.get('contenttypes.content.push_publish');

        return {
            label: hasEnvironments
                ? label
                : this.#dotMessageService.get(
                      'content-drive.context-menu.push-publish.no-environment',
                      label
                  ),
            disabled: !hasEnvironments,
            command: () => this.#openPushPublishDialog(identifier)
        };
    }

    /**
     * Spawns the app-wide push publish dialog for a single asset.
     *
     * The guard is not redundant with `disabled`: PrimeNG suppresses the click, but the command is
     * still reachable programmatically, and a push with nowhere to go fails at the servlet with a
     * message the user cannot act on.
     */
    #openPushPublishDialog(identifier: string): void {
        if (!this.#store.hasPushPublishEnvironments()) {
            return;
        }

        // Opened and left alone. The dialog signals success by closing and says nothing, which is
        // how Push Publish behaves from every other surface in the app — the nine other callers
        // pass no callback either. Content Drive matching them is the point: a confirmation only
        // here would make the same action read differently depending on where it was fired.
        this.#dotPushPublishDialogService.open({
            assetIdentifier: identifier,
            title: this.#dotMessageService.get('contenttypes.content.push_publish')
        });
    }

    /**
     * Duplicates one folder in place, as a batch of one through the same run as the Action Center.
     *
     * No confirmation: nothing is overwritten or removed, and the duplicate lands beside the
     * original. The outcome is reported by the shell when the pushed completion arrives, the same
     * toast the bulk action gets.
     *
     * @param folder the right-clicked folder
     */
    #duplicateFolder(folder: DotContentDriveActionableFolder): void {
        const hostname = this.#store.currentSite()?.hostname;

        if (!hostname) {
            // Without a site the path would come out as `///path/`, and the started toast would
            // report a run that could not happen. Refused the way the single-folder delete is.
            this.#messageService.add({
                severity: 'error',
                summary: this.#dotMessageService.get('content-drive.action-center.duplicate'),
                detail: this.#dotMessageService.get(
                    'content-drive.dialog.duplicate-folder.no-site'
                ),
                life: ERROR_MESSAGE_LIFE
            });

            return;
        }

        const assetPaths = toFolderAssetPaths([folder], hostname);

        this.#store.executeDuplicate(
            this.#dotMessageService.get('content-drive.action-center.duplicate'),
            assetPaths
        );
    }

    /**
     * Asks before deleting, because the server delete is recursive and irreversible.
     *
     * The message names the folder and says its contents go with it: `FolderAPI.delete` removes the
     * whole subtree, and a confirmation that only says "delete this folder" would understate that.
     */
    #confirmDeleteFolder(folder: DotContentDriveActionableFolder): void {
        this.#dotAlertConfirmService.confirm({
            header: this.#dotMessageService.get('content-drive.context-menu.delete-folder'),
            message: this.#dotMessageService.get(
                'content-drive.dialog.delete-folder.message',
                folder.name
            ),
            // The service defaults this to "Accept", which says nothing about what is about to
            // happen. The reject side already reads "Cancel", so only this one needs naming.
            footerLabel: { accept: this.#dotMessageService.get('Delete') },
            accept: () => this.#deleteFolder(folder)
        });
    }

    /**
     * Deletes the folder by path, which is what the endpoint takes.
     *
     * Built from the browsed site's hostname rather than the folder's `hostId`: the drive search is
     * scoped to `//<hostname><path>`, so every folder listed is on the site being browsed. Without a
     * resolved site there is no path to send, so the call is skipped rather than posting `//undefined`.
     */
    #deleteFolder(folder: DotContentDriveActionableFolder): void {
        const hostname = this.#store.currentSite()?.hostname;

        if (!hostname) {
            // The user already confirmed a destructive action, so this cannot just return: without
            // a resolved site there is no path to delete by, and silence would read as "it worked".
            this.#messageService.add({
                severity: 'error',
                summary: this.#dotMessageService.get('content-drive.context-menu.delete-folder'),
                detail: this.#dotMessageService.get('content-drive.dialog.delete-folder.no-site'),
                life: ERROR_MESSAGE_LIFE
            });

            return;
        }

        // A recursive subtree delete is the slowest thing in the portlet, and the confirm dialog
        // closes on accept, so the run outlives its trigger and belongs on the indicator (FR-007).
        // It reported nothing at all until its toast.
        //
        // Both keys, because neither is reliably the one the grid marks by. The search service
        // backfills a folder's `inode` from its identifier, but only when it has none
        // (`dot-content-drive.service.ts`: "Any folder that does carry one is left alone, so legacy
        // data keeps whatever it has"). A folder the API returns *with* a distinct inode would
        // therefore never have its row marked, and the indicator would report a run over a row that
        // shows nothing — the delete still working, but looking like nothing is happening.
        const runId = this.#store.startExternalRun({
            operation: 'DELETE_FOLDER',
            total: 1,
            targets: [folder.identifier, folder.inode].filter(Boolean)
        });

        this.#dotFolderService
            .deleteFolder(`//${hostname}${folder.path}`)
            .pipe(take(1))
            .subscribe({
                next: () => {
                    this.#store.endExternalRun(runId);
                    // Silent on success: see the note on this class.
                    // The tree serves this menu too, so the deleted folder can be an ancestor of
                    // the one being browsed — or the browsed folder itself. Reloading the current
                    // path would then fetch a path that no longer exists, leaving an empty grid
                    // and a breadcrumb pointing inside a deleted folder. Moving to the root is the
                    // one destination guaranteed to still be there.
                    if (this.#browsingInside(folder.path)) {
                        this.#store.setPath(ROOT_PATH);
                    } else {
                        // Quiet: the folder row was marked busy, so a skeleton here would be a
                        // second load right after the first and would read as a jump.
                        this.#store.reloadContentDrive({ quiet: true });
                    }

                    // Always: the tree reloads separately from the grid, so without this it keeps
                    // showing a folder that no longer exists until the next navigation.
                    this.#store.loadFolders();
                },
                error: (error: HttpErrorResponse) => {
                    // A failed delete that left the indicator up would report work that stopped.
                    this.#store.endExternalRun(runId);
                    this.#httpErrorManagerService.handle(error);
                }
            });
    }

    /**
     * Whether the browsed path sits at or under `folderPath`.
     *
     * Compared with a trailing slash on both sides so `/blog-archive/` is not read as living inside
     * `/blog/`; folder paths from the drive already carry one, and the root's own `undefined` path
     * can never be inside anything.
     */
    #browsingInside(folderPath: string): boolean {
        const currentPath = this.#store.path();

        if (!currentPath) {
            return false;
        }

        const target = folderPath.endsWith('/') ? folderPath : `${folderPath}/`;
        const current = currentPath.endsWith('/') ? currentPath : `${currentPath}/`;

        return current.startsWith(target);
    }

    #buildPushHistoryUrl(identifier: string): string {
        // `popup=true` is what un-hides the body of a legacy JSP loaded outside the portal frame.
        const params = new URLSearchParams({
            folderIdentifier: identifier,
            popup: 'true'
        });
        return `/html/portlet/ext/folders/push_history.jsp?${params.toString()}`;
    }
}
