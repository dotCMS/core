package com.dotmarketing.webdav;

import static com.dotcms.unittest.TestUtil.upperCaseRandom;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bradmcevoy.http.Auth;
import com.bradmcevoy.http.FileResource;
import com.bradmcevoy.http.FolderResource;
import com.bradmcevoy.http.HttpManager;
import com.bradmcevoy.http.Request;
import com.bradmcevoy.http.Resource;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.auth.providers.jwt.JsonWebTokenUtils;
import com.dotcms.auth.providers.jwt.beans.ApiToken;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FileAssetDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.DotCMSMockRequest;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.cms.factories.PublicCompanyFactory;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.util.FileUtil;
import javax.servlet.http.HttpServletResponse;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import com.dotmarketing.portlets.fileassets.business.FileAsset;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class DotWebdavHelperTest {

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
    }

    private final DotWebdavHelper helper = new DotWebdavHelper();

    /** Address every authentication in these tests is sent from; API tokens are issued from it too. */
    private static final String CLIENT_IP = "192.0.2.10";

    /** Start of every security-log line about a token-based WebDAV authentication decision. */
    private static final String AUDIT_PREFIX = "WebDAV token authentication";

    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<ApiToken> createdTokens = new ArrayList<>();
    private static final List<Host> createdSites = new ArrayList<>();

    /** Removes the tokens and users the authentication tests created. */
    @AfterClass
    public static void cleanup() {
        try {
            createdTokens.forEach(token ->
                    APILocator.getApiTokenAPI().deleteToken(token, APILocator.systemUser()));
            createdTokens.clear();
        } finally {
            createdUsers.forEach(UserDataGen::remove);
            createdUsers.clear();
            removeCreatedSites();
        }
    }

    /** Archives and deletes the sites the listing tests created, with their folders and files. */
    private static void removeCreatedSites() {
        for (final Host site : createdSites) {
            try {
                APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
                APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
            } catch (final Exception e) {
                Logger.warn(DotWebdavHelperTest.class, "Unable to delete test site: " + e.getMessage());
            }
        }
        createdSites.clear();
    }

    private static User newUserWithPassword(final String password) {
        final User user = new UserDataGen().password(password).nextPersisted();
        createdUsers.add(user);
        return user;
    }

    @Test
    public void Test_Get_Folder_Resource_Then_Get_File_Resource() throws IOException, DotDataException, DotSecurityException {
        final SiteDataGen siteDataGen = new SiteDataGen();
        final FolderDataGen folderDataGen = new FolderDataGen();
        final Host host = siteDataGen.nextPersisted();
        final Folder parent = folderDataGen.site(host).nextPersisted();
        final Folder child = folderDataGen.parent(parent).nextPersisted();
        java.io.File file = java.io.File.createTempFile("texto", ".txt");
        FileUtil.write(file, "helloworld");
        FileAssetDataGen fileAssetDataGen = new FileAssetDataGen(child, file);
        fileAssetDataGen.nextPersisted();
        final String folderPath = String.format("http://localhost:8080/webdav/live/1/%s/%s/",host.getName(),parent.getName());
        final Resource folderResource = helper.getResourceFromURL(folderPath);
        Assert.assertNotNull(folderResource);
        Assert.assertTrue(folderResource instanceof FolderResource);
        final String fileResourcePath = String.format("http://localhost:8080/webdav/live/1/%s/%s/%s/%s",host.getName(),parent.getName(),child.getName(),file.getName());
        final Resource fileResource = helper.getResourceFromURL(fileResourcePath);
        Assert.assertNotNull(fileResource);
        Assert.assertTrue(fileResource instanceof FileResource);
    }


    @Test
    public void Test_Get_Folder_Resource_Then_Get_File_Resource_Shuffled_Casing() throws IOException, DotDataException, DotSecurityException {
        final SiteDataGen siteDataGen = new SiteDataGen();
        final FolderDataGen folderDataGen = new FolderDataGen();
        final Host host = siteDataGen.nextPersisted();
        final Folder parent = folderDataGen.site(host).nextPersisted();
        final Folder child = folderDataGen.parent(parent).nextPersisted();
        java.io.File file = java.io.File.createTempFile("texto", ".txt");
        FileUtil.write(file, "helloworld");
        FileAssetDataGen fileAssetDataGen = new FileAssetDataGen(child, file);
        fileAssetDataGen.nextPersisted();
        final String folderPath = upperCaseRandom(String.format("http://localhost:8080/webdav/live/1/%s/%s/",host.getName(),parent.getName()), 8);

        final Resource folderResource = helper.getResourceFromURL(folderPath);
        Assert.assertNotNull(folderResource);
        Assert.assertTrue(folderResource instanceof FolderResource);
        final String fileResourcePath = upperCaseRandom(String.format("http://localhost:8080/webdav/live/1/%s/%s/%s/%s",host.getName(),parent.getName(),child.getName(),file.getName()),8);
        final Resource fileResource = helper.getResourceFromURL(fileResourcePath);
        Assert.assertNotNull(fileResource);
        Assert.assertTrue(fileResource instanceof FileResource);
    }

    @Test
    public void Test_Get_Folder_Resource_For_Non_Existing_Path() throws IOException, DotDataException, DotSecurityException {
        String path = "http://localhost:8080/webdav/live/1/demo.dotcms.com/images/black.png";
        final Resource folderResource = helper.getResourceFromURL(path);
        Assert.assertNull(folderResource);
    }

    @Test
    public void Test_Same_Resource_For_Paths_With_Different_Casing() throws IOException, DotDataException, DotSecurityException {
        final SiteDataGen siteDataGen = new SiteDataGen();
        final FolderDataGen folderDataGen = new FolderDataGen();
        final Host host = siteDataGen.nextPersisted();
        final Folder parent = folderDataGen.site(host).nextPersisted();
        final Folder child = folderDataGen.parent(parent).nextPersisted();
        java.io.File file = java.io.File.createTempFile("texto", ".txt");
        FileUtil.write(file, "helloworld");
        FileAssetDataGen fileAssetDataGen = new FileAssetDataGen(child, file);
        fileAssetDataGen.nextPersisted();
        final String path = String.format("http://localhost:8080/webdav/live/1/%s/%s/%s/%s",host.getName(),parent.getName(),child.getName(),file.getName());
        final String fileResourcePath1 = upperCaseRandom(path,8);
        final String fileResourcePath2 = upperCaseRandom(path,10);
        Assert.assertNotEquals(fileResourcePath1,fileResourcePath2);
        Assert.assertTrue(helper.isSameResourceURL(fileResourcePath1,fileResourcePath2, file.getName()));
    }

    /**
     * Method to test: DotWebdavHelper.setResourceContent
     * <p>
     * Given Scenario: A file whose name carries a listed extension, in upper or lower case, is
     * written through WebDAV.
     * <p>
     * ExpectedResult: The write is refused and no file resource exists at that path afterwards.
     */
    @Test
    public void Test_setResourceContent_listed_extension_any_case_is_rejected() throws Exception {
        final Host host = new SiteDataGen().nextPersisted();
        final var user = APILocator.getUserAPI().getSystemUser();
        try (MockedStatic<HttpManager> mocked = Mockito.mockStatic(HttpManager.class)) {
            final Request mockedRequest = Mockito.mock(Request.class);
            when(mockedRequest.getUserAgentHeader()).thenReturn("Cyberduck");
            mocked.when(HttpManager::request).thenReturn(mockedRequest);
            for (final String name : new String[] {"sample-1.jsp", "sample-2.JSP"}) {
                final var resourceUri = String.format("/webdav/live/1/%s/%s", host.getName(), name);
                try (InputStream content = new ByteArrayInputStream("qa".getBytes())) {
                    Assert.assertThrows(name, IllegalArgumentException.class,
                            () -> helper.setResourceContent(resourceUri, content, "",
                                    null, java.util.Calendar.getInstance().getTime(), user, true));
                }
                Assert.assertNull("no file may exist at " + resourceUri, helper.loadFile(resourceUri, user));
            }
        }
    }

    /**
     * Method to test: DotWebdavHelper.setResourceContent
     * <p>
     * Given Scenario: A file is created with no content, then the same file is updated also with no
     * content.
     * <p>
     * ExpectedResult: The file is created and updated without exceptions.
     *
     * @throws Exception if an error occurs while updating the file with no content.
     */
    @Test
    public void Test_publishing_existing_file_with_empty_file_should_not_fail() throws Exception {

        final SiteDataGen siteDataGen = new SiteDataGen();
        final Host host = siteDataGen.nextPersisted();
        final var user = APILocator.getUserAPI().getSystemUser();

        final var resourceUri = String.format("/webdav/live/1/%s/test-file.vtl", host.getName());

        try (MockedStatic<HttpManager> mocked = Mockito.mockStatic(HttpManager.class)) {

            // Create a mocked request object
            Request mockedRequest = Mockito.mock(Request.class);
            when(mockedRequest.getUserAgentHeader()).thenReturn("Cyberduck");
            mocked.when(HttpManager::request).thenReturn(mockedRequest);

            try (InputStream emptyFileInputStream =
                    new ByteArrayInputStream(new byte[0])) {// Empty file

                // First publish, the contentlet should be created
                helper.setResourceContent(resourceUri, emptyFileInputStream, "",
                        null, java.util.Calendar.getInstance().getTime(), user, true);

                // Second publish, the contentlet should be updated without exceptions
                helper.setResourceContent(resourceUri, emptyFileInputStream, "",
                        null, java.util.Calendar.getInstance().getTime(), user, true);

                // Third publish, the contentlet should be updated without exceptions
                helper.setResourceContent(resourceUri, emptyFileInputStream, "",
                        null, java.util.Calendar.getInstance().getTime(), user, true);
            }
        }
    }

    // ---- Token-based authentication: decision + audit line ------------------------------------

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in token mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code JWT_TOKEN} and the client sends its login with a
     * valid API token of that same account as the password.
     * <p>
     * ExpectedResult: The account is returned and exactly one accepted line is written to the security
     * log at INFO, naming the user id, the token id and the client address. No line written while the
     * request was authenticated contains the credential.
     */
    @Test
    public void Test_authorizePrincipal_token_mode_accepted_api_token_is_audited() throws Exception {
        final User user = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final ApiToken token = newApiToken(user);
        final String jwt = jwtOf(token);
        final User[] authorized = new User[1];

        inMode("JWT_TOKEN", () -> {
            final List<AuditEntry> entries = captureSecurityLog(
                    () -> authorized[0] = helper.authorizePrincipal(davLogin(user), jwt));

            Assert.assertNotNull("token WebDAV auth should resolve a user", authorized[0]);
            Assert.assertEquals(user.getUserId(), authorized[0].getUserId());
            final AuditEntry decision = singleDecision(entries);
            Assert.assertEquals(decision.message, Level.INFO, decision.level);
            Assert.assertTrue(decision.message, decision.message.contains("accepted"));
            Assert.assertTrue(decision.message, decision.message.contains(user.getUserId()));
            Assert.assertTrue(decision.message, decision.message.contains(token.getId()));
            Assert.assertTrue(decision.message, decision.message.contains(CLIENT_IP));
            assertCredentialAbsent(entries, jwt);
        });
    }

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in token mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code JWT_TOKEN} and the password field carries a valid
     * login (session) token of the named account instead of an API token.
     * <p>
     * ExpectedResult: Authentication is refused with a {@link DotSecurityException} and exactly one
     * rejected line is written to the security log at WARN, giving the token-type reason and the
     * requested login. The token itself resolves as a valid JWT, so the refusal is by token type and
     * not because the token is malformed. No line contains the credential.
     */
    @Test
    public void Test_authorizePrincipal_token_mode_rejected_login_token_is_audited() throws Exception {
        final User user = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final String jwt = JsonWebTokenUtils.getInstance().createUserToken(user, 1);

        inMode("JWT_TOKEN", () -> {
            Assert.assertTrue("login token should resolve as a valid JWT",
                    APILocator.getApiTokenAPI().fromJwt(jwt, CLIENT_IP).isPresent());

            final List<AuditEntry> entries = captureSecurityLog(
                    () -> Assert.assertThrows(DotSecurityException.class,
                            () -> helper.authorizePrincipal(davLogin(user), jwt)));

            final AuditEntry decision = singleDecision(entries);
            Assert.assertEquals(decision.message, Level.WARN, decision.level);
            Assert.assertTrue(decision.message, decision.message.contains("rejected"));
            Assert.assertTrue(decision.message, decision.message.contains("WRONG_TOKEN_TYPE"));
            Assert.assertTrue(decision.message, decision.message.contains(davLogin(user)));
            Assert.assertTrue(decision.message, decision.message.contains(CLIENT_IP));
            assertCredentialAbsent(entries, jwt);
            // A login token's id is the account's remember-me token: it is token material and must
            // not be written either.
            final String rememberMeToken = user.getRememberMeToken();
            Assert.assertTrue("the persisted user carries a remember-me token", UtilMethods.isSet(rememberMeToken));
            for (final AuditEntry entry : entries) {
                Assert.assertFalse("login token id must not be logged: " + entry.message,
                        entry.message.contains(rememberMeToken));
            }
        });
    }

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in token mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code JWT_TOKEN} and the client sends one account's
     * login with a valid API token that belongs to a different account.
     * <p>
     * ExpectedResult: Authentication is refused with a {@link DotSecurityException} and exactly one
     * rejected line is written to the security log at WARN, giving the owner-mismatch reason, the
     * requested login and the token id. No line contains the credential.
     */
    @Test
    public void Test_authorizePrincipal_token_mode_rejected_token_of_another_account_is_audited() throws Exception {
        final User requested = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final User owner = newUserWithPassword("anotherValidPassword-" + System.currentTimeMillis());
        final ApiToken token = newApiToken(owner);
        final String jwt = jwtOf(token);

        inMode("JWT_TOKEN", () -> {
            final List<AuditEntry> entries = captureSecurityLog(
                    () -> Assert.assertThrows(DotSecurityException.class,
                            () -> helper.authorizePrincipal(davLogin(requested), jwt)));

            final AuditEntry decision = singleDecision(entries);
            Assert.assertEquals(decision.message, Level.WARN, decision.level);
            Assert.assertTrue(decision.message, decision.message.contains("rejected"));
            Assert.assertTrue(decision.message, decision.message.contains("OWNER_MISMATCH"));
            Assert.assertTrue(decision.message, decision.message.contains(davLogin(requested)));
            Assert.assertTrue(decision.message, decision.message.contains(token.getId()));
            Assert.assertFalse("a rejected line names no authenticated user: " + decision.message,
                    decision.message.contains("accepted"));
            assertCredentialAbsent(entries, jwt);
        });
    }

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in token mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code JWT_TOKEN} and the password field carries a value
     * that is not a JWT at all.
     * <p>
     * ExpectedResult: Authentication is refused with a {@link DotSecurityException} and exactly one
     * rejected line is written to the security log at WARN, saying the credential was not a token and
     * naming the requested login. No line contains the value that was sent.
     */
    @Test
    public void Test_authorizePrincipal_token_mode_rejected_plain_password_is_audited() throws Exception {
        final User user = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final String credential = "not-a-password-nor-a-token-" + System.currentTimeMillis();

        inMode("JWT_TOKEN", () -> {
            final List<AuditEntry> entries = captureSecurityLog(
                    () -> Assert.assertThrows(DotSecurityException.class,
                            () -> helper.authorizePrincipal(davLogin(user), credential)));

            final AuditEntry decision = singleDecision(entries);
            Assert.assertEquals(decision.message, Level.WARN, decision.level);
            Assert.assertTrue(decision.message, decision.message.contains("rejected"));
            Assert.assertTrue(decision.message, decision.message.contains("NOT_A_TOKEN"));
            Assert.assertTrue(decision.message, decision.message.contains(davLogin(user)));
            assertCredentialAbsent(entries, credential);
        });
    }

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in legacy mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code ALL} and the client sends an account's login
     * with that same account's browser login token (a session token) as the password, which is
     * not the stored password.
     * <p>
     * ExpectedResult: Authentication is refused with a {@link DotSecurityException} and exactly one
     * rejected line is written to the security log at WARN naming the token type. No line contains
     * the credential or the login token's id.
     */
    @Test
    public void Test_authorizePrincipal_legacy_mode_rejected_login_token_of_same_account() throws Exception {
        final User user = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final String jwt = JsonWebTokenUtils.getInstance().createUserToken(user, 1);
        final String delayBefore = Config.getStringProperty(
                WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, "true");
        try {
            // The per-attempt sleep after the password mismatch is not under test.
            Config.setProperty(WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, false);
            inMode("ALL", () -> {
                Assert.assertTrue("login token should resolve as a valid JWT",
                        APILocator.getApiTokenAPI().fromJwt(jwt, CLIENT_IP).isPresent());

                final List<AuditEntry> entries = captureSecurityLog(
                        () -> Assert.assertThrows(DotSecurityException.class,
                                () -> helper.authorizePrincipal(davLogin(user), jwt)));

                final AuditEntry decision = singleDecision(entries);
                Assert.assertEquals(decision.message, Level.WARN, decision.level);
                Assert.assertTrue(decision.message, decision.message.contains("rejected"));
                Assert.assertTrue(decision.message, decision.message.contains("WRONG_TOKEN_TYPE"));
                Assert.assertFalse(decision.message, decision.message.contains("accepted"));
                assertCredentialAbsent(entries, jwt);
                final String rememberMeToken = user.getRememberMeToken();
                for (final AuditEntry entry : entries) {
                    Assert.assertFalse("login token id must not be logged: " + entry.message,
                            entry.message.contains(rememberMeToken));
                }
            });
        } finally {
            Config.setProperty(WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, delayBefore);
        }
    }

    /**
     * Method to test: {@link DotWebdavHelper#authorizePrincipal(String, String)} in legacy mode.
     * <p>
     * Given Scenario: The Basic-auth mode is {@code ALL}, so the stored password is checked first and
     * fails, and the password field is then evaluated as a token: a valid API token of the named account.
     * <p>
     * ExpectedResult: The account is returned and exactly one accepted line is written to the security
     * log at INFO with the user id and token id, the same shape as in token mode. No line contains the
     * credential.
     */
    @Test
    public void Test_authorizePrincipal_legacy_mode_accepted_api_token_is_audited() throws Exception {
        final User user = newUserWithPassword("aValidPassword-" + System.currentTimeMillis());
        final ApiToken token = newApiToken(user);
        final String jwt = jwtOf(token);
        final User[] authorized = new User[1];
        final String delayBefore = Config.getStringProperty(
                WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, "true");
        try {
            // The per-attempt sleep after the password mismatch is not under test.
            Config.setProperty(WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, false);
            inMode("ALL", () -> {
                final List<AuditEntry> entries = captureSecurityLog(
                        () -> authorized[0] = helper.authorizePrincipal(davLogin(user), jwt));

                Assert.assertNotNull("token WebDAV auth should resolve a user", authorized[0]);
                Assert.assertEquals(user.getUserId(), authorized[0].getUserId());
                final AuditEntry decision = singleDecision(entries);
                Assert.assertEquals(decision.message, Level.INFO, decision.level);
                Assert.assertTrue(decision.message, decision.message.contains("accepted"));
                Assert.assertTrue(decision.message, decision.message.contains(user.getUserId()));
                Assert.assertTrue(decision.message, decision.message.contains(token.getId()));
                assertCredentialAbsent(entries, jwt);
            });
        } finally {
            Config.setProperty(WebKeys.AUTH_FAILED_ATTEMPTS_DELAY_STRATEGY_ENABLED, delayBefore);
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    /** Work that may throw, run under a pinned mode or a log capture. */
    @FunctionalInterface
    private interface Call {
        void run() throws Exception;
    }

    /** One security-log entry: its level and its formatted text. */
    private static final class AuditEntry {
        private final Level level;
        private final String message;

        private AuditEntry(final Level level, final String message) {
            this.level = level;
            this.message = message;
        }
    }

    /**
     * Persists an API token for the user, issued from {@link #CLIENT_IP}, and remembers it for cleanup.
     */
    private static ApiToken newApiToken(final User user) {
        final ApiToken token = APILocator.getApiTokenAPI().persistApiToken(user.getUserId(),
                Date.from(Instant.now().plus(1, ChronoUnit.DAYS)),
                APILocator.systemUser().getUserId(), CLIENT_IP);
        createdTokens.add(token);
        return token;
    }

    /** The compact JWT a client would send for the token. */
    private static String jwtOf(final ApiToken token) {
        return APILocator.getApiTokenAPI().getJWT(token, APILocator.systemUser());
    }

    /** The login a WebDAV client sends for the user, following the company's email-or-id convention. */
    private static String davLogin(final User user) {
        return Company.AUTH_TYPE_ID.equals(PublicCompanyFactory.getDefaultCompany().getAuthType())
                ? user.getUserId() : user.getEmailAddress();
    }

    /**
     * Runs the call with the Basic-auth mode pinned and a request from {@link #CLIENT_IP} bound to the
     * thread, then restores both and releases any connection the lockout bookkeeping opened.
     */
    private static void inMode(final String mode, final Call call) throws Exception {
        final String previousMode = Config.getStringProperty("ALLOW_BASIC_AUTH", null);
        final HttpServletRequest previousRequest = HttpServletRequestThreadLocal.INSTANCE.getRequest();
        try {
            Config.setProperty("ALLOW_BASIC_AUTH", mode);
            final DotCMSMockRequest request = new DotCMSMockRequest();
            request.setRemoteAddr(CLIENT_IP);
            HttpServletRequestThreadLocal.INSTANCE.setRequest(request);
            call.run();
        } finally {
            HttpServletRequestThreadLocal.INSTANCE.setRequest(previousRequest);
            Config.setProperty("ALLOW_BASIC_AUTH", previousMode);
            DbConnectionFactory.closeSilently();
        }
    }

    /**
     * Runs the call and returns every entry the security log received meanwhile, at INFO and above,
     * leaving the logger's level and appenders as they were.
     */
    private static List<AuditEntry> captureSecurityLog(final Call call) throws Exception {
        final List<AuditEntry> entries = new CopyOnWriteArrayList<>();
        final AbstractAppender appender = new AbstractAppender("webdav-token-audit-capture",
                null, null, true, null) {
            @Override
            public void append(final LogEvent event) {
                entries.add(new AuditEntry(event.getLevel(), event.getMessage().getFormattedMessage()));
            }
        };
        appender.start();
        final org.apache.logging.log4j.core.Logger logger =
                (org.apache.logging.log4j.core.Logger) LogManager.getLogger(SecurityLogger.class);
        final Level previousLevel = logger.getLevel();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
        try {
            call.run();
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
        return entries;
    }

    /** The one WebDAV token-login decision line among the captured entries; fails on none or several. */
    private static AuditEntry singleDecision(final List<AuditEntry> entries) {
        final List<AuditEntry> decisions = entries.stream()
                .filter(entry -> entry.message.contains(AUDIT_PREFIX))
                .collect(Collectors.toList());
        Assert.assertEquals("one audit line per decision, got: " + messages(entries), 1, decisions.size());
        return decisions.get(0);
    }

    /** Fails when any captured entry carries the credential, or its signature segment, in any form. */
    private static void assertCredentialAbsent(final List<AuditEntry> entries, final String credential) {
        final String signature = credential.substring(credential.lastIndexOf('.') + 1);
        for (final AuditEntry entry : entries) {
            Assert.assertFalse("credential must not be logged: " + entry.message,
                    entry.message.contains(credential));
            Assert.assertFalse("credential segment must not be logged: " + entry.message,
                    signature.length() >= 8 && entry.message.contains(signature));
        }
    }

    private static List<String> messages(final List<AuditEntry> entries) {
        return entries.stream().map(entry -> entry.level + " " + entry.message).collect(Collectors.toList());
    }

    // ---- Listings for a back-end user: READ is checked without front-end roles ----------------

    /**
     * Method to test: {@link HostResourceImpl#getChildren()}
     * <p>
     * Given Scenario: A back-end user can read a site and its files; one published file at the root
     * of the site is readable by CMS Anonymous only.
     * <p>
     * ExpectedResult: The root listing shows the file the user can read and leaves out the one only
     * CMS Anonymous can read, in both trees.
     */
    @Test
    public void Test_site_root_listing_shows_only_files_the_user_can_read() throws Exception {
        final Host site = newSite();
        final User user = newBackendUserWithReadOn(site);
        final Contentlet readable = ContentletDataGen.publish(newFileAsset(site, "readable-root-file.txt"));
        final Contentlet anonymousOnly = ContentletDataGen.publish(newFileAsset(site, "anonymous-root-file.txt"));
        readableByAnonymousOnly(anonymousOnly);

        try (MockedStatic<HttpManager> mocked = mockRequest(Request.Method.PROPFIND, user)) {
            for (final String tree : new String[] {"live", "working"}) {
                final List<String> names = resourceNames(siteRoot(site, tree).getChildren());
                Assert.assertTrue(tree + " " + names, names.contains(fileName(readable)));
                Assert.assertFalse(tree + " " + names, names.contains(fileName(anonymousOnly)));
            }
        }
    }

    /**
     * Method to test: {@link DotWebdavHelper#getChildrenOfFolder(Folder, User, boolean, long)}
     * <p>
     * Given Scenario: A back-end user can read a site and its files; one published file in a folder
     * is readable by CMS Anonymous only.
     * <p>
     * ExpectedResult: The folder listing shows the file the user can read and leaves out the other.
     */
    @Test
    public void Test_folder_listing_shows_only_files_the_user_can_read() throws Exception {
        final Host site = newSite();
        final User user = newBackendUserWithReadOn(site);
        final Folder folder = new FolderDataGen().site(site).nextPersisted();
        final Contentlet readable = ContentletDataGen.publish(newFileAsset(folder, "readable-file.txt"));
        final Contentlet anonymousOnly = ContentletDataGen.publish(newFileAsset(folder, "anonymous-file.txt"));
        readableByAnonymousOnly(anonymousOnly);

        try (MockedStatic<HttpManager> mocked = mockRequest(Request.Method.PROPFIND, user)) {
            final List<String> names = resourceNames(
                    helper.getChildrenOfFolder(folder, user, true, defaultLanguageId()));
            Assert.assertTrue(names.toString(), names.contains(fileName(readable)));
            Assert.assertFalse(names.toString(), names.contains(fileName(anonymousOnly)));
        }
    }

    /** Creates a site that is removed after the class runs. */
    private static Host newSite() {
        final Host site = new SiteDataGen().nextPersisted();
        createdSites.add(site);
        return site;
    }

    /**
     * Creates a back-end user whose own role can read the site and, by inheritance, its folders and
     * files. The user is removed after the class runs.
     */
    private static User newBackendUserWithReadOn(final Host site) throws Exception {
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        createdUsers.add(user);
        final String roleId = APILocator.getRoleAPI().getUserRole(user).getId();
        APILocator.getPermissionAPI().save(List.of(
                new Permission(PermissionAPI.INDIVIDUAL_PERMISSION_TYPE, site.getPermissionId(), roleId,
                        PermissionAPI.PERMISSION_READ, true),
                new Permission(Folder.class.getCanonicalName(), site.getPermissionId(), roleId,
                        PermissionAPI.PERMISSION_READ, true),
                new Permission(Contentlet.class.getCanonicalName(), site.getPermissionId(), roleId,
                        PermissionAPI.PERMISSION_READ, true)),
                site, APILocator.systemUser(), false);
        return user;
    }

    /** Leaves CMS Anonymous as the only role that can read the file. */
    private static void readableByAnonymousOnly(final Contentlet file) throws Exception {
        final Role anonymous = APILocator.getRoleAPI().loadCMSAnonymousRole();
        APILocator.getPermissionAPI().assignPermissions(List.of(new Permission(file.getPermissionId(),
                anonymous.getId(), PermissionAPI.PERMISSION_READ, true)), file, APILocator.systemUser(), false);
    }

    /** Saves (without publishing) a small text file asset in the given folder. */
    private static Contentlet newFileAsset(final Folder folder, final String name) throws Exception {
        return new FileAssetDataGen(folder, tempFile(name)).nextPersisted();
    }

    /** Saves (without publishing) a small text file asset at the root of the given site. */
    private static Contentlet newFileAsset(final Host site, final String name) throws Exception {
        return new FileAssetDataGen(site, tempFile(name)).nextPersisted();
    }

    /** Creates a temporary file whose name is unique per call and ends with the given name. */
    private static java.io.File tempFile(final String name) throws IOException {
        final java.io.File dir = java.nio.file.Files.createTempDirectory("webdav-listing").toFile();
        dir.deleteOnExit();
        final java.io.File file = new java.io.File(dir, System.nanoTime() + "-" + name);
        FileUtil.write(file, "content of " + name);
        file.deleteOnExit();
        return file;
    }

    /** The file name WebDAV shows for a file asset. */
    private static String fileName(final Contentlet fileAsset) {
        return APILocator.getFileAssetAPI().fromContentlet(fileAsset).getFileName();
    }

    /** The site-root resource of the given tree ({@code live} or {@code working}). */
    private static HostResourceImpl siteRoot(final Host site, final String tree) {
        final HostResourceImpl root = new HostResourceImpl(String.format("/webdav/%s/%d/%s/",
                tree, defaultLanguageId(), site.getHostname()));
        root.setHost(site);
        return root;
    }

    /** Makes the current WebDAV request use the given method and user. Close the returned mock when done. */
    private static MockedStatic<HttpManager> mockRequest(final Request.Method method, final User user) {
        final MockedStatic<HttpManager> mocked = Mockito.mockStatic(HttpManager.class);
        final Request request = Mockito.mock(Request.class);
        final Auth auth = Mockito.mock(Auth.class);
        when(auth.getTag()).thenReturn(user);
        when(request.getAuthorization()).thenReturn(auth);
        when(request.getMethod()).thenReturn(method);
        mocked.when(HttpManager::request).thenReturn(request);
        return mocked;
    }

    private static long defaultLanguageId() {
        return APILocator.getLanguageAPI().getDefaultLanguage().getId();
    }

    private static List<String> resourceNames(final List<? extends Resource> resources) {
        return resources.stream().map(Resource::getName).collect(Collectors.toList());
    }

    /**
     * Publishes a file asset with the given name and text on a new site, makes the mocked servlet
     * context answer the given content type for its extension, and returns the WebDAV resource
     * for it on the live path.
     */
    private FileResourceImpl liveWebdavFile(final String name, final String content,
            final String contentType) throws Exception {
        when(Config.CONTEXT.getMimeType(matches(".*\\." + name.substring(name.lastIndexOf('.') + 1))))
                .thenReturn(contentType);
        final Host site = new SiteDataGen().nextPersisted();
        createdSites.add(site);
        final Folder folder = new FolderDataGen().site(site).nextPersisted();
        final Path directory = Files.createTempDirectory("webdav-file-");
        final Path source = directory.resolve(name);
        final Contentlet contentlet;
        try {
            Files.writeString(source, content);
            contentlet = new FileAssetDataGen(folder, source.toFile()).nextPersisted();
            ContentletDataGen.publish(contentlet);
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(directory);
        }
        final FileAsset fileAsset = APILocator.getFileAssetAPI().fromContentlet(contentlet);
        return new FileResourceImpl(fileAsset, "/webdav/live/1/" + site.getHostname()
                + folder.getPath() + name);
    }

    /**
     * Sends the resource's content the way the WebDAV GET handler does, with the given mock as
     * the servlet response of the current request, and returns that mock.
     */
    private static HttpServletResponse sendWebdavContent(final FileResource resource,
            final ByteArrayOutputStream out) throws Exception {
        final HttpServletResponse servletResponse = mock(HttpServletResponse.class);
        new com.bradmcevoy.http.ServletResponse(servletResponse);
        try {
            resource.sendContent(out, null, null, resource.getContentType(null));
        } finally {
            new com.bradmcevoy.http.ServletResponse(null);
        }
        return servletResponse;
    }

    /**
     * Method to test: {@link FileResourceImpl#sendContent}
     * Given scenario: a live HTML file is read through WebDAV
     * Expected result: the response carries the file asset content policy and the file's bytes
     */
    @Test
    public void sendContent_htmlFile_sendsFileAssetContentPolicy() throws Exception {
        final String content = "<!DOCTYPE html><html><body><p>webdav</p></body></html>";
        final FileResourceImpl resource = liveWebdavFile("page-" + System.nanoTime() + ".html",
                content, "text/html");
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        verify(sendWebdavContent(resource, out)).addHeader("Content-Security-Policy", "sandbox");
        Assert.assertEquals(content, out.toString(StandardCharsets.UTF_8));
    }

    /**
     * Method to test: {@link FileResourceImpl#sendContent}
     * Given scenario: a live plain text file is read through WebDAV
     * Expected result: no content policy is sent, as before
     */
    @Test
    public void sendContent_textFile_sendsNoContentPolicy() throws Exception {
        final FileResourceImpl resource = liveWebdavFile("notes-" + System.nanoTime() + ".txt",
                "plain text", "text/plain");

        final HttpServletResponse response =
                sendWebdavContent(resource, new ByteArrayOutputStream());
        verify(response, never()).addHeader(eq("Content-Security-Policy"), any());
        verify(response, never()).setHeader(eq("Content-Security-Policy"), any());
    }

    /**
     * Method to test: {@link TempFileResourceImpl#sendContent}
     * Given scenario: an HTML file in the WebDAV temporary area is read through WebDAV
     * Expected result: the response carries the file asset content policy and the file's bytes
     */
    @Test
    public void sendContent_temporaryHtmlFile_sendsFileAssetContentPolicy() throws Exception {
        when(Config.CONTEXT.getMimeType(matches(".*\\.html"))).thenReturn("text/html");
        final String content = "<!DOCTYPE html><html><body><p>temporary</p></body></html>";
        final Path directory = Files.createTempDirectory("webdav-temp-");
        final Path file = directory.resolve(".temporary-" + System.nanoTime() + ".html");
        try {
            Files.writeString(file, content);
            final TempFileResourceImpl resource = new TempFileResourceImpl(file.toFile(),
                    "/webdav/live/1/default/" + file.getFileName(), false);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();

            verify(sendWebdavContent(resource, out)).addHeader("Content-Security-Policy", "sandbox");
            Assert.assertEquals(content, out.toString(StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }
}
