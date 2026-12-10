import { ChangeDetectionStrategy, Component, computed, inject, output } from '@angular/core';

import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';
import { TooltipModule } from 'primeng/tooltip';

import { DOT_STORAGE, DotMessageService, injectStored } from '@dotcms/data-access';
import { DotCMSWorkflowAction } from '@dotcms/dotcms-models';
import { DotMessagePipe, DotWorkflowActionsComponent } from '@dotcms/ui';

import { DotEditContentSidebarActivitiesComponent } from './components/dot-edit-content-sidebar-activities/dot-edit-content-sidebar-activities.component';
import { DotEditContentSidebarHistoryComponent } from './components/dot-edit-content-sidebar-history/dot-edit-content-sidebar-history.component';
import { DotEditContentSidebarInformationComponent } from './components/dot-edit-content-sidebar-information/dot-edit-content-sidebar-information.component';
import { DotEditContentSidebarLocalesSelectorComponent } from './components/dot-edit-content-sidebar-locales/dot-edit-content-sidebar-locales-selector/dot-edit-content-sidebar-locales-selector.component';
import { DotEditContentSidebarNoticeComponent } from './components/dot-edit-content-sidebar-notice/dot-edit-content-sidebar-notice.component';
import { DotEditContentSidebarSectionComponent } from './components/dot-edit-content-sidebar-section/dot-edit-content-sidebar-section.component';
import { DotEditContentSidebarWorkflowComponent } from './components/dot-edit-content-sidebar-workflow/dot-edit-content-sidebar-workflow.component';
import { DotEditContentSidebarWorkflowSelectorComponent } from './components/dot-edit-content-sidebar-workflow-selector/dot-edit-content-sidebar-workflow-selector.component';

import {
    DotHistoryTimelineItemAction,
    DotWorkflowState
} from '../../models/dot-edit-content.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import { HISTORY_SIDEBAR_TAB_INDEX } from '../../store/features/history/history.feature';
import { escapeHtml } from '../../utils/functions.util';

/**
 * The DotEditContentSidebarComponent is a component that displays the sidebar for the DotCMS content editing application.
 * It provides a sidebar with information about the contentlet and workflow actions.
 */
@Component({
    selector: 'dot-edit-content-sidebar',
    templateUrl: './dot-edit-content-sidebar.component.html',
    styleUrl: './dot-edit-content-sidebar.component.scss',
    providers: [ConfirmationService],
    imports: [
        DotMessagePipe,
        DotEditContentSidebarInformationComponent,
        DotEditContentSidebarWorkflowComponent,
        TabsModule,
        TooltipModule,
        DotEditContentSidebarSectionComponent,
        ConfirmDialogModule,
        ButtonModule,
        DotEditContentSidebarLocalesSelectorComponent,
        DotEditContentSidebarActivitiesComponent,
        DotEditContentSidebarHistoryComponent,
        DotEditContentSidebarNoticeComponent,
        DotEditContentSidebarWorkflowSelectorComponent,
        DotWorkflowActionsComponent,
        SkeletonModule
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: {
        // `overflow-hidden` on both axes: the <aside> fills this box and the tab panels inside
        // it are the only scroll container, so a wheel over the tab nav must not scroll the
        // host (hidden descendants such as the confirm dialog give it scrollable overflow).
        class: 'flex h-full flex-col items-start border-l border-surface-200 relative min-w-0 overflow-hidden',
        '[style.width.px]': 'sidebarWidth'
    }
})
export class DotEditContentSidebarComponent {
    /** Fixed width of the sidebar panel, in pixels. */
    protected readonly sidebarWidth = 360;

    readonly $store: InstanceType<typeof DotEditContentStore> = inject(DotEditContentStore);
    readonly #confirmationService = inject(ConfirmationService);
    readonly #dotMessageService = inject(DotMessageService);

    /** The sidebar tab the user last picked, kept in sessionStorage. */
    readonly #sidebarTab = injectStored(DOT_STORAGE.editContent.sidebarTab);
    /** The sidebar tab shown: the first one for new content, otherwise the one last picked. */
    protected readonly $activeSidebarTab = computed(() =>
        this.$store.isNew() ? 0 : this.#sidebarTab()
    );
    /** The locale selector's tab, kept in sessionStorage. */
    protected readonly $localeSelectorTab = injectStored(DOT_STORAGE.editContent.localeSelectorTab);

    /** Identifier of the contentlet shown; undefined for new content. */
    readonly $identifier = computed(() => this.$store.contentlet()?.identifier);
    /** The form's current values, as the store holds them. */
    readonly $formValues = computed(() => this.$store.form().values);
    readonly $contentType = this.$store.contentType;
    readonly $contentlet = this.$store.contentlet;

    // Activities
    readonly $activities = this.$store.activities;
    readonly $activitiesStatus = computed(() => this.$store.activitiesStatus().status);

    // History properties
    readonly $versionsItems = this.$store.versions; // All accumulated versions for infinite scroll
    readonly $versionsPagination = this.$store.versionsPagination;
    readonly $historyStatus = computed(() => this.$store.versionsStatus().status);
    readonly $pushPublishHistoryItems = this.$store.pushPublishHistory; // All accumulated push publish history items
    readonly $pushPublishHistoryPagination = this.$store.pushPublishHistoryPagination;
    readonly $pushPublishHistoryStatus = computed(
        () => this.$store.pushPublishHistoryStatus().status
    );

    /**
     * The lock notice, shown above the lock button while someone else holds the lock (#38655):
     * "Content locked by <b>{name}.</b>", or "Content locked" when the locker's name is unknown,
     * never "Content locked by .". The key already bolds {0} and the notice renders via
     * [innerHTML], so the API-provided name is escaped first. Whether the user may release the
     * lock is not part of it: the release button's tooltip says so.
     */
    readonly $lockNoticeMessage = computed(() => {
        const safeName = escapeHtml(this.$store.lockedByName() ?? '');

        return safeName
            ? this.#dotMessageService.get('edit.content.locked.by.user', safeName)
            : this.#dotMessageService.get('message.content.locked');
    });

    /**
     * Computed property that returns the workflow state of the content.
     */
    readonly $workflow = computed<DotWorkflowState>(() => ({
        scheme: this.$store.schemesById()[this.$store.schemeId() ?? '']?.scheme,
        step: this.$store.workflowStep(),
        task: this.$store.workflowTask(),
        resetAction: this.$store.resetAction()
    }));

    /**
     * Emits the selected workflow action when the user fires one from the Actions tab,
     * so the parent layout can run it against the edit-content form.
     */
    readonly workflowActionFired = output<DotCMSWorkflowAction>();

    /**
     * Fires the reset-workflow action directly against the store.
     *
     * This deliberately bypasses the form's workflow flow (validation, scroll-to-error,
     * push-publish environment checks, wizard) because the reset action doesn't need them.
     * Every OTHER workflow action must go through the `workflowActionFired` output so the form
     * validates it — do NOT route non-reset actions here, or validation is silently skipped.
     *
     * Sends the form's full current values from the store (seeded when the form is built), like
     * every other workflow action, not only the fields changed since the editor opened.
     *
     * @param actionId - The ID of the reset workflow action to fire.
     */
    fireResetWorkflowAction(actionId: string): void {
        this.$store.fireWorkflowAction({
            actionId,
            inode: this.$contentlet().inode,
            data: {
                contentlet: {
                    ...this.$formValues(),
                    contentType: this.$contentType().variable
                }
            }
        });
    }

    /**
     * Handles a click on the lock button.
     *
     * - Locked by another user and the current user may not release it: nothing. The button is
     *   disabled then (its tooltip says why); this guards a click that gets through anyway.
     * - Locked by another user, with release permission: ask for confirmation before stealing
     *   the lock.
     * - Locked by the current user: unlock directly.
     * - Unlocked: lock it for editing.
     */
    onLockAction(): void {
        if (this.$store.isLockedByAnotherUser() && !this.$store.canLock()) {
            return;
        }

        if (this.$store.isLockedByAnotherUser()) {
            const lockedBy = this.$store.lockedByName();
            this.#confirmationService.confirm({
                header: this.#dotMessageService.get(
                    'edit.content.release.lock.confirmation.header'
                ),
                message: this.#dotMessageService.get(
                    'edit.content.release.lock.confirmation.message',
                    // PrimeNG renders the confirm message via [innerHTML]; escape the API name.
                    lockedBy ? ` (${escapeHtml(lockedBy)})` : ''
                ),
                acceptLabel: this.#dotMessageService.get('Release-Lock'),
                rejectLabel: this.#dotMessageService.get('Cancel'),
                acceptButtonStyleClass: 'p-button-sm',
                rejectButtonStyleClass: 'p-button-sm p-button-outlined p-button-secondary',
                accept: () => this.$store.unlockContent()
            });

            return;
        }

        if (this.$store.isContentLocked()) {
            this.$store.unlockContent();

            return;
        }

        this.$store.lockContent();
    }

    /**
     * Shows the tab the user picked and saves it. Leaving the History tab ends a compare
     * session, which belongs to that tab.
     *
     * @param value - The index of the picked tab
     */
    onActiveIndexChange(value: number | string): void {
        const index = Number(value);

        if (isNaN(index)) {
            return;
        }

        this.#sidebarTab.set(index);

        if (index !== HISTORY_SIDEBAR_TAB_INDEX && this.$store.view() === 'compare') {
            this.$store.exitCompareView();
        }
    }

    /**
     * Handles the comment submitted event from the sidebar.
     * @param $event - The event object containing the comment.
     */
    onCommentSubmitted($event: string) {
        const identifier = this.$identifier();
        this.$store.addComment({
            comment: $event,
            identifier
        });
    }

    /**
     * Handles pagination navigation for version history (automatically detects initial vs accumulation)
     * @param page - The page number to navigate to
     */
    onVersionsPageChange(page: number) {
        const identifier = this.$identifier();
        if (identifier) {
            this.$store.loadVersions({ identifier, page });
        }
    }

    /**
     * Handles pagination navigation for push publish history (automatically detects initial vs accumulation)
     * @param page - The page number to navigate to
     */
    onPushPublishPageChange(page: number) {
        const identifier = this.$identifier();
        if (identifier) {
            this.$store.loadPushPublishHistory({ identifier, page });
        }
    }

    /**
     * Handles timeline item actions from history component
     * @param action - The action object containing type and item data
     */
    onTimelineItemAction(action: DotHistoryTimelineItemAction) {
        this.$store.handleHistoryAction(action);
    }

    /**
     * Handles delete all push publish history action
     * Calls the store method to delete push publish history with confirmation
     */
    onDeletePushPublishHistory() {
        const identifier = this.$identifier();
        if (identifier) {
            this.$store.deletePushPublishHistory(identifier);
        }
    }

    /**
     * Tabs passthrough (pt) configuration for PrimeNG v21 styling.
     * Allows styling PrimeNG's internal elements with Tailwind classes.
     */
    readonly tabsPt = {
        root: { class: 'h-full flex flex-col' },
        nav: { class: 'border-none min-h-12 max-h-[52px]' },
        navContent: { class: 'flex items-stretch w-full gap-3 overflow-visible' }
    };
}
