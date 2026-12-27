import { of } from 'rxjs';

import { inject } from '@angular/core';
import { CanMatchFn } from '@angular/router';

import { catchError } from 'rxjs/operators';

import { DotPropertiesService } from '@dotcms/data-access';
import { FeaturedFlags } from '@dotcms/dotcms-models';

/**
 * Picks the page editor that changes the layout on the page itself when FEATURE_FLAG_UVE_CANVAS is
 * on. When it is off, or cannot be read, the route does not match, so the router goes on to the
 * `edit-page` route below it, with the editor that has a separate Layout screen.
 *
 * It uses the cached flag: the router asks again each time the URL of the editor changes, and an
 * editor must not be swapped for the other one while the user works in it.
 */
export const uveCanvasMatchGuard: CanMatchFn = () =>
    inject(DotPropertiesService)
        .getFeatureFlag(FeaturedFlags.FEATURE_FLAG_UVE_CANVAS)
        .pipe(catchError(() => of(false)));
