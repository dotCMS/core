import { signalMethod } from '@ngrx/signals';

import { DOCUMENT } from '@angular/common';
import {
    afterNextRender,
    Component,
    computed,
    DestroyRef,
    effect,
    forwardRef,
    inject,
    input,
    NgZone,
    Renderer2,
    viewChild
} from '@angular/core';
import { FormControl, NG_VALUE_ACCESSOR, ReactiveFormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DatePicker, DatePickerModule } from 'primeng/datepicker';

import {
    ContentTypeCalendarField,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSFieldTypes,
    DotSystemTimezone
} from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import {
    CALENDAR_OPTIONS_PER_TYPE,
    convertServerTimeToUtc,
    createUtcDateAtMidnight,
    extractDateComponents,
    getCurrentServerTime,
    processExistingValue,
    processFieldDefaultValue
} from './calendar-field.util';

import { CALENDAR_FIELD_TYPES_WITH_TIME } from '../../../../models/dot-edit-content-field.constant';
import { BaseControlValueAccessor } from '../../../shared/base-control-value-accesor';

/**
 * DotEditContentCalendarFieldComponent
 *
 * A reusable form field component that handles date, time, and datetime inputs.
 * Supports different calendar types:
 * - Calendar Field (date)
 * - Time Field (time)
 * - Datetime Field (date and time)
 *
 * Features:
 * - User-centric timezone handling
 * - Configurable field types
 * - Accessibility support
 * - Form integration
 * - Clear timezone information display
 * - Default value support (field.defaultValue):
 *   - "now": Uses current server time
 *   - Fixed date: Parses and uses server timezone
 *   - Empty: No default value
 */
@Component({
    selector: 'dot-calendar-field',
    imports: [ButtonModule, DatePickerModule, ReactiveFormsModule, DotMessagePipe],
    templateUrl: 'calendar-field.component.html',
    // `relative` anchors the visually hidden `.sr-only` name/timezone spans to the field; without
    // it they resolve against the document and stretch the page below the form.
    host: { class: 'block relative' },
    providers: [
        {
            provide: NG_VALUE_ACCESSOR,
            useExisting: forwardRef(() => DotCalendarFieldComponent),
            multi: true
        }
    ]
})
export class DotCalendarFieldComponent extends BaseControlValueAccessor<number | null> {
    /**
     * The field configuration (required).
     * Determines the type of calendar field (date, time, datetime).
     */
    $field = input.required<ContentTypeCalendarField>({ alias: 'field' });

    /**
     * Whether the field has an error.
     */
    $hasError = input.required<boolean>({ alias: 'hasError' });

    /**
     * The system timezone (optional).
     * Used to display server timezone information to the user.
     * Alias: utcTimezone
     */
    $systemTimezone = input<DotSystemTimezone | null>(null, { alias: 'utcTimezone' });

    /**
     * The content type (optional).
     * Used to determine if the field is a date or time field.
     * Alias: contentType
     */
    $contentType = input<DotCMSContentType | null>(null, { alias: 'contentType' });

    /**
     * The contentlet being edited, or null while creating one.
     * Alias: contentlet
     */
    $contentlet = input<DotCMSContentlet | null>(null, { alias: 'contentlet' });

    /**
     * Whether the contentlet already exists, which is what separates "no value yet" from
     * "the author emptied this".
     *
     * Both reach the field as `null`, so without this the default re-populates a field the
     * author deliberately cleared the moment the content is reopened — the clear does not
     * survive a reload. `inode` is the same signal the store uses to choose between
     * `initializeExistingContent` and `initializeNewContent`.
     */
    $isExistingContent = computed(() => !!this.$contentlet()?.inode);

    /** Id of the hidden node carrying the field's name, for the accessible-name list. */
    $nameId = computed(() => `calendar-name-${this.$field().variable}`);

    /** Id of the hidden node naming the timezone, or null when there is nothing to announce. */
    $timezoneDescriptionId = computed(() =>
        this.$showFooterTimezone() ? `calendar-tz-${this.$field().variable}` : null
    );

    /**
     * The input's accessible name: the field's name, then the timezone when there is one.
     *
     * `aria-labelledby` REPLACES the accessible name rather than adding to it, so pointing it at
     * the timezone alone would announce the input as "Eastern Time (GMT-5)" with no field name —
     * on exactly the fields this feature targets. The name has to be part of the list.
     *
     * It has to be an id list, not `aria-label` plus something: PrimeNG forwards `ariaLabelledBy`
     * to the real `<input>` (primeng-datepicker.mjs:3298) but exposes no `ariaDescribedBy`, and
     * an `aria-label` set on `<p-datepicker>` lands on the host, which is not the element that
     * takes focus — verified, the input's own `aria-label` is null.
     */
    $inputLabelledBy = computed(() => {
        const timezoneId = this.$timezoneDescriptionId();

        return timezoneId ? `${this.$nameId()} ${timezoneId}` : this.$nameId();
    });

    // Store last value to reprocess when timezone becomes available
    private lastUtcValue: number | null = null;

    readonly #renderer = inject(Renderer2);
    readonly #document = inject(DOCUMENT);
    readonly #ngZone = inject(NgZone);

    /** Removes the listeners {@link onOverlayShow} adds; empty while the popup is closed. */
    #overlayListeners: (() => void)[] = [];

    /**
     * The internal form control for the calendar field.
     */
    internalFormControl = new FormControl<Date | null>(null);

    constructor() {
        super();
        // Reprocess existing values when timezone becomes available
        effect(() => {
            const systemTimezone = this.$systemTimezone();
            const fieldType = this.$field().fieldType;

            // If timezone is now available and we have a stored value, reprocess it
            if (systemTimezone && this.lastUtcValue !== null) {
                const displayValue = processExistingValue(
                    this.lastUtcValue,
                    fieldType,
                    systemTimezone
                );
                this.internalFormControl.setValue(displayValue);
            }
        });

        // Forces one extra change-detection pass over the picker after the first render.
        //
        // PrimeNG gates the clear control on a DOM read — `showClear && !$disabled() &&
        // inputfieldViewChild?.nativeElement?.value` (primeng 21.1.3,
        // primeng-datepicker.mjs:3322) — and `inputfieldViewChild` is a NON-static view query
        // (`viewQueries: [{ propertyName: "inputfieldViewChild", first: true, ... }]`, no
        // `static: true`), so it is still unresolved while that condition is first evaluated.
        // The condition therefore reads `undefined` on the first pass.
        //
        // `writeControlValue` does call `cd.markForCheck()` (:3262) — this is NOT a missing-
        // markForCheck bug, so do not go looking for one on the next PrimeNG bump. Marking a
        // view that has already been refreshed in the current cycle only takes effect on the
        // next cycle, and on the load path no next cycle comes: a saved contentlet renders its
        // value with no way to clear it until the author happens to focus the field.
        //
        // `afterNextRender` is the hook that matches a first-render race: it runs once and is
        // torn down with the component, so there is no deferred callback left to fire against a
        // destroyed view. If a later write ever turns out to need this too, replace it with an
        // effect AND say so here — the claim and the mechanism must stay in step.
        //
        // Caveat: `$picker().cd` reaches into the `ChangeDetectorRef` that PrimeNG's
        // `BaseComponent` injects. It is public, so this compiles, but it is not part of the
        // documented DatePicker API — nothing will warn us if it moves.
        afterNextRender(() => this.$picker()?.cd.detectChanges());

        inject(DestroyRef).onDestroy(() => this.onOverlayClose());

        this.handleDisabledChange(this.$isDisabled);
        this.handleChangeValue(this.$value);
    }

    /**
     * The configuration for the field type.
     * Computed based on the field type.
     */
    $fieldTypeConfig = computed(() => {
        // No assertion needed: the input is a ContentTypeCalendarField, so `fieldType` is
        // already one of the three calendar types the config is keyed by.
        const fieldType = this.$field().fieldType;

        return CALENDAR_OPTIONS_PER_TYPE[fieldType];
    });

    /**
     * Whether the picker footer states the timezone the value is interpreted in.
     *
     * Only the two types that carry a time. A date is the same calendar day in every zone, so
     * naming one beside a Date-only picker tells the author nothing — decided explicitly in the
     * issue's refinement table. Absent too when the timezone has not loaded, so the footer never
     * renders an empty slot.
     */
    $showFooterTimezone = computed(() => {
        const fieldType = this.$field().fieldType;

        return (
            CALENDAR_FIELD_TYPES_WITH_TIME.includes(fieldType) && !!this.$systemTimezone()?.label
        );
    });

    /**
     * The picker instance: the constructor's effect drives its change detection when a value
     * arrives (see there). Optional rather than required — the effect can run before the view
     * exists.
     */
    $picker = viewChild(DatePicker);

    /**
     * Whether the footer action can be trusted to resolve against the server's clock.
     *
     * `getCurrentServerTime` branches on `!systemTimezone?.id` and falls back to reading the
     * browser's UTC components as local time. That was harmless while its only caller was
     * `$defaultDate`, which merely positions the calendar on open — but the footer action
     * *persists* what it returns, so on a non-UTC server that fallback commits an instant off by
     * the browser's offset, with nothing on screen to hint at it (the timezone label is hidden in
     * exactly this state). A server explicitly on UTC is a different case and stays enabled: there
     * the branch is correct, not a fallback.
     */
    $canResolveServerTime = computed(() => !!this.$systemTimezone()?.id);

    /**
     * Message key for the footer action: a time-only field jumps to "now", the two that carry
     * a date jump to "today".
     */
    $footerActionLabel = computed(() =>
        this.$fieldTypeConfig().timeOnly
            ? 'edit.content.form.field.calendar.now'
            : 'edit.content.form.field.calendar.today'
    );

    $isExpireDateField = computed(() => {
        const contentType = this.$contentType();
        const field = this.$field();
        return contentType?.expireDateVar === field.variable;
    });

    /**
     * Computed property for the default date when calendar opens (navigation only)
     * Shows current server time without affecting the form value
     */
    $defaultDate = computed(() => {
        return getCurrentServerTime(this.$systemTimezone());
    });

    /**
     * Handles calendar value changes from user selection
     * Converts the selected date appropriately based on field type
     */
    onCalendarChange(selectedDate: Date | null): void {
        if (!selectedDate) {
            this.internalFormControl.setValue(null);
            this.onChange(null);
            this.onTouched();
            return;
        }

        const systemTimezone = this.$systemTimezone();
        const fieldType = this.$field().fieldType;

        // Extract date/time components from user selection
        const { year, month, date, hours, minutes, seconds } = extractDateComponents(selectedDate);

        // Create display value (what user sees in the input)
        const displayValue = new Date(year, month, date, hours, minutes, seconds);

        // Create form value based on field type
        let formValue: Date;

        if (fieldType === DotCMSFieldTypes.DATE) {
            // For date-only fields: UTC midnight represents "the date" globally
            formValue = createUtcDateAtMidnight(year, month, date);
        } else if (fieldType === DotCMSFieldTypes.TIME) {
            // For time-only fields: preserve time components but use consistent date base (today)
            // This ensures time is stored consistently regardless of date
            const today = new Date();
            const timeInServerTz = new Date(
                today.getFullYear(),
                today.getMonth(),
                today.getDate(),
                hours,
                minutes,
                seconds
            );
            formValue = convertServerTimeToUtc(timeInServerTz, systemTimezone);
        } else {
            // For datetime fields: convert server timezone selection to UTC for storage
            formValue = convertServerTimeToUtc(displayValue, systemTimezone);
        }

        // Update internal display value (what user sees)
        this.internalFormControl.setValue(displayValue);

        // Send numeric timestamp to the parent form control for consistent storage
        this.onChange(formValue.getTime());
        this.onTouched();
    }

    /**
     * Listens, while the popup is open, for what PrimeNG's own handlers miss.
     *
     * **Scroll.** The popup is appended to `body`, so when the form scrolls the input moves and
     * the popup does not. PrimeNG hides it on scroll, but it fades out where the input used to be,
     * visibly detached from it (#38965). Re-aligning on every scroll keeps it on the input for as
     * long as it is on screen, fade included. Capture phase on the document, because scroll does
     * not bubble and the element that scrolls depends on where the form is hosted (side panel or
     * full page). Not `appendTo="self"`, the way Multi Select avoids this: inside the form the
     * popup is clipped by the form's scroll container, and the calendar is tall enough that when
     * it opens upwards its month navigation ends up out of sight.
     *
     * **Escape.** PrimeNG closes the popup on Escape only when the key is pressed on its input or
     * on one of its controls. Clicking a day moves focus to the page, so the next Escape left the
     * calendar open and went to the side panel instead (#38965). This closes it from anywhere, as
     * Multi Select's overlay does with its own window listener. The side panel stands down while
     * the popup is above it, and marks the key handled, so `defaultPrevented` is not checked here:
     * it would skip exactly the Escape this is for.
     */
    onOverlayShow(): void {
        this.onOverlayClose();
        // Outside Angular's zone: these fire on every scroll and keystroke while the popup is open,
        // and only an Escape that closes it needs change detection (see #closeOnEscape).
        this.#overlayListeners = this.#ngZone.runOutsideAngular(() => [
            this.#renderer.listen(this.#document, 'scroll', () => this.$picker()?.alignOverlay(), {
                capture: true,
                passive: true
            }),
            this.#renderer.listen('window', 'keydown', (event: KeyboardEvent) =>
                this.#closeOnEscape(event)
            )
        ]);
    }

    /**
     * Removes the listeners {@link onOverlayShow} added. PrimeNG emits `onClose` once the popup
     * has finished fading out, so the popup follows its input until it is gone.
     */
    onOverlayClose(): void {
        this.#overlayListeners.forEach((remove) => remove());
        this.#overlayListeners = [];
    }

    /**
     * Closes the popup on Escape and puts focus back on the input, which is what PrimeNG does when
     * the key reaches its own controls.
     *
     * @param event any keydown on the page while the popup is open
     */
    #closeOnEscape(event: KeyboardEvent): void {
        const picker = this.$picker();

        if (event.key === 'Escape' && picker?.overlayVisible) {
            this.#ngZone.run(() => picker.hideOverlay());
        }
    }

    /**
     * Forwards the footer button's keydown to the picker, restoring the overlay's own keyboard
     * behaviour.
     *
     * Every control PrimeNG renders inside the panel is wired with
     * `(keydown)="onContainerButtonKeydown($event)"`, including the two stock footer buttons this
     * template replaces. The panel root binds only `(click)`, so that per-control binding is the
     * only place the overlay's keyboard handling lives: Escape (focus back to the input, close the
     * overlay) and Tab (`trapFocus`, since `focusTrap` defaults to true). Replacing the footer
     * without forwarding the event leaves focus able to walk straight out of the body-appended
     * overlay, and Escape doing nothing.
     *
     * @param event the keyboard event from the footer action
     */
    onFooterButtonKeydown(event: KeyboardEvent): void {
        this.$picker()?.onContainerButtonKeydown(event);
    }

    /**
     * Fills the field with the current moment, as the SERVER sees it.
     *
     * Deliberately does not use the `todayCallback` PrimeNG hands to the button-bar template:
     * that callback reads `new Date()`, the browser's clock, which on a server in another
     * timezone resolves to the wrong calendar day. Routing through `onCalendarChange` also
     * means the per-type UTC conversion stays in one place rather than being duplicated here.
     */
    setCurrentServerDateTime(): void {
        this.onCalendarChange(getCurrentServerTime(this.$systemTimezone()));
    }

    readonly handleDisabledChange = signalMethod<boolean>((isDisabled) => {
        if (isDisabled) {
            this.internalFormControl.disable();
        } else {
            this.internalFormControl.enable();
        }
    });

    readonly handleChangeValue = signalMethod<number | null>((utcValue) => {
        // Store the value for reprocessing when timezone is available
        this.lastUtcValue = utcValue;

        if (utcValue !== null && utcValue !== undefined) {
            // Process existing value from form/backend (numeric timestamp)
            const displayValue = processExistingValue(
                utcValue,
                this.$field().fieldType,
                this.$systemTimezone()
            );

            this.internalFormControl.setValue(displayValue);
        } else {
            // A default belongs to content being created. On a contentlet that already exists,
            // an empty field is a value the author chose — re-applying the default here is what
            // made clearing fail to survive a save and reopen (FR-017).
            const defaultResult = this.$isExistingContent()
                ? null
                : processFieldDefaultValue(this.$field(), this.$systemTimezone());

            if (defaultResult) {
                // Use displayValue directly - no conversion needed for default values
                this.internalFormControl.setValue(defaultResult.displayValue);

                // Store pending default value to apply when onChange is registered
                this.onChange(defaultResult.formValue.getTime());
            } else {
                this.internalFormControl.setValue(null);
            }
        }
    });
}
