package com.dotcms.inference.rest;

import com.dotcms.inference.model.InferenceError;
import com.liferay.portal.model.User;
import org.junit.Test;

import javax.ws.rs.core.Response;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Who {@link InferenceAuthentication#admitted(User, Supplier)} lets call {@code /api/inference/v1}
 * once dotCMS has resolved the caller.
 *
 * <p>The session cookie is for back-end users only: a front-end user (a site visitor with an
 * account) needs a token, as before session auth was added, so a visitor cannot spend the site's
 * AI budget from a page of the site with the cookie their browser already holds. A token
 * authenticates either kind of user, unchanged.</p>
 */
public class InferenceAuthenticationTest {

    /**
     * Given a back-end user resolved from a logged-in session, with no token on the request
     * When the caller is checked
     * Then they are admitted, without the token being looked at
     */
    @Test
    public void test_admitted_backendSession_isAdmitted() {
        final User backend = user("backend-1", true);
        final AtomicInteger tokenReads = new AtomicInteger();

        final Optional<User> admitted = InferenceAuthentication.admitted(backend, () -> {
            tokenReads.incrementAndGet();
            return null;
        });

        assertEquals(Optional.of(backend), admitted);
        assertEquals("a back-end caller is admitted whatever their credential", 0, tokenReads.get());
    }

    /**
     * Given a front-end user resolved from a logged-in session, with no token on the request
     * When the caller is checked
     * Then they are refused
     */
    @Test
    public void test_admitted_frontendSession_isRefused() {
        final User frontend = user("frontend-1", false);

        assertTrue(InferenceAuthentication.admitted(frontend, () -> null).isEmpty());
    }

    /**
     * Given a front-end user resolved from a session while the request's token names someone else
     * When the caller is checked
     * Then they are refused: the session cannot borrow another user's token
     */
    @Test
    public void test_admitted_frontendSessionWithAnotherUsersToken_isRefused() {
        final User frontend = user("frontend-1", false);
        final User someoneElse = user("frontend-2", false);

        assertTrue(InferenceAuthentication.admitted(frontend, () -> someoneElse).isEmpty());
    }

    /**
     * Given a front-end user authenticated by their own token
     * When the caller is checked
     * Then they are admitted, as before session auth was added
     */
    @Test
    public void test_admitted_frontendToken_isAdmitted() {
        final User frontend = user("frontend-1", false);
        final User sameUserByToken = user("frontend-1", false);

        assertEquals(Optional.of(frontend),
                InferenceAuthentication.admitted(frontend, () -> sameUserByToken));
    }

    /**
     * Given a back-end user authenticated by their own token
     * When the caller is checked
     * Then they are admitted
     */
    @Test
    public void test_admitted_backendToken_isAdmitted() {
        final User backend = user("backend-1", true);

        assertEquals(Optional.of(backend),
                InferenceAuthentication.admitted(backend, () -> backend));
    }

    /**
     * Given no resolved caller
     * When the caller is checked
     * Then nobody is admitted
     */
    @Test
    public void test_admitted_noCaller_isRefused() {
        assertTrue(InferenceAuthentication.admitted(null, () -> null).isEmpty());
    }

    /**
     * Given a refused caller
     * When the refusal is built
     * Then it is a 401 in the standard error shape, and says a front-end user needs a token
     */
    @Test
    public void test_authenticationRequired_isStandard401() {
        final InferenceError error = InferenceAuthentication.authenticationRequired();

        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), error.httpStatus());
        assertEquals("invalid_request_error", error.type());
        assertTrue(error.message(), error.message().contains("front-end user"));
    }

    /**
     * A user with this id, back-end or not.
     *
     * @param userId  the user's id
     * @param backend whether the user has the back-end role
     * @return the mocked user
     */
    private static User user(final String userId, final boolean backend) {
        final User user = mock(User.class);
        when(user.getUserId()).thenReturn(userId);
        when(user.isBackendUser()).thenReturn(backend);
        return user;
    }
}
