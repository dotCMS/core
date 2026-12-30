import { computed, Signal } from '@angular/core';

/**
 * The rendered height of a single-line `pInputText`: its vertical padding twice, one line of
 * text (1.4em) and its 1px top and bottom borders, the same sum the category field uses. A
 * skeleton standing in for an input takes this height, so the field does not move when the real
 * control replaces it.
 */
export const INPUT_TEXT_HEIGHT = 'calc(var(--p-form-field-padding-y) * 2 + 1.4em + 2px)';

/**
 * How long (ms) a widget waits for something it does not control (an editor's init, an iframe's
 * page) before it stops loading anyway and reports its first load as failed.
 */
export const FIELD_LOAD_TIMEOUT_MS = 10_000;

/** Shown under a custom field whose template or page did not load. */
export const CUSTOM_FIELD_LOAD_ERROR = 'dot.edit.content.field.loading.custom-field.error';

/** A field widget that loads data first; `$isLoading` must end on failure too. */
export interface DotFieldLoadable {
    readonly $isLoading: Signal<boolean>;
    /**
     * The message key explaining why the first load failed or hung, `null` while it has not.
     * The widget stays usable; the field shows the message under itself.
     */
    readonly $loadError?: Signal<string | null>;
}

/** Whether any rendered widget (a wrapper's `viewChild` queries) is loading. */
export function loadingOf(...widgets: Signal<DotFieldLoadable | undefined>[]): Signal<boolean> {
    return computed(() => widgets.some((widget) => widget()?.$isLoading() ?? false));
}

/** The first load error among the rendered widgets (a wrapper's `viewChild` queries), if any. */
export function loadErrorOf(
    ...widgets: Signal<DotFieldLoadable | undefined>[]
): Signal<string | null> {
    return computed(() => {
        for (const widget of widgets) {
            const error = widget()?.$loadError?.();

            if (error) {
                return error;
            }
        }

        return null;
    });
}
