import { computed, Signal } from '@angular/core';

/**
 * The rendered height of a single-line `pInputText`: its vertical padding twice, one line of
 * text (1.4em) and its 1px top and bottom borders, the same sum the category field uses. A
 * skeleton standing in for an input takes this height, so the field does not move when the real
 * control replaces it.
 */
export const INPUT_TEXT_HEIGHT = 'calc(var(--p-form-field-padding-y) * 2 + 1.4em + 2px)';

/** A field widget that loads data first; `$isLoading` must end on failure too. */
export interface DotFieldLoadable {
    readonly $isLoading: Signal<boolean>;
}

/** Whether any rendered widget (a wrapper's `viewChild` queries) is loading. */
export function loadingOf(...widgets: Signal<DotFieldLoadable | undefined>[]): Signal<boolean> {
    return computed(() => widgets.some((widget) => widget()?.$isLoading() ?? false));
}
