import {
    EnvironmentProviders,
    makeEnvironmentProviders,
    provideEnvironmentInitializer
} from '@angular/core';

import { ChipStyle } from 'primeng/chip';
import { ToastStyle } from 'primeng/toast';

/** The styles PrimeNG sets on the host of a component, which all its instances share. */
interface HostStyles {
    root: (options: { instance: unknown }) => object;
}

/** Turns the styles that are `false` into `null`, which Angular takes as "not set". */
function clearFalseStyles(styles: HostStyles): void {
    const root = styles.root;

    styles.root = (options) =>
        Object.fromEntries(
            Object.entries(root(options)).map(([name, value]) => [name, value || null])
        );
}

/**
 * Keeps PrimeNG's toast and chip from filling the console in development.
 *
 * PrimeNG 21 sets a style that does not apply, such as the sides a toast is not placed on, to
 * `false`. Angular 22 warns about it (NG0318) on each change detection, for every one on the screen.
 * This makes them `null`, as PrimeNG 22 does, so remove it with the upgrade to PrimeNG 22.
 *
 * @returns Providers for the application's config or for a route. It works on the styles that all
 *   instances share, so from then on it covers the whole page.
 */
export function providePrimeNGStylesFix(): EnvironmentProviders {
    return makeEnvironmentProviders([
        provideEnvironmentInitializer(() => {
            clearFalseStyles(new ToastStyle().inlineStyles);
            clearFalseStyles(new ChipStyle().inlineStyles);
        })
    ]);
}
