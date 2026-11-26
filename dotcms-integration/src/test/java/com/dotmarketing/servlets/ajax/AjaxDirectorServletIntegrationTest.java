package com.dotmarketing.servlets.ajax;

import static junit.framework.TestCase.assertTrue;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.PermissionAPI;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.business.PublisherAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.Role;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.json.JSONObject;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.ConfigUtils;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.model.User;
import com.rainerhahnekamp.sneakythrow.Sneaky;
import com.tngtech.java.junit.dataprovider.DataProvider;
import com.tngtech.java.junit.dataprovider.DataProviderRunner;
import com.tngtech.java.junit.dataprovider.UseDataProvider;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublisherTestUtil;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotmarketing.util.Logger;
import io.vavr.CheckedRunnable;
import io.vavr.control.Try;
import java.util.ArrayList;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(DataProviderRunner.class)
public class AjaxDirectorServletIntegrationTest {

    private static final List<User> CREATED_USERS = new ArrayList<>();
    private static final List<Folder> CREATED_FOLDERS = new ArrayList<>();
    private static final List<Role> CREATED_ROLES = new ArrayList<>();
    private static final List<Layout> CREATED_LAYOUTS = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
    }

    /**
     * Removes the users, folders, roles and layouts the tests created.
     */
    @AfterClass
    public static void removeTestData() {
        CREATED_FOLDERS.forEach(folder -> removeQuietly("folder", () -> FolderDataGen.remove(
                APILocator.getFolderAPI().find(folder.getInode(), APILocator.systemUser(), false))));
        CREATED_USERS.forEach(user -> removeQuietly("user", () -> UserDataGen.remove(user, true)));
        CREATED_ROLES.forEach(role -> removeQuietly("role", () -> RoleDataGen.remove(role, true)));
        CREATED_LAYOUTS.forEach(layout -> removeQuietly("layout",
                () -> APILocator.getLayoutAPI().removeLayout(
                        APILocator.getLayoutAPI().findLayout(layout.getId()))));
    }

    /**
     * Runs one removal of test data, logging rather than failing when it cannot be done.
     */
    private static void removeQuietly(final String what, final CheckedRunnable removal) {
        Try.run(removal).onFailure(e -> Logger.warn(AjaxDirectorServletIntegrationTest.class,
                "Unable to remove a test " + what + ": " + e.getMessage()));
    }

    @DataProvider
    public static Object[] testCases(){

        // first test case RemotePublishAjaxAction.addToBundle
        final AjaxDirectorServletTestCase remotePublishAjaxActionAddToBundle = new AjaxDirectorServletTestCase();

        final String assetIdentifier = "71bf1747-56b9-41ca-a3fa-1fc7b8471dba";
        final String bundleName = "testingBundle";

        remotePublishAjaxActionAddToBundle.setRequestJSON("{\n"
                + "    \"assetIdentifier\": \""+assetIdentifier+"\" ,\n"
                + "    \"bundleName\": \""+bundleName+"\",\n"
                + "}");

        remotePublishAjaxActionAddToBundle.setRequestURI("/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/addToBundle");

        remotePublishAjaxActionAddToBundle.setAssertion(() -> {
            try {
                Bundle bundle = APILocator.getBundleAPI().getBundleByName("testingBundle");

                PublisherAPI publisherAPI = PublisherAPI.getInstance();
                List<PublishQueueElement> foundElements =
                        publisherAPI.getQueueElementsByBundleId(bundle.getId());

                final boolean anyMatch = foundElements.stream().anyMatch(
                        (element) -> element.getAsset()
                                .equals("71bf1747-56b9-41ca-a3fa-1fc7b8471dba"));

                assertTrue("Asset added to the Bundle", anyMatch);
            } catch(DotDataException | DotPublisherException e) {
                throw new RuntimeException(e);
            }

        });

        remotePublishAjaxActionAddToBundle.setDisposer(() -> Sneaky.sneaked(()-> {
            Bundle bundle = APILocator.getBundleAPI().getBundleByName("testingBundle");

            if (bundle != null) {
                APILocator.getBundleAPI().deleteBundle(bundle.getId());
            }
        }));

        // second test case = RemotePublishAjaxAction.pushBundle
        final AjaxDirectorServletTestCase remotePublishAjaxActionPushBundle = new AjaxDirectorServletTestCase();

        final String bundleId = UUID.randomUUID().toString();

        final Date publishDate = Date.from(LocalDate.of(2001, 1, 1)
                .atStartOfDay(ZoneId.systemDefault()).toInstant());

        final String publishDateString = DateUtil.format(publishDate, "yyyy-MM-dd");

        final Date expireDate = Date.from(LocalDate.of(2051, 1, 1)
                .atStartOfDay(ZoneId.systemDefault()).toInstant());

        final String expireDateString = DateUtil.format(expireDate, "yyyy-MM-dd");

        final List<String> environmentsIds = Arrays.asList(UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), UUID.randomUUID().toString());

        final String environmentIdsString = String.join(",", environmentsIds);

        remotePublishAjaxActionPushBundle.setInitializer(() -> {
            try {
                environmentsIds.forEach((environmentId) -> {
                    try {
                        final Environment environment = new Environment();
                        environment.setId(environmentId);
                        environment.setName(environmentId);
                        environment.setPushToAll(true);
                        APILocator.getEnvironmentAPI().saveEnvironment(environment, null);
                    } catch(DotDataException | DotSecurityException e) {
                        throw new RuntimeException(e);
                    }
                });

                final Bundle bundle = new Bundle();
                bundle.setId(bundleId);
                bundle.setPublishDate(publishDate);
                bundle.setExpireDate(expireDate);
                bundle.setOwner(APILocator.systemUser().getUserId());

                APILocator.getBundleAPI().saveBundle(bundle);

                // add an asset to the bundle
                PublisherAPI.getInstance()
                        .saveBundleAssets(List.of(assetIdentifier),
                                bundle.getId(), APILocator.systemUser());
            } catch(DotDataException | DotPublisherException e) {
                throw new RuntimeException(e);
            }
        });


        remotePublishAjaxActionPushBundle.setRequestJSON("{\n"
                + "    \"assetIdentifier\": \""+bundleId+"\",\n"
                + "    \"remotePublishDate\":\""+publishDateString+"\",\n"
                + "    \"remotePublishTime\":\"10-00\",\n"
                + "    \"remotePublishExpireDate\":\""+expireDateString+"\",\n"
                + "    \"remotePublishExpireTime\":\"10-00\",\n"
                + "    \"iWantTo\":\"publish\",\n"
                + "    \"whoToSend\":\""+environmentIdsString+"\"\n"
                + "}");

        remotePublishAjaxActionPushBundle.setRequestURI("/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/pushBundle");

        remotePublishAjaxActionPushBundle.setAssertion(() -> {
            try {
                List<String> foundEnvironmentsIdsByBundle = APILocator.getEnvironmentAPI()
                        .findEnvironmentsByBundleId(bundleId).stream().map(Environment::getId)
                        .collect(Collectors.toList());

                assertTrue("Bundle ready to be pushed to all environments",
                    foundEnvironmentsIdsByBundle.containsAll(environmentsIds));

                assertTrue(PublisherAPI.getInstance()
                        .getQueueElementsByBundleId(bundleId).stream()
                        .allMatch((queueElement)->
                                queueElement.getOperation()==PublisherAPI.ADD_OR_UPDATE_ELEMENT));

            } catch(DotDataException | DotPublisherException e) {
                throw new RuntimeException(e);
            }

        });

        remotePublishAjaxActionPushBundle.setDisposer(() -> Sneaky.sneaked(()-> {
            Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);

            if(bundle != null) {
                APILocator.getBundleAPI().deleteBundle(bundle.getId());
            }

            environmentsIds.forEach((environmentId) -> Sneaky.sneaked(()-> {
                APILocator.getEnvironmentAPI().deleteEnvironment(environmentId);
            }));
        }));



        return new AjaxDirectorServletTestCase[] {
                remotePublishAjaxActionAddToBundle,
                remotePublishAjaxActionPushBundle
        };

    }

    @Test
    @UseDataProvider("testCases")
    public void testService(final AjaxDirectorServletTestCase testCase)
            throws IOException, ServletException {

        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final HttpSession session = mock(HttpSession.class);

        final WebResource webResource = mock(WebResource.class);
        final InitDataObject dataObject = mock(InitDataObject.class);
        when(dataObject.getUser()).thenReturn(APILocator.systemUser());
        when(webResource.init(nullable(String.class), anyBoolean(), any(HttpServletRequest.class),
                anyBoolean(), any()))
                .thenReturn(dataObject);

        final AjaxDirectorServlet ajaxDirectorServlet = new AjaxDirectorServlet(webResource);

        final Reader inputString = new StringReader(testCase.getRequestJSON());

        final BufferedReader reader = new BufferedReader(inputString);
        when(request.getReader()).thenReturn(reader);
        when(request.getRequestURI()).thenReturn(testCase.getRequestURI());
        when(request.getSession()).thenReturn(session);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));

        try {
            testCase.getInitializer().initialize();

            ajaxDirectorServlet.service(request, response);

            testCase.getAssertion().executeAssertion();
        } finally {
            testCase.getDisposer().dispose();
        }
    }

    /**
     * Given: a bundle owned by one back-end user
     * When: a different back-end user, who is not a CMS Administrator, adds an asset to it through
     * the add-to-bundle action, selecting the bundle by id
     * Then: 403, and nothing is added to the bundle
     */
    @Test
    public void test_addToBundle_nonOwnerBundleId_returns403AndAddsNothing() throws Exception {
        final User owner = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final User otherUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Bundle bundle = new Bundle("add-to-bundle-non-owner-" + System.currentTimeMillis(),
                null, null, owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        final String assetIdentifier = UUID.randomUUID().toString();

        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject dataObject = mock(InitDataObject.class);
        when(dataObject.getUser()).thenReturn(otherUser);
        when(webResource.init(nullable(String.class), anyBoolean(), any(HttpServletRequest.class),
                anyBoolean(), any()))
                .thenReturn(dataObject);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader("{\n"
                + "    \"assetIdentifier\": \"" + assetIdentifier + "\",\n"
                + "    \"bundleSelect\": \"" + bundle.getId() + "\"\n"
                + "}")));
        when(request.getRequestURI()).thenReturn(
                "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/addToBundle");
        when(request.getSession()).thenReturn(mock(HttpSession.class));
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));

        try {
            new AjaxDirectorServlet(webResource).service(request, response);

            verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
            assertTrue("Nothing should be added to the bundle", PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundle.getId()).isEmpty());
        } finally {
            APILocator.getBundleAPI().deleteBundle(bundle.getId());
        }
    }

    /**
     * Given: an archive directly in the bundles directory under a plain id
     * When: a back-end user with the publishing tool downloads it through the legacy download
     * action, naming it in the URI path the way the audit-detail page does
     * Then: the archive's bytes are streamed and no bundle directory is created
     */
    @Test
    public void test_downloadBundle_plainId_streamsArchive() throws Exception {
        final String bundleId = "download-plain-" + System.currentTimeMillis();
        final File bundlesDir = new File(ConfigUtils.getBundlePath());
        final File archive = new File(bundlesDir, bundleId + ".tar.gz");
        final byte[] content = "archive".getBytes(StandardCharsets.UTF_8);
        Files.write(archive.toPath(), content);

        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getOutputStream()).thenReturn(servletOutputStream(body));

        try {
            new AjaxDirectorServlet(downloadWebResource()).service(downloadRequest(
                    "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/downloadBundle/bid/"
                            + bundleId, null), response);

            verify(response, never()).sendError(anyInt());
            verify(response, never()).sendError(anyInt(), any());
            assertArrayEquals("The archive should be streamed as stored", content, body.toByteArray());
            verify(response).setContentType("application/x-tgz");
            verify(response).setHeader("Content-Disposition",
                    "attachment; filename=" + bundleId + ".tar.gz");
            verify(response).setContentLengthLong(content.length);
            assertFalse("No bundle directory should be created",
                    new File(bundlesDir, bundleId).exists());
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }

    /**
     * Given: a plain bundle id with no archive in the bundles directory
     * When: the legacy download action is asked for it
     * Then: 404, nothing is streamed, and no bundle directory is created
     */
    @Test
    public void test_downloadBundle_missingArchive_returns404() throws Exception {
        final String bundleId = "download-missing-" + System.currentTimeMillis();
        final File bundleDir = new File(ConfigUtils.getBundlePath(), bundleId);
        final HttpServletResponse response = mock(HttpServletResponse.class);

        try {
            new AjaxDirectorServlet(downloadWebResource()).service(downloadRequest(
                    "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/downloadBundle/bid/"
                            + bundleId, null), response);

            verify(response).sendError(HttpServletResponse.SC_NOT_FOUND, "No Bundle Found");
            verify(response, never()).getOutputStream();
            assertFalse("No bundle directory should be created", bundleDir.exists());
        } finally {
            Files.deleteIfExists(bundleDir.toPath());
        }
    }

    /**
     * Given: an archive two levels above the bundles directory
     * When: the legacy download action gets a bundle id made of a parent segment and that
     * archive's name
     * Then: 404, nothing is streamed, and no directory is created for the id
     */
    @Test
    public void test_downloadBundle_idWithParentSegment_returns404() throws Exception {
        final String name = "download-parent-" + System.currentTimeMillis();
        final File bundlesDir = new File(ConfigUtils.getBundlePath());
        final File archive = new File(bundlesDir.getParentFile().getParentFile(), name + ".tar.gz");
        Files.write(archive.toPath(), "archive".getBytes(StandardCharsets.UTF_8));
        final File expectedNotCreated = new File(bundlesDir.getParentFile(), name);

        final HttpServletResponse response = mock(HttpServletResponse.class);

        try {
            new AjaxDirectorServlet(downloadWebResource()).service(downloadRequest(
                    "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/downloadBundle",
                    ".." + File.separator + name), response);

            verify(response).sendError(HttpServletResponse.SC_NOT_FOUND, "No Bundle Found");
            verify(response, never()).getOutputStream();
            assertFalse("No directory should be created for the id", expectedNotCreated.exists());
        } finally {
            Files.deleteIfExists(archive.toPath());
            Files.deleteIfExists(expectedNotCreated.toPath());
        }
    }


    private static final String ACTION_URI =
            "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/";

    /**
     * Given: a user who holds only the front-end role
     * When: the user sends the publish command
     * Then: 401 and nothing is written back
     */
    @Test
    public void test_publish_frontEndUser_returns401AndQueuesNothing() throws Exception {
        final User user = track(new UserDataGen().roles(TestUserUtils.getFrontendRole()).nextPersisted());
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        final PrintWriter writer = mock(PrintWriter.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(writer);
        try {
            runAction(user, "publish", publishBody("user_" + user.getUserId(), environment.getId()),
                    response);

            verify(response).sendError(HttpServletResponse.SC_UNAUTHORIZED);
            verify(writer, never()).println(anyString());
        } finally {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a back-end user with no Use permission on an environment
     * When: the user sends the publish command to that environment
     * Then: 403 and no bundle is created
     */
    @Test
    public void test_publish_environmentWithoutUsePermission_returns403AndCreatesNoBundle() throws Exception {
        final User user = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Folder folder = folderWithPublishPermission(user);
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        final PrintWriter writer = mock(PrintWriter.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(writer);
        try {
            runAction(user, "publish", publishBody(folder.getIdentifier(), environment.getId()),
                    response);

            verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
            verify(writer, never()).println(anyString());
        } finally {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a back-end user with Use permission on an environment and Publish permission on a
     * folder
     * When: the user sends the publish command for the folder to that environment
     * Then: the folder is added to a new bundle that targets the environment
     */
    @Test
    public void test_publish_environmentWithUsePermission_queuesAsset() throws Exception {
        final User user = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Folder folder = folderWithPublishPermission(user);
        final Environment environment = environmentUsableBy(user);
        final StringWriter body = new StringWriter();
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(body, true));
        String bundleId = null;
        try {
            runAction(user, "publish", publishBody(folder.getIdentifier(), environment.getId()),
                    response);

            verify(response, never()).sendError(anyInt());
            bundleId = new JSONObject(body.toString().trim()).getString("bundleId");
            final String id = bundleId;
            assertTrue("The folder should be added to the bundle", PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(id).stream()
                    .anyMatch(element -> folder.getIdentifier().equals(element.getAsset())));
            assertTrue("The bundle should target the environment", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(id).stream()
                    .anyMatch(env -> environment.getId().equals(env.getId())));
        } finally {
            if (bundleId != null) {
                APILocator.getBundleAPI().deleteBundle(bundleId);
            }
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a back-end user without the publishing tool
     * When: the user sends the retry command
     * Then: 401
     */
    @Test
    public void test_retry_withoutPublishingTool_returns401() throws Exception {
        final User user = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));

        runAction(user, "retry", "{\"bundlesIds\": \"" + UUID.randomUUID() + "\"}", response);

        verify(response).sendError(HttpServletResponse.SC_UNAUTHORIZED);
    }

    /**
     * Given: a bundle owned by one back-end user, and a second back-end user who may use an
     * environment but does not own the bundle and has no publishing tool
     * When: the second user sends the pushBundle command for that bundle
     * Then: 403 and the bundle targets no environment
     */
    @Test
    public void test_pushBundle_nonOwnerWithoutPublishingTool_returns403() throws Exception {
        final User owner = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final User otherUser = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Bundle bundle = new Bundle("send-non-owner-" + System.nanoTime(), null, null,
                owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        final Environment environment = environmentUsableBy(otherUser);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));
        try {
            runAction(otherUser, "pushBundle", publishBody(bundle.getId(), environment.getId()),
                    response);

            verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
            assertTrue("The bundle should target no environment", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(bundle.getId()).isEmpty());
        } finally {
            APILocator.getBundleAPI().deleteBundle(bundle.getId());
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a bundle owned by a back-end user who may use an environment
     * When: the owner sends the pushBundle command for it to that environment
     * Then: the bundle targets the environment
     */
    @Test
    public void test_pushBundle_ownerWithUsePermission_linksEnvironment() throws Exception {
        final User owner = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Bundle bundle = new Bundle("send-owner-" + System.nanoTime(), null, null,
                owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        final Environment environment = environmentUsableBy(owner);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));
        try {
            runAction(owner, "pushBundle", publishBody(bundle.getId(), environment.getId()),
                    response);

            verify(response, never()).sendError(anyInt());
            verify(response, never()).sendError(anyInt(), any());
            assertTrue("The bundle should target the environment", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(bundle.getId()).stream()
                    .anyMatch(env -> environment.getId().equals(env.getId())));
        } finally {
            APILocator.getBundleAPI().deleteBundle(bundle.getId());
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a bundle owned by one back-end user, and a second back-end user who holds the
     * publishing tool and may use an environment
     * When: the second user, who is not a CMS Administrator, sends the pushBundle command for
     * that bundle
     * Then: 403 and the bundle targets no environment, because only the owner or a CMS
     * Administrator may push it
     */
    @Test
    public void test_pushBundle_nonOwnerWithPublishingTool_returns403() throws Exception {
        final User owner = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Role role = roleWithTool("publishing-queue");
        final User publisher = track(new UserDataGen().roles(TestUserUtils.getBackendRole(), role).nextPersisted());
        final Bundle bundle = new Bundle("send-tool-" + System.nanoTime(), null, null,
                owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        final Environment environment = environmentUsableBy(publisher);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));
        try {
            runAction(publisher, "pushBundle", publishBody(bundle.getId(), environment.getId()),
                    response);

            verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
            assertTrue("The bundle should target no environment", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(bundle.getId()).isEmpty());
        } finally {
            APILocator.getBundleAPI().deleteBundle(bundle.getId());
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a back-end user who may use an environment
     * When: the user sends the pushBundle command for a bundle id that does not exist
     * Then: 404
     */
    @Test
    public void test_pushBundle_missingBundle_returns404() throws Exception {
        final User user = track(new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted());
        final Environment environment = environmentUsableBy(user);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));
        try {
            runAction(user, "pushBundle",
                    publishBody(UUID.randomUUID().toString(), environment.getId()), response);

            verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
        } finally {
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Given: a published bundle holding a folder, and a back-end user with the publishing tool but
     * no permission on the folder
     * When: the user sends the retry command for the bundle
     * Then: nothing is added to the queue, and the bundle's force flag and its number of tries are
     * left as they were
     */
    @Test
    public void test_retry_assetTheUserMayNotAdd_queuesNothingAndChangesNothing() throws Exception {
        final User admin = TestUserUtils.getAdminUser();
        final User publisher = track(new UserDataGen()
                .roles(TestUserUtils.getBackendRole(), roleWithTool("publishing-queue"))
                .nextPersisted());
        final Environment environment = PublisherTestUtil.createEnvironment(admin);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        Bundle bundle = null;
        try {
            bundle = PublisherTestUtil.publishedFolderBundle(
                    "retry-refused-asset-" + System.nanoTime(), admin, environment);
            final String bundleId = bundle.getId();
            final PublishAuditHistory history = new PublishAuditHistory();
            history.setNumTries(2);
            PublishAuditAPI.getInstance().updatePublishAuditStatus(bundleId,
                    PublishAuditStatus.Status.SUCCESS, history);
            final HttpServletResponse response = mock(HttpServletResponse.class);
            when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter(), true));

            runAction(publisher, "retry", "{\"bundlesIds\": \"" + bundleId + "\"}", response);

            verify(response, never()).sendError(anyInt());
            assertTrue("Nothing should be added to the queue", PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundleId).isEmpty());
            assertFalse("The bundle's force flag should be left as it was",
                    APILocator.getBundleAPI().getBundleById(bundleId).isForcePush());
            assertEquals("The bundle's number of tries should be left as it was", 2,
                    PublishAuditHistory.getObjectFromString(PublishAuditAPI.getInstance()
                            .getPublishAuditStatus(bundleId).getStatusPojo().getSerialized())
                            .getNumTries());
        } finally {
            if (bundle != null) {
                PublishAuditAPI.getInstance().deletePublishAuditStatus(bundle.getId());
            }
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Given: a bundle owned by a back-end user who may use an environment, holding a user record
     * the owner may not add (no Users tool), added by an administrator
     * When: the owner sends the bundle to be published and expired
     * Then: the command fails and the bundle is left as it was: no environment and no dates
     */
    @Test
    public void test_pushBundle_publishAndExpireWithAnAssetTheUserMayNotAdd_changesNothing()
            throws Exception {
        final User owner = track(new UserDataGen().roles(TestUserUtils.getBackendRole())
                .nextPersisted());
        final Bundle bundle = new Bundle("send-expire-refused-" + System.nanoTime(), null, null,
                owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        PublisherAPI.getInstance().addContentsToPublish(List.of("user_" + owner.getUserId()),
                bundle.getId(), new Date(), TestUserUtils.getAdminUser());
        final Environment environment = environmentUsableBy(owner);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));
        try {
            runAction(owner, "pushBundle", "{\n"
                    + "    \"assetIdentifier\": \"" + bundle.getId() + "\",\n"
                    + "    \"remotePublishDate\": \"2051-01-01\",\n"
                    + "    \"remotePublishTime\": \"10-00\",\n"
                    + "    \"remotePublishExpireDate\": \"2051-01-02\",\n"
                    + "    \"remotePublishExpireTime\": \"10-00\",\n"
                    + "    \"iWantTo\": \"publishexpire\",\n"
                    + "    \"whoToSend\": \"" + environment.getId() + "\"\n"
                    + "}", response);

            verify(response).sendError(anyInt(), anyString());
            assertTrue("The bundle should target no environment", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(bundle.getId()).isEmpty());
            final Bundle saved = APILocator.getBundleAPI().getBundleById(bundle.getId());
            assertNull("The bundle's publish date should be left as it was", saved.getPublishDate());
            assertNull("The bundle's expire date should be left as it was", saved.getExpireDate());
        } finally {
            APILocator.getBundleAPI().deleteBundleAndDependencies(bundle.getId(),
                    APILocator.systemUser());
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }

    /**
     * Remembers a user a test created, so it is removed after the tests.
     */
    private static User track(final User user) {
        CREATED_USERS.add(user);
        return user;
    }

    /**
     * A new role whose layout holds the given tool; both are removed after the tests.
     */
    private static Role roleWithTool(final String portletId) {
        final Layout layout = new LayoutDataGen().portletIds(portletId).nextPersisted();
        CREATED_LAYOUTS.add(layout);
        final Role role = new RoleDataGen().layout(layout).nextPersisted();
        CREATED_ROLES.add(role);
        return role;
    }

    /**
     * Sends one command of the remote-publishing action as the given user, with a JSON body.
     */
    private static void runAction(final User user, final String command, final String json,
            final HttpServletResponse response) throws Exception {
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject dataObject = mock(InitDataObject.class);
        when(dataObject.getUser()).thenReturn(user);
        when(webResource.init(nullable(String.class), anyBoolean(), any(HttpServletRequest.class),
                anyBoolean(), any()))
                .thenReturn(dataObject);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(json)));
        when(request.getRequestURI()).thenReturn(ACTION_URI + command);
        when(request.getSession()).thenReturn(mock(HttpSession.class));
        new AjaxDirectorServlet(webResource).service(request, response);
    }

    /**
     * The body of a publish or pushBundle command for one asset or bundle and one environment,
     * dated in the future.
     */
    private static String publishBody(final String assetIdentifier, final String environmentId) {
        return "{\n"
                + "    \"assetIdentifier\": \"" + assetIdentifier + "\",\n"
                + "    \"remotePublishDate\": \"2051-01-01\",\n"
                + "    \"remotePublishTime\": \"10-00\",\n"
                + "    \"iWantTo\": \"publish\",\n"
                + "    \"whoToSend\": \"" + environmentId + "\"\n"
                + "}";
    }

    /**
     * A new folder the given user may publish: Read, Edit and Publish permission (a folder is
     * published with its Edit permission).
     */
    private static Folder folderWithPublishPermission(final User user) throws Exception {
        final Folder folder = new FolderDataGen().nextPersisted();
        CREATED_FOLDERS.add(folder);
        grant(folder, user, PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT
                | PermissionAPI.PERMISSION_PUBLISH);
        return folder;
    }

    /**
     * A new environment the given user holds Use permission on.
     */
    private static Environment environmentUsableBy(final User user) throws Exception {
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        grant(environment, user, PermissionAPI.PERMISSION_USE);
        return environment;
    }

    /**
     * Grants the given permission bits on the asset to the user's own role.
     */
    private static void grant(final Permissionable asset, final User user, final int bits)
            throws Exception {
        final Permission permission = new Permission(asset.getPermissionId(),
                APILocator.getRoleAPI().getUserRole(user).getId(), bits, true);
        APILocator.getPermissionAPI().save(permission, asset, APILocator.systemUser(), false);
    }

    /**
     * A {@link WebResource} that resolves every request to the admin user, who holds the
     * publishing tool.
     */
    private static WebResource downloadWebResource() throws DotDataException {
        final User admin = TestUserUtils.getAdminUser();
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject dataObject = mock(InitDataObject.class);
        when(dataObject.getUser()).thenReturn(admin);
        when(webResource.init(nullable(String.class), anyBoolean(), any(HttpServletRequest.class),
                anyBoolean(), any()))
                .thenReturn(dataObject);
        return webResource;
    }

    /**
     * A request for the given URI; when {@code bid} is set it is also sent as a request parameter.
     */
    private static HttpServletRequest downloadRequest(final String uri, final String bid)
            throws IOException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader("")));
        when(request.getSession()).thenReturn(mock(HttpSession.class));
        if (bid == null) {
            when(request.getParameterNames()).thenReturn(Collections.emptyEnumeration());
        } else {
            when(request.getParameterNames()).thenReturn(Collections.enumeration(List.of("bid")));
            when(request.getParameter("bid")).thenReturn(bid);
        }
        return request;
    }

    /**
     * A {@link ServletOutputStream} that writes into the given buffer.
     */
    private static ServletOutputStream servletOutputStream(final ByteArrayOutputStream buffer) {
        return new ServletOutputStream() {
            @Override
            public void write(final int b) {
                buffer.write(b);
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(final WriteListener writeListener) {
                // not used
            }
        };
    }

    /**
     * Given: a bundle owned by one back-end user, and an environment a second back-end user may use
     * When: the second user, who is not a CMS Administrator, pushes the bundle through the
     * push-bundle action
     * Then: 403, and no environment is saved on the bundle
     */
    @Test
    public void test_pushBundle_nonOwner_returns403AndSavesNothing() throws Exception {
        final User owner = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final User otherUser = new UserDataGen().roles(TestUserUtils.getBackendRole()).nextPersisted();
        final Bundle bundle = new Bundle("push-bundle-non-owner-" + System.currentTimeMillis(),
                null, null, owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        APILocator.getPermissionAPI().save(
                new Permission(environment.getPermissionId(),
                        APILocator.getRoleAPI().getUserRole(otherUser).getId(),
                        PermissionAPI.PERMISSION_USE, true),
                environment, APILocator.systemUser(), false);

        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final WebResource webResource = mock(WebResource.class);
        final InitDataObject dataObject = mock(InitDataObject.class);
        when(dataObject.getUser()).thenReturn(otherUser);
        when(webResource.init(nullable(String.class), anyBoolean(), any(HttpServletRequest.class),
                anyBoolean(), any()))
                .thenReturn(dataObject);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader("{\n"
                + "    \"assetIdentifier\": \"" + bundle.getId() + "\",\n"
                + "    \"remotePublishDate\": \"2030-01-01\",\n"
                + "    \"remotePublishTime\": \"10-00\",\n"
                + "    \"iWantTo\": \"publish\",\n"
                + "    \"whoToSend\": \"" + environment.getId() + "\"\n"
                + "}")));
        when(request.getRequestURI()).thenReturn(
                "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/pushBundle");
        when(request.getSession()).thenReturn(mock(HttpSession.class));
        when(response.getWriter()).thenReturn(mock(PrintWriter.class));

        try {
            new AjaxDirectorServlet(webResource).service(request, response);

            verify(response).sendError(HttpServletResponse.SC_FORBIDDEN);
            assertTrue("No environment should be saved on the bundle", APILocator.getEnvironmentAPI()
                    .findEnvironmentsByBundleId(bundle.getId()).isEmpty());
        } finally {
            APILocator.getBundleAPI().deleteBundle(bundle.getId());
            APILocator.getEnvironmentAPI().deleteEnvironment(environment.getId());
        }
    }
}
