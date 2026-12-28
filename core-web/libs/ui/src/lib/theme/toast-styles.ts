import {
    EnvironmentProviders,
    makeEnvironmentProviders,
    provideEnvironmentInitializer
} from '@angular/core';

import { ToastStyle } from 'primeng/toast';

/**
 * Keeps PrimeNG's toast from filling the console in development.
 *
 * PrimeNG 21 sets the sides a toast is not placed on to `false`. Angular 22 warns about it (NG0318)
 * on each change detection, for every toast on the screen. This makes them `null`, as PrimeNG 22
 * does, so remove it with the upgrade to PrimeNG 22.
 *
 * @returns Providers for the application's config
 */
export function provideToastStylesFix(): EnvironmentProviders {
    return makeEnvironmentProviders([
        provideEnvironmentInitializer(() => {
            // PrimeNG gives every toast this same object
            const styles: { root: (options: { instance: unknown }) => object } = new ToastStyle()
                .inlineStyles;
            const root = styles.root;

            styles.root = (options) =>
                Object.fromEntries(
                    Object.entries(root(options)).map(([side, value]) => [side, value || null])
                );
        })
    ]);
}
