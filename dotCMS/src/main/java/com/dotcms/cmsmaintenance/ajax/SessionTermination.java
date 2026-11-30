package com.dotcms.cmsmaintenance.ajax;

import com.dotcms.listeners.SessionMonitor;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import io.vavr.control.Try;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import javax.servlet.http.HttpSession;

/**
 * Ends sessions on behalf of the Maintenance session tools (the DWR {@link UserSessionAjax} and the
 * legacy Kill Session portlet action). Besides invalidating the session, the login tokens issued so
 * far to the session's user (and, for a Login As session, to the administrator behind it) are
 * invalidated, so a browser whose session was killed cannot sign in again with a remember-me
 * cookie it already holds.
 */
public final class SessionTermination {

    private SessionTermination() {
    }

    /**
     * Returns the id of the user a tracked session belongs to, read from the session's
     * {@code USER_ID} attribute, or empty when the session has none or is no longer readable.
     *
     * @param session a tracked session
     * @return the user id, if any
     */
    static Optional<String> sessionUserId(final HttpSession session) {
        return sessionAttribute(session, WebKeys.USER_ID);
    }

    /**
     * Returns the user record a tracked session is listed under: the record of the session's
     * stored user id or, for a login that stores only the {@link User} object, of that copy's id.
     * The session itself is left untouched: resolving its user through
     * {@code PortalUtil.getUser(HttpSession)} would sign out a session whose user is no longer
     * usable, which removes the ids the kill tools need to invalidate that user's login tokens.
     *
     * @param session a tracked session
     * @param userAPI supplies the user API the record is read with
     * @return the user the session is listed under, or empty when the session names no user or the
     *         record no longer exists
     */
    public static Optional<User> sessionUser(final HttpSession session,
                                             final Supplier<UserAPI> userAPI) {
        return sessionUserId(session)
                .or(() -> Try.of(() -> session.getAttribute(WebKeys.USER))
                        .toJavaOptional()
                        .filter(User.class::isInstance)
                        .map(stored -> ((User) stored).getUserId())
                        .filter(UtilMethods::isSet))
                .flatMap(userId -> Try.of(() -> userAPI.get().loadUserById(userId))
                        .toJavaOptional());
    }

    /**
     * Returns the ids of the users whose login tokens must be invalidated when the session ends:
     * the session's user and, for a Login As session, the administrator behind it. The anonymous
     * user is never among them: it is the shared record unauthenticated requests run as, it holds
     * no login token, and its row must not be touched by a session kill.
     *
     * @param session a tracked session
     * @return the user ids, possibly empty
     */
    static Set<String> loginUserIds(final HttpSession session) {
        final Set<String> userIds = new LinkedHashSet<>();
        sessionUserId(session).ifPresent(userIds::add);
        sessionAttribute(session, WebKeys.PRINCIPAL_USER_ID).ifPresent(userIds::add);
        userIds.removeIf(UserAPI.CMS_ANON_USER_ID::equalsIgnoreCase);
        return userIds;
    }

    /**
     * Invalidates the login tokens of the session's users and then ends the session. The tokens go
     * first: when that step fails, the session is left as it was and the failure reaches the
     * caller, who can try again. The users are handled as one unit, so a failure changes none of
     * them.
     *
     * @param session the session to end
     * @param userAPI supplies the user API the tokens are invalidated with
     * @throws DotDataException the login tokens could not be invalidated; the session was left
     *                          untouched
     */
    public static void end(final HttpSession session, final Supplier<UserAPI> userAPI)
            throws DotDataException {
        invalidateLoginTokens(loginUserIds(session), userAPI);
        try {
            SessionMonitor.end(session);
        } catch (final IllegalStateException e) {
            // the session ended on its own in the meantime; it has been forgotten, the outcome is the same
            Logger.debug(SessionTermination.class, () -> "The session to end had already ended");
        }
    }

    /**
     * Invalidates the login tokens issued so far to the given users, in one transaction.
     *
     * @param userIds the users whose login tokens to invalidate
     * @param userAPI supplies the user API the tokens are invalidated with
     * @throws DotDataException the tokens of one of the users could not be invalidated; nothing was
     *                          changed
     */
    static void invalidateLoginTokens(final Set<String> userIds, final Supplier<UserAPI> userAPI)
            throws DotDataException {
        try {
            LocalTransaction.wrap(() -> {
                for (final String userId : userIds) {
                    userAPI.get().invalidateLoginTokens(userId);
                }
            });
        } catch (final DotSecurityException e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }

    private static Optional<String> sessionAttribute(final HttpSession session, final String name) {
        return Try.of(() -> session.getAttribute(name))
                .toJavaOptional()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(UtilMethods::isSet);
    }
}
