import { computed, Signal } from '@angular/core';

/**
 * A field widget that loads data before the author can use it (#38884): related items, sites and
 * folders, stored categories, a stored file, an editor's settings, a custom field's page.
 *
 * `$isLoading` must end on success and on failure alike, so a field never stays loading.
 */
export interface DotFieldLoadable {
    readonly $isLoading: Signal<boolean>;
}

/**
 * Whether any of the given widgets is loading. Meant for a wrapper field's `$isLoading`, fed by
 * its `viewChild` queries; a widget that isn't rendered counts as not loading.
 *
 * @param widgets The wrapper's `viewChild` queries for the widgets that can load
 * @returns A signal that is true while any rendered widget is loading
 */
export function loadingOf(...widgets: Signal<DotFieldLoadable | undefined>[]): Signal<boolean> {
    return computed(() => widgets.some((widget) => widget()?.$isLoading() ?? false));
}
