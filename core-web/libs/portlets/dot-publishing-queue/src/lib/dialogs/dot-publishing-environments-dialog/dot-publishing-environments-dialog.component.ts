import { signalMethod } from '@ngrx/signals';

import { Component, ElementRef, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { MenuItem, MessageService, ToastMessageOptions } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ContextMenu, ContextMenuModule } from 'primeng/contextmenu';
import { DialogModule } from 'primeng/dialog';
import { DynamicDialogRef } from 'primeng/dynamicdialog';
import { Menu, MenuModule } from 'primeng/menu';
import { MessageModule } from 'primeng/message';
import { SkeletonModule } from 'primeng/skeleton';
import { TagModule } from 'primeng/tag';
import { ToggleSwitchModule } from 'primeng/toggleswitch';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import {
    DotEndpointValues,
    DotEnvironmentValues,
    DotIntegrityConflicts,
    DotIntegrityFixSide,
    DotIntegrityType
} from '@dotcms/dotcms-models';
import { DotMessagePipe, DotToastComponent } from '@dotcms/ui';

import { DotEndpointFormComponent } from './components/dot-endpoint-form/dot-endpoint-form.component';
import { DotEnvironmentFormComponent } from './components/dot-environment-form/dot-environment-form.component';
import {
    DotBannerKind,
    DotChangeFailureReason,
    DotEndpointStatusKind,
    DotEnvironmentsDialogStatus,
    DotFormMode,
    DotOpenMenu
} from './dot-publishing-environments.constants';
import {
    DotChangeFailure,
    DotConfirmState,
    DotEndpointFormState,
    DotEnvironmentFormState,
    DotEnvironmentsBanner,
    DotOpenConflicts,
    DotSaveResult,
    DotWorkingEndpoint,
    DotWorkingEnvironment
} from './dot-publishing-environments.models';
import { savedWithWarningToast } from './dot-saved-with-warning-toast';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

import { MENU_ITEM_DANGER_CLASS } from '../../dot-publishing-queue.constants';
import { isDotCMSReceiver } from '../../util/endpoint-protocol.util';
import { isDangerMenuItem } from '../../util/menu-item.util';

/** How long a toast stays, as in the other portlets. */
const TOAST_LIFE = 4500;

/** What the store reports that is not an error, shown as a toast; errors stay in the banner. */
type DotToastOutcome = Extract<
    DotEnvironmentsBanner,
    {
        kind:
            | typeof DotBannerKind.CHECKING
            | typeof DotBannerKind.IN_SYNC
            | typeof DotBannerKind.HISTORY_DELETED;
    }
>;

function isToastOutcome(outcome: DotEnvironmentsBanner): outcome is DotToastOutcome {
    return (
        outcome.kind === DotBannerKind.CHECKING ||
        outcome.kind === DotBannerKind.IN_SYNC ||
        outcome.kind === DotBannerKind.HISTORY_DELETED
    );
}

/**
 * The Publishing Environments dialog, opened from the Publishing Queue toolbar: environments on the
 * left, the selected environment's push mode, who can send to it and its endpoints on the right.
 * Every edit is held as a pending change until Save (FR-024). The forms, confirmations and the
 * discard prompt are PrimeNG dialogs stacked on this one; the component, not each dialog, handles
 * Escape and a click on a mask, so they always close the topmost layer and focus goes back to what
 * opened it (FR-026).
 */
@Component({
    selector: 'dot-publishing-environments-dialog',
    imports: [
        FormsModule,
        ButtonModule,
        ContextMenuModule,
        DialogModule,
        MenuModule,
        MessageModule,
        SkeletonModule,
        TagModule,
        ToggleSwitchModule,
        TooltipModule,
        DotMessagePipe,
        DotToastComponent,
        DotEnvironmentFormComponent,
        DotEndpointFormComponent
    ],
    // Its own MessageService, so the dialog's toasts show in its own `dot-toast` only.
    providers: [DotPublishingEnvironmentsStore, MessageService],
    templateUrl: './dot-publishing-environments-dialog.component.html',
    host: {
        class: 'relative flex h-full min-h-0 flex-col',
        '(document:keydown.escape)': 'onEscape($event)',
        '(document:click)': 'onDocumentClick($event)'
    }
})
export class DotPublishingEnvironmentsDialogComponent implements OnInit {
    protected readonly store = inject(DotPublishingEnvironmentsStore);
    readonly #messages = inject(DotMessageService);
    readonly #toasts = inject(MessageService);
    readonly #dialogRef = inject(DynamicDialogRef, { optional: true });
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);
    /** The open endpoint form, which may hold a layer of its own (Get Token). */
    protected readonly $endpointFormRef = viewChild(DotEndpointFormComponent);
    protected readonly $environmentMenu = viewChild<Menu>('environmentMenu');
    protected readonly $endpointMenu = viewChild<Menu>('endpointMenu');
    protected readonly $contextMenu = viewChild<ContextMenu>('environmentContextMenu');

    protected readonly DialogStatus = DotEnvironmentsDialogStatus;
    protected readonly BannerKind = DotBannerKind;
    protected readonly StatusKind = DotEndpointStatusKind;
    protected readonly FormMode = DotFormMode;
    protected readonly OpenMenu = DotOpenMenu;
    protected readonly FixSide = DotIntegrityFixSide;
    protected readonly isDangerMenuItem = isDangerMenuItem;

    /** Save is offered when something is pending and no Save is running. */
    protected readonly $canSave = computed(
        () => this.store.hasPendingChanges() && !this.store.saving()
    );

    /** Title of the environment form: adding or editing. */
    protected readonly $environmentFormTitle = computed(() =>
        this.$environmentForm()?.mode === DotFormMode.EDIT
            ? 'publishing-environments.form.edit-title'
            : 'publishing-environments.form.add-title'
    );

    /** Title of the endpoint form: adding or editing. */
    protected readonly $endpointFormTitle = computed(() =>
        this.$endpointForm()?.mode === DotFormMode.EDIT
            ? 'publishing-environments.endpoint-form.edit-title'
            : 'publishing-environments.endpoint-form.add-title'
    );

    /**
     * Shows a running check, an endpoint in sync or a deleted push history as a toast, then has the
     * store forget it, so it shows once. Errors are left for the banner over the environment.
     */
    readonly #onOutcome = signalMethod<DotEnvironmentsBanner | null>((outcome) => {
        if (!outcome || !isToastOutcome(outcome)) {
            return;
        }
        this.#toasts.add(this.#toastFor(outcome));
        this.store.dismissBanner();
    });

    /** Placeholder rows while the listing loads. */
    protected readonly skeletonRows = [1, 2, 3];

    protected readonly $environmentForm = signal<DotEnvironmentFormState | null>(null);
    protected readonly $endpointForm = signal<DotEndpointFormState | null>(null);
    protected readonly $confirm = signal<DotConfirmState | null>(null);
    protected readonly $discardOpen = signal(false);
    /** The endpoint whose row menu was opened last. */
    protected readonly $endpointMenuId = signal<string | null>(null);
    /** The environment the right-click menu was opened on (FR-017). */
    protected readonly $contextEnvironmentId = signal<string | null>(null);

    /** The actions menu on screen, if any. */
    #openMenu: DotOpenMenu | null = null;
    /** The actions menu opened last, which may have closed itself since. */
    #lastMenu: DotOpenMenu | null = null;
    /** What opened the menu on screen, to give focus back to and to open its layers from. */
    #menuOpener: HTMLElement | null = null;
    /** Elements that opened the layers still open, topmost last, to give focus back to. */
    #openers: (HTMLElement | null)[] = [];
    /**
     * Bumped each time a menu opens, so its items are worked out again then: whether an action is
     * allowed can change without the environment or endpoint changing.
     */
    readonly #menuOpened = signal(0);

    /** Actions of the selected environment: Edit, Delete Push History where allowed, Delete. */
    protected readonly $environmentMenuItems = computed<MenuItem[]>(() => {
        this.#menuOpened();

        return this.#environmentActions(this.store.selectedId(), 'pe-env-menu');
    });

    /** Actions of the environment right-clicked in the list (FR-017). */
    protected readonly $contextMenuItems = computed<MenuItem[]>(() => {
        this.#menuOpened();

        return this.#environmentActions(this.$contextEnvironmentId(), 'pe-env-context');
    });

    /** Actions of the endpoint whose row menu is open: Check Integrity where allowed, Edit, Delete. */
    protected readonly $endpointMenuItems = computed<MenuItem[]>(() => {
        this.#menuOpened();
        const environmentId = this.store.selectedId();
        const endpointId = this.$endpointMenuId();
        const endpoint =
            environmentId && endpointId ? this.#endpoint(environmentId, endpointId) : undefined;
        if (!environmentId || !endpoint) {
            return [];
        }
        const items: MenuItem[] = [];
        if (this.store.canCheckIntegrity(environmentId, endpoint.id)) {
            items.push({
                label: this.#messages.get('publishing-environments.menu.check-integrity'),
                automationId: 'pe-endpoint-menu-integrity',
                command: () => this.#fromMenu(() => this.checkIntegrity(endpoint))
            });
        }
        items.push(
            {
                label: this.#messages.get('publishing-environments.menu.edit'),
                automationId: 'pe-endpoint-menu-edit',
                command: () =>
                    this.#fromMenu(() => this.openEndpointForm(endpoint.id, this.#menuOpener))
            },
            { separator: true },
            {
                label: this.#messages.get('publishing-environments.menu.delete'),
                automationId: 'pe-endpoint-menu-delete',
                styleClass: MENU_ITEM_DANGER_CLASS,
                command: () =>
                    this.#fromMenu(() => this.confirmDeleteEndpoint(endpoint, this.#menuOpener))
            }
        );

        return items;
    });

    /** Values the environment form starts with: the edited environment's, or none. */
    protected readonly $environmentFormInitial = computed<DotEnvironmentValues | null>(() => {
        const state = this.$environmentForm();
        if (state?.mode !== DotFormMode.EDIT) {
            return null;
        }
        const env = this.store.environments().find((e) => e.id === state.id);

        return env ? { name: env.name, pushMode: env.pushMode, whoCanSend: env.whoCanSend } : null;
    });

    /** Names the environment form must not repeat: every other environment's. */
    protected readonly $otherEnvironmentNames = computed(() => {
        const state = this.$environmentForm();
        const editedId = state?.mode === DotFormMode.EDIT ? state.id : null;

        return this.store
            .environments()
            .filter((env) => env.id !== editedId)
            .map((env) => env.name);
    });

    /** Values the endpoint form starts with: the edited endpoint's, or none. */
    protected readonly $endpointFormInitial = computed<DotEndpointValues | null>(() => {
        const state = this.$endpointForm();
        if (state?.mode !== DotFormMode.EDIT) {
            return null;
        }
        const endpoint = this.#endpoint(state.environmentId, state.id);

        return endpoint
            ? {
                  name: endpoint.name,
                  protocol: endpoint.protocol,
                  address: endpoint.address,
                  port: endpoint.port,
                  enabled: endpoint.enabled,
                  token: null,
                  properties: endpoint.properties
              }
            : null;
    });

    /** A Save in which every change succeeded closes the dialog (FR-027). */
    readonly #onSaveResult = signalMethod<DotSaveResult | null>((result) => {
        if (!result) {
            return;
        }
        // The queue confirms a Save that closes the dialog, and warns about it too.
        if (result.failed === 0 && result.saved > 0) {
            this.#dialogRef?.close({ saved: result.saved, warnings: result.warnings });

            return;
        }
        result.warnings.forEach((warning) =>
            this.#toasts.add(savedWithWarningToast(warning, this.#messages))
        );
    });

    constructor() {
        this.#onSaveResult(this.store.saveResult);
        this.#onOutcome(this.store.banner);
    }

    ngOnInit(): void {
        this.store.load();
    }

    /**
     * Message key and argument for an environment's endpoint count. Endpoints pending removal are
     * still counted until Save.
     *
     * @param environment the environment
     * @returns the key and its arguments
     */
    endpointCount(environment: DotWorkingEnvironment): { key: string; args: string[] } {
        const count = environment.endpoints.length;
        if (count === 0) {
            return { key: 'publishing-environments.endpoint-count.none', args: [] };
        }

        return count === 1
            ? { key: 'publishing-environments.endpoint-count.one', args: [] }
            : { key: 'publishing-environments.endpoint-count.many', args: [String(count)] };
    }

    /**
     * Whether an environment is the one shown in the detail pane.
     *
     * @param environment the environment
     * @returns `true` when it is selected
     */
    isSelected(environment: DotWorkingEnvironment): boolean {
        return environment.id === this.store.selectedId();
    }

    /**
     * Border and background of an environment in the list: highlighted when selected.
     *
     * @param environment the environment
     * @returns the classes
     */
    environmentItemClass(environment: DotWorkingEnvironment): string {
        return this.isSelected(environment)
            ? 'border-primary-500 bg-primary-50'
            : 'border-gray-200 hover:bg-gray-50';
    }

    /**
     * Names of the users and roles allowed to send to an environment, joined for display.
     *
     * @param environment the environment
     * @returns the names, or an empty string when nobody may send
     */
    whoCanSend(environment: DotWorkingEnvironment): string {
        return environment.whoCanSend.map((who) => who.name).join(', ');
    }

    /**
     * Where an endpoint sends to: `protocol://address:port` for dotCMS receivers, the protocol and
     * address for static targets.
     *
     * @param endpoint the endpoint
     * @returns the address to display
     */
    endpointAddress(endpoint: DotWorkingEndpoint): string {
        return isDotCMSReceiver(endpoint.protocol)
            ? `${endpoint.protocol}://${endpoint.address}:${endpoint.port}`
            : `${endpoint.protocol}://${endpoint.address}`;
    }

    /**
     * Why a change did not save, for its row: the server's message, the environment it waits on,
     * or a request to review it when the outcome is unknown (FR-027 to FR-029).
     *
     * @param failure the failure
     * @returns the text to show
     */
    failureText(failure: DotChangeFailure): string {
        switch (failure.reason) {
            case DotChangeFailureReason.ERROR:
                return failure.message;
            case DotChangeFailureReason.WAITING:
                return this.#messages.get('publishing-environments.failure.waiting');
            default:
                return this.#messages.get('publishing-environments.failure.unknown');
        }
    }

    /**
     * Opens the environment form.
     *
     * @param state  adding, or editing which environment
     * @param opener the element that opened it, to give focus back to
     */
    openEnvironmentForm(state: DotEnvironmentFormState, opener: EventTarget | null): void {
        this.#pushOpener(opener);
        this.$environmentForm.set(state);
    }

    /**
     * Applies the environment form as a pending change and closes it.
     *
     * @param values the form values
     */
    saveEnvironment(values: DotEnvironmentValues): void {
        const state = this.$environmentForm();
        if (state?.mode === DotFormMode.EDIT) {
            this.store.updateEnvironment(state.id, values);
        } else {
            this.store.addEnvironment(values);
        }
        this.#closeLayer(() => this.$environmentForm.set(null));
    }

    /**
     * Opens the endpoint form for the selected environment.
     *
     * @param id     the endpoint to edit, or `null` to add one
     * @param opener the element that opened it, to give focus back to
     */
    openEndpointForm(id: string | null, opener: EventTarget | null): void {
        const environmentId = this.store.selectedId();
        if (!environmentId) {
            return;
        }
        this.#pushOpener(opener);
        this.$endpointForm.set(
            id
                ? { mode: DotFormMode.EDIT, environmentId, id }
                : { mode: DotFormMode.CREATE, environmentId }
        );
    }

    /**
     * Applies the endpoint form as a pending change and closes it.
     *
     * @param values the form values
     */
    saveEndpoint(values: DotEndpointValues): void {
        const state = this.$endpointForm();
        if (state?.mode === DotFormMode.EDIT) {
            this.store.updateEndpoint(state.environmentId, state.id, values);
        } else if (state) {
            this.store.addEndpoint(state.environmentId, values);
        }
        this.#closeLayer(() => this.$endpointForm.set(null));
    }

    /** Closes the environment form without applying it. */
    cancelEnvironmentForm(): void {
        this.#closeLayer(() => this.$environmentForm.set(null));
    }

    /** Closes the endpoint form without applying it. */
    cancelEndpointForm(): void {
        this.#closeLayer(() => this.$endpointForm.set(null));
    }

    /**
     * Asks before deleting the selected environment; the deletion is a pending change.
     *
     * @param opener the element that asked, to give focus back to
     */
    confirmDeleteEnvironment(opener: EventTarget | null): void {
        const env = this.store.selectedEnvironment();
        if (!env) {
            return;
        }
        this.#askConfirm(
            {
                messageKey: 'publishing-environments.confirm.delete-environment',
                args: [env.name],
                acceptKey: 'publishing-environments.confirm.delete-environment.accept',
                accept: () => this.store.deleteEnvironment(env.id)
            },
            opener
        );
    }

    /**
     * Asks before deleting an endpoint; the deletion is a pending change.
     *
     * @param endpoint the endpoint
     * @param opener   the element that asked, to give focus back to
     */
    confirmDeleteEndpoint(endpoint: DotWorkingEndpoint, opener: EventTarget | null): void {
        const environmentId = this.store.selectedId();
        if (!environmentId) {
            return;
        }
        this.#askConfirm(
            {
                messageKey: 'publishing-environments.confirm.delete-endpoint',
                args: [endpoint.name],
                acceptKey: 'publishing-environments.confirm.delete-endpoint.accept',
                accept: () => this.store.deleteEndpoint(environmentId, endpoint.id)
            },
            opener
        );
    }

    /**
     * Asks before deleting the push history of the selected environment. Unlike the edits, this is
     * done at once, not held until Save (FR-031).
     *
     * @param opener the element that asked, to give focus back to
     */
    confirmDeletePushHistory(opener: EventTarget | null): void {
        const env = this.store.selectedEnvironment();
        if (!env) {
            return;
        }
        this.#askConfirm(
            {
                messageKey: 'publishing-environments.confirm.delete-history',
                args: [env.name],
                acceptKey: 'publishing-environments.confirm.delete-history.accept',
                accept: () => this.store.deletePushHistory(env.id)
            },
            opener
        );
    }

    /**
     * Starts an integrity check of an endpoint of the selected environment (FR-033).
     *
     * @param endpoint the endpoint
     */
    checkIntegrity(endpoint: DotWorkingEndpoint): void {
        const environmentId = this.store.selectedId();
        if (environmentId) {
            this.store.checkIntegrity(environmentId, endpoint.id);
        }
    }

    /**
     * The kinds of conflict an integrity check found, each with its table.
     *
     * @param open the open results
     * @returns one entry per kind found
     */
    conflictEntries(
        open: DotOpenConflicts
    ): { type: DotIntegrityType; table: DotIntegrityConflicts }[] {
        return (Object.keys(open.results) as DotIntegrityType[]).flatMap((type) => {
            const table = open.results[type];

            return table ? [{ type, table }] : [];
        });
    }

    /**
     * Closes the integrity results and gives focus to the row menu button of the endpoint they
     * belong to: the Check Integrity item that started the check closed with its menu (FR-026).
     */
    closeConflicts(): void {
        const endpointId = this.store.conflicts()?.endpointId;
        this.store.closeConflicts();
        if (endpointId) {
            this.#focusButton(
                `[data-endpoint-id="${endpointId}"] [data-testid="pe-endpoint-menu-btn"]`
            );
        }
    }

    /** Runs the confirmed action and closes the confirmation. */
    acceptConfirm(): void {
        const confirm = this.$confirm();
        this.#closeLayer(() => this.$confirm.set(null));
        confirm?.accept();
    }

    /** Closes the confirmation without acting. */
    cancelConfirm(): void {
        this.#closeLayer(() => this.$confirm.set(null));
    }

    /**
     * Switches an endpoint of the selected environment on or off, as a pending change.
     *
     * @param endpoint the endpoint
     * @param enabled  whether it is enabled
     */
    setEnabled(endpoint: DotWorkingEndpoint, enabled: boolean): void {
        const environmentId = this.store.selectedId();
        if (environmentId) {
            this.store.setEndpointEnabled(environmentId, endpoint.id, enabled);
        }
    }

    /**
     * Closes the dialog, asking first when there are unsaved changes (FR-026).
     *
     * @param opener the element that asked, to give focus back to if the user goes back
     */
    requestClose(opener: EventTarget | null = null): void {
        if (!this.store.hasPendingChanges()) {
            this.#dialogRef?.close();

            return;
        }
        this.#pushOpener(opener);
        this.$discardOpen.set(true);
    }

    /** Throws away the unsaved changes and closes the dialog. */
    discardAndClose(): void {
        this.$discardOpen.set(false);
        this.#openers.pop();
        this.store.discard();
        this.#dialogRef?.close();
    }

    /** Closes the discard prompt and goes back to the dialog with every change kept. */
    keepEditing(): void {
        this.#closeLayer(() => this.$discardOpen.set(false));
    }

    /**
     * Escape closes the topmost open layer; with none open, it closes the dialog as Cancel does.
     *
     * @param event the key event
     */
    onEscape(event: Event): void {
        // A PrimeNG overlay (the right-click menu, a select or autocomplete list) already closed
        // itself on this Escape; nothing else closes with it.
        if (event.defaultPrevented) {
            this.#afterOverlayEscape();

            return;
        }
        event.preventDefault();
        if (!this.#closeTopmostLayer()) {
            this.requestClose();
        }
    }

    /**
     * A click on a mask closes the topmost layer, as Escape does (FR-026): the mask of a layer, or
     * the one around the dialog. With no layer open, a click on the mask closes the dialog as
     * Cancel does. A click anywhere else leaves the layers alone; the menus close themselves.
     *
     * @param event the click
     */
    onDocumentClick(event: MouseEvent): void {
        const target = event.target;
        if (target instanceof HTMLElement && target.classList.contains('p-dialog-mask')) {
            if (!this.#closeTopmostLayer()) {
                this.requestClose();
            }
        }
    }

    /**
     * Opens the selected environment's actions menu under its button, or closes it.
     *
     * @param menu  the menu
     * @param event the click on the button
     */
    toggleEnvironmentMenu(menu: Menu, event: Event): void {
        this.#toggleMenu(menu, event, DotOpenMenu.ENVIRONMENT);
    }

    /**
     * Opens an endpoint's actions menu under its row button, or closes it.
     *
     * @param menu     the menu shared by the rows
     * @param event    the click on the button
     * @param endpoint the endpoint of the row
     */
    toggleEndpointMenu(menu: Menu, event: Event, endpoint: DotWorkingEndpoint): void {
        if (this.$endpointMenuId() !== endpoint.id && menu.visible) {
            menu.hide();
        }
        this.$endpointMenuId.set(endpoint.id);
        this.#toggleMenu(menu, event, DotOpenMenu.ENDPOINT);
    }

    /**
     * Opens the context menu of an environment where the user right-clicked, selecting it first so
     * the menu acts on it (FR-017).
     *
     * @param event       the right-click
     * @param environment the environment
     */
    openEnvironmentContextMenu(event: MouseEvent, environment: DotWorkingEnvironment): void {
        event.preventDefault();
        event.stopPropagation();
        this.store.select(environment.id);
        this.$environmentMenu()?.hide();
        this.$endpointMenu()?.hide();
        this.$contextEnvironmentId.set(environment.id);
        this.#menuOpened.update((n) => n + 1);
        this.#menuOpener = event.currentTarget as HTMLElement;
        this.#openMenu = DotOpenMenu.CONTEXT;
        this.#lastMenu = DotOpenMenu.CONTEXT;
        this.$contextMenu()?.show(event);
    }

    /**
     * Forgets the menu on screen once PrimeNG has hidden it, unless another one opened since.
     *
     * @param menu the menu that was hidden
     */
    onMenuHide(menu: DotOpenMenu): void {
        if (this.#openMenu === menu) {
            this.#openMenu = null;
        }
    }

    /**
     * Closes the topmost open layer: a confirmation, the discard prompt, the Integrity results,
     * the Get Token form inside the endpoint form, a form, or a menu.
     *
     * @returns `true` when a layer was closed, `false` when none was open
     */
    #closeTopmostLayer(): boolean {
        if (this.$confirm()) {
            this.cancelConfirm();
        } else if (this.$discardOpen()) {
            this.keepEditing();
        } else if (this.store.conflicts()) {
            this.closeConflicts();
        } else if (this.$endpointForm()) {
            if (!this.$endpointFormRef()?.closeInnerLayer()) {
                this.cancelEndpointForm();
            }
        } else if (this.$environmentForm()) {
            this.cancelEnvironmentForm();
        } else if (this.#openMenu) {
            this.#closeMenu();
        } else {
            return false;
        }

        return true;
    }

    /**
     * Gives focus back to the environment the right-click menu was opened on, when that menu is
     * what the Escape closed (FR-026). PrimeNG reports the menu hidden as it hides it.
     */
    #afterOverlayEscape(): void {
        if (this.#lastMenu === DotOpenMenu.CONTEXT && !this.$contextMenu()?.visible()) {
            this.#lastMenu = null;
            this.#menuOpener?.focus();
        }
    }

    /** Hides the menu on screen and gives focus back to what opened it. */
    #closeMenu(): void {
        switch (this.#openMenu) {
            case DotOpenMenu.ENVIRONMENT:
                this.$environmentMenu()?.hide();
                break;
            case DotOpenMenu.ENDPOINT:
                this.$endpointMenu()?.hide();
                break;
            case DotOpenMenu.CONTEXT:
                this.$contextMenu()?.hide();
                break;
        }
        this.#openMenu = null;
        const opener = this.#menuOpener;
        (opener?.matches('button') ? opener : opener?.querySelector('button'))?.focus();
    }

    /** Opens a popup menu under the button clicked, or closes it, and remembers the button. */
    #toggleMenu(menu: Menu, event: Event, kind: DotOpenMenu): void {
        this.$contextMenu()?.hide();
        if (kind !== DotOpenMenu.ENVIRONMENT) {
            this.$environmentMenu()?.hide();
        }
        if (kind !== DotOpenMenu.ENDPOINT) {
            this.$endpointMenu()?.hide();
        }
        this.#menuOpener = event.currentTarget as HTMLElement;
        this.#menuOpened.update((n) => n + 1);
        menu.toggle(event);
        this.#openMenu = menu.visible ? kind : null;
        this.#lastMenu = kind;
    }

    /**
     * Actions of an environment, for its menu or the right-click one (FR-017, FR-030): Edit,
     * Delete Push History where allowed, and Delete, set apart and styled as dangerous.
     *
     * @param id     the environment
     * @param prefix the test id prefix of the menu the items are for
     * @returns the menu items, none without an environment
     */
    #environmentActions(id: string | null, prefix: string): MenuItem[] {
        if (!id) {
            return [];
        }
        const items: MenuItem[] = [
            {
                label: this.#messages.get('publishing-environments.menu.edit'),
                automationId: `${prefix}-edit`,
                command: () =>
                    this.#fromMenu(() =>
                        this.openEnvironmentForm({ mode: DotFormMode.EDIT, id }, this.#menuOpener)
                    )
            }
        ];
        if (this.store.canDeletePushHistory(id)) {
            items.push({
                label: this.#messages.get('publishing-environments.menu.delete-history'),
                automationId: `${prefix}-delete-history`,
                command: () =>
                    this.#fromMenu(() =>
                        this.#onEnvironment(id, () =>
                            this.confirmDeletePushHistory(this.#menuOpener)
                        )
                    )
            });
        }
        items.push(
            { separator: true },
            {
                label: this.#messages.get('publishing-environments.menu.delete'),
                automationId: `${prefix}-delete`,
                styleClass: MENU_ITEM_DANGER_CLASS,
                command: () =>
                    this.#fromMenu(() =>
                        this.#onEnvironment(id, () =>
                            this.confirmDeleteEnvironment(this.#menuOpener)
                        )
                    )
            }
        );

        return items;
    }

    /** Hides the menu on screen, then runs the action of the item picked in it. */
    #fromMenu(action: () => void): void {
        this.$environmentMenu()?.hide();
        this.$endpointMenu()?.hide();
        this.$contextMenu()?.hide();
        this.#openMenu = null;
        action();
    }

    /** Runs an action of the selected environment once the environment the menu was for is selected. */
    #onEnvironment(id: string, action: () => void): void {
        if (this.store.selectedId() !== id) {
            this.store.select(id);
        }
        action();
    }

    /** The working copy of an endpoint. */
    #endpoint(environmentId: string, id: string): DotWorkingEndpoint | undefined {
        return this.store
            .environments()
            .find((env) => env.id === environmentId)
            ?.endpoints.find((ep) => ep.id === id);
    }

    /** Opens a confirmation. */
    #askConfirm(state: DotConfirmState, opener: EventTarget | null): void {
        this.#pushOpener(opener);
        this.$confirm.set(state);
    }

    /**
     * Focuses the button found by a selector inside the dialog; the test id may sit on PrimeNG's
     * host or on the button itself.
     *
     * @param selector where to find it
     */
    #focusButton(selector: string): void {
        const found = this.#host.nativeElement.querySelector<HTMLElement>(selector);
        (found?.matches('button') ? found : found?.querySelector('button'))?.focus();
    }

    /** Remembers the button that opened a layer. */
    #pushOpener(opener: EventTarget | null): void {
        this.#openers.push(opener instanceof HTMLElement ? opener.closest('button') : null);
    }

    /** Closes a layer and gives focus back to what opened it. */
    #closeLayer(close: () => void): void {
        close();
        const opener = this.#openers.pop();
        if (opener?.isConnected) {
            opener.focus();
        }
    }

    /** The toast for a running check, an endpoint in sync or a deleted push history. */
    #toastFor(outcome: DotToastOutcome): ToastMessageOptions {
        switch (outcome.kind) {
            case DotBannerKind.CHECKING:
                return {
                    severity: 'info',
                    summary: this.#messages.get('publishing-environments.integrity.checking'),
                    detail: this.#messages.get(
                        'publishing-environments.integrity.checking.body',
                        outcome.endpointName
                    ),
                    life: TOAST_LIFE
                };
            case DotBannerKind.IN_SYNC:
                return {
                    severity: 'success',
                    summary: this.#messages.get(
                        'publishing-environments.integrity.in-sync',
                        outcome.endpointName
                    ),
                    life: TOAST_LIFE
                };
            case DotBannerKind.HISTORY_DELETED:
                return {
                    severity: 'success',
                    summary: this.#messages.get('publishing-environments.push-history.deleted'),
                    life: TOAST_LIFE
                };
        }
    }
}
