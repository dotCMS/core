import { computed, InputSignal, Signal, signal } from '@angular/core';
import { ControlValueAccessor } from '@angular/forms';

import { DotFieldLoadable } from './field-loading.util';

/**
 * Base class for all control value accesor components that provides common functionality
 * for form control management, validation, and state handling.
 *
 * Note: Child components must define the $value and $isDisabled signals.
 */
export abstract class BaseControlValueAccessor<T>
    implements ControlValueAccessor, DotFieldLoadable
{
    $value = signal<T>(null);
    $isDisabled = signal<boolean>(false);

    /**
     * Whether the widget is still loading the data it needs before the author can use it
     * (#38884). False unless a widget that loads overrides it; it must end on success and on
     * failure alike.
     */
    readonly $isLoading: Signal<boolean> = signal(false).asReadonly();

    /**
     * Whether the author can't act on the widget: its control is disabled, or it is still
     * loading. The one rule templates and handlers check before letting the author change the
     * value.
     */
    protected readonly $isInteractionDisabled = computed(
        () => this.$isDisabled() || this.$isLoading()
    );
    abstract $hasError?: InputSignal<boolean>;

    protected onChange: (value: unknown) => void = () => {
        /* no-op */
    };
    protected onTouched: () => void = () => {
        /* no-op */
    };

    /**
     * Registers a callback function that is called when the control's value changes in the UI.
     * This function is passed to the {@link NG_VALUE_ACCESSOR} token.
     *
     * @param fn The callback function to register.
     */
    registerOnChange(fn: (value: string) => void) {
        this.onChange = fn;
    }

    /**
     * Registers a callback function that is called when the control is marked as touched in the UI.
     * This function is passed to the {@link NG_VALUE_ACCESSOR} token.
     *
     * @param fn The callback function to register.
     */
    registerOnTouched(fn: () => void) {
        this.onTouched = fn;
    }

    writeValue(value: T): void {
        this.$value.set(value);
    }

    setDisabledState(isDisabled: boolean): void {
        this.$isDisabled.set(isDisabled);
    }
}
