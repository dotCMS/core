package com.dotmarketing.webdav;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.dotcms.IntegrationTestBase;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.cms.factories.PublicCompanyFactory;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for how {@link DotWebdavHelper#authorizePrincipal(String, String)} treats the
 * answer of the configured pre-authenticator ({@code auth.pipeline.pre}).
 */
public class DotWebdavHelperAuthorizePrincipalTest extends IntegrationTestBase {

    private static final String PASSWORD = "Str0ng-Test-Passw0rd!";

    private static User user;
    private static String login;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();

        user = new UserDataGen()
                .emailAddress("webdav-auth-" + UUIDGenerator.generateUuid() + "@dotcms.test")
                .password(PASSWORD)
                .nextPersisted();

        login = Company.AUTH_TYPE_ID.equals(PublicCompanyFactory.getDefaultCompany().getAuthType())
                ? user.getUserId() : user.getEmailAddress();
    }

    @AfterClass
    public static void cleanup() {
        UserDataGen.remove(user);
    }

    /**
     * Given: a pre-authenticator that rejects the login by returning a failure result, without
     *        throwing.
     * When:  WebDAV authorizes a user who submits that user's correct dotCMS password.
     * Then:  access is still granted. A pre-authenticator's return value alone is not treated as a
     *        denial -- only a thrown exception is (see the next test) -- because a return value can
     *        mean "cannot validate this login here" rather than "this user is denied", and the
     *        password/token check is the actual decision.
     */
    @Test
    public void test_authorizePrincipal_preAuthenticatorFailureReturn_stillChecksPassword() throws Exception {
        final DotWebdavHelper helper = new DotWebdavHelper();

        final User authorized = helper.authorizePrincipal(
                login, PASSWORD, RejectingPreAuthenticator.class.getName());
        assertEquals(user.getUserId(), authorized.getUserId());
    }

    /**
     * Given: a pre-authenticator that throws instead of returning a result.
     * When:  WebDAV authorizes a user who submits that user's correct dotCMS password.
     * Then:  access is denied outright; a thrown exception is an explicit denial, unlike a plain
     *        failure return value.
     */
    @Test
    public void test_authorizePrincipal_preAuthenticatorThrows_deniesAccess() {
        final DotWebdavHelper helper = new DotWebdavHelper();

        assertThrows(DotSecurityException.class, () -> helper.authorizePrincipal(
                login, PASSWORD, ThrowingPreAuthenticator.class.getName()));
    }

    /**
     * Given: a pre-authenticator that lets the login continue.
     * When:  WebDAV authorizes a user with the correct password, and then with a wrong one.
     * Then:  the correct password returns the user and the wrong one is denied.
     */
    @Test
    public void test_authorizePrincipal_preAuthenticatorSuccess_checksPassword() throws Exception {
        final DotWebdavHelper helper = new DotWebdavHelper();

        final User authorized = helper.authorizePrincipal(
                login, PASSWORD, AcceptingPreAuthenticator.class.getName());
        assertEquals(user.getUserId(), authorized.getUserId());

        assertThrows(DotSecurityException.class, () -> helper.authorizePrincipal(
                login, PASSWORD + "-wrong", AcceptingPreAuthenticator.class.getName()));
    }

    /**
     * Given: no pre-authenticator configured.
     * When:  WebDAV authorizes a user with the correct password.
     * Then:  the user is returned, as before.
     */
    @Test
    public void test_authorizePrincipal_noPreAuthenticator_checksPassword() throws Exception {
        final DotWebdavHelper helper = new DotWebdavHelper();

        assertEquals(user.getUserId(),
                helper.authorizePrincipal(login, PASSWORD, null).getUserId());
    }
}
