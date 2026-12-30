import { SpectatorHost, createHostFactory, mockProvider } from '@openng/spectator/vitest';
import { firstValueFrom } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Component } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';

import { DatePicker } from 'primeng/datepicker';

import { DotMessageService } from '@dotcms/data-access';
import {
    CalendarFieldTypes,
    ContentTypeCalendarField,
    DotCMSClazzes,
    DotCMSContentlet,
    DotCMSContentType,
    DotCMSContentTypeField,
    DotCMSDataTypes,
    DotCMSFieldTypes,
    DotSystemTimezone
} from '@dotcms/dotcms-models';

import { DotCalendarFieldComponent } from './calendar-field.component';
import { convertServerTimeToUtc } from './calendar-field.util';

import { CONTENT_TYPE_MOCK, DATE_FIELD_MOCK } from '../../../../utils/mocks';

/**
 * Host for the calendar field, which is a ControlValueAccessor and therefore has to be
 * driven through a real reactive form rather than by setting inputs directly.
 */
@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Assigned by Spectator through hostProps, never in a constructor.
    formGroup!: FormGroup;
    field!: DotCMSContentTypeField;
    utcTimezone: DotSystemTimezone | null = null;
    contentType: DotCMSContentType | null = null;
    contentlet: DotCMSContentlet | null = null;
    hasError = false;
}

describe('DotCalendarFieldComponent', () => {
    let spectator: SpectatorHost<DotCalendarFieldComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotCalendarFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            mockProvider(DotMessageService, {
                get: vi.fn().mockImplementation((key: string) => key)
            })
        ]
    });

    /** Offset chosen so the server can sit on a different calendar day than the runner. */
    const MOCK_TIMEZONE: DotSystemTimezone = {
        id: 'America/New_York',
        label: 'Eastern Time (GMT-5)',
        offset: -18000000
    };

    const CONTENT_TYPE_WITHOUT_EXPIRE = {
        ...CONTENT_TYPE_MOCK,
        expireDateVar: undefined
    };

    const TEMPLATE = `<form [formGroup]="formGroup">
        <dot-calendar-field
            [field]="field"
            [hasError]="hasError"
            [formControlName]="field.variable"
            [utcTimezone]="utcTimezone"
            [contentType]="contentType"
            [contentlet]="contentlet" />
    </form>`;

    /** The class each calendar field type carries, so a built field keeps the two paired. */
    const CALENDAR_CLAZZES = {
        [DotCMSFieldTypes.DATE]: DotCMSClazzes.DATE,
        [DotCMSFieldTypes.DATE_AND_TIME]: DotCMSClazzes.DATE_AND_TIME,
        [DotCMSFieldTypes.TIME]: DotCMSClazzes.TIME
    } as const;

    /**
     * Builds the host with a single control of the given field type.
     *
     * The field is a `ContentTypeCalendarField`: its `clazz` and `dataType` follow its
     * `fieldType`, which is what the component's input is typed as. A `field` override is
     * applied after `fieldType`, as before, so it decides the final type.
     *
     * @param fieldType which of the three calendar types to render
     * @param value initial value of the form control, as a UTC timestamp
     * @param overrides field/timezone/contentType overrides for the case under test
     */
    const buildHost = (
        fieldType: CalendarFieldTypes,
        value: number | null = null,
        overrides: Partial<MockFormComponent> = {}
    ): SpectatorHost<DotCalendarFieldComponent, MockFormComponent> => {
        const merged = { ...DATE_FIELD_MOCK, fieldType, ...overrides.field };
        const finalType = merged.fieldType as CalendarFieldTypes;
        const field = {
            ...merged,
            fieldType: finalType,
            clazz: CALENDAR_CLAZZES[finalType],
            dataType: DotCMSDataTypes.DATE
        } as ContentTypeCalendarField;

        return createHost(TEMPLATE, {
            hostProps: {
                formGroup: new FormGroup({
                    [field.variable]: new FormControl(value)
                }),
                field,
                utcTimezone: MOCK_TIMEZONE,
                contentType: CONTENT_TYPE_WITHOUT_EXPIRE,
                contentlet: null,
                hasError: false,
                ...overrides
            }
        });
    };

    /** All three types, for the assertions that must hold identically across them. */
    const ALL_TYPES = [
        DotCMSFieldTypes.DATE,
        DotCMSFieldTypes.TIME,
        DotCMSFieldTypes.DATE_AND_TIME
    ] as const;

    /** A value the picker will render into the input, so the clear control becomes eligible. */
    const A_VALUE = new Date(2026, 3, 9, 9, 33).getTime();

    /**
     * The clear control as the user meets it. Queried by test id, the repo convention; that it
     * is a real focusable button — rather than the bare <svg> PrimeNG renders by default — is
     * asserted separately (FR-007a).
     */
    const queryClearControl = (): HTMLElement | null =>
        spectator.query('[data-testid="calendar-clear-button"]');

    /**
     * One host change-detection pass, then a microtask turn, then another pass.
     *
     * Deliberately NOT the DatePicker's own detector. An earlier version of this helper called
     * `picker.cd.detectChanges()`, which turned these tests green while the real app was broken:
     * on the load path nothing supplies that pass, so a saved contentlet rendered its value with
     * no way to clear it. The component now schedules the pass itself in a microtask; the test
     * only has to let that microtask run, the same turn the browser gives it.
     */
    const settle = async (): Promise<void> => {
        spectator.detectChanges();
        await Promise.resolve();
        spectator.detectChanges();
    };

    /**
     * Opens the picker overlay. The overlay is appended to `body`, so it lives outside the
     * fixture and has to be queried through the document rather than through Spectator.
     *
     * This is the one place that drives the picker's own detector on purpose, and it is not the
     * pattern `settle()` was rewritten to avoid: `showOverlay()` is called on the instance rather
     * than through a real click, so nothing marks the OnPush picker dirty the way a user
     * interaction would. It stands in for the click, not for a pass the component owes.
     */
    const openPicker = (): void => {
        const picker = spectator.query(DatePicker);
        picker?.showOverlay();
        spectator.detectChanges();
        picker?.cd.detectChanges();
    };

    /** Queries inside the open overlay panel, which Spectator's own queries cannot reach. */
    const queryInOverlay = (selector: string): HTMLElement | null =>
        document.querySelector(`.p-datepicker-panel ${selector}`);

    /**
     * Opens the picker and resolves once it has emitted `onShow`, which is when the field adds
     * its scroll and Escape listeners. PrimeNG's motion waits a frame before the popup enters, so
     * the test waits for the event itself rather than for a guessed delay.
     */
    const openAndShow = async (): Promise<DatePicker> => {
        const picker = spectator.query(DatePicker);

        if (!picker) {
            throw new Error('The DatePicker was not rendered');
        }

        const shown = firstValueFrom(picker.onShow);
        openPicker();
        await shown;

        return picker;
    };

    afterEach(() => {
        // The body-appended overlay outlives the fixture; left behind it would leak into the
        // next test's document queries.
        document.querySelectorAll('.p-datepicker-panel').forEach((panel) => panel.remove());
    });

    // One host per test: Spectator's createHost instantiates the TestBed, so it cannot be
    // called twice in the same `it`.
    it.each([...ALL_TYPES])('should build the harness for a %s field', async (fieldType) => {
        spectator = buildHost(fieldType);
        spectator.detectChanges();

        expect(spectator.component).toBeTruthy();
    });

    /**
     * On open, PrimeNG writes the input's width as an inline `min-width` on the popup's wrapper
     * (the `p-motion` element around `.p-datepicker-panel`), so a full-width field produced a
     * full-width calendar (#37958). The field hands that wrapper a `min-w-0!` class through
     * PrimeNG's pass-through (`pt.motion.root`); an `!important` class wins over the inline
     * value, so the popup keeps the date picker's own width. Which rule wins needs a real
     * stylesheet and is checked in the browser; here we pin that the class reaches the wrapper.
     */
    describe('Popup width', () => {
        it.each([...ALL_TYPES])(
            'should not let the %s popup stretch to the input width',
            (fieldType) => {
                spectator = buildHost(fieldType);
                spectator.detectChanges();

                openPicker();

                const wrapper = document.querySelector('.p-datepicker-panel')?.parentElement;

                expect(wrapper?.tagName).toBe('P-MOTION');
                expect(wrapper).toHaveClass('min-w-0!');
            }
        );
    });

    /**
     * The pickers close as PrimeNG's do by default (#38965): picking a day closes a Date and a
     * Date and Time picker, and a Time picker, which has no days, stays open while its arrows
     * are pressed, until a click outside. PrimeNG hides the popup 150 ms after the click, hence
     * the fake-timer advance.
     */
    describe('Closing on a day pick (#38965)', () => {
        beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] }));
        afterEach(() => vi.useRealTimers());

        const pickADay = async (): Promise<void> => {
            const day = queryInOverlay(
                'td:not(.p-datepicker-other-month) span[data-date]:not(.p-disabled)'
            );
            spectator.click(day as HTMLElement);
            await vi.advanceTimersByTimeAsync(200);
            spectator.detectChanges();
        };

        it('should close the Date picker once a day is picked', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            spectator.detectChanges();
            openPicker();

            await pickADay();

            expect(spectator.query(DatePicker)?.overlayVisible).toBe(false);
        });

        it('should close the Date and Time picker once a day is picked', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            spectator.detectChanges();
            openPicker();

            await pickADay();

            expect(spectator.query(DatePicker)?.overlayVisible).toBe(false);
        });

        it('should keep the Time picker open while its arrows are pressed', async () => {
            spectator = buildHost(DotCMSFieldTypes.TIME);
            spectator.detectChanges();
            openPicker();

            const hourUp = queryInOverlay(
                '.p-datepicker-hour-picker .p-datepicker-increment-button'
            ) as HTMLElement;
            spectator.dispatchMouseEvent(hourUp, 'mousedown');
            spectator.dispatchMouseEvent(hourUp, 'mouseup');
            await vi.advanceTimersByTimeAsync(200);
            spectator.detectChanges();

            expect(spectator.query(DatePicker)?.overlayVisible).toBe(true);
        });
    });

    /**
     * The input stretches across the field, like every other input in the form (#37465 FR-001).
     * PrimeNG stretches it in fluid mode, through these two classes; the pixel width is checked
     * in the browser.
     */
    describe('Input width', () => {
        it.each([...ALL_TYPES])('should stretch the %s input to the field width', (fieldType) => {
            spectator = buildHost(fieldType);
            spectator.detectChanges();

            expect(spectator.query('p-datepicker')).toHaveClass('p-datepicker-fluid');
            expect(spectator.query(`#${DATE_FIELD_MOCK.variable}`)).toHaveClass(
                'p-inputtext-fluid'
            );
        });
    });

    /**
     * The popup lives in `body`, so the form scrolling under it left it behind: PrimeNG hides it
     * on scroll, but it faded out where the input used to be (#38965). The field re-aligns it on
     * every scroll until it has closed. Scroll does not bubble; the field listens in the capture
     * phase, which is why dispatching on any element reaches it.
     */
    describe('Popup follows its input on scroll (#38965)', () => {
        it.each([...ALL_TYPES])(
            'should re-align the %s popup to its input when the form scrolls',
            async (fieldType) => {
                spectator = buildHost(fieldType);
                spectator.detectChanges();
                const picker = await openAndShow();
                const alignOverlay = vi.spyOn(picker, 'alignOverlay');

                spectator.hostElement.dispatchEvent(new Event('scroll'));

                expect(alignOverlay).toHaveBeenCalledTimes(1);
            }
        );

        it('should stop following the scroll once the popup has closed', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            spectator.detectChanges();
            const picker = await openAndShow();
            const alignOverlay = vi.spyOn(picker, 'alignOverlay');

            spectator.triggerEventHandler(DatePicker, 'onClose', document.createElement('div'));
            spectator.hostElement.dispatchEvent(new Event('scroll'));

            expect(alignOverlay).not.toHaveBeenCalled();
        });
    });

    /**
     * PrimeNG closes the popup on Escape only when the key is pressed on its own input or
     * controls. Clicking a day moves focus to the page, so the next Escape reached the side
     * panel's handler instead and the calendar stayed open (#38965). Multi Select's overlay hears
     * Escape on the window; the calendar now does the same.
     */
    describe('Escape from outside the picker (#38965)', () => {
        const pressEscapeOnPage = (): void => {
            document.body.dispatchEvent(
                new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
            );
            spectator.detectChanges();
        };

        it.each([...ALL_TYPES])(
            'should close the %s popup and return focus to its input',
            async (fieldType) => {
                spectator = buildHost(fieldType);
                spectator.detectChanges();
                const picker = await openAndShow();
                expect(picker?.overlayVisible).toBe(true);

                pressEscapeOnPage();

                expect(picker?.overlayVisible).toBe(false);
                expect(document.activeElement).toBe(
                    document.getElementById(DATE_FIELD_MOCK.variable)
                );
            }
        );

        it('should still close the popup when the side panel has already claimed the key', async () => {
            // The side panel's handler marks Escape handled while an overlay sits above it, so
            // the field must not skip an event whose default is prevented.
            spectator = buildHost(DotCMSFieldTypes.DATE);
            spectator.detectChanges();
            await openAndShow();
            const claim = (event: Event) => event.preventDefault();
            document.addEventListener('keydown', claim);

            pressEscapeOnPage();
            document.removeEventListener('keydown', claim);

            expect(spectator.query(DatePicker)?.overlayVisible).toBe(false);
        });
    });

    describe('Error state (#38724)', () => {
        it('should mark the PrimeNG DatePicker invalid through its own input when the field has an error', () => {
            // PrimeNG first: the DatePicker's `invalid` input draws the error border, no custom CSS.
            spectator = buildHost(DotCMSFieldTypes.DATE, null, { hasError: true });
            spectator.detectChanges();

            expect(spectator.query(DatePicker)?.invalid()).toBe(true);
        });

        it('should not mark it invalid without an error', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            spectator.detectChanges();

            expect(spectator.query(DatePicker)?.invalid()).toBeFalsy();
        });
    });

    describe('Default value versus an explicit clear (FR-017)', () => {
        const NOW_DEFAULT = { ...DATE_FIELD_MOCK, defaultValue: 'now' } as DotCMSContentTypeField;

        // A contentlet that exists has an inode — the same signal the store uses to decide
        // between initializeExistingContent and initializeNewContent.
        const SAVED = { inode: 'abc-123', identifier: 'def-456' } as DotCMSContentlet;

        it('should apply the default on NEW content, which is what a default is for', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, {
                field: NOW_DEFAULT,
                contentlet: null
            });
            await settle();

            expect(
                spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable)?.value
            ).not.toBeNull();
        });

        // The load path the author actually hits: cleared, saved empty, reopened. Both arrive at
        // the component as `null`, so without the contentlet the two are indistinguishable and
        // the default silently overwrites a value the author deliberately removed.
        it('should NOT re-apply the default to an existing contentlet stored empty', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, {
                field: NOW_DEFAULT,
                contentlet: SAVED
            });
            await settle();

            expect(
                spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable)?.value
            ).toBeNull();
            expect(spectator.component.internalFormControl.value).toBeNull();
        });
    });

    describe('Timezone reaches assistive technology (FR-008b)', () => {
        /**
         * What a screen reader would read out for the input. PrimeNG exposes no
         * `ariaDescribedBy`, so the timezone is wired through `ariaLabelledBy`, which it forwards
         * to the real <input> — the element that takes focus, and the only one assistive
         * technology consults here.
         */
        /**
         * The input's accessible name as a screen reader would compute it: every id in
         * `aria-labelledby`, resolved and joined. PrimeNG exposes no `ariaDescribedBy`, and
         * `aria-labelledby` REPLACES the name rather than adding to it, so the field's own name
         * has to be in the list — which the last tests here guard.
         */
        const accessibleName = (): string | null => {
            const input = spectator.query(`#${DATE_FIELD_MOCK.variable}`);
            const ids = (input?.getAttribute('aria-labelledby') ?? '').split(' ').filter(Boolean);

            if (!ids.length) {
                return null;
            }

            return ids
                .map((id) => document.getElementById(id)?.textContent?.trim() ?? '')
                .join(' ')
                .trim();
        };

        it.each([DotCMSFieldTypes.DATE_AND_TIME, DotCMSFieldTypes.TIME])(
            'should describe the %s input with the timezone, without opening the picker',
            (fieldType) => {
                spectator = buildHost(fieldType);
                spectator.detectChanges();

                expect(accessibleName()).toContain(MOCK_TIMEZONE.label);
            }
        );

        it('should not announce a timezone on a Date-only input', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            spectator.detectChanges();

            expect(accessibleName()).not.toContain(MOCK_TIMEZONE.label);
        });

        it('should not announce a timezone when it has not resolved', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, { utcTimezone: null });
            spectator.detectChanges();

            expect(accessibleName()).not.toContain(MOCK_TIMEZONE.label);
        });

        // aria-labelledby replaces the accessible name, so adding the timezone to it can silently
        // take the field's name away — on exactly the fields this feature targets. The name must
        // survive on every type, with and without a timezone.
        it.each([...ALL_TYPES])(
            'should keep the field name in the accessible name of a %s field',
            (fieldType) => {
                spectator = buildHost(fieldType);
                spectator.detectChanges();

                expect(accessibleName()).toContain(DATE_FIELD_MOCK.name);
            }
        );

        it('should keep the field name when no timezone has resolved', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, { utcTimezone: null });
            spectator.detectChanges();

            expect(accessibleName()).toContain(DATE_FIELD_MOCK.name);
        });
    });

    describe('Clear control on the field (US1)', () => {
        // T005 — FR-006
        it.each([...ALL_TYPES])(
            'should NOT render a clear control on an empty %s field',
            async (fieldType) => {
                spectator = buildHost(fieldType, null);
                await settle();

                expect(queryClearControl()).toBeNull();
            }
        );

        // T006 — FR-005
        it.each([...ALL_TYPES])(
            'should render a clear control on a %s field holding a value',
            async (fieldType) => {
                spectator = buildHost(fieldType, A_VALUE);
                await settle();

                expect(queryClearControl()).not.toBeNull();
            }
        );

        // T007 — FR-006
        it('should NOT render a clear control when the control is disabled, despite holding a value', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, A_VALUE);
            await settle();

            spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable)?.disable();
            await settle();

            expect(queryClearControl()).toBeNull();
        });

        // T008 — FR-007
        it('should empty the value and mark the control touched and dirty when cleared', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, A_VALUE);
            await settle();

            const control = spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable);
            expect(control?.value).toBe(A_VALUE);

            spectator.click(queryClearControl() as HTMLElement);
            await settle();

            expect(control?.value).toBeNull();
            expect(spectator.component.internalFormControl.value).toBeNull();
            expect(control?.touched).toBe(true);
            expect(control?.dirty).toBe(true);
        });

        // T009 — FR-007a. The part PrimeNG does not provide: its default clear icon is a bare
        // <svg> with a click handler — unfocusable, unnamed, unreachable by keyboard.
        it('should expose the clear control as a focusable button with an accessible name', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, A_VALUE);
            await settle();

            const clear = queryClearControl();

            expect(clear?.tagName).toBe('BUTTON');
            expect(clear?.getAttribute('type')).toBe('button');
            expect(clear?.getAttribute('aria-label')).toBeTruthy();
        });

        it('should clear the value when the clear button is activated from the keyboard', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, A_VALUE);
            await settle();

            const control = spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable);
            const clear = queryClearControl() as HTMLButtonElement;

            clear.focus();
            expect(document.activeElement).toBe(clear);

            // A native button turns Enter/Space into a click; asserting the click path from a
            // focused element is what proves it is reachable without a mouse.
            clear.click();
            await settle();

            expect(control?.value).toBeNull();
        });

        // T058 — FR-018 and the "Clearing a field that carries a default value" edge case.
        // Only reachable because FR-005 made clearing available on every field type; before
        // this feature only the expire-date field had a clear control. `handleChangeValue`'s
        // null branch re-applies `processFieldDefaultValue` and pushes it back out through
        // `onChange`, so an explicit clear must not be mistaken for an unpopulated field.
        it.each(['now', '2026-04-09 09:33:00'])(
            'should stay empty after clearing a field whose defaultValue is %s',
            async (defaultValue) => {
                spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, {
                    field: { ...DATE_FIELD_MOCK, defaultValue } as DotCMSContentTypeField
                });
                await settle();

                const control = spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable);

                // The default populates the field on open, which is what makes it clearable.
                expect(control?.value).not.toBeNull();
                expect(queryClearControl()).not.toBeNull();

                spectator.click(queryClearControl() as HTMLElement);
                await settle();

                expect(control?.value).toBeNull();
                expect(spectator.component.internalFormControl.value).toBeNull();
                expect(queryClearControl()).toBeNull();
            }
        );

        // T010 — FR-007
        it('should leave a required field empty and invalid when cleared', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, A_VALUE, {
                field: { ...DATE_FIELD_MOCK, required: true } as DotCMSContentTypeField
            });
            await settle();

            const control = spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable);
            control?.setValidators(Validators.required);
            control?.updateValueAndValidity();

            spectator.click(queryClearControl() as HTMLElement);
            await settle();

            expect(control?.value).toBeNull();
            expect(control?.invalid).toBe(true);
        });
    });

    describe('Picker footer — timezone (US2)', () => {
        // T018 — FR-008
        it('should show the timezone in the picker footer for a Date-and-Time field', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            const timezone = queryInOverlay('[data-testid="calendar-field-timezone"]');

            expect(timezone).not.toBeNull();
            expect(timezone?.textContent).toContain(MOCK_TIMEZONE.label);
        });

        // T019 — FR-008
        it('should show the timezone in the picker footer for a Time field', () => {
            spectator = buildHost(DotCMSFieldTypes.TIME);
            openPicker();

            const timezone = queryInOverlay('[data-testid="calendar-field-timezone"]');

            expect(timezone).not.toBeNull();
            expect(timezone?.textContent).toContain(MOCK_TIMEZONE.label);
        });

        // T020 — FR-008a. A date carries no time, so the zone it would be read in is not a fact
        // the author needs. Decided explicitly in the issue's refinement table.
        it('should NOT show the timezone in the picker footer for a Date field', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            openPicker();

            expect(queryInOverlay('[data-testid="calendar-field-timezone"]')).toBeNull();
        });

        it('should render the timezone as non-interactive text, not a control', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            const timezone = queryInOverlay('[data-testid="calendar-field-timezone"]');

            expect(timezone?.tagName).not.toBe('BUTTON');
            expect(timezone?.tagName).not.toBe('A');
            expect(timezone?.getAttribute('tabindex')).toBeNull();
        });
    });

    describe('Picker footer — Today / Now (US3)', () => {
        // 02:00 UTC on 9 April. New York is then still on 8 April, 22:00 — so every assertion
        // below can tell the server's calendar day apart from the runner's.
        const FAKE_NOW_UTC = new Date('2026-04-09T02:00:00.000Z');
        const SERVER_DAY = 8;
        const SERVER_HOUR = 22;

        beforeEach(() => {
            // Only Date is faked: faking timers wholesale interferes with zone.js scheduling.
            vi.useFakeTimers({ toFake: ['Date'] });
            vi.setSystemTime(FAKE_NOW_UTC);
        });

        afterEach(() => {
            vi.useRealTimers();
        });

        /**
         * The inner <button> of the p-button, not its host element: clicking the host does not
         * fire `onClick`, it just bubbles to the document and PrimeNG closes the overlay — which
         * looks like the handler ran and did the wrong thing.
         */
        const queryActionButton = (): HTMLElement | null =>
            queryInOverlay('[data-testid="calendar-field-today-button"] button');

        const controlValue = (): number | null =>
            spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable)?.value ?? null;

        // T033 — FR-011
        it.each([
            [DotCMSFieldTypes.DATE, 'edit.content.form.field.calendar.today'],
            [DotCMSFieldTypes.DATE_AND_TIME, 'edit.content.form.field.calendar.today'],
            [DotCMSFieldTypes.TIME, 'edit.content.form.field.calendar.now']
        ])('should label the footer action from the %s key', (fieldType, expectedKey) => {
            spectator = buildHost(fieldType);
            openPicker();

            expect(queryActionButton()?.textContent).toContain(expectedKey);
        });

        // T038 — FR-015. Clearing is the on-field X now; a second way to do it in the footer
        // is the redundancy this feature removes.
        it.each([...ALL_TYPES])(
            'should render exactly one footer action and no Clear button on a %s field',
            (fieldType) => {
                spectator = buildHost(fieldType);
                openPicker();

                const buttons = document.querySelectorAll('.p-datepicker-buttonbar button');

                expect(buttons).toHaveLength(1);
                expect(document.querySelector('.p-datepicker-clear-button')).toBeNull();
            }
        );

        // T034 + T035 — FR-012, FR-013, FR-017. The regression guard against reading the
        // browser's clock: on a Date-only field the stored value is UTC midnight of the
        // SERVER's day, which here differs from the runner's.
        it('should set the server calendar day, not the browser one, on a Date field', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE);
            openPicker();

            spectator.click(queryActionButton() as HTMLElement);
            await settle();

            expect(controlValue()).toBe(Date.UTC(2026, 3, SERVER_DAY, 0, 0, 0));
        });

        // T035 — FR-012. Date and time takes both halves from the server clock, so round-tripping
        // it back to UTC lands on the instant we faked.
        it('should set the server date AND time on a Date-and-Time field', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            spectator.click(queryActionButton() as HTMLElement);
            await settle();

            expect(spectator.component.internalFormControl.value?.getDate()).toBe(SERVER_DAY);
            expect(spectator.component.internalFormControl.value?.getHours()).toBe(SERVER_HOUR);
            expect(controlValue()).toBe(FAKE_NOW_UTC.getTime());
        });

        // T035 — FR-012
        it('should set the server time on a Time-only field', async () => {
            spectator = buildHost(DotCMSFieldTypes.TIME);
            openPicker();

            spectator.click(queryActionButton() as HTMLElement);
            await settle();

            expect(spectator.component.internalFormControl.value?.getHours()).toBe(SERVER_HOUR);

            // Not just "a value": the TIME branch keeps the server's time against TODAY's date, so
            // a regression storing the right hour on the wrong date base would slip past a null
            // check. Derived through the same conversion production uses — building the expected
            // instant with a bare `new Date(...)` would read it in the RUNNER's zone, which passes
            // wherever that zone happens to match MOCK_TIMEZONE and fails everywhere else (CI runs
            // on UTC).
            const today = new Date();
            const expected = convertServerTimeToUtc(
                new Date(
                    today.getFullYear(),
                    today.getMonth(),
                    today.getDate(),
                    SERVER_HOUR,
                    FAKE_NOW_UTC.getUTCMinutes(),
                    FAKE_NOW_UTC.getUTCSeconds()
                ),
                MOCK_TIMEZONE
            );
            expect(controlValue()).toBe(expected.getTime());
        });

        // FR-015b — symmetric with FR-007a for the clear control. p-button renders a native
        // button, but nothing pinned that, and an icon-only or div-based footer action would
        // satisfy every other criterion while being unreachable without a mouse.
        it('should expose the footer action as a focusable button with an accessible name', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            const btn = queryActionButton() as HTMLButtonElement;

            expect(btn.tagName).toBe('BUTTON');
            btn.focus();
            expect(document.activeElement).toBe(btn);
            expect(btn.textContent?.trim()).toBeTruthy();
        });

        // The behavioural half of the same requirement. Being a focusable, named button is not
        // enough: PrimeNG wires every control it renders inside the panel with
        // `(keydown)="onContainerButtonKeydown($event)"`, and the panel root binds only (click),
        // so replacing the footer without forwarding the event silently removes Escape and the
        // focus trap from the overlay. This is the assertion that catches that.
        it('should close the picker and restore focus when Escape is pressed on the footer action', () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            const picker = spectator.query(DatePicker);
            expect(picker?.overlayVisible).toBe(true);

            const btn = queryActionButton() as HTMLButtonElement;
            btn.focus();
            btn.dispatchEvent(
                new KeyboardEvent('keydown', { key: 'Escape', which: 27, bubbles: true })
            );
            spectator.detectChanges();

            expect(picker?.overlayVisible).toBe(false);
            expect(document.activeElement).toBe(document.getElementById(DATE_FIELD_MOCK.variable));
        });

        // oidacra's finding: the footer action stayed clickable in exactly the state where the
        // timezone label is hidden, and `getCurrentServerTime` then falls back to reading the
        // browser's UTC components as local time — persisting an instant off by the browser's
        // offset, silently. No test covered the timezone-unavailable state at all.
        describe('when the system timezone has not resolved', () => {
            it('should render no timezone text in the footer', () => {
                spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, { utcTimezone: null });
                openPicker();

                expect(queryInOverlay('[data-testid="calendar-field-timezone"]')).toBeNull();
            });

            it.each([...ALL_TYPES])(
                'should disable the footer action on a %s field',
                (fieldType) => {
                    spectator = buildHost(fieldType, null, { utcTimezone: null });
                    openPicker();

                    expect((queryActionButton() as HTMLButtonElement).disabled).toBe(true);
                }
            );

            it('should keep the footer action enabled when the server is explicitly on UTC', () => {
                // Not a fallback: on a UTC server that branch of getCurrentServerTime is correct.
                spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME, null, {
                    utcTimezone: { id: 'UTC', label: 'Coordinated Universal Time (UTC)', offset: 0 }
                });
                openPicker();

                expect((queryActionButton() as HTMLButtonElement).disabled).toBe(false);
            });
        });

        // T036 — FR-014
        it('should mark the control touched and dirty after using the footer action', async () => {
            spectator = buildHost(DotCMSFieldTypes.DATE_AND_TIME);
            openPicker();

            spectator.click(queryActionButton() as HTMLElement);
            await settle();

            const control = spectator.hostComponent.formGroup.get(DATE_FIELD_MOCK.variable);

            expect(control?.touched).toBe(true);
            expect(control?.dirty).toBe(true);
        });

        // T037 — FR-014a.
        // The footer action never closes the picker: it sets the value without going through
        // PrimeNG's day click, so PrimeNG's close-on-pick (#38965) does not apply
        // and the overlay stays open until the author clicks outside it.
        it.each([...ALL_TYPES])(
            'should leave the picker open after the footer action on a %s field',
            async (fieldType) => {
                spectator = buildHost(fieldType);
                openPicker();

                spectator.click(queryActionButton() as HTMLElement);
                await settle();

                expect(spectator.query(DatePicker)?.overlayVisible).toBe(true);
            }
        );
    });
});
