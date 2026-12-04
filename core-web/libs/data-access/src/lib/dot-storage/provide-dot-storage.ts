import {
    DestroyRef,
    EnvironmentProviders,
    inject,
    makeEnvironmentProviders,
    provideAppInitializer
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { Auth, LoginService } from '@dotcms/dotcms-js';

import { setDotStorageContext } from './dot-storage.core';

/**
 * Sets the storage context from what `LoginService` reports. `user` is the person actually
 * signed in, also during Login As; `loginAsUser` (the impersonated user) is never used.
 */
function applyAuth(auth: Auth | null | undefined): void {
    setDotStorageContext({
        userId: auth?.user?.userId ?? null,
        loginAs: auth?.isLoginAs === true
    });
}

/**
 * Connects dot-storage to the signed-in user for the whole app. Register it once in the app's
 * providers.
 *
 * At startup it takes the user `LoginService` already knows, if any, and then follows every
 * later sign-in, sign-out and Login As change. `auth$` doesn't replay its last value, so the
 * current `auth` is read first.
 */
export function provideDotStorage(): EnvironmentProviders {
    return makeEnvironmentProviders([
        provideAppInitializer(() => {
            const loginService = inject(LoginService);
            const destroyRef = inject(DestroyRef);

            if (loginService.auth) {
                applyAuth(loginService.auth);
            }

            loginService.auth$.pipe(takeUntilDestroyed(destroyRef)).subscribe(applyAuth);
        })
    ]);
}
