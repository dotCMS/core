import { Location } from '@angular/common';
import {
    DestroyRef,
    EnvironmentProviders,
    inject,
    makeEnvironmentProviders,
    provideAppInitializer
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { Auth, LoginService } from '@dotcms/dotcms-js';

import { dotStorage, setDotStorageContext } from './dot-storage.core';
// Importing DOT_STORAGE also declares core-web's entries before the startup sweep runs. Without
// it, entries used only by lazily loaded screens (such as the UVE palette) would be unknown to
// the sweep, which would delete their saved values on every load.
import { DOT_STORAGE } from './dot-storage.registry';
import { sweepDotStorage } from './dot-storage.sweep';

/**
 * Sets the storage context from what `LoginService` reports. `user` is the person actually
 * signed in, also during Login As; `loginAsUser` (the impersonated user) is never used.
 *
 * A change from one signed-in context to another within the page is Sign In As or Sign Out As,
 * which reloads the page at its address next. That address is handed to the next page load
 * (FR-015a).
 */
function applyAuth(auth: Auth | null | undefined, location: Location): void {
    const userId = auth?.user?.userId ?? null;
    const switched = setDotStorageContext({ userId, loginAs: auth?.isLoginAs === true });

    if (switched && userId !== null) {
        dotStorage.set(DOT_STORAGE.auth.switchAddress, location.path());
    }
}

/**
 * Connects dot-storage to the signed-in user for the whole app. Register it once in the app's
 * providers.
 *
 * At startup it takes the user `LoginService` already knows, if any, and then follows every
 * later sign-in, sign-out and Login As change. `auth$` doesn't replay its last value, so the
 * current `auth` is read first. It then runs the startup sweep once, which deletes `dotcms:`
 * keys that `DOT_STORAGE` no longer declares.
 */
export function provideDotStorage(): EnvironmentProviders {
    return makeEnvironmentProviders([
        provideAppInitializer(() => {
            const loginService = inject(LoginService);
            const destroyRef = inject(DestroyRef);
            const location = inject(Location);

            if (loginService.auth) {
                applyAuth(loginService.auth, location);
            }

            loginService.auth$
                .pipe(takeUntilDestroyed(destroyRef))
                .subscribe((auth) => applyAuth(auth, location));

            sweepDotStorage();
        })
    ]);
}
