import { EMPTY, throwError } from 'rxjs';

import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject, Injector } from '@angular/core';

import { catchError } from 'rxjs/operators';

import { DOT_KEEP_SESSION_ON_UNAUTHORIZED } from '@dotcms/data-access';
import { HttpCode, LoginService, LOGOUT_URL } from '@dotcms/dotcms-js';
import { WINDOW } from '@dotcms/utils';

/**
 * Signs a signed-in user out when a request answers 401, treating it as an expired session.
 * A request flagged with {@link DOT_KEEP_SESSION_ON_UNAUTHORIZED} gets the 401 back instead,
 * for endpoints that also answer 401 to a signed-in user without access.
 *
 * The redirect goes through the {@link WINDOW} token when one is provided, the global window
 * otherwise.
 */
export const serverErrorInterceptor: HttpInterceptorFn = (req, next) => {
    const injector = inject(Injector);
    const win = inject(WINDOW, { optional: true }) ?? window;

    return next(req).pipe(
        catchError((error: HttpErrorResponse) => {
            if (
                error.status === HttpCode.UNAUTHORIZED &&
                !req.context.get(DOT_KEEP_SESSION_ON_UNAUTHORIZED)
            ) {
                const loginService = injector.get(LoginService);

                if (loginService.auth?.user) {
                    win.location.href = `${LOGOUT_URL}?r=${new Date().getTime()}`;

                    return EMPTY;
                }
            }

            return throwError(() => error);
        })
    );
};
