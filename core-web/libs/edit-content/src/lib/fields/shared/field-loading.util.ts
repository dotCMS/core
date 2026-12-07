import { computed, Signal } from '@angular/core';

/** A field widget that loads data first; `$isLoading` must end on failure too. */
export interface DotFieldLoadable {
    readonly $isLoading: Signal<boolean>;
}

/** Whether any rendered widget (a wrapper's `viewChild` queries) is loading. */
export function loadingOf(...widgets: Signal<DotFieldLoadable | undefined>[]): Signal<boolean> {
    return computed(() => widgets.some((widget) => widget()?.$isLoading() ?? false));
}
