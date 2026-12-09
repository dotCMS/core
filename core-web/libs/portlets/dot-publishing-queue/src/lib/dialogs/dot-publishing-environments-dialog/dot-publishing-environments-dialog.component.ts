import {
    Component,
    ElementRef,
    OnInit,
    computed,
    effect,
    inject,
    signal,
    viewChild
} from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DynamicDialogRef } from 'primeng/dynamicdialog';
import { SkeletonModule } from 'primeng/skeleton';
import { TagModule } from 'primeng/tag';
import { ToggleSwitchModule } from 'primeng/toggleswitch';
import { TooltipModule } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import {
    DotEndpointValues,
    DotEnvironmentValues,
    DotIntegrityConflicts,
    DotIntegrityType
} from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotEndpointFormComponent } from './components/dot-endpoint-form/dot-endpoint-form.component';
import { DotEnvironmentFormComponent } from './components/dot-environment-form/dot-environment-form.component';
import {
    DotChangeFailure,
    DotOpenConflicts,
    DotWorkingEndpoint,
    DotWorkingEnvironment
} from './dot-publishing-environments.models';
import { DotPublishingEnvironmentsStore } from './store/dot-publishing-environments.store';

/** The environment form, when open: adding one, or editing the one with this id. */
type DotEnvironmentFormState = { mode: 'create' } | { mode: 'edit'; id: string };

/** The endpoint form, when open: adding one to an environment, or editing one of its endpoints. */
type DotEndpointFormState =
    | { mode: 'create'; environmentId: string }
    | { mode: 'edit'; environmentId: string; id: string };

/** The context menu of an environment in the list: where it opened, and the item it opened on. */
interface DotEnvironmentContextMenu {
    id: string;
    x: number;
    y: number;
    opener: HTMLElement;
}

/** A confirmation waiting for an answer. */
interface DotConfirmState {
    messageKey: string;
    args: string[];
    acceptKey: string;
    accept: () => void;
}

/**
 * The Publishing Environments dialog, opened from the Publishing Queue toolbar: environments on the
 * left, the selected environment's push mode, who can send to it and its endpoints on the right.
 * Every edit is held as a pending change until Save (FR-024). The forms, confirmations and the
 * discard prompt are layers inside the dialog, so Escape always closes the topmost one and focus
 * goes back to what opened it (FR-026).
 */
@Component({
    selector: 'dot-publishing-environments-dialog',
    imports: [
        FormsModule,
        ButtonModule,
        SkeletonModule,
        TagModule,
        ToggleSwitchModule,
        TooltipModule,
        DotMessagePipe,
        DotEnvironmentFormComponent,
        DotEndpointFormComponent
    ],
    providers: [DotPublishingEnvironmentsStore],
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
    readonly #dialogRef = inject(DynamicDialogRef, { optional: true });
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);
    /** The open endpoint form, which may hold a layer of its own (Get Token). */
    private readonly endpointFormRef = viewChild(DotEndpointFormComponent);

    /** Placeholder rows while the listing loads. */
    protected readonly skeletonRows = [1, 2, 3];

    protected readonly $environmentForm = signal<DotEnvironmentFormState | null>(null);
    protected readonly $endpointForm = signal<DotEndpointFormState | null>(null);
    protected readonly $confirm = signal<DotConfirmState | null>(null);
    protected readonly $discardOpen = signal(false);
    protected readonly $environmentMenuOpen = signal(false);
    /** The endpoint whose row menu is open, if any. */
    protected readonly $endpointMenuId = signal<string | null>(null);
    /** The environment context menu, when open (FR-017). */
    protected readonly $environmentContextMenu = signal<DotEnvironmentContextMenu | null>(null);

    /** Elements that opened the layers still open, topmost last, to give focus back to. */
    #openers: (HTMLElement | null)[] = [];

    /** Values the environment form starts with: the edited environment's, or none. */
    protected readonly $environmentFormInitial = computed<DotEnvironmentValues | null>(() => {
        const state = this.$environmentForm();
        if (state?.mode !== 'edit') {
            return null;
        }
        const env = this.store.environments().find((e) => e.id === state.id);

        return env ? { name: env.name, pushMode: env.pushMode, whoCanSend: env.whoCanSend } : null;
    });

    /** Names the environment form must not repeat: every other environment's. */
    protected readonly $otherEnvironmentNames = computed(() => {
        const state = this.$environmentForm();
        const editedId = state?.mode === 'edit' ? state.id : null;

        return this.store
            .environments()
            .filter((env) => env.id !== editedId)
            .map((env) => env.name);
    });

    /** Values the endpoint form starts with: the edited endpoint's, or none. */
    protected readonly $endpointFormInitial = computed<DotEndpointValues | null>(() => {
        const state = this.$endpointForm();
        if (state?.mode !== 'edit') {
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

    constructor() {
        // A Save in which every change succeeded closes the dialog (FR-027).
        effect(() => {
            const result = this.store.saveResult();
            if (result && result.failed === 0 && result.saved > 0) {
                this.#dialogRef?.close({ saved: result.saved });
            }
        });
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
        const isDynamic = endpoint.protocol === 'http' || endpoint.protocol === 'https';

        return isDynamic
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
            case 'error':
                return failure.message;
            case 'waiting':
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
        this.$environmentMenuOpen.set(false);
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
        if (state?.mode === 'edit') {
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
        this.$endpointMenuId.set(null);
        this.#pushOpener(opener);
        this.$endpointForm.set(
            id ? { mode: 'edit', environmentId, id } : { mode: 'create', environmentId }
        );
    }

    /**
     * Applies the endpoint form as a pending change and closes it.
     *
     * @param values the form values
     */
    saveEndpoint(values: DotEndpointValues): void {
        const state = this.$endpointForm();
        if (state?.mode === 'edit') {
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
        this.$environmentMenuOpen.set(false);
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
        this.$endpointMenuId.set(null);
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
        this.$environmentMenuOpen.set(false);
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
        this.$endpointMenuId.set(null);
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
        event.preventDefault();
        if (!this.#closeTopmostLayer()) {
            this.requestClose();
        }
    }

    /**
     * A click outside closes the topmost layer, as Escape does (FR-026): a click on the backdrop
     * behind the layers, or on the mask around the dialog. With no layer open, a click on the mask
     * closes the dialog as Cancel does. Any other click closes an open environment context menu.
     *
     * @param event the click
     */
    onDocumentClick(event: MouseEvent): void {
        const target = event.target;
        if (!(target instanceof HTMLElement)) {
            return;
        }
        if (target.classList.contains('p-dialog-mask')) {
            if (!this.#closeTopmostLayer()) {
                this.requestClose();
            }

            return;
        }
        const menu = this.$environmentContextMenu();
        if (menu && !target.closest('[data-testid="pe-env-context-menu"]')) {
            this.$environmentContextMenu.set(null);
        }
    }

    /**
     * Closes the topmost layer when the click landed on the backdrop itself, not inside a layer.
     *
     * @param event the click
     */
    onBackdropClick(event: MouseEvent): void {
        if (event.target === event.currentTarget) {
            this.#closeTopmostLayer();
        }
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
        this.$environmentMenuOpen.set(false);
        this.$endpointMenuId.set(null);
        const box = this.#host.nativeElement.getBoundingClientRect();
        this.$environmentContextMenu.set({
            id: environment.id,
            x: event.clientX - box.left,
            y: event.clientY - box.top,
            opener: event.currentTarget as HTMLElement
        });
    }

    /** Edits the environment the context menu was opened on. */
    editFromContextMenu(): void {
        const menu = this.$environmentContextMenu();
        if (menu) {
            this.$environmentContextMenu.set(null);
            this.openEnvironmentForm({ mode: 'edit', id: menu.id }, menu.opener);
        }
    }

    /** Asks before deleting the push history of the environment the context menu was opened on. */
    deletePushHistoryFromContextMenu(): void {
        const menu = this.$environmentContextMenu();
        if (menu) {
            this.$environmentContextMenu.set(null);
            this.confirmDeletePushHistory(menu.opener);
        }
    }

    /** Asks before deleting the environment the context menu was opened on. */
    deleteFromContextMenu(): void {
        const menu = this.$environmentContextMenu();
        if (menu) {
            this.$environmentContextMenu.set(null);
            this.confirmDeleteEnvironment(menu.opener);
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
            if (!this.endpointFormRef()?.closeInnerLayer()) {
                this.cancelEndpointForm();
            }
        } else if (this.$environmentForm()) {
            this.cancelEnvironmentForm();
        } else if (this.$environmentContextMenu()) {
            const menu = this.$environmentContextMenu();
            this.$environmentContextMenu.set(null);
            menu?.opener.focus();
        } else if (this.$environmentMenuOpen()) {
            this.$environmentMenuOpen.set(false);
            this.#focusButton('[data-testid="pe-env-menu-btn"]');
        } else if (this.$endpointMenuId()) {
            const endpointId = this.$endpointMenuId();
            this.$endpointMenuId.set(null);
            this.#focusButton(
                `[data-endpoint-id="${endpointId}"] [data-testid="pe-endpoint-menu-btn"]`
            );
        } else {
            return false;
        }

        return true;
    }

    /**
     * Opens or closes an endpoint's row menu.
     *
     * @param id the endpoint id
     */
    toggleEndpointMenu(id: string): void {
        this.$endpointMenuId.set(this.$endpointMenuId() === id ? null : id);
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
}
