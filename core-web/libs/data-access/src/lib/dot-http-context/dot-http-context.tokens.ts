import { HttpContextToken } from '@angular/common/http';

/**
 * Set on a request whose 401 means "this signed-in user may not do this" rather than "the
 * session expired". The admin UI signs a signed-in user out on any 401; with this flag the 401
 * is handed back to the caller instead, so it can show an access-denied state.
 *
 * dotCMS answers 401, not 403, when a signed-in user lacks the role or the portlet an endpoint
 * requires, which is why a caller has to tell the two cases apart.
 */
export const DOT_KEEP_SESSION_ON_UNAUTHORIZED = new HttpContextToken<boolean>(() => false);
