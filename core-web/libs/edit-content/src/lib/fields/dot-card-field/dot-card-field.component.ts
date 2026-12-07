import {
    afterRenderEffect,
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    effect,
    ElementRef,
    inject,
    input,
    untracked
} from '@angular/core';

import { DotEditContentStore } from '../../store/edit-content.store';

/**
 * The shell every field in the new Edit Contentlet renders inside.
 *
 * The wrapper is the global `.field` from `apps/dotcms-ui/src/style.css`, not a hand-rolled
 * `flex flex-col gap-2`: the editor's root form now carries `.form`, so the global system supplies
 * the layout, the label typography and the hint/error colours that this library used to restate
 * or simply go without.
 *
 * The component survives that adoption because it provides three things the global system does not:
 * the `field-error-marker` anchor the form scrolls to, hiding an empty footer so a field with
 * neither hint nor error leaves no phantom gap, and telling assistive technology that a field is
 * mandatory.
 *
 * The label is projected as a `<label dotCardFieldLabel>` rather than an element of its own, so it
 * lands as a **direct child** of `.field` — which is what `.form .field > label` requires.
 */
@Component({
    selector: 'dot-card-field',
    template: `
        @if ($hasError()) {
            <div class="field-error-marker"></div>
        }

        <div class="field" [attr.aria-busy]="$loading() || null">
            <ng-content select="label[dotCardFieldLabel]" />
            <ng-content select="dot-card-field-content" />
            <ng-content select="dot-card-field-footer" />
        </div>
    `,
    styles: [
        `
            :host ::ng-deep dot-card-field-footer:empty {
                display: none;
            }
        `
    ],
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotCardFieldComponent {
    $hasError = input.required<boolean>({ alias: 'hasError' });

    /**
     * Whether the content type marks this field mandatory.
     *
     * Drives `aria-required` on the projected control. The red asterisk cannot do that job: it is
     * `::after` content, deliberately outside the label's accessible name so screen readers do not
     * announce "star" — which leaves assistive technology with nothing at all unless the control
     * states it.
     */
    $isRequired = input<boolean>(false, { alias: 'isRequired' });

    /**
     * Whether the field is still loading the data it needs before the author can use it (#38884):
     * related items, sites and folders, selected categories, the stored file, the editor's
     * settings, or a custom field's page.
     *
     * Marks the field `aria-busy` and tells the store the field is loading, so a value it takes
     * meanwhile never counts as an author edit (see `withForm.setFieldLoading`). The visual loading
     * state (skeleton or glass) and blocking interaction are the field's own job, since only the
     * field knows what its control looks like.
     */
    $loading = input<boolean>(false, { alias: 'loading' });

    readonly #el = inject(ElementRef<HTMLElement>);

    /** Absent where the field renders outside the editor (no form state to keep). */
    readonly #store = inject(DotEditContentStore, { optional: true });

    /** The variable this field reported as loading, until it reports it ready again. */
    #reportedVariable: string | null = null;

    #settleTimeoutId: ReturnType<typeof setTimeout> | undefined;

    constructor() {
        // Loading starts at once. Ready is reported one task later: a field writes the value it
        // loaded in the same change detection that ends its loading (the relationship rows, the
        // selected categories, the preselected site), and that write must still count as
        // load-time, whatever user event is in flight.
        effect(() => {
            const loading = this.$loading();
            untracked(() => (loading ? this.#reportLoading() : this.#reportReadySoon()));
        });

        inject(DestroyRef).onDestroy(() => {
            clearTimeout(this.#settleTimeoutId);
            this.#reportReady();
        });

        // afterRenderEffect rather than a template binding: the control is projected content this
        // component never declares. Re-runs whenever `isRequired` changes, so a conditionally-
        // required field stays honest.
        //
        // It is REACTIVE, not per-render: it fires when a tracked signal changes, so a control
        // that mounts in a later change-detection pass without one changing is never visited.
        // That is currently unreachable, and the reason is worth stating because it is a
        // coincidence of two facts, not a guarantee of this code:
        //
        //   - every field that mounts its control late (@defer: category, file, custom/iframe)
        //     exposes it as `role="group"`, and ARIA does not define aria-required on `group`;
        //   - every field that CAN carry aria-required either renders its control synchronously
        //     in its own template, or sets the attribute itself (radio's `radiogroup`,
        //     host-folder's `combobox`) rather than relying on this effect.
        //
        // Give a deferred composite widget an eligible role — listbox, combobox, tree — and this
        // silently stops marking it. Set the attribute in that widget's own template, as radio
        // and host-folder do, rather than widening this effect.
        afterRenderEffect(() => {
            const required = this.$isRequired();
            const host = this.#el.nativeElement as HTMLElement;
            const content = host.querySelector('dot-card-field-content');
            // The label's `for` is the declared association, so it is the authority on WHICH
            // element is the field's control. Taking the first focusable descendant instead marks
            // the wrong one on any field whose widget puts a control ahead of the real one — Text
            // Area and WYSIWYG both render an editor-mode dropdown above their textarea.
            const target = host.querySelector('label[dotCardFieldLabel]')?.getAttribute('for');
            // Only the element the label points at, never a guess. `[id="..."]` rather than
            // `#id` + CSS.escape, because the value is a content type variable that may start with
            // a digit, and CSS.escape is not available in every environment this runs in.
            //
            // Falling back to "the first focusable descendant" was tried and removed: Text Area and
            // WYSIWYG both render an editor-mode dropdown above their real control, so the fallback
            // marked the dropdown as the mandatory field. A field whose `for` resolves to nothing
            // has a broken label association — a defect to fix in that field, not to paper over by
            // marking whichever element happens to come first.
            const control = target ? content?.querySelector(`[id="${target}"]`) : null;

            if (!control) {
                return;
            }

            if (required) {
                control.setAttribute('aria-required', 'true');
            } else {
                control.removeAttribute('aria-required');
            }
        });
    }

    /**
     * Tells the store this field is loading, unless a report is already open. The variable comes
     * from the editor's `[data-field-variable]` wrapper; outside the editor nothing is reported.
     */
    #reportLoading(): void {
        clearTimeout(this.#settleTimeoutId);
        if (!this.#store || this.#reportedVariable) {
            return;
        }

        const variable = (this.#el.nativeElement as HTMLElement)
            .closest('[data-field-variable]')
            ?.getAttribute('data-field-variable');

        if (variable) {
            this.#reportedVariable = variable;
            this.#store.setFieldLoading(variable, true);
        }
    }

    /**
     * Reports the field ready after the current task, so the value it writes as its loading ends
     * is still a load-time write. Loading again before then cancels it.
     */
    #reportReadySoon(): void {
        if (!this.#reportedVariable) {
            return;
        }

        clearTimeout(this.#settleTimeoutId);
        this.#settleTimeoutId = setTimeout(() => this.#reportReady());
    }

    /**
     * Closes this field's open loading report, if any.
     */
    #reportReady(): void {
        if (!this.#reportedVariable) {
            return;
        }

        this.#store?.setFieldLoading(this.#reportedVariable, false);
        this.#reportedVariable = null;
    }
}
