import { merge } from 'rxjs';

import {
    afterNextRender,
    afterRenderEffect,
    computed,
    DestroyRef,
    effect,
    inject,
    InputSignal,
    Signal,
    signal,
    untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ControlContainer, FormControl, TouchedChangeEvent, Validators } from '@angular/forms';

import { filter } from 'rxjs/operators';

import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';

import { DotEditContentStore } from '../../store/edit-content.store';

/**
 * Base class for all wrapper field components that provides common functionality
 * for form control management, validation, and state handling.
 *
 * Note: Child components must define the $field input property.
 */
export abstract class BaseWrapperField<
    TField extends DotCMSContentTypeField = DotCMSContentTypeField
> {
    protected destroyRef = inject(DestroyRef);
    protected controlContainer = inject(ControlContainer);

    /**
     * Optional on purpose. Subclasses only render inside the editor, where the store exists, but
     * parts of this library also compile into the dotcms-binary-field-builder bundle, which has no
     * store at all. Falling back to "not submitted" there costs nothing and cannot throw.
     */
    protected editContentStore = inject(DotEditContentStore, { optional: true });
    /**
     * Parameterised so a wrapper can declare the arm it actually renders. `InputSignal` is
     * invariant, so a subclass narrowing `$field` to, say, `ContentTypeCalendarField` cannot
     * satisfy a base that fixes the whole union. Wrappers that render any field leave it at the
     * default and are unaffected.
     */
    abstract $field: InputSignal<TField>;
    abstract $contentlet: InputSignal<DotCMSContentlet>;

    /**
     * Whether the field should present itself as being in error.
     *
     * Gated on a save or publish having been attempted, NOT on the control's `touched` flag. Blur
     * marks a control touched, so the previous `control.invalid && control.touched` turned an
     * empty required field red the moment the author tabbed out of it — before they had asked for
     * anything to be saved.
     *
     * `control.invalid` is still tracked live by the subscription below, so the error clears as
     * soon as the field holds a valid value, with no second save attempt needed.
     *
     * Computed rather than written, because it has two independent sources: the control's validity
     * and a form-level flag. Setting it from a subscription alone would miss the moment the author
     * presses Save, since that fires no control event.
     */
    $hasError = computed(() => {
        if (!(this.editContentStore?.hasAttemptedSubmit() ?? false)) {
            return false;
        }

        // Read purely as a dependency: it is what makes this recompute when the control's validity
        // changes. The validity itself is read live from the control rather than from a mirrored
        // signal, because the subscription that would populate such a mirror is installed in
        // `afterNextRender`, which does not always run before a field is first asserted on.
        this.$controlRevision();

        return this.formControl?.invalid ?? false;
    });

    /** Bumped on every control event, to give `$hasError` something to depend on. */
    protected $controlRevision = signal(0);

    /**
     * Whether the field is still loading the data it needs before the author can use it (#38884).
     * False unless a wrapper overrides it, usually with {@link loadingOf} over the `viewChild` of
     * the widget that owns the request.
     *
     * Bind it to `dot-card-field`'s `loading`, which marks the field `aria-busy`. This class tells
     * the editor's store about it (see {@link #reportLoading}), so a value the field takes while
     * loading never counts as an author edit.
     */
    protected readonly $isLoading: Signal<boolean> = signal(false).asReadonly();

    /**
     * Whether the field's ready report waits one more task after the render in which its loading
     * ended. Off by default: the widgets that load through a field store (relationship, site or
     * folder, category, file) write their loaded value from a component effect during that render,
     * which Angular always runs before after-render hooks, so ready can be reported right after it.
     *
     * Fields whose value is written by code outside Angular's change detection, possibly a task
     * later, turn it on: a custom field's own page or scripts, TinyMCE and the block editor.
     */
    protected readonly settleLoadingNextTask: boolean = false;

    /** The variable this field reported as loading, until it reports it ready again. */
    #reportedVariable: string | null = null;

    #settleTimeoutId: ReturnType<typeof setTimeout> | undefined;

    constructor() {
        this.#reportLoading();

        afterNextRender(() => {
            const control = this.formControl;
            if (!control) return;

            const updateState = () => {
                this.$controlRevision.update((n) => n + 1);
            };

            // Initial state
            updateState();

            merge(control.valueChanges, control.statusChanges, control.events)
                .pipe(takeUntilDestroyed(this.destroyRef))
                .subscribe(() => {
                    updateState();
                });
        });
    }

    $showLabel = computed(() => {
        const field = this.$field();
        if (!field) return true;

        return field.fieldVariables.find(({ key }) => key === 'hideLabel')?.value !== 'true';
    });

    get isRequired(): boolean {
        // First check the field definition (source of truth)
        const field = this.$field();
        if (field?.required) {
            return true;
        }

        // Fallback to checking the validator (for fields using standard Validators.required)
        const control = this.formControl;
        if (!control) {
            return false;
        }

        return control.hasValidator(Validators.required);
    }

    /**
     * Whether controls that live outside the FormGroup (e.g. the editor-mode dropdown, a
     * standalone ngModel) must be disabled: true whenever the store says the form isn't editable
     * (no permission, permission pending, loading or saving), the same rule the form applies to
     * its controls. `control.disabled` is not a signal, so an OnPush template would not reliably
     * re-check it. False outside the editor.
     */
    protected readonly $isDisabled = computed(
        () => !(this.editContentStore?.isFormEditable?.() ?? true)
    );

    /**
     * Whether the author can't act on the field's own controls: the form isn't editable (see
     * {@link $isDisabled}) or the field is still loading (see {@link $isLoading}).
     */
    protected readonly $isInteractionDisabled = computed(
        () => this.$isDisabled() || this.$isLoading()
    );

    /**
     * Whether the current user has no permission to edit this content (`readOnlyReason` is
     * 'no-permission'). Use it for UI that should disappear for a read-only user but stay put
     * while a save runs, so it doesn't flicker (#38724 R4). False outside the editor.
     */
    protected readonly $hasNoPermission = computed(
        () => this.editContentStore?.readOnlyReason?.() === 'no-permission'
    );

    get isDisabled(): boolean {
        const control = this.formControl;
        if (!control) {
            return false;
        }
        return control.disabled;
    }

    get formControl(): FormControl | null {
        // `$field` is `input.required` on most subclasses but NOT all: custom-field and json-field
        // both declare it with a `null` default, so destructuring it unguarded throws a TypeError
        // rather than yielding "no control". Every caller here and in the subclasses already
        // handles a null control; the getter is what did not.
        const field = this.$field();
        if (!field) {
            return null;
        }

        // `controlContainer.control` is itself nullable — a subclass rendered outside a form
        // directive has no container control to ask.
        return (this.controlContainer.control?.get(field.variable) as FormControl) ?? null;
    }

    /**
     * Keeps the editor's store told whether this field is loading (`withForm.setFieldLoading`).
     *
     * Loading is reported at once. Ready is reported after the render in which loading ended, so the
     * value the field's widget writes as its loading ends is still a load-time write, whatever user
     * event is in flight; with {@link settleLoadingNextTask}, one task after that render. A field
     * destroyed while loading closes its report.
     */
    #reportLoading(): void {
        effect(() => {
            if (this.$isLoading()) {
                untracked(() => this.#openLoadingReport());
            }
        });

        afterRenderEffect(() => {
            if (!this.$isLoading()) {
                untracked(() => this.#closeLoadingReportAfterRender());
            }
        });

        this.destroyRef.onDestroy(() => {
            clearTimeout(this.#settleTimeoutId);
            this.#closeLoadingReport();
        });
    }

    /**
     * Tells the store this field is loading, unless a report is already open; cancels a pending
     * ready report. Outside the editor, with no store, nothing is reported.
     */
    #openLoadingReport(): void {
        clearTimeout(this.#settleTimeoutId);
        const variable = this.$field()?.variable;
        if (!this.editContentStore || this.#reportedVariable || !variable) {
            return;
        }

        this.#reportedVariable = variable;
        this.editContentStore.setFieldLoading(variable, true);
    }

    /**
     * Closes the open report now, or one task later for a field that settles late (see
     * {@link settleLoadingNextTask}).
     */
    #closeLoadingReportAfterRender(): void {
        if (!this.#reportedVariable) {
            return;
        }

        if (!this.settleLoadingNextTask) {
            this.#closeLoadingReport();

            return;
        }

        clearTimeout(this.#settleTimeoutId);
        this.#settleTimeoutId = setTimeout(() => this.#closeLoadingReport());
    }

    /** Closes this field's open loading report, if any. */
    #closeLoadingReport(): void {
        if (!this.#reportedVariable) {
            return;
        }

        this.editContentStore?.setFieldLoading(this.#reportedVariable, false);
        this.#reportedVariable = null;
    }

    get statusChanges$() {
        return this.formControl?.events.pipe(
            takeUntilDestroyed(this.destroyRef),
            filter((event) => event instanceof TouchedChangeEvent)
        );
    }
}
