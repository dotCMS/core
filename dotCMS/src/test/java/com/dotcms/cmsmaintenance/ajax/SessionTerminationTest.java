package com.dotcms.cmsmaintenance.ajax;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dotmarketing.business.UserAPI;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import javax.servlet.http.HttpSession;
import org.junit.Test;

/**
 * Unit tests for the parts of {@link SessionTermination} that decide whose login tokens a session
 * kill invalidates and how a session is listed. The token invalidation itself runs in a database
 * transaction and is checked on a running instance.
 */
public class SessionTerminationTest {

    private static HttpSession session(final String userId, final String principalUserId) {
        final HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(WebKeys.USER_ID)).thenReturn(userId);
        when(session.getAttribute(WebKeys.PRINCIPAL_USER_ID)).thenReturn(principalUserId);
        return session;
    }

    /**
     * Method to test: {@link SessionTermination#loginUserIds(HttpSession)}
     * Should: return the session's user and the administrator behind a Login As session
     */
    @Test
    public void loginUserIds_includesUserAndLoginAsPrincipal() {
        final Set<String> expected = new LinkedHashSet<>();
        expected.add("dotcms.org.2");
        expected.add("dotcms.org.1");
        assertEquals(expected, SessionTermination.loginUserIds(session("dotcms.org.2", "dotcms.org.1")));
    }

    /**
     * Method to test: {@link SessionTermination#loginUserIds(HttpSession)}
     * Should: never return the anonymous user, which holds no login token
     */
    @Test
    public void loginUserIds_skipsAnonymous() {
        assertTrue(SessionTermination.loginUserIds(session("anonymous", null)).isEmpty());
        assertEquals(Collections.singleton("dotcms.org.1"),
                SessionTermination.loginUserIds(session("Anonymous", "dotcms.org.1")));
    }

    /**
     * Method to test: {@link SessionTermination#loginUserIds(HttpSession)}
     * Should: ignore blank and non-string attributes, and a session that can no longer be read
     */
    @Test
    public void loginUserIds_ignoresBlankAndUnreadable() {
        assertTrue(SessionTermination.loginUserIds(session(" ", null)).isEmpty());
        final HttpSession ended = mock(HttpSession.class);
        when(ended.getAttribute(WebKeys.USER_ID)).thenThrow(new IllegalStateException("ended"));
        assertTrue(SessionTermination.loginUserIds(ended).isEmpty());
    }

    /**
     * Method to test: {@link SessionTermination#sessionUser(HttpSession, java.util.function.Supplier)}
     * Should: list the session under the stored record without touching the session
     */
    @Test
    public void sessionUser_readsStoredRecordAndLeavesSessionAlone() throws Exception {
        final User stored = new User();
        stored.setUserId("dotcms.org.2");
        final UserAPI userAPI = mock(UserAPI.class);
        when(userAPI.loadUserById("dotcms.org.2")).thenReturn(stored);
        final HttpSession session = session("dotcms.org.2", null);

        final Optional<User> user = SessionTermination.sessionUser(session, () -> userAPI);

        assertTrue(user.isPresent());
        assertEquals("dotcms.org.2", user.get().getUserId());
        verify(session, org.mockito.Mockito.never()).invalidate();
        verify(session, org.mockito.Mockito.never()).removeAttribute(org.mockito.ArgumentMatchers.anyString());
    }

    /**
     * Method to test: {@link SessionTermination#sessionUser(HttpSession, java.util.function.Supplier)}
     * Should: fall back to the id of a stored User copy, and return empty when the record is gone
     */
    @Test
    public void sessionUser_fallsBackToStoredCopyAndHandlesMissingRecord() throws Exception {
        final User copy = new User();
        copy.setUserId("dotcms.org.3");
        final HttpSession session = session(null, null);
        when(session.getAttribute(WebKeys.USER)).thenReturn(copy);
        final UserAPI userAPI = mock(UserAPI.class);
        when(userAPI.loadUserById("dotcms.org.3")).thenThrow(new com.dotmarketing.business.NoSuchUserException("gone"));

        assertFalse(SessionTermination.sessionUser(session, () -> userAPI).isPresent());
        verify(userAPI).loadUserById("dotcms.org.3");
    }

    /**
     * Method to test: {@link SessionTermination#sessionUser(HttpSession, java.util.function.Supplier)}
     * Should: return empty for a session that names no user
     */
    @Test
    public void sessionUser_emptyWhenSessionNamesNoUser() {
        final UserAPI userAPI = mock(UserAPI.class);
        assertFalse(SessionTermination.sessionUser(session(null, null), () -> userAPI).isPresent());
        verifyNoInteractions(userAPI);
    }
}
