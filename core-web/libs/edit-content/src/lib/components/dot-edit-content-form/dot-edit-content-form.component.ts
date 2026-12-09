import { Subscription } from 'rxjs';

import { animate, style, transition, trigger } from '@angular/animations';
import { NgTemplateOutlet } from '@angular/common';
import {
    ChangeDetectionStrategy,
    ChangeDetectorRef,
    Component,
    computed,
    DestroyRef,
    effect,
    ElementRef,
    inject,
    OnInit,
    signal,
    untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
    AbstractControl,
    FormBuilder,
    FormGroup,
    ReactiveFormsModule,
    ValidatorFn,
    Validators
} from '@angular/forms';
import { Router } from '@angular/router';

import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { TabsModule } from 'primeng/tabs';
import { TagModule } from 'primeng/tag';

import { take } from 'rxjs/operators';

import {
    DotMessageService,
    DotWizardService,
    DotWorkflowEventHandlerService
} from '@dotcms/data-access';
import {
    DotCMSBaseTypesContentTypes,
    DotCMSContentlet,
    DotCMSContentTypeField,
    DotCMSFieldType,
    DotCMSFieldTypes,
    DotCMSWorkflowAction,
    DotContentState,
    DotWorkflowPayload
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotContentletStatusBadgeComponent, DotMessagePipe, DotRelativeDatePipe } from '@dotcms/ui';

import { DotEditContentCommandBarActionsComponent } from './components/dot-edit-content-command-bar-actions/dot-edit-content-command-bar-actions.component';
import { resolveFieldValue } from './dot-edit-content-form-resolutions';

import { TabViewInsertDirective } from '../../directives/tab-view-insert/tab-view-insert.directive';
import { DISABLED_WYSIWYG_FIELD } from '../../models/disabledWYSIWYG.constant';
import { CONTENT_SEARCH_ROUTE } from '../../models/dot-edit-content-field.constant';
import {
    FIELD_INTERACTION_EVENT,
    FIELD_USER_EVENTS,
    FieldInteractionDetail,
    FormValues,
    NAVIGATION_KEYS
} from '../../models/dot-edit-content-form.interface';
import { DotWorkflowActionParams } from '../../models/dot-edit-content.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import {
    generatePageEditUrl,
    generatePreviewUrl,
    getTabErrorCounts,
    isFilteredType,
    isSingleColumnLayout,
    processFieldValue
} from '../../utils/functions.util';
import { blockEditorRequiredValidator } from '../../utils/validators';
import { DotEditContentFieldComponent } from '../dot-edit-content-field/dot-edit-content-field.component';

/**
 * DotEditContentFormComponent
 *
 * A standalone component responsible for rendering and managing the form for editing content in DotCMS.
 * This component uses a signal-based store approach for state management and provides a dynamic form
 * based on the content type structure.
 *
 * Features:
 * - Dynamic form generation based on content type fields
 * - Real-time form value updates with signal-based reactivity
 * - Custom field type handling (calendar fields, flattened fields)
 * - Workflow action integration with push publish support
 * - Form validation (required fields, regex patterns)
 * - Command bar with status, preview and overflow actions
 * - Preview functionality for content types
 * - Tab-based field organization
 *
 * @example
 * ```typescript
 * <dot-edit-content-form></dot-edit-content-form>
 * ```
 */
@Component({
    selector: 'dot-edit-content-form',
    templateUrl: './dot-edit-content-form.component.html',
    imports: [
        ReactiveFormsModule,
        DotEditContentFieldComponent,
        TagModule,
        ButtonModule,
        TabsModule,
        DotContentletStatusBadgeComponent,
        TabViewInsertDirective,
        DotMessagePipe,
        DotRelativeDatePipe,
        DotEditContentCommandBarActionsComponent,
        MessageModule,
        NgTemplateOutlet
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    animations: [
        trigger('fadeIn', [
            transition(':enter', [
                style({ opacity: 0 }),
                animate('250ms ease-in', style({ opacity: 1 }))
            ])
        ])
    ],
    host: {
        // The host never scrolls: the tab panels inside the form are the scroll container,
        // so the scrollbar does not run alongside the tab bar (#38724).
        class: 'min-w-0 max-w-full overflow-hidden'
    }
})
export class DotEditContentFormComponent implements OnInit {
    readonly #rootStore = inject(GlobalStore);
    readonly $store = inject(DotEditContentStore);
    readonly #router = inject(Router);
    readonly #destroyRef = inject(DestroyRef);
    readonly #elementRef = inject(ElementRef);
    readonly #fb = inject(FormBuilder);
    readonly #dotWorkflowEventHandlerService = inject(DotWorkflowEventHandlerService);
    readonly #dotWizardService = inject(DotWizardService);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #messageService = inject(MessageService);

    /**
     * Computed property that retrieves the filtered fields from the store.
     *
     * @type {ComputedSignal<DotCMSContentTypeField[]>}
     * @memberof DotEditContentFormComponent
     */
    $filteredFields = computed(
        () => this.$store.contentType()?.fields?.filter(isFilteredType) ?? []
    );

    $formFields = computed(
        () => this.$store.contentType()?.fields?.filter((field) => !isFilteredType(field)) ?? []
    );

    /**
     * Whether the content type is an HTML page. Drives the page-only Rules action and the
     * preview link.
     */
    protected readonly $isPage = computed(
        () => this.$store.contentType()?.baseType === DotCMSBaseTypesContentTypes.HTMLPAGE
    );

    /**
     * Computed property that determines if the preview link should be shown.
     *
     * Shown for existing content that is either an HTML page or has a URL map.
     *
     * @memberof DotEditContentFormComponent
     */
    $showPreviewLink = computed(
        () =>
            !this.$store.isNew() &&
            (this.$isPage() || !!this.$store.contentlet()?.URL_MAP_FOR_CONTENT)
    );

    /**
     * Computed property that returns true when the contentlet has at least one page reference.
     *
     * @memberof DotEditContentFormComponent
     */
    $hasReferences = computed(() => {
        const relatedContent = this.$store.information.relatedContent();

        return !!relatedContent && relatedContent !== '0';
    });

    /**
     * Publish state passed to the shared status badge in the command bar. A brand-new
     * contentlet has no state yet, so it resolves to `null` and the badge renders the
     * translated "New" label; otherwise the current contentlet drives the badge.
     *
     * @memberof DotEditContentFormComponent
     */
    $statusState = computed<DotContentState | null>(() =>
        this.$store.isNew() ? null : this.$store.contentlet()
    );

    /**
     * Bumped on every status change of the form, and when the form is rebuilt. `FormGroup` is
     * not a signal, so this is what lets {@link $tabErrorCounts} follow the form's validity.
     */
    readonly #$formStatusRevision = signal(0);

    /**
     * Error count of each tab with errors the author can see, shown as a red tag on the tab.
     * Every broken validation rule counts (see {@link getTabErrorCounts}).
     *
     * Empty until a save has been attempted, the same gate the fields use for their errors, and
     * updated live as the fields are fixed. Fields hidden by a custom field script do not count.
     *
     * @memberof DotEditContentFormComponent
     */
    readonly $tabErrorCounts = computed<ReadonlyMap<number, number>>(() => {
        // Read for the dependency only.
        this.#$formStatusRevision();
        const tabs = this.$store.tabs();
        const hiddenFields = this.$store.hiddenFields();

        if (!this.$store.hasAttemptedSubmit() || !this.form) {
            return new Map<number, number>();
        }

        return getTabErrorCounts(tabs, this.form, hiddenFields);
    });

    /**
     * FormGroup instance that contains the form controls for the fields in the content type
     *
     * @type {FormGroup}
     * @memberof DotEditContentFormComponent
     */
    form!: FormGroup;

    protected readonly $shouldRenderFields = signal(true);
    protected readonly $shouldRenderPreservedFields = signal(true);

    /**
     * The validators this form set on each field control from the content type (required,
     * regex), so an in-place apply can replace exactly those and keep any a field added itself.
     */
    readonly #schemaValidators = new WeakMap<AbstractControl, ValidatorFn[]>();

    /**
     * True while a user event inside a field (pointer, key, input, change, paste, drop) is being
     * handled, cleared on the next task. A value change in that window is the author's doing even
     * when it lands in another field than the one interacted with (a custom field script setting a
     * second field), so every field it changes counts as edited (see {@link onFormChange}).
     */
    #userEventInFlight = false;

    #userEventTimeoutId: ReturnType<typeof setTimeout> | undefined;

    /**
     * Subscription for form value changes - using this to manage the listener lifecycle
     *
     * @private
     * @memberof DotEditContentFormComponent
     */
    private formValueSubscription?: Subscription;

    /** Subscription to the status changes of the current form, see {@link #$formStatusRevision}. */
    #formStatusSubscription?: Subscription;

    /**
     * Tracks the last contentlet revision used to build the form (see {@link #revisionKeyOf}).
     * The effect that reinitializes the form compares this against the current contentlet's
     * key so that state-only updates (e.g. lock/unlock) don't discard in-flight field state.
     */
    #lastContentletRevisionKey: string | null = null;

    /**
     * Key of the contentlet revision the form is built from.
     *
     * `identifier|inode|modDate` alone is not enough: a workflow action such as Move changes
     * the contentlet's data (host, folder, path) without a new inode or modDate, so the
     * refetched contentlet never rebuilt the form and the Site or Folder field kept its old
     * value until a manual reload (#38724 R3). The key therefore also carries the value each
     * form field starts from, resolved exactly as {@link createFormControl} does, and nothing
     * else: lock fields (lock/unlock must not rebuild the form, #35388) and server-computed
     * keys no field reads (`*Version` URLs, `__icon__`, metadata) stay out, so a refetch that
     * only changes those does not drop the user's unsaved edits.
     */
    #revisionKeyOf(contentlet: DotCMSContentlet): string {
        const isTranslatingManually = this.$store.translationMode() === 'manual';
        const values = this.$formFields().map((field) =>
            this.getInitialFieldValue({ field, contentlet, isTranslatingManually })
        );

        return `${contentlet.identifier}|${contentlet.inode}|${contentlet.modDate}|${JSON.stringify(
            [values, contentlet.disabledWYSIWYG ?? []]
        )}`;
    }

    #flushTimeoutId: ReturnType<typeof setTimeout> | undefined;

    /**
     * Computed property that determines if the content type has only one tab.
     *
     * @memberof DotEditContentFormComponent
     */
    $hasSingleTab = computed(() => this.$store.tabs().length === 1);

    /**
     * Computed property that retrieves the tabs from the store.
     *
     * @memberof DotEditContentFormComponent
     */
    $tabs = this.$store.tabs;

    /**
     * Determines whether a given tab's layout is single-column, so the template can pick the
     * form's max-width per tab (720px vs 1000px).
     *
     * @memberof DotEditContentFormComponent
     */
    protected readonly isSingleColumnLayout = isSingleColumnLayout;

    /**
     * Context for the append template passed to TabViewInsertDirective.
     * Required for embedded view to access component variables. A computed (not a getter) so
     * the object reference is memoized and only changes when its signal dependencies change —
     * otherwise every change-detection cycle would produce a new object and re-render the
     * embedded view.
     */
    $appendContext = computed(() => {
        const currentLocale = this.$store.currentLocale();

        return {
            $store: this.$store,
            showSidebar: this.$store.isSidebarOpen(),
            $showPreviewLink: this.$showPreviewLink,
            $isPage: this.$isPage,
            $hasReferences: this.$hasReferences,
            contentlet: this.$store.contentlet(),
            contentType: this.$store.contentType(),
            currentLocaleId: currentLocale ? currentLocale.id.toString() : '',
            currentIdentifier: this.$store.currentIdentifier(),
            $statusState: this.$statusState,
            showPreview: () => this.showPreview()
        };
    });

    changeDetectorRef = inject(ChangeDetectorRef);

    /**
     * The system timezone.
     */
    $systemTimezone = computed(() => this.#rootStore.systemTimezone());

    ngOnInit(): void {
        if (this.$store.tabs().length) {
            const contentlet = this.$store.contentlet();
            if (contentlet) {
                this.#lastContentletRevisionKey = this.#revisionKeyOf(contentlet);
            }
            this.initializeForm();
            this.initializeFormListener();
            this.#initFormState();
        }
    }

    constructor() {
        this.#listenForFieldInteractions();

        /**
         * Effect that reinitializes the form when contentlet changes (e.g., when viewing historical versions)
         *
         * This effect listens for changes in the contentlet and reinitializes the form
         * to reflect the new content data.
         */
        effect(() => {
            const contentlet = this.$store.contentlet();
            const tabs = this.$store.tabs();

            // Only reinitialize if we have both contentlet and tabs, and form exists
            if (contentlet && tabs.length > 0 && this.form) {
                const revisionKey = this.#revisionKeyOf(contentlet);

                // Skip rebuild when only lock/volatile state changed — rebuilding the
                // form here races with async child components (e.g. category field)
                // and can wipe the user's current selection. A refetch after a workflow
                // action that changed data (e.g. Move) has a new key even with the same
                // inode and modDate, so it does rebuild.
                if (revisionKey === this.#lastContentletRevisionKey) {
                    return;
                }

                this.#lastContentletRevisionKey = revisionKey;
                // Untracked: the rebuild reads and writes the store's form state, which must not
                // become a dependency of this effect.
                untracked(() => {
                    this.initializeForm();
                    this.initializeFormListener();
                    this.#initFormState();
                });
            }
        });

        /**
         * Effect that enables or disables the fields when the store's `isFormEditable` changes
         * (permission known and granted, and not loading or saving). It is driven by that one
         * signal only, so a lock/unlock that replaces the contentlet reference doesn't re-run
         * it, and it runs for new content and manual translation too (no contentlet needed).
         */
        effect(() => {
            this.$store.isFormEditable();
            this.#applyEditableState();
        });

        /**
         * Effect that initializes the form and form listener when copying locale.
         *
         * This effect listens for changes in the `isCopyingLocale` state from the store.
         * If `isCopyingLocale` is true, it initializes the form and sets up the form listener.
         * For manual translation, field components are destroyed and recreated so that
         * components with internal state (binary, date, relationship) start fresh with empty values.
         *
         * All work inside the `isCopyingLocale` branch runs inside `untracked` so that
         * `translationMode` and other reads do not become reactive dependencies of this
         * effect — only `isCopyingLocale` should drive re-execution.
         */
        effect(() => {
            const isCopyingLocale = this.$store.isCopyingLocale();
            if (!isCopyingLocale) {
                return;
            }

            untracked(() => {
                const isTranslatingManually = this.$store.translationMode() === 'manual';

                // Capture values for preserved fields before form reinit so they survive
                // the new FormGroup (contentlet is null in manual translation).
                const preserved = isTranslatingManually ? this.#capturePreservedFields() : null;

                this.initializeForm();
                this.initializeFormListener();

                if (preserved) {
                    this.#restorePreservedFields(preserved);
                }

                // After the restore, so the preserved values are part of the baseline.
                this.#initFormState();

                // Keep the revision key in sync so the main reinit effect
                // doesn't rebuild the form again for the same contentlet.
                const contentlet = this.$store.contentlet();
                if (contentlet) {
                    this.#lastContentletRevisionKey = this.#revisionKeyOf(contentlet);
                }

                if (isTranslatingManually) {
                    // Only flush non-preserved fields so HOST_FOLDER and RELATIONSHIP
                    // components stay alive and keep their internal state.
                    this.#flushNonPreservedFieldsForRerender();
                } else {
                    // Populate: flush everything so binary component visual state resets.
                    this.#flushFieldsForRerender();
                }
            });
        });

        this.#destroyRef.onDestroy(() => {
            clearTimeout(this.#flushTimeoutId);
            clearTimeout(this.#userEventTimeoutId);
        });
    }

    /**
     * Listens, in the capture phase on the form's host, for the events a person makes, and records
     * which field each one happened in (the closest `[data-field-variable]`). That field's later
     * value changes are edits; a change to a field nobody interacted with is a load-time write.
     * Events outside any field (a tab, the command bar, empty space) record nothing and don't
     * flag a user event, so clicking around the form never turns a load-time write into an edit,
     * in the same task or later.
     *
     * Capture phase so the field is recorded before its value accessor emits. Programmatic writes
     * (`writeValue`, a load) dispatch none of these events. Focus and navigation keys (Tab, arrows,
     * Escape...) change no value and are ignored. `pointerdown` latches the field because pickers
     * write later from an overlay appended to `body` (select, calendar, multiselect) or a dialog.
     * `drop` covers a file dragged in from the OS, which has no `pointerdown` before it.
     * An iframe custom field re-dispatches its document's events on its host as
     * {@link FIELD_INTERACTION_EVENT}, since they never reach this host.
     */
    #listenForFieldInteractions(): void {
        const host = this.#elementRef.nativeElement as HTMLElement;
        const listenerOptions: AddEventListenerOptions = { capture: true };
        const onInteraction = (event: Event) => {
            const key =
                event instanceof KeyboardEvent
                    ? event.key
                    : (event as CustomEvent<FieldInteractionDetail | undefined>).detail?.key;
            if (key !== undefined && NAVIGATION_KEYS.has(key)) {
                return;
            }

            const variable =
                event.target instanceof Element
                    ? event.target
                          .closest('[data-field-variable]')
                          ?.getAttribute('data-field-variable')
                    : null;

            // Only events inside a field count: a tab or command-bar click must not turn a write
            // in the same task (a field initialising as its tab panel shows) into an edit.
            if (variable) {
                this.$store.markFieldEdited(variable);
                this.#markUserEventInFlight();
            }
        };

        const eventTypes = [...FIELD_USER_EVENTS, FIELD_INTERACTION_EVENT];
        eventTypes.forEach((type) => host.addEventListener(type, onInteraction, listenerOptions));
        this.#destroyRef.onDestroy(() =>
            eventTypes.forEach((type) =>
                host.removeEventListener(type, onInteraction, listenerOptions)
            )
        );
    }

    /**
     * Flags that a user event is being handled, until the next task (see {@link #userEventInFlight}).
     */
    #markUserEventInFlight(): void {
        this.#userEventInFlight = true;
        clearTimeout(this.#userEventTimeoutId);
        this.#userEventTimeoutId = setTimeout(() => {
            this.#userEventInFlight = false;
        });
    }

    /**
     * Starts the store's form state from the form as just built or applied: its values are both
     * the current values and the baseline, and no field is edited. Called after every (re)build.
     */
    #initFormState(): void {
        if (!this.form) {
            return;
        }

        this.$store.initFormState(
            this.processFormValue(this.form.getRawValue()),
            untracked(() => this.$store.contentlet()?.identifier) ?? null
        );
    }

    /**
     * Sends the form's current values to the store, which decides whether each change is an edit
     * or a load-time write (see `withForm.onFormChange`). The raw value is used, disabled controls
     * included, so the values have the same keys as the baseline from {@link #initFormState}.
     *
     * @memberof DotEditContentFormComponent
     */
    onFormChange(): void {
        this.$store.onFormChange(
            this.processFormValue(this.form.getRawValue()),
            this.#userEventInFlight
        );
    }

    /**
     * Initializes the listeners for the form's value and status changes.
     * Automatically handles cleanup of previous subscriptions to avoid memory leaks.
     *
     * Status changes bump {@link #$formStatusRevision}, so the tab error tags follow the form's
     * validity. It is also bumped once here, because the form may just have been rebuilt.
     *
     * @private
     * @memberof DotEditContentFormComponent
     */
    private initializeFormListener() {
        // Clean up any existing subscription before creating a new one
        this.formValueSubscription?.unsubscribe?.();
        this.#formStatusSubscription?.unsubscribe();

        this.#formStatusSubscription = this.form.statusChanges
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe(() => this.#$formStatusRevision.update((revision) => revision + 1));
        this.#$formStatusRevision.update((revision) => revision + 1);

        // Create new subscription
        this.formValueSubscription = this.form.valueChanges
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe(() => this.onFormChange());
    }

    /**
     * Handles the workflow action execution process.
     *
     * This method processes the workflow action based on its configuration:
     * 1. If no action inputs are required, executes the action directly
     * 2. If push publish is required, checks for available environments first
     * 3. For other cases, opens the workflow wizard
     *
     * An invalid form is not sent. Its errors are shown instead: if the active tab has none, the
     * first tab that has one is opened, then the editor scrolls to the first error and focuses it,
     * and an error toast explains why nothing was saved.
     *
     * @param {DotWorkflowActionParams} params - Parameters needed for the workflow action
     * @param {DotCMSWorkflowAction} params.workflow - The workflow action to execute
     * @param {string} params.inode - The content inode
     * @param {string} params.contentType - The content type
     * @param {string} params.languageId - The language ID
     * @param {string} params.identifier - The content identifier
     * @memberof DotEditContentFormComponent
     */
    fireWorkflowAction({
        workflow,
        inode,
        contentType,
        languageId,
        identifier
    }: DotWorkflowActionParams): void {
        if (this.form.invalid) {
            // Gates the required errors: until a save is attempted no field shows one, however
            // much the author has tabbed around. See BaseWrapperField.$hasError.
            this.$store.markSubmitAttempted();
            this.form.markAllAsTouched();
            this.#openFirstTabWithErrors();
            // The panel to scroll must be visible before anything is measured.
            this.changeDetectorRef.detectChanges();
            requestAnimationFrame(() => {
                this.scrollToFirstError();
            });
            this.#messageService.add({
                severity: 'error',
                summary: this.#dotMessageService.get('edit.content.form.invalid.title'),
                detail: this.#dotMessageService.get('edit.content.form.invalid.message')
            });

            return;
        }

        const contentlet = {
            ...this.processFormValue(this.form.value),
            contentType,
            languageId,
            identifier
        };

        const { actionInputs = [] } = workflow;
        const isPushPublish =
            this.#dotWorkflowEventHandlerService.containsPushPublish(actionInputs);

        if (!actionInputs.length) {
            this.$store.fireWorkflowAction({
                actionId: workflow.id,
                inode,
                data: {
                    contentlet
                }
            });

            return;
        }

        if (!isPushPublish) {
            this.openWizard(workflow, inode, contentlet);

            return;
        }

        // Check if there are any publish environments available if not fire a notification.
        this.#dotWorkflowEventHandlerService
            .checkPublishEnvironments()
            .pipe(take(1))
            .subscribe((hasEnvironments: boolean) => {
                if (hasEnvironments) {
                    this.openWizard(workflow, inode, contentlet);
                }
            });
    }

    /**
     * Opens the workflow wizard for actions that require additional input.
     *
     * This method:
     * 1. Opens a wizard dialog using DotWizardService
     * 2. Processes the workflow payload with any additional inputs
     * 3. Fires the workflow action with the combined data
     *
     * @private
     * @param {DotCMSWorkflowAction} workflow - The workflow action configuration
     * @param {string} inode - The content inode
     * @param {{ [key: string]: string | object }} contentlet - The content data
     */
    private openWizard(
        workflow: DotCMSWorkflowAction,
        inode: string,
        contentlet: { [key: string]: string | object }
    ): void {
        this.#dotWizardService
            .open<DotWorkflowPayload>(
                this.#dotWorkflowEventHandlerService.setWizardInput(
                    workflow,
                    this.#dotMessageService.get('Workflow-Action')
                )
            )
            .pipe(take(1))
            .subscribe((data: DotWorkflowPayload) => {
                this.$store.fireWorkflowAction({
                    actionId: workflow.id,
                    inode,
                    data: {
                        ...this.#dotWorkflowEventHandlerService.processWorkflowPayload(
                            data,
                            workflow.actionInputs
                        ),
                        contentlet
                    }
                });
            });
    }

    /**
     * Processes the form value, applying specific transformations for different field types.
     *
     * Handles special cases:
     * - disabledWYSIWYG: Preserves array format for WYSIWYG editor preferences
     * - Flattened fields: Joins array values with commas
     * - Calendar fields: Converts dates to UTC timestamps
     * - Null/undefined values: Converts to empty string
     *
     * @private
     * @param {Record<string, any>} value - The raw form value
     * @returns {FormValues} The processed form value ready for submission
     */
    private processFormValue(
        value: Record<string, string | string[] | Date | number | null | undefined>
    ): FormValues {
        return Object.fromEntries(
            Object.entries(value).map(([key, fieldValue]) => {
                // Handle disabledWYSIWYG as a special case - preserve array format
                if (key === DISABLED_WYSIWYG_FIELD) {
                    return [key, fieldValue || []];
                }

                const field = this.$formFields().find((f) => f.variable === key);

                if (!field) {
                    return [key, fieldValue];
                }

                if (field.fieldType === DotCMSFieldTypes.CATEGORY) {
                    return [key, Array.isArray(fieldValue) ? fieldValue : []];
                }

                const processedValue = processFieldValue(fieldValue, field);

                return [key, processedValue ?? ''];
            })
        );
    }

    /**
     * Builds the form on the first call, and applies the current contentlet to that same form on
     * every later call (after a save, a Move, a locale copy). There is one FormGroup per editor:
     * field components, `FormGroupDirective` and the custom-field bridges keep the group and the
     * controls they saw first, so replacing them would leave their reads and writes on a dead group.
     *
     * For each content type field (plus `disabledWYSIWYG`): an existing control gets its new
     * content-type validators (see {@link #replaceSchemaValidators}; validators a field added
     * itself stay) and value (`emitEvent: false`; the value still reaches the field's view), a
     * missing one is added, and a control whose field is gone is removed. The controls end
     * untouched and pristine, as a freshly built form, and enabled or disabled by
     * {@link #applyEditableState}. The caller then seeds the store's form state
     * ({@link #initFormState}).
     */
    private initializeForm(): void {
        const form = this.form ?? (this.form = this.#fb.group({}));
        const fields = this.$formFields();
        const isTranslatingManually = this.$store.translationMode() === 'manual';
        const contentlet = this.$store.contentlet();
        const wanted = new Set([...fields.map(({ variable }) => variable), DISABLED_WYSIWYG_FIELD]);

        Object.keys(form.controls)
            .filter((name) => !wanted.has(name))
            .forEach((name) => form.removeControl(name, { emitEvent: false }));

        fields.forEach((field) => {
            const control = form.controls[field.variable];
            if (!control) {
                form.addControl(field.variable, this.createFormControl(field), {
                    emitEvent: false
                });

                return;
            }

            this.#replaceSchemaValidators(control, field);
            control.setValue(
                this.getInitialFieldValue({ field, contentlet, isTranslatingManually }),
                { emitEvent: false }
            );
        });

        // disabledWYSIWYG tracks the WYSIWYG editor preferences of the contentlet.
        const disabledWYSIWYG = contentlet?.disabledWYSIWYG || [];
        const disabledWYSIWYGControl = form.controls[DISABLED_WYSIWYG_FIELD];
        if (disabledWYSIWYGControl) {
            disabledWYSIWYGControl.setValue(disabledWYSIWYG, { emitEvent: false });
        } else {
            form.addControl(DISABLED_WYSIWYG_FIELD, this.#fb.control(disabledWYSIWYG), {
                emitEvent: false
            });
        }

        form.markAsUntouched();
        form.markAsPristine();

        // Bring every control in line with the store's editable state (permission and busy)
        // and the content type's read-only fields.
        this.#applyEditableState();
    }

    /**
     * Enables or disables each control to match the store's `isFormEditable` and the content
     * type: a field is disabled when the form isn't editable or the field is read-only on the
     * content type. `disabledWYSIWYG` follows `isFormEditable` alone.
     *
     * The decision is made per control, never from the group: it never calls `form.enable()`
     * (which would also enable read-only fields) and never reads `form.disabled`, which can be
     * stale (children disabled while the group reports VALID). A control is toggled only when
     * its state differs, with `{ emitEvent: false }`, because a redundant enable makes async
     * field CVAs (e.g. the date field) re-emit and wrongly mark the form dirty (#35754).
     *
     * Reads the store untracked, so callers inside the rebuild effects don't start depending
     * on the editable state.
     */
    #applyEditableState(): void {
        if (!this.form) {
            return;
        }

        const isFormEditable = untracked(() => this.$store.isFormEditable());
        const readOnlyFields = new Set(
            untracked(() => this.$formFields())
                .filter((field) => field.readOnly)
                .map((field) => field.variable)
        );

        Object.entries(this.form.controls).forEach(([variable, control]) => {
            const shouldDisable = !isFormEditable || readOnlyFields.has(variable);

            if (shouldDisable && !control.disabled) {
                control.disable({ emitEvent: false });
            } else if (!shouldDisable && control.disabled) {
                control.enable({ emitEvent: false });
            }
        });
    }

    /**
     * Creates a form control for a specific content type field.
     *
     * This method:
     * 1. Determines the initial value based on field type
     * 2. Applies appropriate validators (required, regex)
     * 3. Sets the control's disabled state based on field configuration
     *
     * @private
     * @param {DotCMSContentTypeField} field - The field configuration
     * @returns {AbstractControl} The configured form control
     */
    private createFormControl(field: DotCMSContentTypeField) {
        const initialValue = this.getInitialFieldValue({
            field,
            contentlet: this.$store.contentlet(),
            isTranslatingManually: this.$store.translationMode() === 'manual'
        });
        const validators = this.getFieldValidators(field);
        const control = this.#fb.control(
            { value: initialValue, disabled: field.readOnly },
            { validators }
        );
        this.#schemaValidators.set(control, validators);

        return control;
    }

    /**
     * Swaps the validators this form set on `control` from the content type (required, regex)
     * for the ones `field` asks for now, leaving every other validator on the control in place.
     * A field can add its own when it mounts (the JSON field's editor adds its syntax check), and
     * an in-place apply keeps the `[formControl]` binding, so nothing would ever add it back.
     * The caller's `setValue` recomputes the control's validity.
     *
     * @param control The reused control of `field`
     * @param field The field, as the content type defines it now
     */
    #replaceSchemaValidators(control: AbstractControl, field: DotCMSContentTypeField): void {
        const validators = this.getFieldValidators(field);

        control.removeValidators(this.#schemaValidators.get(control) ?? []);
        control.addValidators(validators);
        this.#schemaValidators.set(control, validators);
    }

    /**
     * Retrieves the initial value for a field based on the contentlet data.
     *
     * This method:
     * 1. Gets the appropriate resolution function for the field type
     * 2. Applies the resolution function to extract the value
     * 3. Casts the value to the correct type
     * 4. Falls back to null if no value can be resolved
     *
     * @private
     * @param {DotCMSContentTypeField} field - The field configuration
     * @param {DotCMSContentlet | null} contentlet - The contentlet containing field values
     * @param {boolean} isTranslatingManually - Whether a manual translation is being created
     *   (`translationMode` is `'manual'`); fields then start empty instead of at their defaults
     * @returns {unknown} The resolved and cast field value
     */
    private getInitialFieldValue({
        field,
        contentlet,
        isTranslatingManually = false
    }: {
        field: DotCMSContentTypeField;
        contentlet: DotCMSContentlet | null;
        isTranslatingManually?: boolean;
    }): unknown {
        // One call, one path. This used to look up a resolver, run it, then hand the result to
        // getFinalCastedValue for a second pass that branched on the field type all over again
        // (issue #31911).
        return resolveFieldValue(
            contentlet,
            field,
            this.$store.folderPath(),
            isTranslatingManually
        );
    }

    /**
     * Generates validators for a content type field.
     *
     * Applies the following validators based on field configuration:
     * - Required validator if field.required is true
     * - Pattern validator if field.regexCheck is set
     *
     * Handles invalid regex patterns gracefully by logging errors without throwing exceptions.
     *
     * @private
     * @param {DotCMSContentTypeField} field - The field to generate validators for
     * @returns {ValidatorFn[]} Array of Angular validator functions
     */
    private getFieldValidators(field: DotCMSContentTypeField): ValidatorFn[] {
        const validators: ValidatorFn[] = [];

        if (field.required) {
            // Block Editor needs a custom validator that checks for actual text content,
            // not just the presence of a JSON structure
            if (field.fieldType === DotCMSFieldTypes.BLOCK_EDITOR) {
                validators.push(blockEditorRequiredValidator());
            } else {
                validators.push(Validators.required);
            }
        }

        // `in` narrows the union to the arms that declare regexCheck — Text, TextArea, WYSIWYG
        // and Custom. The other field types never carried one; the flat interface just made it
        // look as though they might.
        if ('regexCheck' in field && field.regexCheck) {
            try {
                const regex = new RegExp(field.regexCheck);
                validators.push(Validators.pattern(regex));
            } catch (e) {
                console.error('Invalid regex', e);
            }
        }

        return validators;
    }

    /**
     * Navigates back to the content listing page.
     *
     * Uses the current content type as a filter parameter when navigating back
     * to ensure relevant content is displayed in the listing.
     *
     * @memberof DotEditContentFormComponent
     */
    goBack(): void {
        const contentTypeVariable = this.$store.contentType().variable;

        this.#router.navigate([CONTENT_SEARCH_ROUTE], {
            queryParams: { filter: contentTypeVariable }
        });
    }

    /**
     * Opens the content preview in a new browser tab.
     *
     * For HTML pages the edit-page URL is generated from the contentlet's `url`,
     * otherwise the preview URL is generated from `URL_MAP_FOR_CONTENT`.
     * Opens the resulting URL in a new tab. Logs a warning if the URL cannot be generated.
     *
     * @memberof DotEditContentFormComponent
     */
    showPreview(): void {
        const contentlet = this.$store.contentlet();
        // Guard against a contentlet cleared by a concurrent state change between the button
        // rendering and the click — the URL generators dereference the contentlet directly.
        if (!contentlet) {
            return;
        }

        const realUrl =
            contentlet.baseType === DotCMSBaseTypesContentTypes.HTMLPAGE
                ? generatePageEditUrl(contentlet)
                : generatePreviewUrl(contentlet);

        if (!realUrl) {
            console.warn(
                'Preview URL could not be generated due to missing contentlet attributes.'
            );

            return;
        }

        window.open(realUrl, '_blank');
    }

    /**
     * Shows the tab the author picked. The store's `activeTab` is the only source of the shown
     * tab, for new content too, and the store remembers it for a saved contentlet (#38858).
     *
     * Triggered by the PrimeNG Tabs component, which emits the tab's value.
     *
     * @param value - The index of the picked tab
     * @memberof DotEditContentFormComponent
     */
    onActiveIndexChange(value: number | string): void {
        const numberValue = Number(value);
        if (isNaN(numberValue)) {
            return;
        }
        this.$store.setActiveTab(numberValue);
    }

    /**
     * Opens the first tab, left to right, with an error the author can see, unless the active
     * tab already has one. Nothing moves when every error is in a field hidden by a script.
     * Called after the save attempt is marked, so {@link $tabErrorCounts} already holds them.
     */
    #openFirstTabWithErrors(): void {
        const tabsWithErrors = [...this.$tabErrorCounts().keys()];

        if (tabsWithErrors.length && !tabsWithErrors.includes(this.$store.activeTab())) {
            this.$store.setActiveTab(tabsWithErrors[0]);
        }
    }

    /**
     * Stores the editor mode the author picked for a WYSIWYG or textarea field in the
     * `disabledWYSIWYG` control, so it is saved with the contentlet.
     *
     * Both fields emit the change only when the author picks a mode in the dropdown (after
     * confirming the switch, for a WYSIWYG field with content); setting the initial mode on load
     * does not emit. The dropdown and the confirmation render outside the form, so the form's
     * interaction listener never sees the author's click: the control is marked edited here,
     * before its value changes, so the change makes the form dirty instead of becoming part of
     * the saved baseline.
     *
     * @param {string[]} disabledWYSIWYG The fields' editor modes after the switch
     * @memberof DotEditContentFormComponent
     */
    onDisabledWYSIWYGChange(disabledWYSIWYG: string[]): void {
        const control = this.form?.get(DISABLED_WYSIWYG_FIELD);

        if (!control) {
            return;
        }

        this.$store.markFieldEdited(DISABLED_WYSIWYG_FIELD);
        control.setValue(disabledWYSIWYG, { emitEvent: true });
    }

    /**
     * Field types whose values and component state are preserved during manual translation.
     * Add to this list to protect additional fields from being cleared on locale copy.
     */
    readonly #preservedFieldTypesOnManualTranslation: DotCMSFieldType[] = [
        DotCMSFieldTypes.HOST_FOLDER,
        DotCMSFieldTypes.RELATIONSHIP
    ];

    /**
     * Returns true if the field type should survive a manual-translation reinit.
     * Used in the template to skip the flush for these fields.
     */
    isPreservedField(fieldType: DotCMSFieldType): boolean {
        return this.#preservedFieldTypesOnManualTranslation.includes(fieldType);
    }

    /**
     * Captures the current FormControl values for preserved fields before form reinit.
     */
    #capturePreservedFields(): Record<string, unknown> {
        return (this.$store.contentType()?.fields ?? [])
            .filter((f) => this.#preservedFieldTypesOnManualTranslation.includes(f.fieldType))
            .reduce(
                (acc, f) => {
                    const value = this.form?.get(f.variable)?.value;
                    if (value != null) {
                        acc[f.variable] = value;
                    }

                    return acc;
                },
                {} as Record<string, unknown>
            );
    }

    /**
     * Restores previously captured field values into the rebuilt form without triggering value-change events.
     */
    #restorePreservedFields(preserved: Record<string, unknown>): void {
        for (const [variable, value] of Object.entries(preserved)) {
            this.form.get(variable)?.setValue(value, { emitEvent: false });
        }
    }

    /**
     * Flushes only non-preserved field components. Used for manual translation so that
     * HOST_FOLDER and RELATIONSHIP components stay alive and keep their internal state.
     */
    #flushNonPreservedFieldsForRerender(): void {
        clearTimeout(this.#flushTimeoutId);
        this.$shouldRenderFields.set(false);
        this.#flushTimeoutId = setTimeout(() => this.$shouldRenderFields.set(true));
    }

    /**
     * Flushes ALL field components including preserved ones. Used for populate so that
     * the binary component's visual state resets completely.
     */
    #flushFieldsForRerender(): void {
        clearTimeout(this.#flushTimeoutId);
        this.$shouldRenderFields.set(false);
        this.$shouldRenderPreservedFields.set(false);
        this.#flushTimeoutId = setTimeout(() => {
            this.$shouldRenderFields.set(true);
            this.$shouldRenderPreservedFields.set(true);
        });
    }

    /**
     * Scrolls to the first visible field with validation errors and focuses its first control.
     *
     * Markers inside a hidden tab panel or a field hidden by a custom field script are skipped:
     * they measure as zero and would send the scroll to a meaningless position. The focus uses
     * `preventScroll` so it does not fight the smooth scroll; a field with nothing focusable
     * (some custom fields, Monaco) is only scrolled to.
     */
    scrollToFirstError(): void {
        // Searched from this form's own element, not the document: the side-panel editor
        // opens over the full-screen one, and the first match in the document would belong
        // to the editor behind it.
        const host = this.#elementRef.nativeElement as HTMLElement;
        // Called from a timeout: the editor may have closed in the meantime.
        if (!host.isConnected) {
            return;
        }

        // Tab panels are not lazy, so the inactive ones hold markers too. PrimeNG hides them with
        // the `hidden` attribute; the template hides fields with the `hidden` class.
        const firstErrorField = Array.from(
            host.querySelectorAll<HTMLDivElement>('.field-error-marker')
        ).find((marker) => !marker.closest('[hidden], .hidden'));

        if (!firstErrorField) {
            return;
        }

        // The tab panels are the scroll container (see the template); the body cell is kept
        // as a fallback for a host that renders the form without them.
        const scrollContainer =
            host.querySelector<HTMLElement>('[data-testid="edit-content-form-scroll"]') ??
            host.closest<HTMLElement>('.edit-content-layout__body');
        if (!scrollContainer) {
            return;
        }

        this.#scrollToElement(firstErrorField, scrollContainer);
        this.#focusField(firstErrorField);
    }

    /**
     * Focuses the first focusable control of the field the error marker belongs to. The marker is
     * the first child of `dot-card-field`, which wraps the field's label and control.
     */
    #focusField(marker: HTMLElement): void {
        const control = marker
            .closest('dot-card-field')
            ?.querySelector<HTMLElement>(
                'input, textarea, select, button, [contenteditable="true"], [tabindex]:not([tabindex="-1"])'
            );

        control?.focus({ preventScroll: true });
    }

    /**
     * Scrolls to the element within the specified container
     */
    #scrollToElement(element: HTMLElement, container: HTMLElement): void {
        const containerRect = container.getBoundingClientRect();
        const elementRect = element.getBoundingClientRect();

        // Calculate the position relative to the container
        const relativeTop = elementRect.top - containerRect.top + container.scrollTop;

        // Add some offset to ensure the element is not at the very top
        const offset = 80;
        const scrollPosition = Math.max(0, relativeTop - offset);

        container.scrollTo({
            top: scrollPosition,
            behavior: 'smooth'
        });
    }
}
