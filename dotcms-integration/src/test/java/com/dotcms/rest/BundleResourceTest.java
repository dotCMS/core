package com.dotcms.rest;

import com.dotcms.datagen.TestUserUtils;
import com.dotcms.test.util.ApiTokenTestUtils;
import org.junit.ClassRule;

import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.api.system.event.SystemEventsFactory;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockAsyncResponse;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.BundleDataGen;
import com.dotcms.datagen.CategoryDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.LinkDataGen;
import com.dotcms.datagen.PushPublishingEndPointDataGen;
import com.dotcms.datagen.PushedAssetDataGen;
import com.dotcms.datagen.RoleDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.util.PusheableAsset;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherAPIImpl;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.business.DotCacheException;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.UUIDGenerator;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import io.vavr.control.Try;
import org.glassfish.jersey.media.multipart.BodyPart;
import org.glassfish.jersey.media.multipart.ContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ErrorCollector;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.container.AsyncResponse;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import org.apache.commons.io.FileUtils;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.dotcms.util.CollectionsUtils.list;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BundleResourceTest {

    @ClassRule
    public static final ApiTokenTestUtils TOKEN_UTILS = new ApiTokenTestUtils();

    @Rule
    public final ErrorCollector collector = new ErrorCollector();

    private static BundleResource bundleResource;
    private static User adminUser;
    static HttpServletResponse response;
    private static final List<User> createdUsers = new ArrayList<>();
    private static final List<Layout> createdLayouts = new ArrayList<>();
    private static final List<String> createdBundleIds = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        //Setting web app environment
        IntegrationTestInitService.getInstance().init();
        bundleResource = new BundleResource();
        adminUser = TestUserUtils.getAdminUser();
        final RoleAPI roleAPI = APILocator.getRoleAPI();
        if (!roleAPI.doesUserHaveRole(adminUser, roleAPI.loadBackEndUserRole())) {
            roleAPI.addRoleToUser(roleAPI.loadBackEndUserRole(), adminUser);
        }
        response = new MockHttpResponse();
    }

    @AfterClass
    public static void cleanup() {
        // the tests above clear the push publishing filter list; load it again so a class that
        // runs later in the same JVM still finds the default filters
        Try.run(() -> PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).init());
        for (final User user : createdUsers) {
            UserDataGen.remove(user, Boolean.TRUE);
        }
        createdUsers.clear();
        for (final String bundleId : createdBundleIds) {
            Try.run(() -> APILocator.getPublishAuditAPI().deletePublishAuditStatus(bundleId));
            Try.run(() -> new DotConnect().setSQL("DELETE FROM publishing_queue WHERE bundle_id = ?")
                    .addParam(bundleId).loadResult());
            Try.run(() -> APILocator.getBundleAPI().deleteBundleAndDependencies(bundleId, adminUser));
            Try.run(() -> Files.deleteIfExists(archiveOf(bundleId).toPath()));
        }
        createdBundleIds.clear();
        for (final Layout layout : createdLayouts) {
            Try.run(() -> APILocator.getLayoutAPI().removeLayout(
                    APILocator.getLayoutAPI().findLayout(layout.getId())));
        }
        createdLayouts.clear();
    }

    /**
     * Method to Test: {@link BundleResource#uploadBundleSync(HttpServletRequest, HttpServletResponse, FormDataMultiPart)}
     *                  and {@link com.dotcms.enterprise.publishing.remote.handler.ContentHandler#handle(File, Boolean)}
     * When: Send a PushPublish request with two content related, and later sned another Push Publish request removing the
     *       relationships between this two content
     * Should: Clean the relationship cache
     */
    @Test
    public void shouldCleanRelationshipCache() throws FileNotFoundException, DotPublisherException, DotDataException, DotCacheException {

        final File createRelationshipContentBundle = new File(getClass().getResource(
                "/bundle/relationship_push_publish/create_relationship_content.tar.gz")
                .getFile());

        final File removeRelationshipContentBundle = new File(getClass().getResource(
                "/bundle/relationship_push_publish/remove_relationship_in_content.tar.gz")
                .getFile());

        final FileInputStream createCOntentFileInputStream = new FileInputStream(createRelationshipContentBundle);
        final FileInputStream removeRelationshipFileInputStream = new FileInputStream(removeRelationshipContentBundle);

        publish(createCOntentFileInputStream);

        final Contentlet contentlet =
                APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage("8c66b23e-daa0-40e4-9991-d1a60e72d2f4");

        APILocator.getContentletAPI().getAllRelationships(contentlet);
        assertNotNull(CacheLocator.getRelationshipCache().getRelatedContentMap("8c66b23e-daa0-40e4-9991-d1a60e72d2f4"));

        publish(removeRelationshipFileInputStream);

        assertNull(CacheLocator.getRelationshipCache().getRelatedContentMap("8c66b23e-daa0-40e4-9991-d1a60e72d2f4"));
    }

    private void publish(FileInputStream createCOntentFileInputStream) throws DotPublisherException {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(adminUser);

        final BodyPart bodyPart = mock(BodyPart.class);
        when(bodyPart.getEntity()).thenReturn(createCOntentFileInputStream);

        final ContentDisposition meta = mock(ContentDisposition.class);
        when(bodyPart.getContentDisposition()).thenReturn(meta);
        when(meta.getFileName()).thenReturn("test_file.tar.gz");

        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(list(bodyPart));

        bundleResource.uploadBundleSync(request, response, multipart);
    }

    private static void createFilter(){
        final Map<String,Object> filtersMap =
                ImmutableMap.of("dependencies",true,"relationships",true);
        final FilterDescriptor filterDescriptor =
                new FilterDescriptor("filterTestAPI.yml","Filter Test Title",filtersMap,true,"Reviewer,dotcms.org.2789");

        APILocator.getPublisherAPI().addFilterDescriptor(filterDescriptor);
    }

    private String insertPublishingBundle(final String userId, final Date publishDate)
            throws DotDataException {
        return insertPublishingBundle(userId, publishDate, "testBundle" + System.currentTimeMillis());
    }

    /**
     * Saves an unsent bundle owned by the given user.
     *
     * @param userId      owner of the bundle
     * @param publishDate publish date, or {@code null} for a bundle not sent yet
     * @param name        bundle name
     * @return the new bundle's id
     */
    private String insertPublishingBundle(final String userId, final Date publishDate, final String name)
            throws DotDataException {
        final String uuid = UUIDGenerator.generateUuid();
        final Bundle bundle = new Bundle();
        bundle.setId(uuid);
        bundle.setName(name);
        bundle.setForcePush(false);
        bundle.setOwner(userId);
        bundle.setPublishDate(publishDate);
        APILocator.getBundleAPI().saveBundle(bundle);

        return bundle.getId();
    }

    /**
     * BasicAuth
     */
    private HttpServletRequest getHttpRequest() {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(new MockHttpRequestIntegrationTest("localhost", "/").request())
                                .request())
                        .request());

        request.setHeader("Authorization",
                TOKEN_UTILS.adminBearerHeader());

        return request;
    }

    /**
     * Method to Test: {@link BundleResource#generateBundle(HttpServletRequest, HttpServletResponse, AsyncResponse, GenerateBundleForm)}
     * When: Create a bundle and generate the tar.gz file of the given bundle.
     * Should: Generate the bundle without issues, 200.
     */
    @Test
    public void test_generateBundle_success() throws DotDataException {
        //Create new bundle
        final String bundleId = insertPublishingBundle(adminUser.getUserId(),new Date());

        //Create a Filter since it's needed to generate the bundle
        createFilter();

        //Create GenerateBundleForm
        final GenerateBundleForm bundleForm = new GenerateBundleForm.Builder().bundleId(bundleId).build();

        //Call generate endpoint
        final AsyncResponse asyncResponse = new MockAsyncResponse((arg) -> {

            final Response generateBundleResponse = (Response)arg;
            assertEquals(Status.OK.getStatusCode(), generateBundleResponse.getStatus());
            return true;
        }, arg -> {
            fail("Error generating bundle");
            return true;
        });

        bundleResource.generateBundle(getHttpRequest(),response,asyncResponse,bundleForm);
        PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).clearFilterDescriptorList();
    }

    /**
     * Method to Test: {@link BundleResource#downloadBundle(HttpServletRequest, HttpServletResponse, String)}
     * When: Create a bundle and try to download it, but since the tar.gz has not been generated should fail.
     * Should: return 404 since the file has not been generated
     */
    @Test
    public void test_downloadBundle_fileNotGenerated_return404() throws DotDataException {
        //Create new bundle
        final String bundleId = insertPublishingBundle(adminUser.getUserId(),new Date());

        //Call download endpoint
        final Response responseResource = bundleResource.downloadBundle(getHttpRequest(),response,bundleId);

        Assert.assertEquals(Status.NOT_FOUND.getStatusCode(),responseResource.getStatus());
    }

    /**
     * Method to Test: {@link BundleResource#downloadBundle(HttpServletRequest, HttpServletResponse, String)}
     * When: Create a bundle and try to download it, since the tar.gz has been generated should succeed.
     * Should: return 200 since the file has been generated
     */
    @Test
    public void test_downloadBundle_success() throws DotDataException {
        //Create new bundle
        final String bundleId = insertPublishingBundle(adminUser.getUserId(),new Date());

        //Create a Filter since it's needed to generate the bundle
        createFilter();

        //Generate bundle file
        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        bundle.setOperation(PushPublisherConfig.Operation.PUBLISH.ordinal());
        APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);

        PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).clearFilterDescriptorList();

        //Call download endpoint
        final Response responseResource = bundleResource.downloadBundle(getHttpRequest(),response,bundleId);

        Assert.assertEquals(Status.OK.getStatusCode(),responseResource.getStatus());
    }

    /**
     * Method to Test: {@link BundleResource#deleteAll(HttpServletRequest, HttpServletResponse)}
     * When: Bundles in every status
     * Should: Delete all bundles
     */
    @Test
    public void test_deleteAll() throws DotDataException, DotPublisherException {
        final List<String> bundleIds = new ArrayList<>();

        for(PublishAuditStatus.Status status :PublishAuditStatus.Status.values()) {
            final String bundleId = insertPublishingBundle(adminUser.getUserId(),new Date());
            insertPublishAuditStatus(status,bundleId);
            assertNotNull(APILocator.getBundleAPI().getBundleById(bundleId));
            bundleIds.add(bundleId);
        }

        final long currentTime = System.currentTimeMillis();
        final Response responseResource = bundleResource.deleteAll(getHttpRequest(),response);
        assertEquals(200, responseResource.getStatus());

        for(int i=0; i<18; i++) { // max 3 min
            if(SystemEventsFactory.getInstance().getSystemEventsAPI()
                    .getEventsSince(currentTime).stream().anyMatch(systemEvent ->
                            SystemEventType.DELETE_BUNDLE==systemEvent.getEventType()
                    && systemEvent.getPayload().getData().toString().contains("Bundles successfully deleted"))) {
                break;
            }
            Try.run(()->Thread.sleep(10000));
        }

        for (final String bundleId : bundleIds) {
            assertNull(APILocator.getBundleAPI().getBundleById(bundleId));
        }
    }

    private void insertPublishAuditStatus(final PublishAuditStatus.Status status, final String bundleID) throws DotPublisherException {
        final PublishAuditStatus publishAuditStatus = new PublishAuditStatus(bundleID);
        publishAuditStatus.setStatusPojo(new PublishAuditHistory());
        publishAuditStatus.setStatus(status);
        APILocator.getPublishAuditAPI().insertPublishAuditStatus(publishAuditStatus);
    }

    private static HttpServletRequest mockRequestFor(final User user) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(WebKeys.USER)).thenReturn(user);
        return request;
    }

    private static User newBackendUser() throws Exception {
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        createdUsers.add(user);
        return user;
    }

    /**
     * Reproduces the horizontal information-disclosure gap in issue #36415.
     *
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: a non-admin backend user
     * When:  they request the unsent bundles of ANOTHER user via the path userId
     * Should: be rejected with 403 Forbidden (a user may only list their own drafts).
     *         Before the fix this returned 200 with the other user's bundles.
     */
    @Test(expected = ForbiddenException.class)
    public void test_getUnsendBundles_otherUsersId_isForbidden() throws Exception {
        final User userA = newBackendUser();
        final User userB = newBackendUser();

        bundleResource.getUnsendBundles(
                mockRequestFor(userA), response, "userid/" + userB.getUserId());
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: a non-admin backend user
     * When:  they request their OWN unsent bundles
     * Should: succeed (200) - the shipped Add-to-Bundle flow always queries the caller's own id.
     */
    @Test
    public void test_getUnsendBundles_ownId_isAllowed() throws Exception {
        final User userA = newBackendUser();

        final Response resp = bundleResource.getUnsendBundles(
                mockRequestFor(userA), response, "userid/" + userA.getUserId());

        assertEquals(200, resp.getStatus());
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: a CMS Administrator
     * When:  they request another user's unsent bundles
     * Should: succeed (200) - admins may query any user's drafts.
     */
    @Test
    public void test_getUnsendBundles_adminCanQueryAnyUser() throws Exception {
        final User userB = newBackendUser();

        final Response resp = bundleResource.getUnsendBundles(
                mockRequestFor(adminUser), response, "userid/" + userB.getUserId());

        assertEquals(200, resp.getStatus());
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: two backend users, each with an unsent bundle whose name contains the same fragment
     * When:  a CMS Administrator lists their unsent bundles searching by that fragment
     * Should: return both users' bundles, as the list without a search does for an administrator.
     */
    @Test
    public void test_getUnsendBundles_adminNameSearch_matchesEveryOwner() throws Exception {
        final String fragment = "adminsearch" + System.currentTimeMillis();
        final String bundleA = insertPublishingBundle(newBackendUser().getUserId(), null, fragment + "-a");
        final String bundleB = insertPublishingBundle(newBackendUser().getUserId(), null, fragment + "-b");

        final HttpServletRequest request = mockRequestFor(adminUser);
        when(request.getParameter("name")).thenReturn("*" + fragment + "*");
        final Response resp = bundleResource.getUnsendBundles(
                request, response, "userid/" + adminUser.getUserId());

        assertEquals(200, resp.getStatus());
        final Set<String> ids = unsendBundleIds(resp);
        assertTrue("admin search finds the first user's bundle", ids.contains(bundleA));
        assertTrue("admin search finds the second user's bundle", ids.contains(bundleB));
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: two backend users, each with an unsent bundle whose name contains the same fragment
     * When:  one of them, who is not an administrator, searches their unsent bundles by that fragment
     * Should: return only their own bundle.
     */
    @Test
    public void test_getUnsendBundles_nonAdminNameSearch_onlyOwn() throws Exception {
        final String fragment = "ownsearch" + System.currentTimeMillis();
        final User userA = newBackendUser();
        final String bundleA = insertPublishingBundle(userA.getUserId(), null, fragment + "-a");
        final String bundleB = insertPublishingBundle(newBackendUser().getUserId(), null, fragment + "-b");

        final HttpServletRequest request = mockRequestFor(userA);
        when(request.getParameter("name")).thenReturn("*" + fragment + "*");
        final Response resp = bundleResource.getUnsendBundles(
                request, response, "userid/" + userA.getUserId());

        assertEquals(200, resp.getStatus());
        final Set<String> ids = unsendBundleIds(resp);
        assertTrue("the user's own bundle is found", ids.contains(bundleA));
        assertFalse("another user's bundle is not found", ids.contains(bundleB));
    }

    /**
     * Reads the bundle ids out of a {@code getunsendbundles} response.
     *
     * @param resp the response
     * @return the ids of the listed bundles
     */
    private static Set<String> unsendBundleIds(final Response resp) throws Exception {
        final JSONArray items = new JSONObject(resp.getEntity().toString()).getJSONArray("items");
        final Set<String> ids = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            ids.add(items.getJSONObject(i).getString("id"));
        }
        return ids;
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: a backend user with two unsent bundles, one holding two queued assets and one empty
     * When:  they list their unsent bundles
     * Should: report each bundle's number of queued assets as {@code assetCount}, with 0 for the
     *         empty bundle, so the Publishing Queue can show it without one request per bundle.
     */
    @Test
    public void test_getUnsendBundles_includesAssetCountPerBundle() throws Exception {
        final User user = newBackendUser();
        final String filledBundleId = insertPublishingBundle(user.getUserId(), null);
        final String emptyBundleId = insertPublishingBundle(user.getUserId(), null);
        com.dotcms.publisher.business.PublisherAPI.getInstance().saveBundleAssets(
                list(new FolderDataGen().nextPersisted().getIdentifier(),
                        new FolderDataGen().nextPersisted().getIdentifier()),
                filledBundleId, adminUser);

        final Response resp = bundleResource.getUnsendBundles(
                mockRequestFor(user), response, "userid/" + user.getUserId());

        assertEquals(200, resp.getStatus());
        final JSONArray items = new JSONObject(resp.getEntity().toString()).getJSONArray("items");
        final Map<String, Integer> countsById = new HashMap<>();
        for (int i = 0; i < items.length(); i++) {
            final JSONObject item = items.getJSONObject(i);
            countsById.put(item.getString("id"), item.getInt("assetCount"));
        }
        assertEquals(Integer.valueOf(2), countsById.get(filledBundleId));
        assertEquals(Integer.valueOf(0), countsById.get(emptyBundleId));
    }

    /**
     * Method to Test: {@link BundleResource#getUnsendBundles(HttpServletRequest, HttpServletResponse, String)}
     * Given: a backend user with an unsent bundle
     * When:  they list their unsent bundles
     * Should: give each bundle's creator by full name as {@code createdBy}, for the New rows of the
     *         Publishing Queue (#38074).
     */
    @Test
    public void test_getUnsendBundles_includesCreatorName() throws Exception {
        final User user = newBackendUser();
        final String bundleId = insertPublishingBundle(user.getUserId(), null);

        final Response resp = bundleResource.getUnsendBundles(
                mockRequestFor(user), response, "userid/" + user.getUserId());

        assertEquals(200, resp.getStatus());
        final JSONArray items = new JSONObject(resp.getEntity().toString()).getJSONArray("items");
        String createdBy = null;
        for (int i = 0; i < items.length(); i++) {
            final JSONObject item = items.getJSONObject(i);
            if (bundleId.equals(item.getString("id"))) {
                createdBy = item.getString("createdBy");
            }
        }
        assertEquals(user.getFullName(), createdBy);
    }

    @Test
    public void test_deletePushHistory_userWithoutPublishPermission_isForbidden() throws Exception {
        final User user = newBackendUser();
        final Contentlet contentlet = newContentlet();
        pushHistoryFor(contentlet.getIdentifier(), new EnvironmentDataGen().nextPersisted());

        assertThrows(ForbiddenException.class, () -> bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + contentlet.getIdentifier()));

        assertFalse(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deletePushHistory_userWithOnlyEditPermission_isForbidden() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        final Contentlet contentlet = newContentlet();
        APILocator.getPermissionAPI().save(
                new Permission(contentlet.getPermissionId(), role.getId(),
                        PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_EDIT, true),
                contentlet, APILocator.systemUser(), false);
        pushHistoryFor(contentlet.getIdentifier(), new EnvironmentDataGen().nextPersisted());

        assertThrows(ForbiddenException.class, () -> bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + contentlet.getIdentifier()));

        assertFalse(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deletePushHistory_userWithPublishPermission_deletesHistory() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        final Contentlet contentlet = newContentlet();
        APILocator.getPermissionAPI().save(
                new Permission(contentlet.getPermissionId(), role.getId(),
                        PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_PUBLISH, true),
                contentlet, APILocator.systemUser(), false);
        pushHistoryFor(contentlet.getIdentifier(), new EnvironmentDataGen().nextPersisted());

        final Response resp = bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + contentlet.getIdentifier());

        assertEquals(200, resp.getStatus());
        assertTrue(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deleteEnvironmentPushHistory_userWithoutConfigurationAccess_isForbidden() throws Exception {
        final User user = newBackendUser();
        final Contentlet contentlet = newContentlet();
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        pushHistoryFor(contentlet.getIdentifier(), environment);

        assertThrows(ForbiddenException.class, () -> bundleResource.deleteEnvironmentPushHistory(
                mockRequestFor(user), response, "environmentid/" + environment.getId()));

        assertFalse(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deleteEnvironmentPushHistory_admin_deletesHistory() throws Exception {
        final Contentlet contentlet = newContentlet();
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        pushHistoryFor(contentlet.getIdentifier(), environment);

        final Response resp = bundleResource.deleteEnvironmentPushHistory(
                mockRequestFor(adminUser), response, "environmentid/" + environment.getId());

        assertEquals(200, resp.getStatus());
        assertTrue(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deletePushHistory_unknownAsset_isNotFound() throws Exception {
        final User user = newBackendUser();
        final String assetId = UUIDGenerator.generateUuid();
        pushHistoryFor(assetId, new EnvironmentDataGen().nextPersisted());

        assertThrows(NotFoundException.class, () -> bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + assetId));

        assertFalse(APILocator.getPushedAssetsAPI().getPushedAssets(assetId).isEmpty());
    }

    @Test
    public void test_deletePushHistory_linkPublisher_deletesHistory() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        final Host site = new SiteDataGen().nextPersisted();
        final Link link = new LinkDataGen().hostId(site.getIdentifier())
                .parent(new FolderDataGen().site(site).nextPersisted())
                .target("https://www.dotcms.com").linkType("EXTERNAL").nextPersisted();
        APILocator.getPermissionAPI().save(
                new Permission(link.getPermissionId(), role.getId(),
                        PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_PUBLISH, true),
                link, APILocator.systemUser(), false);
        pushHistoryFor(link.getIdentifier(), new EnvironmentDataGen().nextPersisted());

        final Response resp = bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + link.getIdentifier());

        assertEquals(200, resp.getStatus());
        assertTrue(APILocator.getPushedAssetsAPI().getPushedAssets(link.getIdentifier()).isEmpty());
    }

    @Test
    public void test_deletePushHistory_categoryPublisher_deletesHistory() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        final Category category = new CategoryDataGen()
                .setCategoryName("category-" + System.currentTimeMillis())
                .setKey("category-" + System.currentTimeMillis())
                .nextPersisted();
        APILocator.getPermissionAPI().save(
                new Permission(category.getPermissionId(), role.getId(),
                        PermissionAPI.PERMISSION_READ | PermissionAPI.PERMISSION_PUBLISH, true),
                category, APILocator.systemUser(), false);
        pushHistoryFor(category.getInode(), new EnvironmentDataGen().nextPersisted());

        final Response resp = bundleResource.deletePushHistory(
                mockRequestFor(user), response, "assetid/" + category.getInode());

        assertEquals(200, resp.getStatus());
        assertTrue(APILocator.getPushedAssetsAPI().getPushedAssets(category.getInode()).isEmpty());
    }

    @Test
    public void test_deleteEnvironmentPushHistory_userWithConfigurationAccess_deletesHistory() throws Exception {
        final Role role = new RoleDataGen().nextPersisted();
        final Layout layout = new LayoutDataGen().portletIds(PortletID.CONFIGURATION.toString()).nextPersisted();
        APILocator.getRoleAPI().addLayoutToRole(layout, role);
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole(), role)
                .nextPersisted();
        createdUsers.add(user);
        final Contentlet contentlet = newContentlet();
        final Environment environment = new EnvironmentDataGen().nextPersisted();
        pushHistoryFor(contentlet.getIdentifier(), environment);

        final Response resp = bundleResource.deleteEnvironmentPushHistory(
                mockRequestFor(user), response, "environmentid/" + environment.getId());

        assertEquals(200, resp.getStatus());
        assertTrue(APILocator.getPushedAssetsAPI().getPushedAssets(contentlet.getIdentifier()).isEmpty());
    }

    /**
     * Method to Test: {@link BundleResource#downloadBundle(HttpServletRequest, HttpServletResponse, String)},
     *                 {@link BundleResource#generateBundle(HttpServletRequest, HttpServletResponse, AsyncResponse, GenerateBundleForm)},
     *                 {@link BundleResource#uploadBundleSync(HttpServletRequest, HttpServletResponse, FormDataMultiPart)}
     *                 and {@link BundleResource#uploadBundleAsync(HttpServletRequest, HttpServletResponse, AsyncResponse, FormDataMultiPart)}
     * Given: a back-end user whose only publishing tool is Publishing Queue (Beta)
     * When:  they download, generate or upload a bundle, as the Beta screen does
     * Should: get past the tool check, like the Publishing Queue endpoints let them (FR-046): an
     *         unknown bundle answers 404 and an empty asynchronous upload is accepted. The
     *         synchronous upload stays on the legacy Publishing Queue, so it refuses them.
     */
    @Test
    public void test_bundleFileEndpoints_publishingQueueBetaUser_passTheToolCheck() throws Exception {
        final HttpServletRequest request = mockRequestFor(userWithPortlet(PortletID.PUBLISHING_QUEUE_BETA.toString()));
        final String unknownId = UUIDGenerator.generateUuid();
        final List<Integer> generated = new ArrayList<>();

        assertEquals(404, bundleResource.downloadBundle(request, response, unknownId).getStatus());
        bundleResource.generateBundle(request, response, new MockAsyncResponse(arg -> {
            generated.add(((Response) arg).getStatus());
            return true;
        }, arg -> true), new GenerateBundleForm.Builder().bundleId(unknownId).build());
        assertEquals(List.of(404), generated);
        // the synchronous upload stays on the legacy Publishing Queue
        assertThrows(SecurityException.class, () -> bundleResource.uploadBundleSync(request, response, emptyUpload()));
        bundleResource.uploadBundleAsync(request, response, new MockAsyncResponse(arg -> true, arg -> true),
                emptyUpload());
    }

    /**
     * Method to Test: the same four bundle file endpoints
     * Given: a back-end user with neither Publishing Queue tool
     * When:  they download, generate or upload a bundle
     * Should: be refused by each one.
     */
    @Test
    public void test_bundleFileEndpoints_userWithNeitherQueueTool_areRefused() throws Exception {
        final HttpServletRequest request = mockRequestFor(userWithPortlet(PortletID.CONFIGURATION.toString()));
        final String unknownId = UUIDGenerator.generateUuid();

        assertThrows(SecurityException.class, () -> bundleResource.downloadBundle(request, response, unknownId));
        assertThrows(SecurityException.class, () -> bundleResource.generateBundle(request, response,
                new MockAsyncResponse(arg -> true, arg -> true),
                new GenerateBundleForm.Builder().bundleId(unknownId).build()));
        assertThrows(SecurityException.class, () -> bundleResource.uploadBundleSync(request, response, emptyUpload()));
        assertThrows(SecurityException.class, () -> bundleResource.uploadBundleAsync(request, response,
                new MockAsyncResponse(arg -> true, arg -> true), emptyUpload()));
    }

    /**
     * A back-end user whose only tool is the given portlet.
     *
     * @param portletId the portlet their role's layout holds
     * @return the persisted user
     */
    private static User userWithPortlet(final String portletId) {
        final Role role = new RoleDataGen().nextPersisted();
        final Layout layout = new LayoutDataGen().portletIds(portletId).nextPersisted();
        Try.run(() -> APILocator.getRoleAPI().addLayoutToRole(layout, role)).get();
        final User user = new UserDataGen()
                .roles(Try.of(() -> APILocator.getRoleAPI().loadBackEndUserRole()).get(), role)
                .nextPersisted();
        createdUsers.add(user);
        return user;
    }

    /** An upload with no files in it. */
    private static FormDataMultiPart emptyUpload() {
        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(new ArrayList<>());
        return multipart;
    }

    /**
     * Creates a non-admin back-end user with the Publishing Queue in their layout.
     */
    private static User newPublishingQueueUser() throws Exception {
        return newUserWithPortlet(PortletID.PUBLISHING_QUEUE);
    }

    /**
     * Creates a non-admin back-end user with only the given portlet in their layout.
     */
    private static User newUserWithPortlet(final PortletID portlet) throws Exception {
        final Layout layout = new LayoutDataGen().name("publishing-queue-" + System.nanoTime())
                .portletIds(portlet.toString()).nextPersisted();
        createdLayouts.add(layout);
        final User user = newBackendUser();
        APILocator.getRoleAPI().addLayoutToRole(layout, APILocator.getRoleAPI().getUserRole(user));
        return user;
    }

    private static Bundle newUnsentBundle(final User owner) throws DotDataException {
        return newUnsentBundle(owner, "unsent-" + System.nanoTime());
    }

    private static Bundle newUnsentBundle(final User owner, final String id) throws DotDataException {
        final Bundle bundle = new Bundle(id, null, null, owner.getUserId());
        bundle.setId(id);
        APILocator.getBundleAPI().saveBundle(bundle);
        createdBundleIds.add(bundle.getId());
        return bundle;
    }

    /**
     * Given: a bundle that has not been sent, owned by one user
     * When:  another back-end user with the Publishing Queue lists its assets
     * Then:  403
     */
    @Test
    public void test_getPublishQueueElements_unsentBundleOfAnotherUser_isForbidden() throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        final User otherUser = newPublishingQueueUser();

        assertThrows(ForbiddenException.class, () -> bundleResource.getPublishQueueElements(
                bundle.getId(), null, mockRequestFor(otherUser), response));
    }

    /**
     * Given: a bundle that has not been sent
     * When:  its owner, who has the Publishing Queue, lists its assets
     * Then:  200
     */
    @Test
    public void test_getPublishQueueElements_ownUnsentBundle_isAllowed() throws Exception {
        final User owner = newPublishingQueueUser();
        final Bundle bundle = newUnsentBundle(owner);

        final Response resp = bundleResource.getPublishQueueElements(
                bundle.getId(), null, mockRequestFor(owner), response);

        assertEquals(200, resp.getStatus());
    }

    /**
     * Given: a bundle that has been sent and is listed as a publishing job, owned by one user
     * When:  another back-end user with the Publishing Queue lists its assets, as the queue shows
     *        every listed job to its users
     * Then:  200
     */
    @Test
    public void test_getPublishQueueElements_sentBundleOfAnotherUser_isAllowed() throws Exception {
        final String bundleId = insertPublishingBundle(newBackendUser().getUserId(), new Date());
        createdBundleIds.add(bundleId);
        insertPublishAuditStatus(PublishAuditStatus.Status.SUCCESS, bundleId);
        final User otherUser = newPublishingQueueUser();

        final Response resp = bundleResource.getPublishQueueElements(
                bundleId, null, mockRequestFor(otherUser), response);

        assertEquals(200, resp.getStatus());
    }

    /**
     * Given: a bundle owned by a back-end user without the Publishing Queue
     * When:  that user lists its assets
     * Then:  the request is refused because the Publishing Queue is required
     */
    @Test
    public void test_getPublishQueueElements_userWithoutPublishingQueue_isRejected() throws Exception {
        final User owner = newBackendUser();
        final Bundle bundle = newUnsentBundle(owner);

        assertThrows(SecurityException.class, () -> bundleResource.getPublishQueueElements(
                bundle.getId(), null, mockRequestFor(owner), response));
    }

    /**
     * Given: a bundle owned by one user
     * When:  another back-end user renames it
     * Then:  403 and the name is unchanged
     */
    @Test
    public void test_updateBundle_bundleOfAnotherUser_isForbidden() throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        final User otherUser = newBackendUser();
        final HttpServletRequest request = mockRequestFor(otherUser);
        when(request.getParameter("bundleName")).thenReturn("renamed");

        assertThrows(ForbiddenException.class, () -> bundleResource.updateBundle(
                request, response, "bundleid/" + bundle.getId()));

        assertEquals(bundle.getName(), APILocator.getBundleAPI().getBundleById(bundle.getId()).getName());
    }

    /**
     * Given: a bundle owned by a back-end user
     * When:  the owner renames it
     * Then:  the bundle has the new name
     */
    @Test
    public void test_updateBundle_ownBundle_isRenamed() throws Exception {
        final User owner = newBackendUser();
        final Bundle bundle = newUnsentBundle(owner);
        final HttpServletRequest request = mockRequestFor(owner);
        when(request.getParameter("bundleName")).thenReturn("renamed");

        bundleResource.updateBundle(request, response, "bundleid/" + bundle.getId());

        assertEquals("renamed", APILocator.getBundleAPI().getBundleById(bundle.getId()).getName());
    }

    /**
     * Given: a bundle owned by one user
     * When:  another back-end user with the Publishing Queue generates it
     * Then:  403, and the bundle keeps its owner
     */
    @Test
    public void test_generateBundle_bundleOfAnotherUser_isForbiddenAndKeepsOwner() throws Exception {
        final User owner = newBackendUser();
        final Bundle bundle = newUnsentBundle(owner);
        final User otherUser = newPublishingQueueUser();
        final List<Integer> statuses = new ArrayList<>();
        final AsyncResponse asyncResponse = new MockAsyncResponse(arg -> {
            statuses.add(((Response) arg).getStatus());
            return true;
        }, arg -> {
            fail("Unexpected failure generating the bundle");
            return true;
        });

        bundleResource.generateBundle(mockRequestFor(otherUser), response, asyncResponse,
                new GenerateBundleForm.Builder().bundleId(bundle.getId()).build());

        assertEquals(List.of(Status.FORBIDDEN.getStatusCode()), statuses);
        assertEquals(owner.getUserId(),
                APILocator.getBundleAPI().getBundleById(bundle.getId()).getOwner());
    }

    /**
     * Given: a bundle owned by a back-end user
     * When:  a CMS Administrator generates it
     * Then:  200, and the bundle keeps its owner
     */
    @Test
    public void test_generateBundle_adminKeepsOwner() throws Exception {
        final User owner = newBackendUser();
        final String bundleId = insertPublishingBundle(owner.getUserId(), new Date());
        createdBundleIds.add(bundleId);
        createFilter();
        // Generation resumes the response on another thread: wait for it here, so the test
        // fails when no response arrives and the filters are cleared only once it is done.
        final CompletableFuture<Integer> status = new CompletableFuture<>();
        final AsyncResponse asyncResponse = new MockAsyncResponse(
                arg -> status.complete(((Response) arg).getStatus()),
                arg -> status.completeExceptionally((Throwable) arg));

        try {
            bundleResource.generateBundle(getHttpRequest(), response, asyncResponse,
                    new GenerateBundleForm.Builder().bundleId(bundleId).build());
            assertEquals(Status.OK.getStatusCode(), status.get(60, TimeUnit.SECONDS).intValue());
        } finally {
            PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).clearFilterDescriptorList();
        }

        assertEquals(owner.getUserId(), APILocator.getBundleAPI().getBundleById(bundleId).getOwner());
    }

    /**
     * Given: a bundle that has not been sent, owned by one user
     * When:  another back-end user with the Publishing Queue downloads it
     * Then:  403
     */
    @Test
    public void test_downloadBundle_unsentBundleOfAnotherUser_isForbidden() throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        final User otherUser = newPublishingQueueUser();

        final Response resp = bundleResource.downloadBundle(mockRequestFor(otherUser), response,
                bundle.getId());

        assertEquals(Status.FORBIDDEN.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a generated bundle that has not been sent, owned by a back-end user with the
     *        Publishing Queue
     * When:  the owner downloads it
     * Then:  200
     */
    @Test
    public void test_downloadBundle_ownUnsentBundle_isAllowed() throws Exception {
        final User owner = newPublishingQueueUser();
        final Bundle bundle = newUnsentBundle(owner);
        createFilter();
        try {
            bundle.setOperation(PushPublisherConfig.Operation.PUBLISH.ordinal());
            APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);
        } finally {
            PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).clearFilterDescriptorList();
        }

        final Response resp = bundleResource.downloadBundle(mockRequestFor(owner), response,
                bundle.getId());

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a generated bundle that has not been sent, owned by a back-end user who has only the
     *        new Publishing Queue portlet
     * When:  the owner downloads it
     * Then:  200
     */
    @Test
    public void test_downloadBundle_ownUnsentBundle_newPublishingQueueOnly_isAllowed() throws Exception {
        final User owner = newUserWithPortlet(PortletID.PUBLISHING_QUEUE_BETA);
        final Bundle bundle = newUnsentBundle(owner);
        createFilter();
        try {
            bundle.setOperation(PushPublisherConfig.Operation.PUBLISH.ordinal());
            APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);
        } finally {
            PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).clearFilterDescriptorList();
        }

        final Response resp = bundleResource.downloadBundle(mockRequestFor(owner), response,
                bundle.getId());

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a bundle that has not been sent, owned by one user
     * When:  another back-end user who has only the new Publishing Queue portlet downloads it
     * Then:  403, from the owner check
     */
    @Test
    public void test_downloadBundle_unsentBundleOfAnotherUser_newPublishingQueueOnly_isForbidden() throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        final User otherUser = newUserWithPortlet(PortletID.PUBLISHING_QUEUE_BETA);

        final Response resp = bundleResource.downloadBundle(mockRequestFor(otherUser), response,
                bundle.getId());

        assertEquals(Status.FORBIDDEN.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a back-end user who has only the legacy Publishing Queue portlet
     * When:  they post an upload with no files to the synchronous upload endpoint
     * Then:  200, so the portlet check lets them reach the upload
     */
    @Test
    public void test_uploadBundleSync_legacyPublishingQueue_isAccepted() throws Exception {
        final User user = newPublishingQueueUser();
        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(list());

        final Response resp = bundleResource.uploadBundleSync(mockRequestFor(user), response,
                multipart);

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a back-end user who has only the new Publishing Queue portlet
     * When:  they post an upload to the synchronous upload endpoint
     * Then:  the request is refused, as before the new portlet existed: uploads need the legacy
     *        Publishing Queue portlet
     */
    @Test
    public void test_uploadBundleSync_newPublishingQueueOnly_isRejected() throws Exception {
        final User user = newUserWithPortlet(PortletID.PUBLISHING_QUEUE_BETA);
        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(list());

        assertThrows(SecurityException.class, () -> bundleResource.uploadBundleSync(
                mockRequestFor(user), response, multipart));
    }

    /**
     * Given: a back-end user with neither Publishing Queue portlet
     * When:  they post an upload to the synchronous upload endpoint
     * Then:  the request is refused because the legacy Publishing Queue portlet is required
     */
    @Test
    public void test_uploadBundleSync_userWithoutPublishingQueue_isRejected() throws Exception {
        final User user = newBackendUser();
        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(list());

        assertThrows(SecurityException.class, () -> bundleResource.uploadBundleSync(
                mockRequestFor(user), response, multipart));
    }

    /**
     * Given: a generated bundle that has not been sent, owned by one user
     * When:  another back-end user who has the legacy Publishing Queue portlet uploads a file
     *        named after that bundle's id to the synchronous upload endpoint
     * Then:  403, the owner's archive is unchanged, no audit record is created for the bundle,
     *        and the uploader still cannot read or download it
     */
    @Test
    public void test_uploadBundleSync_namedAfterUnsentBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newPublishingQueueUser());
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        foreignBundleId(otherUser);

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(otherUser), response,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive))));

        checkUploadChangedNothing(status, bundle, archiveBefore, otherUser);
    }

    /**
     * Given: a generated bundle that has not been sent, owned by one user
     * When:  another back-end user who has the legacy Publishing Queue portlet uploads a file
     *        named after that bundle's id to the asynchronous upload endpoint
     * Then:  403, the owner's archive is unchanged, no audit record is created for the bundle,
     *        and the uploader still cannot read or download it
     */
    @Test
    public void test_uploadBundleAsync_namedAfterUnsentBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newPublishingQueueUser());
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        foreignBundleId(otherUser);

        final int status = uploadAsync(otherUser,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive));

        checkUploadChangedNothing(status, bundle, archiveBefore, otherUser);
    }

    /**
     * Given: a generated bundle that has not been sent, owned by a back-end user who has the
     *        legacy Publishing Queue portlet
     * When:  the owner uploads its archive back through the synchronous upload endpoint
     * Then:  200, and the bundle is received
     */
    @Test
    public void test_uploadBundleSync_ownUnsentBundle_isAccepted() throws Exception {
        final User owner = newPublishingQueueUser();
        final Bundle bundle = newGeneratedUnsentBundle(owner);
        final byte[] archive = Files.readAllBytes(archiveOf(bundle.getId()).toPath());

        final Response resp = bundleResource.uploadBundleSync(mockRequestFor(owner), response,
                uploadOf(bundle.getId() + ".tar.gz", archive));

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
        assertNotNull(APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()));
    }

    /**
     * Given: a generated bundle that has not been sent, owned by a non-admin back-end user
     * When:  a CMS Administrator uploads an archive named after that bundle's id through the
     *        synchronous upload endpoint
     * Then:  200, and the bundle is received
     */
    @Test
    public void test_uploadBundleSync_adminOverUnsentBundleOfAnotherUser_isAccepted() throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newPublishingQueueUser());
        final byte[] archive = Files.readAllBytes(archiveOf(bundle.getId()).toPath());

        final Response resp = bundleResource.uploadBundleSync(mockRequestFor(adminUser), response,
                uploadOf(bundle.getId() + ".tar.gz", archive));

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
        assertNotNull(APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()));
    }

    /**
     * Given: a bundle archive generated elsewhere, whose id does not exist on this server
     * When:  a back-end user who has the legacy Publishing Queue portlet uploads it through the
     *        synchronous upload endpoint
     * Then:  200, the archive is stored under its id and the bundle is listed with an audit record
     */
    @Test
    public void test_uploadBundleSync_bundleIdUnknownHere_isReceived() throws Exception {
        final User user = newPublishingQueueUser();
        final String bundleId = foreignBundleId(user);

        final Response resp = bundleResource.uploadBundleSync(mockRequestFor(user), response,
                uploadOf(bundleId + ".tar.gz", foreignArchive));

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
        assertTrue(archiveOf(bundleId).isFile());
        assertNotNull(APILocator.getPublishAuditAPI().getPublishAuditStatus(bundleId));
    }

    /**
     * Given: a bundle archive generated elsewhere, whose id does not exist on this server
     * When:  a back-end user who has the legacy Publishing Queue portlet uploads it through the
     *        asynchronous upload endpoint
     * Then:  200, the archive is stored under its id and the bundle is listed with an audit record
     */
    @Test
    public void test_uploadBundleAsync_bundleIdUnknownHere_isReceived() throws Exception {
        final User user = newPublishingQueueUser();
        final String bundleId = foreignBundleId(user);

        final int status = uploadAsync(user, uploadOf(bundleId + ".tar.gz", foreignArchive));

        assertEquals(Status.OK.getStatusCode(), status);
        assertTrue(archiveOf(bundleId).isFile());
        assertNotNull(APILocator.getPublishAuditAPI().getPublishAuditStatus(bundleId));
    }

    /**
     * Given: a generated bundle owned by one user that is listed as a publishing job (it has an
     *        audit record)
     * When:  another back-end user, who is not a CMS Administrator and has the new Publishing
     *        Queue portlet, uploads a file named after that bundle's id to the synchronous upload
     *        endpoint
     * Then:  403, the owner's archive and the audit record are unchanged
     */
    @Test
    public void test_uploadBundleSync_namedAfterListedBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newPublishingQueueUser());
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        insertPublishAuditStatus(PublishAuditStatus.Status.SUCCESS, bundle.getId());
        foreignBundleId(otherUser);

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(otherUser), response,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive))));

        checkListedBundleUnchanged(status, bundle, archiveBefore);
    }

    /**
     * Given: a generated bundle owned by one user that is listed as a publishing job (it has an
     *        audit record)
     * When:  another back-end user who has the legacy Publishing Queue portlet uploads a file
     *        named after that bundle's id to the asynchronous upload endpoint
     * Then:  403, the owner's archive and the audit record are unchanged
     */
    @Test
    public void test_uploadBundleAsync_namedAfterListedBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newPublishingQueueUser());
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        insertPublishAuditStatus(PublishAuditStatus.Status.SUCCESS, bundle.getId());
        foreignBundleId(otherUser);

        final int status = uploadAsync(otherUser,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive));

        checkListedBundleUnchanged(status, bundle, archiveBefore);
    }

    /**
     * Given: a bundle archive generated elsewhere that a back-end user has already uploaded once,
     *        so the bundle has an audit record and no bundle record on this server
     * When:  the same user uploads it again, as when retrying after a failed import
     * Then:  200 both times
     */
    @Test
    public void test_uploadBundleSync_sameUserUploadsUnknownBundleTwice_isAcceptedBothTimes()
            throws Exception {
        final User user = newPublishingQueueUser();
        final String bundleId = foreignBundleId(user);

        final int first = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(user), response, uploadOf(bundleId + ".tar.gz", foreignArchive))));
        final int second = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(user), response, uploadOf(bundleId + ".tar.gz", foreignArchive))));

        collector.checkThat("the first upload", first, is(Status.OK.getStatusCode()));
        collector.checkThat("the retry", second, is(Status.OK.getStatusCode()));
    }

    /**
     * Given: another bundle's archive in the bundles directory, and a bundle archive from a user
     *        with the legacy Publishing Queue portlet whose entry resolves, from the folder the
     *        upload is extracted into, to that archive's path
     * When:  the user uploads it through the synchronous upload endpoint, which imports it before
     *        answering
     * Then:  the import fails and the other bundle's archive is unchanged
     */
    @Test
    public void test_uploadBundleSync_entryResolvesToAnotherBundlesArchive_failsAndChangesNothing()
            throws Exception {
        final User user = newPublishingQueueUser();
        final Bundle other = newGeneratedUnsentBundle(newPublishingQueueUser());
        final byte[] otherBefore = Files.readAllBytes(archiveOf(other.getId()).toPath());
        final String bundleId = "traversal-" + System.nanoTime();
        createdBundleIds.add(bundleId);

        try {
            bundleResource.uploadBundleSync(mockRequestFor(user), response, uploadOf(
                    bundleId + ".tar.gz", tarGzWithEntry("../" + other.getId() + ".tar.gz")));

            collector.checkThat("the other bundle's archive is unchanged", Arrays.equals(
                    otherBefore, Files.readAllBytes(archiveOf(other.getId()).toPath())), is(true));
            collector.checkThat("the import failed",
                    APILocator.getPublishAuditAPI().getPublishAuditStatus(bundleId).getStatus(),
                    is(PublishAuditStatus.Status.FAILED_TO_PUBLISH));
        } finally {
            Files.deleteIfExists(archiveOf(bundleId).toPath());
            FileUtils.deleteQuietly(new File(ConfigUtils.getBundlePath(), bundleId));
        }
    }

    /**
     * Given: a generated bundle whose id itself ends in ".tar.gz", owned by one user
     * When:  another back-end user with the legacy Publishing Queue portlet uploads a file named
     *        after that id plus ".tar.gz" through the synchronous upload endpoint, a name the
     *        importer reads as that id but that cut at its first ".tar.gz" reads as a shorter one
     * Then:  403, the owner's archive is unchanged and no audit record is created
     */
    @Test
    public void test_uploadBundleSync_nameWithDoubleExtensionOverBundleOfAnotherUser_isForbidden()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newUnsentBundle(newPublishingQueueUser(),
                "double-" + System.nanoTime() + ".tar.gz"));
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        foreignBundleId(otherUser);

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(otherUser), response,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive))));

        checkUploadChangedNothing(status, bundle, archiveBefore, otherUser);
    }

    /**
     * Given: a generated bundle whose id itself ends in ".tar.gz", owned by one user
     * When:  another back-end user uploads a file named after that id plus ".tar.gz" through the
     *        asynchronous upload endpoint
     * Then:  403, the owner's archive is unchanged and no audit record is created
     */
    @Test
    public void test_uploadBundleAsync_nameWithDoubleExtensionOverBundleOfAnotherUser_isForbidden()
            throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(newUnsentBundle(newPublishingQueueUser(),
                "double-" + System.nanoTime() + ".tar.gz"));
        final User otherUser = newPublishingQueueUser();
        final byte[] archiveBefore = Files.readAllBytes(archiveOf(bundle.getId()).toPath());
        foreignBundleId(otherUser);

        final int status = uploadAsync(otherUser,
                uploadOf(bundle.getId() + ".tar.gz", foreignArchive));

        checkUploadChangedNothing(status, bundle, archiveBefore, otherUser);
    }

    /**
     * Given: a stored archive named "&lt;id&gt;.tar.gz", as the archive of a bundle whose id ends
     *        in ".tar.gz" would be
     * When:  a back-end user uploads a file named "&lt;id&gt;.tar.gz.tar.gz" through the synchronous
     *        upload endpoint, whose work folder would be that archive's path
     * Then:  400 before anything is written: the stored archive is unchanged, the uploaded file
     *        is not stored and no audit record is created
     */
    @Test
    public void test_uploadBundleSync_workFolderWouldBeAStoredArchive_isBadRequestAndWritesNothing()
            throws Exception {
        final User user = newPublishingQueueUser();
        final byte[] archive = foreignArchive(user);
        final String id = "workdir-" + System.nanoTime();
        final byte[] storedBytes = storedArchiveNamed(id);
        try {
            final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                    mockRequestFor(user), response, uploadOf(id + ".tar.gz.tar.gz", archive))));

            checkRefusedWithNothingWritten(status, id, storedBytes);
        } finally {
            FileUtils.deleteQuietly(archiveOf(id));
        }
    }

    /**
     * Given: a stored archive named "&lt;id&gt;.tar.gz"
     * When:  a back-end user uploads a file named "&lt;id&gt;.tar.gz.tar.gz" through the
     *        asynchronous upload endpoint
     * Then:  400 before anything is written, as for the synchronous upload
     */
    @Test
    public void test_uploadBundleAsync_workFolderWouldBeAStoredArchive_isBadRequestAndWritesNothing()
            throws Exception {
        final User user = newPublishingQueueUser();
        final byte[] archive = foreignArchive(user);
        final String id = "workdir-" + System.nanoTime();
        final byte[] storedBytes = storedArchiveNamed(id);
        try {
            final int status = uploadAsync(user, uploadOf(id + ".tar.gz.tar.gz", archive));

            checkRefusedWithNothingWritten(status, id, storedBytes);
        } finally {
            FileUtils.deleteQuietly(archiveOf(id));
        }
    }

    /**
     * Given: a back-end user with the legacy Publishing Queue portlet
     * When:  they upload a file whose name starts with a dot through the synchronous upload
     * Then:  400, nothing is imported or stored (the part is a file, not something to skip)
     */
    @Test
    public void test_uploadBundleSync_dotPrefixedFileName_isBadRequest() throws Exception {
        final User user = newPublishingQueueUser();
        final String name = ".hidden-" + System.nanoTime() + ".tar.gz";

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(user), response, uploadOf(name, foreignArchive(user)))));

        assertEquals(Status.BAD_REQUEST.getStatusCode(), status);
    }

    /**
     * Given: a back-end user with the legacy Publishing Queue portlet
     * When:  they upload a file whose name starts with a dot through the asynchronous upload
     * Then:  the response is resumed with 400
     */
    @Test
    public void test_uploadBundleAsync_dotPrefixedFileName_isBadRequest() throws Exception {
        final User user = newPublishingQueueUser();
        final String name = ".hidden-" + System.nanoTime() + ".tar.gz";

        assertEquals(Status.BAD_REQUEST.getStatusCode(),
                uploadAsync(user, uploadOf(name, foreignArchive(user))));
    }

    /**
     * Stores an archive named "&lt;id&gt;.tar.gz" in the bundles directory and returns its bytes.
     */
    private static byte[] storedArchiveNamed(final String id) throws java.io.IOException {
        final byte[] bytes = "a stored archive".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(archiveOf(id).toPath(), bytes);
        return bytes;
    }

    /**
     * Checks, collecting every failure, that an upload named "&lt;id&gt;.tar.gz.tar.gz" was refused
     * with 400, left the stored "&lt;id&gt;.tar.gz" as it was, and stored neither the upload nor an
     * audit record for the bundle id "&lt;id&gt;.tar.gz".
     */
    private void checkRefusedWithNothingWritten(final int status, final String id,
            final byte[] storedBytes) throws Exception {
        final File stored = archiveOf(id);
        collector.checkThat("the upload is refused", status, is(Status.BAD_REQUEST.getStatusCode()));
        collector.checkThat("the stored archive is unchanged", stored.isFile()
                && Arrays.equals(storedBytes, Files.readAllBytes(stored.toPath())), is(true));
        collector.checkThat("the uploaded file is not stored",
                archiveOf(id + ".tar.gz").exists(), is(false));
        collector.checkThat("no audit record is created",
                APILocator.getPublishAuditAPI().getPublishAuditStatus(id + ".tar.gz"), nullValue());
    }

    /**
     * Given: a back-end user with the legacy Publishing Queue portlet
     * When:  they upload a file whose name is not a plain bundle id followed by ".tar.gz" (here a
     *        ".zip" name) through the synchronous upload endpoint
     * Then:  400, and neither the file nor an audit record is written
     */
    @Test
    public void test_uploadBundleSync_nameThatIsNotABundleId_isBadRequest() throws Exception {
        final User user = newPublishingQueueUser();
        final byte[] archive = foreignArchive(user);
        try {
            final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                    mockRequestFor(user), response, uploadOf("not-a-bundle.zip", archive))));

            collector.checkThat("the upload is refused", status,
                    is(Status.BAD_REQUEST.getStatusCode()));
            collector.checkThat("no file is written",
                    new File(ConfigUtils.getBundlePath(), "not-a-bundle.zip").exists(), is(false));
            collector.checkThat("no audit record is written",
                    APILocator.getPublishAuditAPI().getPublishAuditStatus("not-a-bundle"), nullValue());
        } finally {
            Try.run(() -> APILocator.getPublishAuditAPI().deletePublishAuditStatus("not-a-bundle"));
            Files.deleteIfExists(new File(ConfigUtils.getBundlePath(), "not-a-bundle.zip").toPath());
        }
    }

    /**
     * Given: a back-end user with the legacy Publishing Queue portlet
     * When:  they upload a file whose name is not a plain bundle id followed by ".tar.gz" through
     *        the asynchronous upload endpoint
     * Then:  400, and neither the file nor an audit record is written
     */
    @Test
    public void test_uploadBundleAsync_nameThatIsNotABundleId_isBadRequest() throws Exception {
        final User user = newPublishingQueueUser();
        final byte[] archive = foreignArchive(user);
        try {
            final int status = uploadAsync(user, uploadOf("not-a-bundle.zip", archive));

            collector.checkThat("the upload is refused", status,
                    is(Status.BAD_REQUEST.getStatusCode()));
            collector.checkThat("no file is written",
                    new File(ConfigUtils.getBundlePath(), "not-a-bundle.zip").exists(), is(false));
            collector.checkThat("no audit record is written",
                    APILocator.getPublishAuditAPI().getPublishAuditStatus("not-a-bundle"), nullValue());
        } finally {
            Try.run(() -> APILocator.getPublishAuditAPI().deletePublishAuditStatus("not-a-bundle"));
            Files.deleteIfExists(new File(ConfigUtils.getBundlePath(), "not-a-bundle.zip").toPath());
        }
    }

    /**
     * Given: a bundle id that exists only as an audit record and an archive from a user's upload
     *        (no bundle record), whose audit record names that user as its uploader
     * When:  another back-end user with the legacy Publishing Queue portlet, who is not a CMS
     *        Administrator, uploads a file named after that id through the synchronous upload
     * Then:  403, the uploader's archive and audit record are unchanged
     */
    @Test
    public void test_uploadBundleSync_namedAfterAuditOnlyBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final User uploader = newPublishingQueueUser();
        final User otherUser = newPublishingQueueUser();
        final String id = auditOnlyBundleOf(uploader);
        final byte[] archive = foreignArchive(otherUser);

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(otherUser), response, uploadOf(id + ".tar.gz", archive))));

        checkAuditOnlyBundleUnchanged(status, id, uploader);
    }

    /**
     * Given: a bundle id that exists only as an audit record and an archive from a user's upload
     * When:  another back-end user uploads a file named after that id through the asynchronous
     *        upload
     * Then:  403, the uploader's archive and audit record are unchanged
     */
    @Test
    public void test_uploadBundleAsync_namedAfterAuditOnlyBundleOfAnotherUser_isForbiddenAndChangesNothing()
            throws Exception {
        final User uploader = newPublishingQueueUser();
        final User otherUser = newPublishingQueueUser();
        final String id = auditOnlyBundleOf(uploader);
        final byte[] archive = foreignArchive(otherUser);

        final int status = uploadAsync(otherUser, uploadOf(id + ".tar.gz", archive));

        checkAuditOnlyBundleUnchanged(status, id, uploader);
    }

    /**
     * Given: a bundle id that exists only as an audit record and an archive from a user's upload
     * When:  a CMS Administrator uploads a file named after that id through the synchronous upload
     * Then:  200
     */
    @Test
    public void test_uploadBundleSync_adminOverAuditOnlyBundleOfAnotherUser_isAccepted()
            throws Exception {
        final String id = auditOnlyBundleOf(newPublishingQueueUser());
        final byte[] archive = foreignArchive(adminUser);

        final int status = statusOf(Try.of(() -> bundleResource.uploadBundleSync(
                mockRequestFor(adminUser), response, uploadOf(id + ".tar.gz", archive))));

        assertEquals(Status.OK.getStatusCode(), status);
    }

    /**
     * Stores an archive and an audit record for a new bundle id exactly as a user's upload does
     * (the audit record carries the uploader's id), without creating a bundle record.
     *
     * @return the bundle id
     */
    private static String auditOnlyBundleOf(final User uploader) throws Exception {
        final String id = "audit-only-" + System.nanoTime();
        createdBundleIds.add(id);
        Files.write(archiveOf(id).toPath(), AUDIT_ONLY_ARCHIVE);
        PublishAuditAPI.getInstance().updateAuditTable(uploader.getUserId(), uploader.getUserId(), id);
        return id;
    }

    private static final byte[] AUDIT_ONLY_ARCHIVE =
            "the uploader's archive".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    /**
     * Checks, collecting every failure, that an upload over an audit-only bundle was refused with
     * 403 and left its archive and audit record (still naming the first uploader) as they were.
     */
    private void checkAuditOnlyBundleUnchanged(final int uploadStatus, final String id,
            final User uploader) throws Exception {
        collector.checkThat("the upload is refused", uploadStatus,
                is(Status.FORBIDDEN.getStatusCode()));
        collector.checkThat("the uploader's archive is unchanged", Arrays.equals(
                AUDIT_ONLY_ARCHIVE, Files.readAllBytes(archiveOf(id).toPath())), is(true));
        final PublishAuditStatus audit = APILocator.getPublishAuditAPI().getPublishAuditStatus(id);
        collector.checkThat("the audit record is unchanged", audit.getStatus(),
                is(PublishAuditStatus.Status.RECEIVED_BUNDLE));
        collector.checkThat("the audit record still names the first uploader",
                audit.getStatusPojo().getEndpointsMap().keySet(),
                is(java.util.Collections.singleton(uploader.getUserId())));
    }

    /**
     * Archive bytes of a generated bundle that no longer exists, for an upload to carry.
     */
    private byte[] foreignArchive(final User owner) throws Exception {
        foreignBundleId(owner);
        return foreignArchive;
    }

    /**
     * Given: a bundle owned by one user that has a queue row with a publish date and no audit
     *        record yet, as right after a push of a bundle with assets
     * When:  another back-end user with the Publishing Queue lists its assets
     * Then:  200, because the bundle is listed as a publishing job
     */
    @Test
    public void test_getPublishQueueElements_bundleOfAnotherUserWithDatedQueueRow_isAllowed()
            throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        insertQueueRow(bundle.getId(), new Date());

        final Response resp = bundleResource.getPublishQueueElements(bundle.getId(), null,
                mockRequestFor(newPublishingQueueUser()), response);

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a bundle owned by one user that has a queue row without a publish date, as after an
     *        asset is added to a bundle that has not been pushed
     * When:  another back-end user with the Publishing Queue lists its assets
     * Then:  403, because the bundle is not listed as a publishing job
     */
    @Test
    public void test_getPublishQueueElements_bundleOfAnotherUserWithUndatedQueueRow_isForbidden()
            throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        insertQueueRow(bundle.getId(), null);
        final User otherUser = newPublishingQueueUser();

        assertThrows(ForbiddenException.class, () -> bundleResource.getPublishQueueElements(
                bundle.getId(), null, mockRequestFor(otherUser), response));
    }

    /**
     * Adds one publishing queue row for the bundle, with the given publish date (or none).
     */
    private static void insertQueueRow(final String bundleId, final Date publishDate)
            throws DotDataException {
        new DotConnect().setSQL("INSERT INTO publishing_queue (operation, asset, language_id,"
                        + " entered_date, publish_date, type, bundle_id) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .addParam(1L)
                .addParam(UUIDGenerator.generateUuid())
                .addParam(1L)
                .addParam(new Date())
                .addParam(publishDate)
                .addParam("contentlet")
                .addParam(bundleId)
                .loadResult();
    }

    /** The archive bytes of the last bundle made by {@link #foreignBundleId(User)}. */
    private byte[] foreignArchive;

    /**
     * Generates an empty bundle owned by the given user, keeps its archive bytes in
     * {@link #foreignArchive}, and then removes the bundle and its archive, as if the archive had
     * been generated on another server.
     *
     * @return the id of the removed bundle
     */
    private String foreignBundleId(final User owner) throws Exception {
        final Bundle bundle = newGeneratedUnsentBundle(owner);
        final File archive = archiveOf(bundle.getId());
        foreignArchive = Files.readAllBytes(archive.toPath());
        APILocator.getBundleAPI().deleteBundle(bundle.getId());
        Files.deleteIfExists(archive.toPath());
        return bundle.getId();
    }

    /**
     * Checks, collecting every failure, that an upload over another user's unsent bundle was
     * refused and left the bundle as it was.
     */
    private void checkUploadChangedNothing(final int uploadStatus, final Bundle bundle,
            final byte[] archiveBefore, final User uploader) throws Exception {
        collector.checkThat("the upload is refused", uploadStatus,
                is(Status.FORBIDDEN.getStatusCode()));
        collector.checkThat("the owner's archive is unchanged",
                Arrays.equals(archiveBefore, Files.readAllBytes(archiveOf(bundle.getId()).toPath())),
                is(true));
        collector.checkThat("no audit record is created for the bundle",
                APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()), nullValue());
        collector.checkThat("the uploader still cannot download the bundle",
                bundleResource.downloadBundle(mockRequestFor(uploader), response, bundle.getId())
                        .getStatus(), is(Status.FORBIDDEN.getStatusCode()));
        collector.checkThat("the uploader still cannot read the bundle",
                statusOf(Try.of(() -> bundleResource.getPublishQueueElements(bundle.getId(), null,
                        mockRequestFor(uploader), response))),
                is(Status.FORBIDDEN.getStatusCode()));
    }

    /**
     * Checks, collecting every failure, that an upload over another user's listed bundle was
     * refused and left its archive and audit record as they were.
     */
    private void checkListedBundleUnchanged(final int uploadStatus, final Bundle bundle,
            final byte[] archiveBefore) throws Exception {
        collector.checkThat("the upload is refused", uploadStatus,
                is(Status.FORBIDDEN.getStatusCode()));
        collector.checkThat("the owner's archive is unchanged",
                Arrays.equals(archiveBefore, Files.readAllBytes(archiveOf(bundle.getId()).toPath())),
                is(true));
        collector.checkThat("the audit record is unchanged",
                APILocator.getPublishAuditAPI().getPublishAuditStatus(bundle.getId()).getStatus(),
                is(PublishAuditStatus.Status.SUCCESS));
    }

    /**
     * A gzipped tar archive with one file entry of the given name.
     */
    private static byte[] tarGzWithEntry(final String entryName) throws java.io.IOException {
        final byte[] content = "content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (org.apache.commons.compress.archivers.tar.TarArchiveOutputStream tar =
                new org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(
                        new java.util.zip.GZIPOutputStream(bytes))) {
            final org.apache.commons.compress.archivers.tar.TarArchiveEntry entry =
                    new org.apache.commons.compress.archivers.tar.TarArchiveEntry(entryName);
            entry.setSize(content.length);
            tar.putArchiveEntry(entry);
            tar.write(content);
            tar.closeArchiveEntry();
        }
        return bytes.toByteArray();
    }

    /**
     * The HTTP status of a resource call: the response's, or the one its exception maps to.
     */
    private static int statusOf(final Try<Response> call) {
        if (call.isSuccess()) {
            return call.get().getStatus();
        }
        if (call.getCause() instanceof javax.ws.rs.WebApplicationException) {
            return ((javax.ws.rs.WebApplicationException) call.getCause()).getResponse().getStatus();
        }
        throw new AssertionError("Unexpected failure: " + call.getCause(), call.getCause());
    }

    /**
     * Calls the asynchronous upload endpoint as the given user and waits for its response.
     *
     * @return the HTTP status it resumed with
     */
    private static int uploadAsync(final User user, final FormDataMultiPart multipart)
            throws Exception {
        final CompletableFuture<Object> resumed = new CompletableFuture<>();
        final AsyncResponse asyncResponse = new MockAsyncResponse(resumed::complete,
                resumed::complete);
        bundleResource.uploadBundleAsync(mockRequestFor(user), response, asyncResponse, multipart);
        final Object result = resumed.get(60, TimeUnit.SECONDS);
        if (result instanceof Response) {
            return ((Response) result).getStatus();
        }
        throw new AssertionError("Unexpected failure: " + result);
    }

    /**
     * An upload of one file with the given name and content.
     */
    private static FormDataMultiPart uploadOf(final String fileName, final byte[] content) {
        final BodyPart bodyPart = mock(BodyPart.class);
        when(bodyPart.getEntity()).thenReturn(new ByteArrayInputStream(content));
        final ContentDisposition meta = mock(ContentDisposition.class);
        when(bodyPart.getContentDisposition()).thenReturn(meta);
        when(meta.getFileName()).thenReturn(fileName);
        final FormDataMultiPart multipart = mock(FormDataMultiPart.class);
        when(multipart.getBodyParts()).thenReturn(list(bodyPart));
        return multipart;
    }

    /**
     * Creates a bundle that has not been sent, owned by the given user, and generates its archive.
     * The test filter it needs is dropped afterwards by reloading the filters dotCMS ships, which
     * later uploads use to receive bundles.
     */
    private static Bundle newGeneratedUnsentBundle(final User owner) throws DotDataException {
        return newGeneratedUnsentBundle(newUnsentBundle(owner));
    }

    private static Bundle newGeneratedUnsentBundle(final Bundle bundle) throws DotDataException {
        createFilter();
        try {
            bundle.setOperation(PushPublisherConfig.Operation.PUBLISH.ordinal());
            APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);
        } finally {
            PublisherAPIImpl.class.cast(APILocator.getPublisherAPI()).init();
        }
        return bundle;
    }

    /**
     * The archive a bundle id is stored under in the bundles directory.
     */
    private static File archiveOf(final String bundleId) {
        return new File(ConfigUtils.getBundlePath(), bundleId + ".tar.gz");
    }

    /**
     * Given: a bundle that has not been sent, owned by a back-end user who has only the new
     *        Publishing Queue portlet
     * When:  the owner deletes it by id
     * Then:  200, and the bundle is reported as found for deletion
     */
    @Test
    public void test_deleteBundlesByIdentifiers_newPublishingQueueOnly_isAccepted() throws Exception {
        final User owner = newUserWithPortlet(PortletID.PUBLISHING_QUEUE_BETA);
        final Bundle bundle = newUnsentBundle(owner);
        final DeleteBundlesByIdentifierForm form = new DeleteBundlesByIdentifierForm.Builder()
                .identifiers(list(bundle.getId())).build();

        final Response resp = bundleResource.deleteBundlesByIdentifiers(mockRequestFor(owner),
                response, form);

        assertEquals(Status.OK.getStatusCode(), resp.getStatus());
    }

    /**
     * Given: a bundle owned by a back-end user with the Publishing Queue, whose archive in the
     *        bundles directory is a link to a file outside that directory
     * When:  the owner downloads it
     * Then:  404, the same answer as for a bundle with no archive
     */
    @Test
    public void test_downloadBundle_archiveLinkedOutsideBundlesDir_isNotFound() throws Exception {
        final User owner = newPublishingQueueUser();
        final Bundle bundle = newUnsentBundle(owner);
        final Path outside = Files.createTempFile("outside-bundles-dir", ".tar.gz");
        final Path archive = new File(ConfigUtils.getBundlePath(), bundle.getId() + ".tar.gz").toPath();
        try {
            Files.createDirectories(archive.getParent());
            Files.createSymbolicLink(archive, outside);

            final Response resp = bundleResource.downloadBundle(mockRequestFor(owner), response,
                    bundle.getId());

            assertEquals(Status.NOT_FOUND.getStatusCode(), resp.getStatus());
        } finally {
            Files.deleteIfExists(archive);
            Files.deleteIfExists(outside);
        }
    }

    /**
     * Given: a bundle that has not been sent, owned by one user
     * When:  another back-end user with the Publishing Queue downloads its manifest
     * Then:  403
     */
    @Test
    public void test_downloadManifest_unsentBundleOfAnotherUser_isForbidden() throws Exception {
        final Bundle bundle = newUnsentBundle(newBackendUser());
        final User otherUser = newPublishingQueueUser();

        assertThrows(ForbiddenException.class, () -> bundleResource.downloadManifest(
                bundle.getId(), mockRequestFor(otherUser), response));
    }

    /**
     * Given: a bundle owned by a back-end user without the Publishing Queue
     * When:  that user downloads its manifest
     * Then:  the request is refused because the Publishing Queue is required
     */
    @Test
    public void test_downloadManifest_userWithoutPublishingQueue_isRejected() throws Exception {
        final User owner = newBackendUser();
        final Bundle bundle = newUnsentBundle(owner);

        assertThrows(SecurityException.class, () -> bundleResource.downloadManifest(
                bundle.getId(), mockRequestFor(owner), response));
    }

    private static Contentlet newContentlet() {
        final Host site = new SiteDataGen().nextPersisted();
        final ContentType contentType = new ContentTypeDataGen().host(site).nextPersisted();
        return new ContentletDataGen(contentType.id()).host(site).nextPersisted();
    }

    private static void pushHistoryFor(final String assetId, final Environment environment) {
        new PushedAssetDataGen()
                .assetId(assetId)
                .assetType(PusheableAsset.CONTENTLET.toString())
                .bundle(new BundleDataGen().nextPersisted())
                .publishingEndPoint(new PushPublishingEndPointDataGen().environment(environment).nextPersisted())
                .environment(environment)
                .pushDate(new Date())
                .publisher(PushPublisher.class)
                .nextPersisted();
    }
}
