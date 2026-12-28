package com.dotcms.rest.api.v1.publishing;

import com.dotcms.datagen.BundleDataGen;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.EnvironmentDataGen;
import com.dotcms.datagen.FilterDescriptorDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.LayoutDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.datagen.TemplateDataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHeaderRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.request.MockSessionRequest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.publisher.ajax.RemotePublishAjaxAction;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditHistory;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.util.PusheableAsset;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Layout;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.beans.Permission;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.BundleResource;
import com.dotmarketing.business.Role;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;

import com.dotcms.publisher.business.EndpointDetail;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.business.PublisherAPI;
import com.dotcms.publisher.business.PublisherTestUtil;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.publisher.pusher.PushPublisherConfig;
import com.dotcms.publishing.PublisherConfig.Operation;
import com.dotcms.publishing.PublisherConfig.DeliveryStrategy;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ConflictException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.SecurityException;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import com.dotcms.datagen.PushPublishingEndPointDataGen;
import com.dotcms.publishing.BundlerUtil;
import com.dotcms.publishing.PublisherConfig;
import com.dotmarketing.util.UUIDGenerator;
import org.apache.commons.io.FileUtils;
import java.io.File;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.junit.Assert.*;

/**
 * Integration tests for PublishingResource - focuses on DATA CORRECTNESS and BUSINESS LOGIC.
 * HTTP layer testing (auth, status codes) is handled by Postman collection.
 *
 * Tests verify:
 * - Filtering logic (status, text filter)
 * - Pagination behavior
 * - Response data correctness from database
 * - Sorting order
 * - Asset preview limiting
 */
public class PublishingResourceIntegrationTest {

    private static PublishAuditAPI publishAuditAPI;
    private static User adminUser;
    private static List<String> createdBundleIds;
    private static List<String> createdEnvironmentIds;
    private static List<String> createdFilterKeys;
    private static List<User> createdUsers;
    private static List<Layout> createdLayouts;
    private static PublishingResource publishingResource;
    private static HttpServletResponse response;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        publishAuditAPI = PublishAuditAPI.getInstance();
        adminUser = TestUserUtils.getAdminUser();

        // Ensure admin user has backend role (fixes race condition in role initialization)
        final Role backendRole = TestUserUtils.getBackendRole();
        APILocator.getRoleAPI().addRoleToUser(backendRole, adminUser);

        createdBundleIds = new ArrayList<>();
        createdEnvironmentIds = new ArrayList<>();
        createdFilterKeys = new ArrayList<>();
        createdUsers = new ArrayList<>();
        createdLayouts = new ArrayList<>();
        publishingResource = new PublishingResource();
        response = new MockHttpResponse();
    }

    @AfterClass
    public static void cleanup() {
        // Cleanup bundles
        if (createdBundleIds != null) {
            for (final String bundleId : createdBundleIds) {
                try {
                    publishAuditAPI.deletePublishAuditStatus(bundleId);
                    APILocator.getBundleAPI().deleteBundleAndDependencies(bundleId, adminUser);
                } catch (Exception e) {
                    // Ignore cleanup errors
                }
            }
        }

        // Cleanup environments
        if (createdEnvironmentIds != null) {
            for (final String envId : createdEnvironmentIds) {
                try {
                    final Environment env = APILocator.getEnvironmentAPI().findEnvironmentById(envId);
                    if (env != null) {
                        APILocator.getEnvironmentAPI().deleteEnvironment(envId);
                    }
                } catch (Exception e) {
                    // Ignore cleanup errors
                }
            }
        }

        // Cleanup layouts created by tests
        if (createdLayouts != null) {
            for (final Layout layout : createdLayouts) {
                try {
                    APILocator.getLayoutAPI().removeLayout(
                            APILocator.getLayoutAPI().findLayout(layout.getId()));
                } catch (Exception e) {
                    // Ignore cleanup errors
                }
            }
        }

        // Cleanup users created by tests
        if (createdUsers != null) {
            for (final User user : createdUsers) {
                UserDataGen.remove(user, Boolean.TRUE);
            }
        }


        // Note: Filters are stored in memory and will be cleared on restart
    }

    // =========================================================================
    // FILTERING TESTS - Verify filter logic returns correct data
    // =========================================================================

    /**
     * Given: Bundles with different statuses exist
     * When: Filter by single status (SUCCESS)
     * Then: Only bundles with that status are returned
     */
    @Test
    public void test_filterByStatus_returnsOnlyMatchingStatus() throws Exception {
        final String successId = createBundleWithStatus("filter-success", Status.SUCCESS);
        final String failedId = createBundleWithStatus("filter-failed", Status.FAILED_TO_PUBLISH);

        final ResponseEntityPublishingJobsView result = callEndpoint(null, "SUCCESS");

        final List<PublishingJobView> jobs = result.getEntity();
        assertNotNull(jobs);

        // ALL returned jobs must have SUCCESS status
        for (final PublishingJobView job : jobs) {
            assertEquals("All jobs should have SUCCESS status", Status.SUCCESS, job.status());
        }

        // Our SUCCESS bundle must be present
        assertTrue("Should contain our SUCCESS bundle",
                jobs.stream().anyMatch(j -> successId.equals(j.bundleId())));

        // Our FAILED bundle must NOT be present
        assertFalse("Should NOT contain FAILED bundle",
                jobs.stream().anyMatch(j -> failedId.equals(j.bundleId())));
    }

    /**
     * Given: Bundles with different statuses exist
     * When: Filter by multiple statuses (SUCCESS,FAILED_TO_PUBLISH)
     * Then: Bundles matching ANY of the statuses are returned
     */
    @Test
    public void test_filterByMultipleStatuses_returnsAllMatching() throws Exception {
        final String successId = createBundleWithStatus("multi-success", Status.SUCCESS);
        final String failedId = createBundleWithStatus("multi-failed", Status.FAILED_TO_PUBLISH);
        final String waitingId = createBundleWithStatus("multi-waiting", Status.WAITING_FOR_PUBLISHING);

        final ResponseEntityPublishingJobsView result = callEndpoint(null, "SUCCESS,FAILED_TO_PUBLISH");

        final List<PublishingJobView> jobs = result.getEntity();

        // All returned jobs must have one of the filtered statuses
        for (final PublishingJobView job : jobs) {
            assertTrue("Status should be SUCCESS or FAILED_TO_PUBLISH",
                    Status.SUCCESS.equals(job.status()) || Status.FAILED_TO_PUBLISH.equals(job.status()));
        }

        // WAITING bundle must NOT be present
        assertFalse("Should NOT contain WAITING_FOR_PUBLISHING bundle",
                jobs.stream().anyMatch(j -> waitingId.equals(j.bundleId())));
    }

    /**
     * Given: Bundles with specific names exist
     * When: Filter by text (partial match on name)
     * Then: Only bundles with matching names are returned
     */
    @Test
    public void test_filterByText_matchesBundleName() throws Exception {
        final String stagingId = createBundleWithStatus("staging-deployment-xyz", Status.SUCCESS);
        final String prodId = createBundleWithStatus("production-release", Status.SUCCESS);

        final ResponseEntityPublishingJobsView result = callEndpoint("staging", null);

        final List<PublishingJobView> jobs = result.getEntity();

        // Should find staging bundle
        assertTrue("Should find staging bundle",
                jobs.stream().anyMatch(j -> stagingId.equals(j.bundleId())));

        // Should NOT find production bundle (unless its ID happens to contain "staging")
        final boolean prodFound = jobs.stream()
                .anyMatch(j -> prodId.equals(j.bundleId()) &&
                        (j.bundleName() == null || !j.bundleName().toLowerCase().contains("staging")));
        assertFalse("Should NOT find production bundle", prodFound);
    }

    /**
     * Given: Bundles exist
     * When: Filter by partial bundle ID
     * Then: Bundles with matching IDs are returned
     */
    @Test
    public void test_filterByText_matchesBundleId() throws Exception {
        final String bundleId = createBundleWithStatus("id-search-test", Status.SUCCESS);
        final String partialId = bundleId.substring(0, 8);

        final ResponseEntityPublishingJobsView result = callEndpoint(partialId, null);

        assertTrue("Should find bundle by partial ID",
                result.getEntity().stream().anyMatch(j -> j.bundleId().contains(partialId)));
    }

    /**
     * Given: Bundles exist
     * When: Combined filter (text + status)
     * Then: Only bundles matching BOTH criteria are returned
     */
    @Test
    public void test_combinedFilters_requiresBothMatch() throws Exception {
        final String targetId = createBundleWithStatus("combined-test-bundle", Status.SUCCESS);
        final String wrongStatusId = createBundleWithStatus("combined-test-wrong", Status.FAILED_TO_PUBLISH);
        final String wrongNameId = createBundleWithStatus("other-name", Status.SUCCESS);

        final ResponseEntityPublishingJobsView result = callEndpoint("combined-test", "SUCCESS");

        final List<PublishingJobView> jobs = result.getEntity();

        // Should find target (matches both)
        assertTrue("Should find bundle matching both filters",
                jobs.stream().anyMatch(j -> targetId.equals(j.bundleId())));

        // Should NOT find wrong status (name matches, status doesn't)
        assertFalse("Should NOT find bundle with wrong status",
                jobs.stream().anyMatch(j -> wrongStatusId.equals(j.bundleId())));
    }

    /**
     * Given: No bundles match filter
     * When: Filter applied
     * Then: Empty list returned (not error)
     */
    @Test
    public void test_filterWithNoMatches_returnsEmptyList() throws Exception {
        final ResponseEntityPublishingJobsView result = callEndpoint(
                "nonexistent-bundle-xyz-12345", null);

        assertNotNull(result);
        assertNotNull(result.getEntity());
        assertTrue("Should return empty list", result.getEntity().isEmpty());
        assertEquals("Total entries should be 0", 0, result.getPagination().getTotalEntries());
    }

    // =========================================================================
    // PAGINATION TESTS - Verify pagination logic
    // =========================================================================

    /**
     * Given: Page number is 0 or negative
     * When: Request made
     * Then: Returns 400 Bad Request
     */
    @Test(expected = BadRequestException.class)
    public void test_pagination_invalidPage_returns400() throws Exception {
        callEndpoint(0, 50, null, null);
    }

    /**
     * Given: per_page exceeds maximum (500)
     * When: Request made
     * Then: Returns 400 Bad Request
     */
    @Test(expected = BadRequestException.class)
    public void test_pagination_perPageExceedsMax_returns400() throws Exception {
        callEndpoint(1, 1000, null, null);
    }

    /**
     * Given: per_page is 0 or negative
     * When: Request made
     * Then: Returns 400 Bad Request
     */
    @Test(expected = BadRequestException.class)
    public void test_pagination_invalidPerPage_returns400() throws Exception {
        callEndpoint(1, 0, null, null);
    }

    // =========================================================================
    // RESPONSE DATA CORRECTNESS - Verify fields are populated correctly
    // =========================================================================

    /**
     * Given: Bundle with known data exists
     * When: Retrieved via API
     * Then: All response fields are correctly populated
     */
    @Test
    public void test_responseFields_allFieldsPopulatedCorrectly() throws Exception {
        final String bundleName = "field-verification-bundle";
        final String bundleId = createBundleWithStatus(bundleName, Status.SUCCESS);

        final ResponseEntityPublishingJobsView result = callEndpoint(bundleId, null);

        final PublishingJobView job = result.getEntity().stream()
                .filter(j -> bundleId.equals(j.bundleId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Bundle not found"));

        // Verify all required fields
        assertEquals("bundleId should match", bundleId, job.bundleId());
        assertEquals("bundleName should match", bundleName, job.bundleName());
        assertEquals("status should be SUCCESS", Status.SUCCESS, job.status());
        assertNotNull("createDate should not be null", job.createDate());
        assertTrue("assetCount should be >= 0", job.assetCount() >= 0);
        assertNotNull("assetPreview should not be null", job.assetPreview());
        assertTrue("environmentCount should be >= 0", job.environmentCount() >= 0);
        assertTrue("numTries should be >= 0", job.numTries() >= 0);

        // Verify statusUpdated is logically after or equal to createDate
        if (job.statusUpdated() != null) {
            assertFalse("statusUpdated should not be before createDate",
                    job.statusUpdated().isBefore(job.createDate()));
        }
    }

    /**
     * Given: Bundle with multiple assets exists
     * When: Retrieved via API
     * Then: Asset preview limited to 3, but assetCount shows total
     *       AND the previewed assets are from our created set
     */
    @Test
    public void test_assetPreview_limitedToThreeWithCorrectCount() throws Exception {
        final int totalAssets = 5;
        final List<String> createdAssetIds = new ArrayList<>();
        final String bundleId = createBundleWithAssets("asset-limit-test", totalAssets, createdAssetIds);

        final ResponseEntityPublishingJobsView result = callEndpoint(bundleId, null);

        final PublishingJobView job = result.getEntity().stream()
                .filter(j -> bundleId.equals(j.bundleId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Bundle not found"));

        assertTrue("Asset preview should have at most 3 items",
                job.assetPreview().size() <= 3);
        assertEquals("Asset count should reflect total",
                totalAssets, job.assetCount());

        // Verify all previewed assets are from our created set
        for (final AssetPreviewView asset : job.assetPreview()) {
            assertTrue("Previewed asset should be from created set: " + asset.id(),
                    createdAssetIds.contains(asset.id()));
        }
    }

    /**
     * Given: Bundle with assets exists
     * When: Retrieved via API
     * Then: Asset preview contains id, title, and type for each asset
     *       AND the asset IDs match the contentlets we created
     */
    @Test
    public void test_assetPreview_containsRequiredFields() throws Exception {
        final List<String> createdAssetIds = new ArrayList<>();
        final String bundleId = createBundleWithAssets("asset-fields-test", 2, createdAssetIds);

        final ResponseEntityPublishingJobsView result = callEndpoint(bundleId, null);

        final PublishingJobView job = result.getEntity().stream()
                .filter(j -> bundleId.equals(j.bundleId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Bundle not found"));

        assertFalse("Should have asset preview", job.assetPreview().isEmpty());

        for (final AssetPreviewView asset : job.assetPreview()) {
            assertNotNull("Asset id should not be null", asset.id());
            assertNotNull("Asset title should not be null", asset.title());
            assertNotNull("Asset type should not be null", asset.type());
            assertFalse("Asset id should not be empty", asset.id().isEmpty());
            assertFalse("Asset type should not be empty", asset.type().isEmpty());

            // Verify the asset ID is one we actually created
            assertTrue("Asset ID should be from created contentlets: " + asset.id(),
                    createdAssetIds.contains(asset.id()));
        }
    }

    // =========================================================================
    // SORTING TESTS - Verify sort order
    // =========================================================================

    /**
     * Given: Multiple bundles with different statusUpdated times
     * When: Retrieved via API
     * Then: Results are sorted by statusUpdated DESC (newest first)
     */
    @Test
    public void test_sorting_byStatusUpdatedDescending() throws Exception {
        // Create bundles with deliberate time gaps
        final String olderId = createBundleWithStatus("sort-older", Status.SUCCESS);
        Thread.sleep(100); // Ensure time difference
        final String newerId = createBundleWithStatus("sort-newer", Status.SUCCESS);

        final ResponseEntityPublishingJobsView result = callEndpoint("sort-", null);

        final List<PublishingJobView> jobs = result.getEntity();
        assertTrue("Should have at least 2 results", jobs.size() >= 2);

        // Find positions
        int newerPos = -1, olderPos = -1;
        for (int i = 0; i < jobs.size(); i++) {
            if (newerId.equals(jobs.get(i).bundleId())) newerPos = i;
            if (olderId.equals(jobs.get(i).bundleId())) olderPos = i;
        }

        assertTrue("Newer bundle should appear before older (DESC order)",
                newerPos < olderPos);
    }

    // =========================================================================
    // VALIDATION TESTS - Verify input validation
    // =========================================================================

    /**
     * Given: Invalid status value
     * When: Request made
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_invalidStatus_throwsBadRequest() throws Exception {
        callEndpoint(null, "INVALID_STATUS_XYZ");
    }

    /**
     * Given: Mix of valid and invalid status values
     * When: Request made
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_mixedValidInvalidStatus_throwsBadRequest() throws Exception {
        callEndpoint(null, "SUCCESS,INVALID_STATUS");
    }

    // =========================================================================
    // PURGE ENDPOINT TESTS - Verify bulk delete by status
    // =========================================================================

    /**
     * Given: Bundles with SUCCESS status exist
     * When: Purge by SUCCESS status
     * Then: Returns acknowledgment and bundles are deleted asynchronously
     */
    @Test
    public void test_purgeByStatus_success() throws Exception {
        // Create bundles to purge
        final String bundle1 = createBundleWithStatus("purge-success-1", Status.SUCCESS);
        final String bundle2 = createBundleWithStatus("purge-success-2", Status.SUCCESS);
        // Create a bundle that should NOT be purged
        final String keepBundle = createBundleWithStatus("purge-keep", Status.WAITING_FOR_PUBLISHING);

        // Call purge
        final ResponseEntityPurgeView result = callPurgeEndpoint("SUCCESS");

        // Verify immediate acknowledgment
        assertNotNull(result);
        final PurgeResultView entity = result.getEntity();
        assertTrue(entity.message().contains("Purge operation started"));
        assertTrue(entity.statusesRequested().contains("SUCCESS"));

        // Wait for async purge to complete and verify bundles are deleted
        final BundleAPI bundleAPI = APILocator.getBundleAPI();
        await().atMost(10, TimeUnit.SECONDS).until(() ->
                bundleAPI.getBundleById(bundle1) == null &&
                bundleAPI.getBundleById(bundle2) == null);

        // Verify kept bundle still exists
        assertNotNull("WAITING bundle should not be deleted", bundleAPI.getBundleById(keepBundle));

        // Remove from cleanup list since already deleted
        createdBundleIds.remove(bundle1);
        createdBundleIds.remove(bundle2);
    }

    /**
     * Given: Bundles with various statuses exist
     * When: Purge without status parameter
     * Then: Uses safe defaults (all terminal + queued, excludes in-progress)
     */
    @Test
    public void test_purgeWithoutStatus_usesDefaults() throws Exception {
        final String successBundle = createBundleWithStatus("purge-default-success", Status.SUCCESS);
        final String failedBundle = createBundleWithStatus("purge-default-failed", Status.FAILED_TO_PUBLISH);
        // Create all in-progress bundles that must survive the purge
        final String bundlingBundle = createBundleWithStatus("purge-default-bundling", Status.BUNDLING);
        final String sendingBundle = createBundleWithStatus("purge-default-sending", Status.SENDING_TO_ENDPOINTS);
        final String publishingBundle = createBundleWithStatus("purge-default-publishing", Status.PUBLISHING_BUNDLE);

        // Call purge without status (uses defaults)
        final ResponseEntityPurgeView result = callPurgeEndpoint(null);

        assertNotNull(result);
        final PurgeResultView entity = result.getEntity();
        final List<String> statusesRequested = entity.statusesRequested();
        // Should include safe statuses
        assertTrue("Should include SUCCESS", statusesRequested.contains("SUCCESS"));
        assertTrue("Should include FAILED_TO_PUBLISH", statusesRequested.contains("FAILED_TO_PUBLISH"));
        // Should NOT include in-progress statuses
        assertFalse("Should NOT include BUNDLING", statusesRequested.contains("BUNDLING"));
        assertFalse("Should NOT include SENDING_TO_ENDPOINTS", statusesRequested.contains("SENDING_TO_ENDPOINTS"));
        assertFalse("Should NOT include PUBLISHING_BUNDLE", statusesRequested.contains("PUBLISHING_BUNDLE"));

        // Wait for async purge to delete terminal bundles
        final BundleAPI bundleAPI = APILocator.getBundleAPI();
        await().atMost(10, TimeUnit.SECONDS).until(() ->
                bundleAPI.getBundleById(successBundle) == null &&
                bundleAPI.getBundleById(failedBundle) == null);

        // Verify ALL in-progress bundles survived the purge (safety guarantee)
        assertNotNull("BUNDLING bundle should NOT be deleted by default purge",
                bundleAPI.getBundleById(bundlingBundle));
        assertNotNull("SENDING_TO_ENDPOINTS bundle should NOT be deleted by default purge",
                bundleAPI.getBundleById(sendingBundle));
        assertNotNull("PUBLISHING_BUNDLE bundle should NOT be deleted by default purge",
                bundleAPI.getBundleById(publishingBundle));

        createdBundleIds.remove(successBundle);
        createdBundleIds.remove(failedBundle);
    }

    /**
     * Given: Request to purge BUNDLING status
     * When: Purge called
     * Then: BadRequestException thrown (cannot purge in-progress)
     */
    @Test(expected = BadRequestException.class)
    public void test_purge_rejectsInProgressStatus_bundling() throws Exception {
        callPurgeEndpoint("BUNDLING");
    }

    /**
     * Given: Request to purge SENDING_TO_ENDPOINTS status
     * When: Purge called
     * Then: BadRequestException thrown (cannot purge in-progress)
     */
    @Test(expected = BadRequestException.class)
    public void test_purge_rejectsInProgressStatus_sending() throws Exception {
        callPurgeEndpoint("SENDING_TO_ENDPOINTS");
    }

    /**
     * Given: Request to purge PUBLISHING_BUNDLE status
     * When: Purge called
     * Then: BadRequestException thrown (cannot purge in-progress)
     */
    @Test(expected = BadRequestException.class)
    public void test_purge_rejectsInProgressStatus_publishing() throws Exception {
        callPurgeEndpoint("PUBLISHING_BUNDLE");
    }

    /**
     * Given: Request to purge mix of safe and in-progress statuses
     * When: Purge called
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_purge_rejectsMixedStatuses() throws Exception {
        callPurgeEndpoint("SUCCESS,BUNDLING");
    }

    /**
     * Given: Request to purge invalid status
     * When: Purge called
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_purge_rejectsInvalidStatus() throws Exception {
        callPurgeEndpoint("INVALID_STATUS_XYZ");
    }

    // =========================================================================
    // DETAIL ENDPOINT TESTS - GET /v1/publishing/{bundleId}
    // =========================================================================

    /**
     * Given: Non-existent bundle ID
     * When: getPublishingJobDetails is called
     * Then: NotFoundException is thrown
     */
    @Test(expected = NotFoundException.class)
    public void test_getDetails_nonExistentBundle_returns404() throws Exception {
        publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, "non-existent-bundle-id-xyz");
    }

    /**
     * Given: Empty bundle ID
     * When: getPublishingJobDetails is called
     * Then: BadRequestException is thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_getDetails_emptyBundleId_returns400() throws Exception {
        publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, "");
    }

    /**
     * Given: Bundle with known data exists
     * When: getPublishingJobDetails is called
     * Then: All response fields are correctly populated
     */
    @Test
    public void test_getDetails_allFieldsPopulatedCorrectly() throws Exception {
        final String bundleName = "detail-verification-bundle";
        final String bundleId = createBundleWithStatus(bundleName, Status.SUCCESS);

        final ResponseEntityPublishingJobDetailView result = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId);

        final PublishingJobDetailView detail = result.getEntity();

        // Verify all required fields
        assertEquals("bundleId should match", bundleId, detail.bundleId());
        assertEquals("bundleName should match", bundleName, detail.bundleName());
        assertEquals("status should be SUCCESS", Status.SUCCESS, detail.status());
        assertNotNull("timestamps should not be null", detail.timestamps());
        assertNotNull("timestamps.createDate should not be null", detail.timestamps().createDate());
        assertTrue("assetCount should be >= 0", detail.assetCount() >= 0);
        assertTrue("numTries should be >= 0", detail.numTries() >= 0);
        assertNotNull("environments list should not be null", detail.environments());
    }

    /**
     * Given: Bundle with environment/endpoint data exists
     * When: getPublishingJobDetails is called
     * Then: Environment and endpoint details are populated correctly
     */
    @Test
    public void test_getDetails_environmentsAndEndpointsPopulated() throws Exception {
        final String bundleId = createBundleWithEnvironmentEndpoints("env-endpoint-test", Status.SUCCESS);

        final ResponseEntityPublishingJobDetailView result = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId);

        final PublishingJobDetailView detail = result.getEntity();

        // Should have at least one environment
        assertFalse("Should have environments", detail.environments().isEmpty());

        final EnvironmentDetailView env = detail.environments().get(0);
        assertNotNull("Environment id should not be null", env.id());
        assertNotNull("Environment name should not be null", env.name());
        assertFalse("Environment should have endpoints", env.endpoints().isEmpty());

        final EndpointDetailView endpoint = env.endpoints().get(0);
        assertNotNull("Endpoint id should not be null", endpoint.id());
        assertNotNull("Endpoint serverName should not be null", endpoint.serverName());
    }

    /**
     * Given: Bundle with timestamps exists
     * When: getPublishingJobDetails is called
     * Then: All timestamps are correctly populated
     */
    @Test
    public void test_getDetails_timestampsPopulatedCorrectly() throws Exception {
        final String bundleId = createBundleWithTimestamps("timestamps-test", Status.SUCCESS);

        final ResponseEntityPublishingJobDetailView result = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId);

        final TimestampsView timestamps = result.getEntity().timestamps();

        assertNotNull("createDate should not be null", timestamps.createDate());
        // bundleStart, bundleEnd, publishStart, publishEnd may be null based on status
        // For SUCCESS, all timestamps should be set
        assertNotNull("bundleStart should not be null for completed bundle", timestamps.bundleStart());
        assertNotNull("bundleEnd should not be null for completed bundle", timestamps.bundleEnd());
        assertNotNull("publishStart should not be null for completed bundle", timestamps.publishStart());
        assertNotNull("publishEnd should not be null for completed bundle", timestamps.publishEnd());

        // Verify timestamps are logically ordered
        assertFalse("bundleEnd should not be before bundleStart",
                timestamps.bundleEnd().isBefore(timestamps.bundleStart()));
        assertFalse("publishEnd should not be before publishStart",
                timestamps.publishEnd().isBefore(timestamps.publishStart()));
    }

    /**
     * Given: Bundle with FAILED status and endpoint with stackTrace
     * When: getPublishingJobDetails is called
     * Then: stackTrace is included in the response for failed endpoints
     */
    @Test
    public void test_getDetails_stackTraceIncludedForFailedEndpoints() throws Exception {
        final String bundleId = createBundleWithFailedEndpoint("failed-stack-test");

        final ResponseEntityPublishingJobDetailView result = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId);

        final PublishingJobDetailView detail = result.getEntity();

        // Find the endpoint with stackTrace
        boolean foundStackTrace = false;
        for (final EnvironmentDetailView env : detail.environments()) {
            for (final EndpointDetailView endpoint : env.endpoints()) {
                if (endpoint.stackTrace() != null && !endpoint.stackTrace().isEmpty()) {
                    foundStackTrace = true;
                    break;
                }
            }
        }
        assertTrue("Should find stackTrace for failed endpoint", foundStackTrace);
    }

    /**
     * Given: Bundle with SUCCESS status and endpoint without failures
     * When: getPublishingJobDetails is called
     * Then: stackTrace is NOT included (null) in the response
     */
    @Test
    public void test_getDetails_stackTraceNotIncludedForSuccessfulEndpoints() throws Exception {
        final String bundleId = createBundleWithEnvironmentEndpoints("success-no-stack-test", Status.SUCCESS);

        final ResponseEntityPublishingJobDetailView result = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId);

        final PublishingJobDetailView detail = result.getEntity();

        // All endpoints should have null stackTrace
        for (final EnvironmentDetailView env : detail.environments()) {
            for (final EndpointDetailView endpoint : env.endpoints()) {
                assertNull("stackTrace should be null for successful endpoint: " + endpoint.id(),
                        endpoint.stackTrace());
            }
        }
    }

    // =========================================================================
    // SCHEDULED TIER TESTS - bundles pushed with a future date, no audit row yet
    // (issue #36267). A scheduled bundle lives in publishing_queue with a non-null
    // publish_date and has NO publishing_queue_audit row.
    // =========================================================================

    /**
     * Given: a bundle pushed with a future publishDate (no audit row)
     * When: listPublishingJobs is called with no status filter
     * Then: the bundle is returned with status SCHEDULED and queue/bundle-sourced metadata.
     */
    @Test
    public void test_scheduledBundle_visibleWithScheduledStatus() throws Exception {
        final Date publishDate = new Date(System.currentTimeMillis() + 3_600_000L); // +1h
        final Environment environment = createEnvironmentWithPermission("sched-env");
        final String bundleId = createScheduledBundle("scheduled-visible", 3, publishDate, environment);

        // Precondition: there is genuinely no audit row for this bundle.
        assertNull("Scheduled bundle must not have an audit row",
                publishAuditAPI.getPublishAuditStatus(bundleId));

        final PublishingJobView job = findJob(callEndpoint(null, null), bundleId);

        assertNotNull("Scheduled bundle must appear in the unfiltered list", job);
        assertEquals("Status must be SCHEDULED", Status.SCHEDULED, job.status());
        assertEquals("Asset count comes from the queue rows", 3, job.assetCount());
        assertEquals("Environment count comes from publishing_bundle_environment",
                1, job.environmentCount());
        assertNull("statusUpdated must be null for a scheduled bundle", job.statusUpdated());
        assertEquals("numTries must be 0", 0, job.numTries());
        assertNotNull("scheduledPublishDate must carry the future run time", job.scheduledPublishDate());
        assertTrue("scheduledPublishDate must be in the future",
                job.scheduledPublishDate().isAfter(Instant.now()));
        assertNotNull("createDate must be populated (queue entry time)", job.createDate());
    }

    /**
     * Given: a scheduled bundle and an audited (SUCCESS) bundle
     * When: filtering by ?status=SCHEDULED
     * Then: only the scheduled bundle is returned; audit rows are excluded.
     */
    @Test
    public void test_statusFilter_scheduledOnly() throws Exception {
        final String scheduledId = createScheduledBundle("sched-only",
                2, new Date(System.currentTimeMillis() + 3_600_000L), null);
        final String successId = createBundleWithStatus("sched-only-success", Status.SUCCESS);

        final List<PublishingJobView> jobs = callEndpoint(null, "SCHEDULED").getEntity();

        assertTrue("Scheduled bundle must be present",
                jobs.stream().anyMatch(j -> scheduledId.equals(j.bundleId())));
        assertFalse("Audit (SUCCESS) bundle must be excluded",
                jobs.stream().anyMatch(j -> successId.equals(j.bundleId())));
        assertTrue("Every returned job must be SCHEDULED",
                jobs.stream().allMatch(j -> j.status() == Status.SCHEDULED));
    }

    /**
     * Given: a scheduled bundle and a SUCCESS bundle
     * When: filtering by ?status=SCHEDULED,SUCCESS
     * Then: both tiers are returned.
     */
    @Test
    public void test_statusFilter_mixedScheduledAndAudit() throws Exception {
        final String scheduledId = createScheduledBundle("mixed-sched",
                1, new Date(System.currentTimeMillis() + 3_600_000L), null);
        final String successId = createBundleWithStatus("mixed-success", Status.SUCCESS);

        final List<PublishingJobView> jobs = callEndpoint(null, "SCHEDULED,SUCCESS").getEntity();

        assertTrue("Scheduled bundle must be present",
                jobs.stream().anyMatch(j -> scheduledId.equals(j.bundleId())));
        assertTrue("SUCCESS bundle must be present",
                jobs.stream().anyMatch(j -> successId.equals(j.bundleId())));
    }

    /**
     * Given: scheduled and audited bundles exist
     * When: listing with no filter
     * Then: the pagination total equals (all audit rows) + (all scheduled bundles).
     */
    @Test
    public void test_pagination_totalIncludesScheduledTier() throws Exception {
        createScheduledBundle("total-sched", 1,
                new Date(System.currentTimeMillis() + 3_600_000L), null);
        createBundleWithStatus("total-success", Status.SUCCESS);

        final int expectedTotal =
                publishAuditAPI.countPublishAuditStatus(null, java.util.List.of())
                        + PublisherAPI.getInstance().countScheduledBundleIds(null);

        final ResponseEntityPublishingJobsView result = callEndpoint(1, 500, null, null);

        assertEquals("Total must be the union of the audit and scheduled tiers",
                expectedTotal, result.getPagination().getTotalEntries());
    }

    /**
     * Given: a scheduled bundle (no audit row)
     * When: GET /v1/publishing/{bundleId} is called
     * Then: a SCHEDULED detail view is returned instead of a 404.
     */
    @Test
    public void test_getDetails_scheduledBundle_returnsScheduledDetailNot404() throws Exception {
        final Date publishDate = new Date(System.currentTimeMillis() + 3_600_000L);
        final Environment environment = createEnvironmentWithPermission("sched-detail-env");
        final String bundleId = createScheduledBundle("sched-detail", 2, publishDate, environment);

        final PublishingJobDetailView detail = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId).getEntity();

        assertEquals("Detail status must be SCHEDULED", Status.SCHEDULED, detail.status());
        assertEquals("Asset count from queue", 2, detail.assetCount());
        assertNotNull("scheduledPublishDate must be set", detail.scheduledPublishDate());
        assertNotNull("environments list must not be null", detail.environments());
        assertNotNull("timestamps.createDate must be populated", detail.timestamps().createDate());
    }

    /**
     * Given: a New bundle (never pushed: queue rows without a publish date, no audit row)
     * When: GET /v1/publishing/{bundleId} is called
     * Then: 404, as on the previous release, so the response contract stays the same; the Publishing
     *       Queue opens a New bundle's Set up dialog instead of its details
     */
    @Test(expected = NotFoundException.class)
    public void test_getDetails_newBundle_isNotFound() throws Exception {
        final String bundleId = createBundleForPush("new-detail-bundle");
        final var contentType = new ContentTypeDataGen().nextPersisted();
        PublisherAPI.getInstance().saveBundleAssets(List.of(
                new ContentletDataGen(contentType).nextPersisted().getIdentifier()),
                bundleId, adminUser);

        publishingResource.getPublishingJobDetails(mockAuthenticatedRequest(), response, bundleId);
    }

    /**
     * Given: a scheduled bundle
     * When: DELETE /v1/publishing/{bundleId} is called
     * Then: the bundle is canceled (its publishing_queue rows are removed) and it disappears
     *       from the SCHEDULED tier.
     */
    @Test
    public void test_deleteScheduledBundle_cancelsAndRemovesFromList() throws Exception {
        final String bundleId = createScheduledBundle("sched-delete",
                2, new Date(System.currentTimeMillis() + 3_600_000L), null);

        // Sanity: present before delete.
        assertNotNull("Scheduled bundle present before delete",
                findJob(callEndpoint(null, "SCHEDULED"), bundleId));

        publishingResource.deletePublishingJob(mockAuthenticatedRequest(), response, bundleId);

        assertNull("Scheduled bundle must be gone after cancel",
                findJob(callEndpoint(null, "SCHEDULED"), bundleId));
        assertTrue("Queue rows must be removed",
                PublisherAPI.getInstance().getQueueElementsByBundleId(bundleId).isEmpty());
    }

    /**
     * Simulates the cron picking the bundle up: once an audit row exists, the bundle must leave
     * the SCHEDULED tier and surface under its real audit status (WAITING_FOR_PUBLISHING), with no
     * double-counting.
     */
    @Test
    public void test_transition_whenAuditRowAppears_leavesScheduledTier() throws Exception {
        final String bundleId = createScheduledBundle("sched-transition",
                1, new Date(System.currentTimeMillis() + 3_600_000L), null);

        assertNotNull("Scheduled before pickup",
                findJob(callEndpoint(null, "SCHEDULED"), bundleId));

        // Cron pickup: insert the audit row exactly as PublisherQueueJob does first.
        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(Status.WAITING_FOR_PUBLISHING);
        auditStatus.setStatusPojo(new PublishAuditHistory());
        publishAuditAPI.insertPublishAuditStatus(auditStatus);

        assertNull("Must leave the SCHEDULED tier once an audit row exists",
                findJob(callEndpoint(null, "SCHEDULED"), bundleId));
        final PublishingJobView waiting = findJob(
                callEndpoint(null, "WAITING_FOR_PUBLISHING"), bundleId);
        assertNotNull("Must now surface under its real audit status", waiting);
        assertEquals(Status.WAITING_FOR_PUBLISHING, waiting.status());
    }

    /**
     * Regression guardrail for the original miss: the legacy queue query
     * ({@link PublisherAPI#getQueueBundleIds(int, int)}, which the JSP "Queue" tab used) and the
     * new {@code ?status=SCHEDULED} surface must agree that a future-pushed bundle exists. The bug
     * was precisely that it appeared in the former but not in the API.
     */
    @Test
    public void test_legacyQueueQuery_andScheduledApi_agree() throws Exception {
        final String bundleId = createScheduledBundle("sched-parity",
                1, new Date(System.currentTimeMillis() + 3_600_000L), null);

        final boolean inLegacyQueue = PublisherAPI.getInstance()
                .getQueueBundleIds(500, 0).stream()
                .anyMatch(row -> bundleId.equals(String.valueOf(row.get("bundle_id"))));
        final boolean inScheduledApi =
                findJob(callEndpoint(null, "SCHEDULED"), bundleId) != null;

        assertTrue("Legacy queue query must see the future-pushed bundle", inLegacyQueue);
        assertTrue("New SCHEDULED API must see the same bundle", inScheduledApi);
    }

    // =========================================================================
    // HELPER METHODS
    // =========================================================================

    /**
     * Creates a SCHEDULED bundle the same way a real push with a future date does: it persists a
     * bundle, (optionally) attaches an environment, writes publishing_queue rows via
     * {@code saveBundleAssets} and stamps a future {@code publish_date} via
     * {@code publishBundleAssets} — without ever creating a publishing_queue_audit row.
     */
    // =========================================================================
    // DUE-VS-FUTURE QUEUE TIER (#37449). A queued bundle whose publish date is already due is
    // reported as BUNDLE_REQUESTED (the first status PublisherQueueJob writes when it picks a
    // bundle up), with createDate = publish date. Only a future publish date is SCHEDULED.
    // Before the fix every queue-only bundle was SCHEDULED and createDate was the day the assets
    // were added to the draft, so a bundle pushed "now" showed as Scheduled with a months-old date.
    // =========================================================================

    /**
     * Creates a queue-only bundle whose publish date is {@code publishDate} and whose assets were
     * added to the draft 60 days earlier (backdated {@code entered_date}).
     */
    private String createDueQueuedBundle(final String bundleName, final Date publishDate) throws Exception {
        final String bundleId = createScheduledBundle(bundleName, 1, publishDate, null);
        new DotConnect()
                .setSQL("update publishing_queue set entered_date = ? where bundle_id = ?")
                .addParam(new Date(System.currentTimeMillis() - 60L * 24L * 3_600_000L))
                .addParam(bundleId)
                .loadResult();
        return bundleId;
    }

    /**
     * Given: a bundle whose assets were added 60 days ago, pushed with publishDate = now
     * When: listing without a status filter, before the job picks it up
     * Then: status is BUNDLE_REQUESTED, createDate is the push time, no scheduledPublishDate.
     */
    @Test
    public void test_dueQueuedBundle_reportedAsRequested_inList() throws Exception {
        final Date pushTime = new Date();
        final String bundleId = createDueQueuedBundle("due-list", pushTime);

        final PublishingJobView job = findJob(callEndpoint(null, null), bundleId);

        assertNotNull("Due queued bundle must be listed", job);
        assertEquals("A due queued bundle is requested, not scheduled",
                Status.BUNDLE_REQUESTED, job.status());
        assertNull("A due bundle carries no scheduledPublishDate", job.scheduledPublishDate());
        assertNull("statusUpdated stays null until the job picks the bundle up", job.statusUpdated());
        assertTrue("createDate must be the push time, not the day the assets were added",
                Math.abs(job.createDate().toEpochMilli() - pushTime.getTime()) < 5_000L);
    }

    /**
     * Given: the same due queued bundle
     * When: reading its detail
     * Then: BUNDLE_REQUESTED, timestamps.createDate is the push time, no scheduledPublishDate.
     */
    @Test
    public void test_dueQueuedBundle_reportedAsRequested_inDetail() throws Exception {
        final Date pushTime = new Date();
        final String bundleId = createDueQueuedBundle("due-detail", pushTime);

        final PublishingJobDetailView detail = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId).getEntity();

        assertEquals("Detail status of a due queued bundle is BUNDLE_REQUESTED",
                Status.BUNDLE_REQUESTED, detail.status());
        assertNull("Detail carries no scheduledPublishDate for a due bundle", detail.scheduledPublishDate());
        assertTrue("Detail createDate must be the push time",
                Math.abs(detail.timestamps().createDate().toEpochMilli() - pushTime.getTime()) < 5_000L);
    }

    /**
     * Given: one due queued bundle and one future-dated queued bundle
     * When: filtering by SCHEDULED, by BUNDLE_REQUESTED, and with no filter
     * Then: SCHEDULED returns only the future one (with scheduledPublishDate), BUNDLE_REQUESTED
     *       returns the due one and not the future one, no filter returns both.
     */
    @Test
    public void test_statusFilter_splitsDueAndFuture() throws Exception {
        final String dueId = createDueQueuedBundle("split-due", new Date());
        final String futureId = createScheduledBundle("split-future", 1,
                new Date(System.currentTimeMillis() + 3_600_000L), null);

        final ResponseEntityPublishingJobsView scheduled = callEndpoint(null, "SCHEDULED");
        final PublishingJobView futureJob = findJob(scheduled, futureId);
        assertNotNull("SCHEDULED filter must return the future-dated bundle", futureJob);
        assertNotNull("Future-dated bundle keeps its scheduledPublishDate", futureJob.scheduledPublishDate());
        assertNull("SCHEDULED filter must not return the due bundle", findJob(scheduled, dueId));

        final ResponseEntityPublishingJobsView requested = callEndpoint(null, "BUNDLE_REQUESTED");
        assertNotNull("BUNDLE_REQUESTED filter must return the due bundle", findJob(requested, dueId));
        assertNull("BUNDLE_REQUESTED filter must not return the future-dated bundle",
                findJob(requested, futureId));

        final ResponseEntityPublishingJobsView all = callEndpoint(null, null);
        assertNotNull("Unfiltered list must return the due bundle", findJob(all, dueId));
        assertNotNull("Unfiltered list must return the future-dated bundle", findJob(all, futureId));
    }

    private String createScheduledBundle(final String bundleName, final int assetCount,
            final Date publishDate, final Environment environment) throws Exception {

        final var contentType = new ContentTypeDataGen().nextPersisted();
        final List<String> identifiers = new ArrayList<>();
        for (int i = 0; i < assetCount; i++) {
            identifiers.add(new ContentletDataGen(contentType).nextPersisted().getIdentifier());
        }

        final Bundle bundle = new BundleDataGen()
                .name(bundleName + "_" + System.currentTimeMillis())
                .owner(adminUser)
                .nextPersisted();
        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        if (environment != null) {
            APILocator.getBundleAPI().saveBundleEnvironment(bundle, environment);
        }

        final PublisherAPI pubAPI = PublisherAPI.getInstance();
        pubAPI.saveBundleAssets(identifiers, bundleId, adminUser); // queue rows, publish_date null
        pubAPI.publishBundleAssets(bundleId, publishDate);         // stamp future date, no audit row

        return bundleId;
    }

    /**
     * Finds a job by bundle id in a list response, or null if absent.
     */
    private PublishingJobView findJob(final ResponseEntityPublishingJobsView result,
            final String bundleId) {
        return result.getEntity().stream()
                .filter(job -> bundleId.equals(job.bundleId()))
                .findFirst()
                .orElse(null);
    }

    private ResponseEntityPublishingJobsView callEndpoint(String filter, String status)
            throws DotPublisherException {
        return callEndpoint(1, 100, filter, status);
    }

    private ResponseEntityPublishingJobsView callEndpoint(int page, int perPage,
            String filter, String status) throws DotPublisherException {
        return publishingResource.listPublishingJobs(
                mockAuthenticatedRequest(), response, page, perPage, filter, status);
    }

    private ResponseEntityPurgeView callPurgeEndpoint(String status) throws DotDataException {
        return publishingResource.purgePublishingJobs(
                mockAuthenticatedRequest(), response, status);
    }

    private String createBundleWithStatus(final String bundleName, final Status status)
            throws DotDataException, DotPublisherException {

        final Bundle bundle = new BundleDataGen()
                .name(bundleName)
                .owner(adminUser)
                .nextPersisted();

        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(status);
        auditStatus.setStatusUpdated(new Date());

        final PublishAuditHistory history = new PublishAuditHistory();
        auditStatus.setStatusPojo(history);

        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, status, history);

        return bundleId;
    }

    private String createBundleWithAssets(final String bundleName, final int assetCount,
            final List<String> outCreatedAssetIds) throws DotDataException, DotPublisherException {

        final var contentType = new ContentTypeDataGen().nextPersisted();
        final List<Contentlet> contentlets = new ArrayList<>();

        for (int i = 0; i < assetCount; i++) {
            contentlets.add(new ContentletDataGen(contentType).nextPersisted());
        }

        final BundleDataGen bundleDataGen = new BundleDataGen()
                .name(bundleName)
                .owner(adminUser);

        // Use identifier consistently for both bundle assets and audit history
        for (final Contentlet contentlet : contentlets) {
            bundleDataGen.addAsset(contentlet.getIdentifier(), PusheableAsset.CONTENTLET);
            if (outCreatedAssetIds != null) {
                outCreatedAssetIds.add(contentlet.getIdentifier());
            }
        }

        final Bundle bundle = bundleDataGen.nextPersisted();
        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(Status.SUCCESS);

        final PublishAuditHistory history = new PublishAuditHistory();
        final Map<String, String> assets = new HashMap<>();
        for (final Contentlet contentlet : contentlets) {
            assets.put(contentlet.getIdentifier(), PusheableAsset.CONTENTLET.toString());
        }
        history.setAssets(assets);
        auditStatus.setStatusPojo(history);

        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, Status.SUCCESS, history);

        return bundleId;
    }

    private String createBundleWithEnvironmentEndpoints(final String bundleName, final Status status)
            throws DotDataException, DotPublisherException {

        final Bundle bundle = new BundleDataGen()
                .name(bundleName)
                .owner(adminUser)
                .nextPersisted();

        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(status);
        auditStatus.setStatusUpdated(new Date());

        final PublishAuditHistory history = new PublishAuditHistory();

        // Create mock environment/endpoint structure
        final Map<String, Map<String, EndpointDetail>> endpointsMap = new HashMap<>();
        final Map<String, EndpointDetail> endpoints = new HashMap<>();

        final EndpointDetail detail = new EndpointDetail();
        detail.setStatus(Status.SUCCESS.getCode());
        detail.setInfo("Published successfully");
        endpoints.put("endpoint-1", detail);

        endpointsMap.put("environment-1", endpoints);
        history.setEndpointsMap(endpointsMap);

        auditStatus.setStatusPojo(history);

        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, status, history);

        return bundleId;
    }

    private String createBundleWithTimestamps(final String bundleName, final Status status)
            throws DotDataException, DotPublisherException {

        final Bundle bundle = new BundleDataGen()
                .name(bundleName)
                .owner(adminUser)
                .nextPersisted();

        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(status);
        auditStatus.setStatusUpdated(new Date());

        final PublishAuditHistory history = new PublishAuditHistory();

        // Set all timestamps in logical order
        final long baseTime = System.currentTimeMillis();
        history.setBundleStart(new Date(baseTime));
        history.setBundleEnd(new Date(baseTime + 1000));
        history.setPublishStart(new Date(baseTime + 2000));
        history.setPublishEnd(new Date(baseTime + 3000));

        auditStatus.setStatusPojo(history);

        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, status, history);

        return bundleId;
    }

    private String createBundleWithFailedEndpoint(final String bundleName)
            throws DotDataException, DotPublisherException {

        final Bundle bundle = new BundleDataGen()
                .name(bundleName)
                .owner(adminUser)
                .nextPersisted();

        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(Status.FAILED_TO_PUBLISH);
        auditStatus.setStatusUpdated(new Date());

        final PublishAuditHistory history = new PublishAuditHistory();

        // Create mock environment/endpoint structure with failure
        final Map<String, Map<String, EndpointDetail>> endpointsMap = new HashMap<>();
        final Map<String, EndpointDetail> endpoints = new HashMap<>();

        final EndpointDetail failedDetail = new EndpointDetail();
        failedDetail.setStatus(Status.FAILED_TO_PUBLISH.getCode());
        failedDetail.setInfo("Connection refused");
        failedDetail.setStackTrace("java.net.ConnectException: Connection refused\n" +
                "    at java.net.PlainSocketImpl.socketConnect(Native Method)\n" +
                "    at java.net.AbstractPlainSocketImpl.doConnect(AbstractPlainSocketImpl.java:350)");
        endpoints.put("endpoint-failed-1", failedDetail);

        endpointsMap.put("environment-failed-1", endpoints);
        history.setEndpointsMap(endpointsMap);

        auditStatus.setStatusPojo(history);

        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, Status.FAILED_TO_PUBLISH, history);

        return bundleId;
    }

    private HttpServletRequest mockAuthenticatedRequest() {
        return mockAuthenticatedRequest(adminUser);
    }

    /**
     * Creates a non-admin back-end user whose personal role holds a layout with the given portlets.
     * Pass no portlets for a user with no layout at all. The user and the layout are removed after
     * the class runs.
     *
     * @param portletIds the portlets to put in the user's layout
     * @return the persisted user
     */
    private User createBackendUserWithPortlets(final String... portletIds) throws DotDataException {
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        createdUsers.add(user);
        if (portletIds.length > 0) {
            final Layout layout = new LayoutDataGen()
                    .name("publishing-access-" + System.nanoTime())
                    .portletIds(portletIds)
                    .nextPersisted();
            createdLayouts.add(layout);
            APILocator.getRoleAPI().addLayoutToRole(layout, APILocator.getRoleAPI().getUserRole(user));
        }
        return user;
    }

    private HttpServletRequest mockAuthenticatedRequest(final User user) {
        final MockHeaderRequest request = new MockHeaderRequest(
                new MockSessionRequest(
                        new MockAttributeRequest(
                                new MockHttpRequestIntegrationTest("localhost", "/api/v1/publishing")
                                        .request())
                                .request())
                        .request());

        request.setAttribute(WebKeys.USER, user);
        return request;
    }

    /**
     * Creates a fully published bundle (with tar.gz + manifest on disk), sets its
     * audit status to the given targetStatus, and retries it with forcePush=false.
     * Follows the established pattern from PublisherAPITest.test_publish_fail_retry().
     */
    private RetryBundleResultView createPublishedBundleAndRetry(
            final String bundleName,
            final Status targetStatus) throws Exception {

        Environment environment = null;
        PublishingEndPoint endpoint = null;
        Bundle bundle = null;

        try {
            // Setup environment and endpoint
            environment = PublisherTestUtil.createEnvironment(adminUser);
            endpoint = PublisherTestUtil.createEndpoint(environment);

            bundle = PublisherTestUtil.publishedFolderBundle(bundleName, adminUser, environment);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);

            // Set audit status to target status
            publishAuditAPI.updatePublishAuditStatus(
                    bundleId, targetStatus, new PublishAuditHistory());

            // Retry with forcePush=false
            final RetryBundlesForm form = RetryBundlesForm.builder()
                    .bundleIds(List.of(bundleId))
                    .forcePush(false)
                    .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                    .build();

            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(), response, form);

            assertNotNull(result);
            assertEquals(1, result.getEntity().size());

            return result.getEntity().get(0);

        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Given: a published bundle holding a folder, and a back-end user with the publishing tool and
     *        Use permission on the bundle's environment, but no permission on the folder
     * When:  the user retries the bundle
     * Then:  the retry fails, nothing is added to the queue, and the bundle's force flag and its
     *        number of tries are left as they were
     */
    @Test
    public void test_retryBundles_assetTheUserMayNotAdd_failsAndChangesNothing() throws Exception {
        final User user = createBackendUserWithPortlets("publishing-queue");
        final Environment environment = PublisherTestUtil.createEnvironment(adminUser);
        createdEnvironmentIds.add(environment.getId());
        APILocator.getPermissionAPI().save(new Permission(environment.getId(),
                APILocator.getRoleAPI().getUserRole(user).getId(), PermissionAPI.PERMISSION_USE, true),
                environment, APILocator.systemUser(), false);
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        Bundle bundle = null;
        try {
            bundle = PublisherTestUtil.publishedFolderBundle(
                    "retry-refused-asset_" + System.currentTimeMillis(), adminUser, environment);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);
            final PublishAuditHistory history = new PublishAuditHistory();
            history.setNumTries(2);
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.SUCCESS, history);

            final RetryBundlesForm form = RetryBundlesForm.builder()
                    .bundleIds(List.of(bundleId))
                    .forcePush(false)
                    .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                    .build();
            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(user), response, form);

            assertEquals(1, result.getEntity().size());
            assertFalse("The retry should fail", result.getEntity().get(0).success());
            assertTrue("Nothing should be added to the queue", PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundleId).isEmpty());
            assertFalse("The bundle's force flag should be left as it was",
                    APILocator.getBundleAPI().getBundleById(bundleId).isForcePush());
            assertEquals("The bundle's number of tries should be left as it was", 2,
                    PublishAuditHistory.getObjectFromString(publishAuditAPI
                            .getPublishAuditStatus(bundleId).getStatusPojo().getSerialized())
                            .getNumTries());
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Given: a published bundle that pushed a user, whose manifest lists the user by its bare id
     * When:  an admin retries the bundle
     * Then:  the retry succeeds and the user is queued again under its {@code user_} id
     */
    @Test
    public void test_retryBundles_bundleWithAUser_queuesTheUserAgain() throws Exception {
        final User pushedUser = new UserDataGen().nextPersisted();
        final String userAssetId = "user_" + pushedUser.getUserId();
        final Environment environment = PublisherTestUtil.createEnvironment(adminUser);
        createdEnvironmentIds.add(environment.getId());
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        Bundle bundle = null;
        try {
            bundle = PublisherTestUtil.publishedBundle("retry-user_" + System.currentTimeMillis(),
                    adminUser, environment, userAssetId, PusheableAsset.USER);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.SUCCESS, new PublishAuditHistory());

            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(), response, RetryBundlesForm.builder()
                            .bundleIds(List.of(bundleId))
                            .forcePush(false)
                            .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                            .build());

            assertTrue("The retry should succeed: " + result.getEntity().get(0).message(),
                    result.getEntity().get(0).success());
            assertEquals(List.of(userAssetId), PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundleId).stream()
                    .map(PublishQueueElement::getAsset).collect(Collectors.toList()));
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
            UserDataGen.remove(pushedUser);
        }
    }

    /**
     * Given: a published bundle that pushed all categories, whose manifest lists that entry with
     *        no id
     * When:  an admin retries the bundle
     * Then:  the retry succeeds and all categories are queued again under their {@code CAT} id
     */
    @Test
    public void test_retryBundles_bundleWithAllCategories_queuesThemAgain() throws Exception {
        final String allCategoriesId = RemotePublishAjaxAction.ADD_ALL_CATEGORIES_TO_BUNDLE_KEY;
        final Environment environment = PublisherTestUtil.createEnvironment(adminUser);
        createdEnvironmentIds.add(environment.getId());
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        Bundle bundle = null;
        try {
            bundle = PublisherTestUtil.publishedBundle("retry-categories_" + System.currentTimeMillis(),
                    adminUser, environment, allCategoriesId, PusheableAsset.CATEGORY);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.SUCCESS, new PublishAuditHistory());

            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(), response, RetryBundlesForm.builder()
                            .bundleIds(List.of(bundleId))
                            .forcePush(false)
                            .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                            .build());

            assertTrue("The retry should succeed: " + result.getEntity().get(0).message(),
                    result.getEntity().get(0).success());
            assertEquals(List.of(allCategoriesId), PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundleId).stream()
                    .map(PublishQueueElement::getAsset).collect(Collectors.toList()));
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Given: a published bundle whose only asset, a folder, has been deleted since
     * When:  an admin retries the bundle
     * Then:  the retry fails, nothing is added to the queue, and the bundle's force flag and its
     *        number of tries are left as they were
     */
    @Test
    public void test_retryBundles_everyAssetDeleted_failsAndChangesNothing() throws Exception {
        final Folder folder = new FolderDataGen().site(new SiteDataGen().nextPersisted()).nextPersisted();
        final Environment environment = PublisherTestUtil.createEnvironment(adminUser);
        createdEnvironmentIds.add(environment.getId());
        final PublishingEndPoint endpoint = PublisherTestUtil.createEndpoint(environment);
        Bundle bundle = null;
        try {
            bundle = PublisherTestUtil.publishedBundle("retry-all-deleted_" + System.currentTimeMillis(),
                    adminUser, environment, folder.getInode(), PusheableAsset.FOLDER);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);
            final PublishAuditHistory history = new PublishAuditHistory();
            history.setNumTries(2);
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.SUCCESS, history);
            APILocator.getFolderAPI().delete(folder, APILocator.systemUser(), false);

            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(), response, RetryBundlesForm.builder()
                            .bundleIds(List.of(bundleId))
                            .forcePush(false)
                            .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                            .build());

            assertFalse("The retry should fail", result.getEntity().get(0).success());
            assertTrue("Nothing should be added to the queue", PublisherAPI.getInstance()
                    .getQueueElementsByBundleId(bundleId).isEmpty());
            assertFalse("The bundle's force flag should be left as it was",
                    APILocator.getBundleAPI().getBundleById(bundleId).isForcePush());
            assertEquals("The bundle's number of tries should be left as it was", 2,
                    PublishAuditHistory.getObjectFromString(publishAuditAPI
                            .getPublishAuditStatus(bundleId).getStatusPojo().getSerialized())
                            .getNumTries());
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    // =========================================================================
    // DELETE ENDPOINT TESTS
    // =========================================================================

    /**
     * Given: Bundle exists with terminal status (SUCCESS)
     * When: DELETE request made
     * Then: Bundle is deleted successfully (200)
     */
    @Test
    public void test_deleteBundle_successfulDeletion() throws Exception {
        final String bundleId = createBundleWithStatus("delete-test-success", Status.SUCCESS);

        final Response result = publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);

        assertEquals(Response.Status.OK.getStatusCode(), result.getStatus());

        // Verify bundle no longer exists
        assertNull(publishAuditAPI.getPublishAuditStatus(bundleId));
        assertNull(APILocator.getBundleAPI().getBundleById(bundleId));

        // Remove from cleanup list since already deleted
        createdBundleIds.remove(bundleId);
    }

    /**
     * Given: Bundle exists with queued status (WAITING_FOR_PUBLISHING)
     * When: DELETE request made
     * Then: Bundle is deleted successfully (200) - can cancel queued
     */
    @Test
    public void test_deleteBundle_deletesQueuedBundle() throws Exception {
        final String bundleId = createBundleWithStatus("delete-queued", Status.WAITING_FOR_PUBLISHING);

        final Response result = publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);

        assertEquals(Response.Status.OK.getStatusCode(), result.getStatus());
        createdBundleIds.remove(bundleId);
    }

    /**
     * Given: Bundle exists with failed status
     * When: DELETE request made
     * Then: Bundle is deleted successfully (200)
     */
    @Test
    public void test_deleteBundle_deletesFailedBundle() throws Exception {
        final String bundleId = createBundleWithStatus("delete-failed", Status.FAILED_TO_PUBLISH);

        final Response result = publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);

        assertEquals(Response.Status.OK.getStatusCode(), result.getStatus());
        createdBundleIds.remove(bundleId);
    }

    /**
     * Given: Bundle does not exist
     * When: DELETE request made
     * Then: NotFoundException thrown (404)
     */
    @Test(expected = NotFoundException.class)
    public void test_deleteBundle_notFound() throws Exception {
        publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, "nonexistent-bundle-id-12345");
    }

    /**
     * Given: Bundle exists with BUNDLING status (in-progress)
     * When: DELETE request made
     * Then: ConflictException thrown (409)
     */
    @Test(expected = ConflictException.class)
    public void test_deleteBundle_conflictWhenBundling() throws Exception {
        final String bundleId = createBundleWithStatus("delete-bundling", Status.BUNDLING);

        publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);
    }

    /**
     * Given: Bundle exists with SENDING_TO_ENDPOINTS status (in-progress)
     * When: DELETE request made
     * Then: ConflictException thrown (409)
     */
    @Test(expected = ConflictException.class)
    public void test_deleteBundle_conflictWhenSending() throws Exception {
        final String bundleId = createBundleWithStatus("delete-sending", Status.SENDING_TO_ENDPOINTS);

        publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);
    }

    /**
     * Given: Bundle exists with PUBLISHING_BUNDLE status (in-progress)
     * When: DELETE request made
     * Then: ConflictException thrown (409)
     */
    @Test(expected = ConflictException.class)
    public void test_deleteBundle_conflictWhenPublishing() throws Exception {
        final String bundleId = createBundleWithStatus("delete-publishing", Status.PUBLISHING_BUNDLE);

        publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, bundleId);
    }

    /**
     * Given: Empty bundleId
     * When: DELETE request made
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_deleteBundle_emptyBundleId() throws Exception {
        publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(), response, "");
    }

    // =========================================================================
    // RETRY ENDPOINT TESTS - POST /v1/publishing/retry
    // =========================================================================

    /**
     * Given: Bundle with FAILED_TO_PUBLISH status exists
     * When: Retry request with single bundleId
     * Then: Returns result for that bundle (success or failure based on configuration)
     */
    @Test
    public void test_retryBundles_singleBundleReturnsResult() throws Exception {
        final String bundleId = createBundleWithStatus("retry-single-test", Status.FAILED_TO_PUBLISH);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertNotNull(result.getEntity());
        assertEquals("Should have one result", 1, result.getEntity().size());

        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertEquals("BundleId should match", bundleId, bundleResult.bundleId());
        assertNotNull("Message should not be null", bundleResult.message());
        assertEquals("DeliveryStrategy should match", DeliveryStrategy.ALL_ENDPOINTS, bundleResult.deliveryStrategy());
    }

    /**
     * Given: a back-end user with no layout
     * When:  the user lists publishing jobs
     * Then:  the request is refused because the Publishing Queue portlet is required
     */
    @Test
    public void test_listPublishingJobs_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final User user = createBackendUserWithPortlets();

        assertThrows(SecurityException.class, () -> publishingResource.listPublishingJobs(
                mockAuthenticatedRequest(user), response, 1, 50, null, null));
    }

    /**
     * Given: a bundle and a back-end user with no layout
     * When:  the user reads the bundle's publishing job details
     * Then:  the request is refused because the Publishing Queue portlet is required
     */
    @Test
    public void test_getPublishingJobDetails_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final String bundleId = createBundleWithStatus("detail-portlet-required", Status.SUCCESS);
        final User user = createBackendUserWithPortlets();

        assertThrows(SecurityException.class, () -> publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(user), response, bundleId));
    }

    /**
     * Given: a bundle and a back-end user with no layout
     * When:  the user deletes the bundle's publishing job
     * Then:  the request is refused because the Publishing Queue portlet is required, and the
     *        bundle is still there
     */
    @Test
    public void test_deletePublishingJob_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final String bundleId = createBundleWithStatus("delete-portlet-required", Status.SUCCESS);
        final User user = createBackendUserWithPortlets();

        assertThrows(SecurityException.class, () -> publishingResource.deletePublishingJob(
                mockAuthenticatedRequest(user), response, bundleId));
        assertNotNull(APILocator.getBundleAPI().getBundleById(bundleId));
    }

    /**
     * Given: a failed bundle and a back-end user with no layout
     * When:  the user retries the bundle
     * Then:  the request is refused because the Publishing Queue portlet is required
     */
    @Test
    public void test_retryBundles_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final String bundleId = createBundleWithStatus("retry-portlet-required", Status.FAILED_TO_PUBLISH);
        final User user = createBackendUserWithPortlets();
        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        assertThrows(SecurityException.class, () -> publishingResource.retryBundles(
                mockAuthenticatedRequest(user), response, form));
    }

    /**
     * Given: a bundle and a back-end user with no layout
     * When:  the user pushes the bundle
     * Then:  the request is refused because the Publishing Queue portlet is required
     */
    @Test
    public void test_pushBundle_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final String bundleId = createBundleWithStatus("push-portlet-required", Status.SUCCESS);
        final User user = createBackendUserWithPortlets();

        assertThrows(SecurityException.class, () -> publishingResource.pushBundle(
                mockAuthenticatedRequest(user), response, bundleId, null));
    }

    /**
     * Given: a bundle and a back-end user with no layout
     * When:  the user purges publishing jobs
     * Then:  the request is refused because the Publishing Queue portlet is required, and the
     *        bundle is still there
     */
    @Test
    public void test_purgePublishingJobs_userWithoutPublishingQueuePortlet_isRejected() throws Exception {
        final String bundleId = createBundleWithStatus("purge-portlet-required", Status.SUCCESS);
        final User user = createBackendUserWithPortlets();

        assertThrows(SecurityException.class, () -> publishingResource.purgePublishingJobs(
                mockAuthenticatedRequest(user), response, null));
        assertNotNull(APILocator.getBundleAPI().getBundleById(bundleId));
    }

    /**
     * Given: a back-end user whose layout holds a portlet other than the Publishing Queue
     * When:  the user lists publishing jobs
     * Then:  the request is refused because the Publishing Queue portlet is required
     */
    @Test
    public void test_listPublishingJobs_userWithOtherPortletOnly_isRejected() throws Exception {
        final User user = createBackendUserWithPortlets(PortletID.CONTENT.toString());

        assertThrows(SecurityException.class, () -> publishingResource.listPublishingJobs(
                mockAuthenticatedRequest(user), response, 1, 50, null, null));
    }

    /**
     * Given: a bundle and a non-admin back-end user whose layout holds only the new Publishing Queue UI
     * When:  the user lists publishing jobs and reads the bundle's details
     * Then:  both calls succeed
     */
    @Test
    public void test_publishingJobs_userWithPublishingQueueBetaPortlet_isAllowed() throws Exception {
        final String bundleId = createBundleWithStatus("beta-portlet-allowed", Status.SUCCESS);
        final User user = createBackendUserWithPortlets("publishing-queue-beta");

        final ResponseEntityPublishingJobsView list = publishingResource.listPublishingJobs(
                mockAuthenticatedRequest(user), response, 1, 50, null, null);
        assertNotNull(list.getEntity());

        final ResponseEntityPublishingJobDetailView detail = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(user), response, bundleId);
        assertEquals(bundleId, detail.getEntity().bundleId());
    }

    /**
     * Reproduces the authorization gap in issue #36414.
     *
     * <p>Retry re-sends a bundle to every environment it targets. Before the fix, the endpoint
     * only required a backend user, so a user with no USE permission on the bundle's environment
     * could still re-fire the push. Push already guards this via
     * {@code PublishingJobsHelper#validateEnvironmentPermissions}; retry did not.</p>
     *
     * Given: a retryable bundle linked to an environment the caller cannot USE
     * When:  a non-admin backend user (no USE permission) retries it
     * Then:  the bundle result is a failure that names the permission denial (no push occurs)
     */
    @Test
    public void test_retryBundles_userWithoutEnvironmentUsePermission_isRejected() throws Exception {
        // Environment with no USE permission granted to our limited user
        final Environment environment = createEnvironmentWithPermission("retry-authz-env");

        // A retryable bundle linked to that environment
        final Bundle bundle = PublisherTestUtil.createBundle(
                "retry-authz-bundle_" + System.currentTimeMillis(), adminUser, environment);
        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(Status.FAILED_TO_PUBLISH);
        auditStatus.setStatusUpdated(new Date());
        final PublishAuditHistory history = new PublishAuditHistory();
        auditStatus.setStatusPojo(history);
        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, Status.FAILED_TO_PUBLISH, history);

        // A non-admin backend user with the Publishing Queue portlet but no permission on the environment
        final User limitedUser = createBackendUserWithPortlets("publishing-queue");

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(limitedUser), response, form);

        assertEquals("Should have one result", 1, result.getEntity().size());
        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertFalse("Retry must be rejected for a user lacking USE permission on the environment",
                bundleResult.success());
        assertNotNull("Failure message should not be null", bundleResult.message());
        assertTrue("Failure message should cite the permission denial, was: " + bundleResult.message(),
                bundleResult.message().toLowerCase().contains("does not have permission"));
    }

    /**
     * Given: Multiple bundles with different statuses exist
     * When: Retry request with multiple bundleIds
     * Then: Returns per-bundle results
     */
    @Test
    public void test_retryBundles_multipleBundlesReturnsPerBundleResults() throws Exception {
        final String failedId = createBundleWithStatus("retry-multi-failed", Status.FAILED_TO_PUBLISH);
        final String successId = createBundleWithStatus("retry-multi-success", Status.SUCCESS);
        final String bundlingId = createBundleWithStatus("retry-multi-bundling", Status.BUNDLING);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(failedId, successId, bundlingId))
                .forcePush(true)
                .deliveryStrategy(DeliveryStrategy.FAILED_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertNotNull(result.getEntity());
        assertEquals("Should have three results", 3, result.getEntity().size());

        // Verify each bundle has a result
        final boolean foundFailed = result.getEntity().stream()
                .anyMatch(r -> failedId.equals(r.bundleId()));
        final boolean foundSuccess = result.getEntity().stream()
                .anyMatch(r -> successId.equals(r.bundleId()));
        final boolean foundBundling = result.getEntity().stream()
                .anyMatch(r -> bundlingId.equals(r.bundleId()));

        assertTrue("Should have result for failed bundle", foundFailed);
        assertTrue("Should have result for success bundle", foundSuccess);
        assertTrue("Should have result for bundling bundle", foundBundling);

        // Bundling bundle should fail (non-retryable status)
        final RetryBundleResultView bundlingResult = result.getEntity().stream()
                .filter(r -> bundlingId.equals(r.bundleId()))
                .findFirst()
                .orElseThrow();

        assertFalse("BUNDLING status should not be retryable", bundlingResult.success());
        assertTrue("Message should indicate cannot retry",
                bundlingResult.message().contains("Cannot retry"));
    }

    /**
     * Given: Bundle with non-retryable status (BUNDLING)
     * When: Retry request made
     * Then: Returns failure result with appropriate message
     */
    @Test
    public void test_retryBundles_nonRetryableStatus_returnsFailure() throws Exception {
        final String bundleId = createBundleWithStatus("retry-non-retryable", Status.BUNDLING);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertEquals(1, result.getEntity().size());

        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertFalse("Should fail for non-retryable status", bundleResult.success());
        assertTrue("Message should mention status restriction",
                bundleResult.message().toLowerCase().contains("cannot retry") ||
                bundleResult.message().toLowerCase().contains("status"));
    }

    /**
     * Given: Bundle with SENDING_TO_ENDPOINTS status (in progress)
     * When: Retry request made
     * Then: Returns failure result
     */
    @Test
    public void test_retryBundles_sendingStatus_returnsFailure() throws Exception {
        final String bundleId = createBundleWithStatus("retry-sending", Status.SENDING_TO_ENDPOINTS);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertFalse("Should fail for in-progress status", bundleResult.success());
    }

    /**
     * Given: Empty bundleIds list
     * When: Retry request made
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_retryBundles_emptyBundleIds_throwsBadRequest() throws Exception {
        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of())
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        publishingResource.retryBundles(mockAuthenticatedRequest(), response, form);
    }

    /**
     * Given: Null form
     * When: Retry request made
     * Then: BadRequestException thrown
     */
    @Test(expected = BadRequestException.class)
    public void test_retryBundles_nullForm_throwsBadRequest() throws Exception {
        publishingResource.retryBundles(mockAuthenticatedRequest(), response, null);
    }

    /**
     * Given: Non-existent bundleId
     * When: Retry request made
     * Then: Returns failure result (not exception)
     */
    @Test
    public void test_retryBundles_nonExistentBundle_returnsFailure() throws Exception {
        final String nonExistentId = "non-existent-bundle-id-xyz-123";

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(nonExistentId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertEquals(1, result.getEntity().size());

        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertFalse("Should fail for non-existent bundle", bundleResult.success());
        assertEquals("Bundle not found", bundleResult.message());
    }

    /**
     * Given: a bundle pushed with a future publish date (SCHEDULED, no audit row yet)
     * When: Retry request made
     * Then: the failure names the bundle and says it hasn't been sent yet, without internals
     */
    @Test
    public void test_retryBundles_scheduledBundle_saysNotSentYet() throws Exception {
        final Date publishDate = new Date(System.currentTimeMillis() + 3_600_000L);
        final Environment environment = createEnvironmentWithPermission("retry-sched-env");
        final String bundleId = createScheduledBundle("retry-sched", 1, publishDate, environment);
        final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();

        final RetryBundleResultView bundleResult = retrySingle(bundleId);

        assertFalse("A scheduled bundle can't be retried", bundleResult.success());
        assertEquals(String.format(
                        "'%s' is scheduled and hasn't been sent yet, so there is nothing to retry.", bundleName),
                bundleResult.message());
    }

    /**
     * Given: a bundle whose publish date is already due but the publishing job hasn't picked it up
     * When: Retry request made
     * Then: the failure names the bundle and says it is waiting to be sent
     */
    @Test
    public void test_retryBundles_dueQueuedBundle_saysWaitingToBeSent() throws Exception {
        final String bundleId = createDueQueuedBundle("retry-due",
                new Date(System.currentTimeMillis() - 60_000L));
        final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();

        final RetryBundleResultView bundleResult = retrySingle(bundleId);

        assertFalse(bundleResult.success());
        assertEquals(String.format("'%s' is waiting to be sent, so there is nothing to retry.", bundleName),
                bundleResult.message());
    }

    /**
     * Given: a bundle that exists but was never pushed (no queue rows with a date, no audit row)
     * When: Retry request made
     * Then: the failure names the bundle and says it hasn't been sent yet
     */
    @Test
    public void test_retryBundles_unsentBundle_saysNotSentYet() throws Exception {
        final String bundleId = createBundleForPush("retry-unsent");
        final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();

        final RetryBundleResultView bundleResult = retrySingle(bundleId);

        assertFalse(bundleResult.success());
        assertEquals(String.format("'%s' hasn't been sent yet, so there is nothing to retry.", bundleName),
                bundleResult.message());
        assertFalse(bundleResult.message().contains("audit history"));
    }

    /**
     * Retries one bundle with default options and returns its result row.
     */
    private RetryBundleResultView retrySingle(final String bundleId) throws Exception {
        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();
        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);
        assertEquals(1, result.getEntity().size());
        return result.getEntity().get(0);
    }

    /**
     * Given: Bundle with SUCCESS status and full bundle files on disk
     * When: Retry request with forcePush=false
     * Then: Result shows forcePush=true (auto-enabled for successful bundles)
     */
    @Test
    public void test_retryBundles_successfulBundle_autoEnablesForcePush() throws Exception {
        final RetryBundleResultView bundleResult =
                createPublishedBundleAndRetry("retry-force-push", Status.SUCCESS);

        assertTrue("Retry should succeed but got: " + bundleResult.message(),
                bundleResult.success());
        assertTrue("forcePush should be auto-enabled for SUCCESS bundles",
                bundleResult.forcePush());
    }

    /**
     * Given: Bundle with SUCCESS_WITH_WARNINGS status and full bundle files on disk
     * When: Retry request with forcePush=false
     * Then: Retry succeeds and forcePush is auto-enabled
     */
    @Test
    public void test_retryBundles_successWithWarnings_isRetryableAndAutoEnablesForcePush() throws Exception {
        final RetryBundleResultView bundleResult =
                createPublishedBundleAndRetry("retry-warnings", Status.SUCCESS_WITH_WARNINGS);

        assertTrue("Retry should succeed for SUCCESS_WITH_WARNINGS but got: " + bundleResult.message(),
                bundleResult.success());
        assertTrue("forcePush should be auto-enabled for SUCCESS_WITH_WARNINGS bundles",
                bundleResult.forcePush());
    }

    /**
     * Given: Bundle with FAILED_TO_SEND_TO_ALL_GROUPS status
     * When: Retry request made
     * Then: Status is retryable (returns result, not status error)
     */
    @Test
    public void test_retryBundles_failedToSendToAllGroups_isRetryable() throws Exception {
        final String bundleId = createBundleWithStatus("retry-all-groups-failed", Status.FAILED_TO_SEND_TO_ALL_GROUPS);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.FAILED_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        // Should not fail due to non-retryable status
        if (!bundleResult.success()) {
            assertFalse("Should not fail due to status restriction",
                    bundleResult.message().toLowerCase().contains("cannot retry bundles with status"));
        }
    }

    /**
     * Given: Request with FAILED_ENDPOINTS delivery strategy
     * When: Retry request made
     * Then: Result shows FAILED_ENDPOINTS strategy
     */
    @Test
    public void test_retryBundles_failedEndpointsStrategy_reflected() throws Exception {
        final String bundleId = createBundleWithStatus("retry-strategy-test", Status.FAILED_TO_PUBLISH);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(bundleId))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.FAILED_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertEquals("DeliveryStrategy should be FAILED_ENDPOINTS",
                DeliveryStrategy.FAILED_ENDPOINTS, bundleResult.deliveryStrategy());
    }

    /**
     * Given: Bundle ID with whitespace
     * When: Retry request made
     * Then: Bundle ID is trimmed and processed
     */
    @Test
    public void test_retryBundles_bundleIdWithWhitespace_isTrimmed() throws Exception {
        final String bundleId = createBundleWithStatus("retry-whitespace-test", Status.FAILED_TO_PUBLISH);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of("  " + bundleId + "  "))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertEquals(1, result.getEntity().size());
        // The trimmed bundleId should be in the result
        // (bundleId in result is the trimmed version)
        final RetryBundleResultView bundleResult = result.getEntity().get(0);
        assertEquals("BundleId should be trimmed", bundleId, bundleResult.bundleId());
    }

    /**
     * Given: Empty string bundleId in list
     * When: Retry request made
     * Then: Returns failure result for that bundle
     */
    @Test
    public void test_retryBundles_emptyBundleIdInList_returnsFailure() throws Exception {
        final String validBundleId = createBundleWithStatus("retry-with-empty", Status.FAILED_TO_PUBLISH);

        final RetryBundlesForm form = RetryBundlesForm.builder()
                .bundleIds(List.of(validBundleId, "", "   "))
                .forcePush(false)
                .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                .build();

        final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                mockAuthenticatedRequest(), response, form);

        assertNotNull(result);
        assertEquals("Should have three results", 3, result.getEntity().size());

        // Find results for empty/whitespace IDs
        final long failedEmptyCount = result.getEntity().stream()
                .filter(r -> !r.success() && r.message().toLowerCase().contains("required"))
                .count();

        assertTrue("Should have failures for empty bundle IDs", failedEmptyCount >= 1);
    }

    // =========================================================================
    // PUSH BUNDLE ENDPOINT TESTS - POST /v1/publishing/push/{bundleId}
    // =========================================================================

    /**
     * Given: Valid bundle, environment, and filter exist
     * When: pushBundle called with "publish" operation
     * Then: Bundle is queued for publishing and result returned
     */
    @Test
    public void test_pushBundle_publishOperation_success() throws Exception {
        // Setup
        final Environment env = createEnvironmentWithPermission("push-publish-env");
        final FilterDescriptor filter = createFilter("push-publish-filter");
        final String bundleId = createBundleForPush("push-publish-bundle");

        final String publishDate = formatISO8601(Instant.now().plusSeconds(60));

        final PushBundleForm form = new PushBundleForm(
                "publish",
                publishDate,
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        // Execute
        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);

        // Verify
        assertNotNull(result);
        final PushBundleResultView entity = result.getEntity();
        assertEquals("bundleId should match", bundleId, entity.bundleId());
        assertEquals("operation should be publish", "publish", entity.operation());
        assertEquals("publishDate should match", publishDate, entity.publishDate());
        assertNull("expireDate should be null", entity.expireDate());
        assertEquals("filterKey should match", filter.getKey(), entity.filterKey());
        assertTrue("environments should contain our env", entity.environments().contains(env.getId()));
    }

    /**
     * Given: an administrator's bundle holding a user record, and a back-end user with the
     *        publishing tool and Use on an environment, but without the Users tool
     * When:  that user sends the bundle with the "publishexpire" operation
     * Then:  the request fails and the bundle is left as it was: no environment, and its dates
     *        unchanged
     */
    @Test
    public void test_pushBundle_publishExpireWithAnAssetTheUserMayNotAdd_failsAndChangesNothing()
            throws Exception {
        final User user = createBackendUserWithPortlets("publishing-queue");
        final Environment env = createEnvironmentWithPermission("push-refused-env");
        APILocator.getPermissionAPI().save(new Permission(env.getId(),
                APILocator.getRoleAPI().getUserRole(user).getId(), PermissionAPI.PERMISSION_USE, true),
                env, APILocator.systemUser(), false);
        final FilterDescriptor filter = createFilter("push-refused-filter");
        final String bundleId = createBundleForPush("push-refused-bundle");
        PublisherAPI.getInstance().addContentsToPublish(List.of("user_" + user.getUserId()),
                bundleId, new Date(), adminUser);
        final Bundle before = APILocator.getBundleAPI().getBundleById(bundleId);
        final PushBundleForm form = new PushBundleForm("publishexpire",
                formatISO8601(Instant.now().plusSeconds(3600)),
                formatISO8601(Instant.now().plusSeconds(7200)),
                List.of(env.getId()), filter.getKey());

        assertThrows(Exception.class, () -> publishingResource.pushBundle(
                mockAuthenticatedRequest(user), response, bundleId, form));

        assertTrue("The bundle should target no environment", APILocator.getEnvironmentAPI()
                .findEnvironmentsByBundleId(bundleId).isEmpty());
        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        assertEquals("The bundle's publish date should be left as it was",
                before.getPublishDate(), bundle.getPublishDate());
        assertEquals("The bundle's expire date should be left as it was",
                before.getExpireDate(), bundle.getExpireDate());
    }

    /**
     * Given: a bundle holding a folder and a template, and the template deleted since it was added.
     *        Deleting a template leaves its row in the bundle, unlike a folder or a content item
     * When:  it is sent with the "publishexpire" operation
     * Then:  the request fails and the bundle is left as it was, since the template would be
     *        published without being scheduled for expiration if it came back
     */
    @Test
    public void test_pushBundle_publishExpireWithADeletedAsset_failsAndChangesNothing() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-deleted-env");
        final FilterDescriptor filter = createFilter("push-deleted-filter");
        final String bundleId = createBundleForPush("push-deleted-bundle");
        final Folder kept = new FolderDataGen().site(new SiteDataGen().nextPersisted()).nextPersisted();
        final Template deleted = new TemplateDataGen().nextPersisted();
        PublisherAPI.getInstance().saveBundleAssets(List.of(kept.getInode(), deleted.getIdentifier()),
                bundleId, adminUser);
        APILocator.getTemplateAPI().unpublishTemplate(deleted, adminUser, false);
        APILocator.getTemplateAPI().archive(deleted, adminUser, false);
        TemplateDataGen.remove(deleted);
        assertEquals("Both assets should still be in the bundle", 2,
                PublisherAPI.getInstance().getQueueElementsByBundleId(bundleId).size());
        final Bundle before = APILocator.getBundleAPI().getBundleById(bundleId);
        final PushBundleForm form = new PushBundleForm("publishexpire",
                formatISO8601(Instant.now().plusSeconds(3600)),
                formatISO8601(Instant.now().plusSeconds(7200)),
                List.of(env.getId()), filter.getKey());

        assertThrows(Exception.class, () -> publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form));

        assertTrue("The bundle should target no environment", APILocator.getEnvironmentAPI()
                .findEnvironmentsByBundleId(bundleId).isEmpty());
        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        assertEquals("The bundle's publish date should be left as it was",
                before.getPublishDate(), bundle.getPublishDate());
        assertEquals("No expire bundle should be created", 1, countBundlesNamed(before.getName()));
    }

    /**
     * Given: Valid bundle, environment, and filter exist
     * When: pushBundle called with "expire" operation
     * Then: Bundle is queued for unpublishing and result returned
     */
    @Test
    public void test_pushBundle_expireOperation_success() throws Exception {
        // Setup
        final Environment env = createEnvironmentWithPermission("push-expire-env");
        final FilterDescriptor filter = createFilter("push-expire-filter");
        final String bundleId = createBundleForPush("push-expire-bundle");

        final String expireDate = formatISO8601(Instant.now().plusSeconds(3600));

        final PushBundleForm form = new PushBundleForm(
                "expire",
                null,
                expireDate,
                List.of(env.getId()),
                filter.getKey()
        );

        // Execute
        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);

        // Verify
        assertNotNull(result);
        final PushBundleResultView entity = result.getEntity();
        assertEquals("bundleId should match", bundleId, entity.bundleId());
        assertEquals("operation should be expire", "expire", entity.operation());
        assertNull("publishDate should be null", entity.publishDate());
        assertEquals("expireDate should match", expireDate, entity.expireDate());
    }

    /**
     * Given: Valid bundle, environment, and filter exist
     * When: pushBundle called with "publishexpire" operation
     * Then: Bundle is queued for publish and expire
     */
    @Test
    public void test_pushBundle_publishExpireOperation_success() throws Exception {
        // Setup
        final Environment env = createEnvironmentWithPermission("push-pubexp-env");
        final FilterDescriptor filter = createFilter("push-pubexp-filter");
        final String bundleId = createBundleForPush("push-pubexp-bundle");

        final String publishDate = formatISO8601(Instant.now().plusSeconds(60));
        final String expireDate = formatISO8601(Instant.now().plusSeconds(7200));

        final PushBundleForm form = new PushBundleForm(
                "publishexpire",
                publishDate,
                expireDate,
                List.of(env.getId()),
                filter.getKey()
        );

        // Execute
        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);

        // Verify
        assertNotNull(result);
        final PushBundleResultView entity = result.getEntity();
        assertEquals("operation should be publishexpire", "publishexpire", entity.operation());
        assertEquals("publishDate should match", publishDate, entity.publishDate());
        assertEquals("expireDate should match", expireDate, entity.expireDate());
    }

    /**
     * Given: Multiple valid environments
     * When: pushBundle called with multiple environment IDs
     * Then: All environments are included in result
     */
    @Test
    public void test_pushBundle_multipleEnvironments_success() throws Exception {
        // Setup
        final Environment env1 = createEnvironmentWithPermission("push-multi-env-1");
        final Environment env2 = createEnvironmentWithPermission("push-multi-env-2");
        final FilterDescriptor filter = createFilter("push-multi-filter");
        final String bundleId = createBundleForPush("push-multi-bundle");

        final String publishDate = formatISO8601(Instant.now().plusSeconds(60));

        final PushBundleForm form = new PushBundleForm(
                "publish",
                publishDate,
                null,
                List.of(env1.getId(), env2.getId()),
                filter.getKey()
        );

        // Execute
        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);

        // Verify
        assertNotNull(result);
        assertEquals("should have 2 environments", 2, result.getEntity().environments().size());
        assertTrue("should contain env1", result.getEntity().environments().contains(env1.getId()));
        assertTrue("should contain env2", result.getEntity().environments().contains(env2.getId()));
    }

    /**
     * Given: Non-existent bundle ID
     * When: pushBundle called
     * Then: NotFoundException thrown (404)
     */
    @Test(expected = NotFoundException.class)
    public void test_pushBundle_bundleNotFound_returns404() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-notfound-env");
        final FilterDescriptor filter = createFilter("push-notfound-filter");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now().plusSeconds(60)),
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, "nonexistent-bundle-id-12345", form);
    }

    /**
     * Given: Empty bundle ID
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_emptyBundleId_returns400() throws Exception {
        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now()),
                null,
                List.of("env-1"),
                "filter.yml"
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, "", form);
    }

    /**
     * Given: Missing operation in form
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_missingOperation_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-noop-env");
        final FilterDescriptor filter = createFilter("push-noop-filter");
        final String bundleId = createBundleForPush("push-noop-bundle");

        final PushBundleForm form = new PushBundleForm(
                null, // Missing operation
                formatISO8601(Instant.now()),
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Invalid operation value
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_invalidOperation_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-badop-env");
        final FilterDescriptor filter = createFilter("push-badop-filter");
        final String bundleId = createBundleForPush("push-badop-bundle");

        final PushBundleForm form = new PushBundleForm(
                "INVALID_OPERATION",
                formatISO8601(Instant.now()),
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Publish operation without publishDate
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_publishWithoutDate_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-nodate-env");
        final FilterDescriptor filter = createFilter("push-nodate-filter");
        final String bundleId = createBundleForPush("push-nodate-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                null, // Missing publishDate
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Expire operation without expireDate
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_expireWithoutDate_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-noexp-env");
        final FilterDescriptor filter = createFilter("push-noexp-filter");
        final String bundleId = createBundleForPush("push-noexp-bundle");

        final PushBundleForm form = new PushBundleForm(
                "expire",
                null,
                null, // Missing expireDate
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: PublishExpire operation without both dates
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_publishExpireWithoutDates_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-nodates-env");
        final FilterDescriptor filter = createFilter("push-nodates-filter");
        final String bundleId = createBundleForPush("push-nodates-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publishexpire",
                null, // Missing publishDate
                null, // Missing expireDate
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Empty environments list
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_emptyEnvironments_returns400() throws Exception {
        final FilterDescriptor filter = createFilter("push-noenv-filter");
        final String bundleId = createBundleForPush("push-noenv-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now()),
                null,
                List.of(), // Empty environments
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Missing filterKey
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_missingFilterKey_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-nofilter-env");
        final String bundleId = createBundleForPush("push-nofilter-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now()),
                null,
                List.of(env.getId()),
                null // Missing filterKey
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Invalid date format
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_invalidDateFormat_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-baddate-env");
        final FilterDescriptor filter = createFilter("push-baddate-filter");
        final String bundleId = createBundleForPush("push-baddate-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                "invalid-date-format", // Invalid date
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Non-existent filter key
     * When: pushBundle called
     * Then: 400 naming the key, and the bundle keeps no filter, dates, environments or queue rows
     */
    @Test
    public void test_pushBundle_nonexistentFilter_returns400AndBundleUnchanged() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-badfilt-env");
        final String bundleId = createBundleForPush("push-badfilt-bundle");
        final String filterKeyBefore = APILocator.getBundleAPI().getBundleById(bundleId).getFilterKey();

        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now().plusSeconds(60)),
                null,
                List.of(env.getId()),
                "nonexistent-filter-key-12345.yml"
        );

        final BadRequestException error = assertThrows(BadRequestException.class,
                () -> publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form));

        final String message = error.getResponse().getEntity() + " "
                + error.getResponse().getHeaderString("error-message");
        assertTrue(message, message.contains("nonexistent-filter-key-12345.yml"));

        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        assertEquals("The unknown filter key must not be saved", filterKeyBefore, bundle.getFilterKey());
        assertNull("The bundle must not get a publish date", bundle.getPublishDate());
        assertTrue("No environment may be attached",
                APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(bundleId).isEmpty());
    }

    /**
     * Given: a bundle with assets that was already pushed with Publish &amp; Expire (Scheduled)
     * When: pushBundle is called again for it
     * Then: 409, and it keeps one environment row and one expire bundle
     */
    @Test
    public void test_pushBundle_alreadyScheduled_returns409AndNothingChanges() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-twice-env");
        final FilterDescriptor filter = createFilter("push-twice-filter");
        final String bundleId = createBundleForPush("push-twice-bundle");
        final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();
        final var contentType = new ContentTypeDataGen().nextPersisted();
        PublisherAPI.getInstance().saveBundleAssets(
                List.of(new ContentletDataGen(contentType).nextPersisted().getIdentifier()),
                bundleId, adminUser);

        final PushBundleForm form = new PushBundleForm(
                "publishexpire",
                formatISO8601(Instant.now().plusSeconds(3600)),
                formatISO8601(Instant.now().plusSeconds(7200)),
                List.of(env.getId()),
                filter.getKey());
        publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form);
        trackBundlesNamed(bundleName);

        assertEquals("Sanity: one environment after the first push",
                1, APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(bundleId).size());
        assertEquals("Sanity: the bundle plus one expire bundle", 2, countBundlesNamed(bundleName));

        assertThrows(ConflictException.class,
                () -> publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form));
        trackBundlesNamed(bundleName);

        assertEquals("The environment must not be listed twice",
                1, APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(bundleId).size());
        assertEquals("No second expire bundle may be created", 2, countBundlesNamed(bundleName));
    }

    /**
     * Given: New bundles, each with one asset
     * When: two Publish &amp; Expire pushes of the same bundle arrive at the same time
     * Then: one push succeeds and the other gets 409, so the environment is attached once and only
     *       one expire bundle is created. Several bundles are pushed to make the race likely.
     */
    @Test
    public void test_pushBundle_concurrentPushes_onlyOneSucceeds() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-race-env");
        final FilterDescriptor filter = createFilter("push-race-filter");
        final var contentType = new ContentTypeDataGen().nextPersisted();
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 5; i++) {
                final String bundleId = createBundleForPush("push-race-bundle-" + i);
                final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();
                PublisherAPI.getInstance().saveBundleAssets(
                        List.of(new ContentletDataGen(contentType).nextPersisted().getIdentifier()),
                        bundleId, adminUser);
                final PushBundleForm form = new PushBundleForm(
                        "publishexpire",
                        formatISO8601(Instant.now().plusSeconds(3600)),
                        formatISO8601(Instant.now().plusSeconds(7200)),
                        List.of(env.getId()),
                        filter.getKey());

                final CyclicBarrier start = new CyclicBarrier(2);
                final Callable<String> push = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form);
                        return "pushed";
                    } catch (final ConflictException e) {
                        return "conflict";
                    } finally {
                        DbConnectionFactory.closeSilently();
                    }
                };
                final List<Future<String>> outcomes = executor.invokeAll(List.of(push, push));
                final List<String> results = new ArrayList<>();
                for (final Future<String> outcome : outcomes) {
                    results.add(outcome.get(60, TimeUnit.SECONDS));
                }
                trackBundlesNamed(bundleName);

                results.sort(String::compareTo);
                assertEquals("Exactly one push of bundle " + i + " should succeed",
                        List.of("conflict", "pushed"), results);
                assertEquals("The environment must be attached once to bundle " + i,
                        1, APILocator.getEnvironmentAPI().findEnvironmentsByBundleId(bundleId).size());
                assertEquals("Bundle " + i + " should have one expire bundle", 2, countBundlesNamed(bundleName));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Given: Non-existent environment ID
     * When: pushBundle called
     * Then: NotFoundException thrown (404) - no valid environments
     */
    @Test(expected = NotFoundException.class)
    public void test_pushBundle_environmentNotFound_returns404() throws Exception {
        final FilterDescriptor filter = createFilter("push-noenv2-filter");
        final String bundleId = createBundleForPush("push-noenv2-bundle");

        final PushBundleForm form = new PushBundleForm(
                "publish",
                formatISO8601(Instant.now()),
                null,
                List.of("nonexistent-env-id-12345"),
                filter.getKey()
        );

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);
    }

    /**
     * Given: Null form (request body)
     * When: pushBundle called
     * Then: BadRequestException thrown (400)
     */
    @Test(expected = BadRequestException.class)
    public void test_pushBundle_nullForm_returns400() throws Exception {
        final String bundleId = createBundleForPush("push-nullform-bundle");

        publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, null);
    }

    /**
     * Given: Operation is case-insensitive
     * When: pushBundle called with "PUBLISH" (uppercase)
     * Then: Operation is normalized to lowercase in result
     */
    @Test
    public void test_pushBundle_operationCaseInsensitive_success() throws Exception {
        // Setup
        final Environment env = createEnvironmentWithPermission("push-case-env");
        final FilterDescriptor filter = createFilter("push-case-filter");
        final String bundleId = createBundleForPush("push-case-bundle");

        final String publishDate = formatISO8601(Instant.now().plusSeconds(60));

        final PushBundleForm form = new PushBundleForm(
                "PUBLISH", // Uppercase
                publishDate,
                null,
                List.of(env.getId()),
                filter.getKey()
        );

        // Execute
        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form);

        // Verify - operation normalized to lowercase
        assertEquals("operation should be lowercase", "publish", result.getEntity().operation());
    }

    /**
     * Given: a Publish &amp; Expire whose expire date equals its publish date
     * When: pushBundle called
     * Then: 400 saying the expire date must be after the publish date, and nothing is queued
     */
    @Test
    public void test_pushBundle_publishExpire_expireEqualToPublish_returns400AndNotQueued() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-pubexp-eq-env");
        final FilterDescriptor filter = createFilter("push-pubexp-eq-filter");
        final String bundleId = createBundleForPush("push-pubexp-eq-bundle");
        final String date = formatISO8601(Instant.now().plusSeconds(3600));

        final PushBundleForm form = new PushBundleForm(
                "publishexpire", date, date, List.of(env.getId()), filter.getKey());

        final BadRequestException error = assertThrows(BadRequestException.class,
                () -> publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form));

        final String message = error.getResponse().getEntity() + " "
                + error.getResponse().getHeaderString("error-message");
        assertTrue(message, message.contains("must be after publishDate"));
        assertTrue("Nothing may be queued for a rejected push",
                PublisherAPI.getInstance().getQueueElementsByBundleId(bundleId).isEmpty());
    }

    /**
     * Given: a Publish &amp; Expire whose expire instant is before the publish instant, although its
     *        wall-clock time is later (different offsets)
     * When: pushBundle called
     * Then: 400, because the dates are compared as instants
     */
    @Test
    public void test_pushBundle_publishExpire_expireBeforePublishAcrossOffsets_returns400() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-pubexp-before-env");
        final FilterDescriptor filter = createFilter("push-pubexp-before-filter");
        final String bundleId = createBundleForPush("push-pubexp-before-bundle");

        // 12:00 at -05:00 is 17:00 UTC; 13:00 at +00:00 is 13:00 UTC, four hours earlier.
        final PushBundleForm form = new PushBundleForm(
                "publishexpire", "2099-03-15T12:00:00-05:00", "2099-03-15T13:00:00+00:00",
                List.of(env.getId()), filter.getKey());

        assertThrows(BadRequestException.class,
                () -> publishingResource.pushBundle(mockAuthenticatedRequest(), response, bundleId, form));
        assertTrue(PublisherAPI.getInstance().getQueueElementsByBundleId(bundleId).isEmpty());
    }

    /**
     * Given: a Remove (expire) with a date in the past
     * When: pushBundle called
     * Then: it is still accepted; only Publish &amp; Expire compares its two dates
     */
    @Test
    public void test_pushBundle_expireOperation_pastDate_isAccepted() throws Exception {
        final Environment env = createEnvironmentWithPermission("push-expire-past-env");
        final FilterDescriptor filter = createFilter("push-expire-past-filter");
        final String bundleId = createBundleForPush("push-expire-past-bundle");
        final String expireDate = formatISO8601(Instant.now().minusSeconds(3600));

        final PushBundleForm form = new PushBundleForm(
                "expire", null, expireDate, List.of(env.getId()), filter.getKey());

        final PushBundleResultView entity = publishingResource.pushBundle(
                mockAuthenticatedRequest(), response, bundleId, form).getEntity();

        assertEquals("expire", entity.operation());
        assertEquals(expireDate, entity.expireDate());
    }

    // =========================================================================
    // PUSH BUNDLE HELPER METHODS
    // =========================================================================

    // =========================================================================
    // WHO PUSHED, SENT OR RECEIVED (#38074)
    // =========================================================================

    /**
     * Method to Test: {@link PublishingResource#pushBundle}
     * Given: a bundle created by one admin
     * When:  another admin pushes it
     * Should: store the pushing user's id on the bundle, not the creator's.
     */
    @Test
    public void test_pushBundle_storesPushingUser() throws Exception {
        final User pusher = createAdminUser();
        final Environment env = createEnvironmentWithPermission("pushed-by-env");
        final FilterDescriptor filter = createFilter("pushed-by-filter");
        final String bundleId = createBundleForPush("pushed-by-bundle");

        publishingResource.pushBundle(mockAuthenticatedRequest(pusher), response, bundleId,
                new PushBundleForm("publish", formatISO8601(Instant.now().plusSeconds(60)), null,
                        List.of(env.getId()), filter.getKey()));

        assertEquals(pusher.getUserId(), storedPushedBy(bundleId));
    }

    /**
     * Method to Test: {@link PublishingResource#pushBundle}
     * Given: a bundle pushed with "publishexpire", which creates a second bundle for the expiry
     * When:  the push is done
     * Should: store the pushing user's id on both bundles.
     */
    @Test
    public void test_pushBundle_publishExpire_storesPushingUserOnBothBundles() throws Exception {
        final User pusher = createAdminUser();
        final Environment env = createEnvironmentWithPermission("pushed-by-pubexp-env");
        final FilterDescriptor filter = createFilter("pushed-by-pubexp-filter");
        final String bundleId = createBundleForPush("pushed-by-pubexp-bundle");
        final String bundleName = APILocator.getBundleAPI().getBundleById(bundleId).getName();

        publishingResource.pushBundle(mockAuthenticatedRequest(pusher), response, bundleId,
                new PushBundleForm("publishexpire", formatISO8601(Instant.now().plusSeconds(60)),
                        formatISO8601(Instant.now().plusSeconds(7200)), List.of(env.getId()), filter.getKey()));

        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT id, pushed_by FROM publishing_bundle WHERE name = ?")
                .addParam(bundleName)
                .loadObjectResults();
        rows.forEach(row -> createdBundleIds.add(String.valueOf(row.get("id"))));
        assertEquals("the publish bundle and the expire bundle", 2, rows.size());
        rows.forEach(row -> assertEquals(pusher.getUserId(), row.get("pushed_by")));
    }

    /**
     * Method to Test: {@link PublishingResource#retryBundles}
     * Given: a published bundle pushed by one admin
     * When:  another admin retries it
     * Should: replace the stored pusher with the retrying user.
     */
    @Test
    public void test_retryBundles_push_replacesPushedByWithRetryingUser() throws Exception {
        final User retrier = createAdminUser();
        Environment environment = null;
        PublishingEndPoint endpoint = null;
        Bundle bundle = null;
        try {
            environment = PublisherTestUtil.createEnvironment(adminUser);
            endpoint = PublisherTestUtil.createEndpoint(environment);
            bundle = PublisherTestUtil.createBundle("retry-pushed-by_" + System.currentTimeMillis(),
                    adminUser, environment);
            final String bundleId = bundle.getId();
            createdBundleIds.add(bundleId);
            setPushedBy(bundleId, adminUser.getUserId());
            publishFolderBundle(bundleId, "retry-pushed-by");
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.FAILED_TO_PUBLISH, new PublishAuditHistory());

            final ResponseEntityRetryBundlesView result = publishingResource.retryBundles(
                    mockAuthenticatedRequest(retrier), response, RetryBundlesForm.builder()
                            .bundleIds(List.of(bundleId))
                            .forcePush(false)
                            .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                            .build());

            assertTrue("the retry is accepted: " + result.getEntity().get(0).message(),
                    result.getEntity().get(0).success());
            assertEquals(retrier.getUserId(), storedPushedBy(bundleId));
        } finally {
            PublisherTestUtil.cleanBundleEndpointEnv(bundle, endpoint, environment);
        }
    }

    /**
     * Method to Test: {@link PublishingResource#retryBundles}
     * Given: a static (AWS S3 or static file system) bundle pushed by one admin
     * When:  another admin retries it
     * Should: replace the stored pusher with the retrying user, as a push retry does. The pusher
     *         is recorded when the retry is accepted, whatever the static target answers.
     */
    @Test
    public void test_retryBundles_static_replacesPushedByWithRetryingUser() throws Exception {
        final User retrier = createAdminUser();
        final Environment environment = createEnvironmentWithPermission("retry-static-pushed-by-env");
        final PublishingEndPoint endpoint = new PushPublishingEndPointDataGen().environment(environment)
                .address("static.example.com").port("80").nextPersisted();
        endpoint.setProtocol("static");
        APILocator.getPublisherEndPointAPI().updateEndPoint(endpoint);
        final Bundle bundle = PublisherTestUtil.createBundle(
                "retry-static-pushed-by_" + System.currentTimeMillis(), adminUser, environment);
        final String bundleId = bundle.getId();
        createdBundleIds.add(bundleId);
        setPushedBy(bundleId, adminUser.getUserId());

        // What a static push leaves on disk: the bundle's "-static" folder with its bundle.xml.
        final PublisherConfig staticConfig = new PublisherConfig();
        staticConfig.setId(bundleId);
        staticConfig.setOperation(Operation.PUBLISH);
        final File staticRoot = new File(BundlerUtil.getBundleRoot(bundleId, false).getAbsolutePath()
                + PublisherConfig.STATIC_SUFFIX);
        BundlerUtil.objectToXML(staticConfig, new File(staticRoot, "bundle.xml"));
        try {
            final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
            auditStatus.setStatusPojo(new PublishAuditHistory());
            publishAuditAPI.insertPublishAuditStatus(auditStatus);
            publishAuditAPI.updatePublishAuditStatus(bundleId, Status.FAILED_TO_PUBLISH, new PublishAuditHistory());

            publishingResource.retryBundles(mockAuthenticatedRequest(retrier), response,
                    RetryBundlesForm.builder()
                            .bundleIds(List.of(bundleId))
                            .forcePush(false)
                            .deliveryStrategy(DeliveryStrategy.ALL_ENDPOINTS)
                            .build());

            assertEquals(retrier.getUserId(), storedPushedBy(bundleId));
        } finally {
            FileUtils.deleteQuietly(staticRoot);
        }
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs} and
     *                 {@link PublishingResource#getPublishingJobDetails}
     * Given: a bundle this server sent, created by the admin and pushed by another user
     * When:  it is listed and its details are read
     * Should: name the pusher and the creator, and say it was SENT, with no origin host.
     */
    @Test
    public void test_origin_sentBundle_namesPusherAndCreator() throws Exception {
        final User pusher = createAdminUser();
        final String bundleName = "origin-sent-" + System.currentTimeMillis();
        final String bundleId = createBundleWithEnvironmentEndpoints(bundleName, Status.SUCCESS);
        setOwner(bundleId, adminUser);
        setPushedBy(bundleId, pusher.getUserId());

        final PublishingJobView job = findJob(callEndpoint(bundleName, null), bundleId);
        assertNotNull(job);
        assertEquals(pusher.getFullName(), job.pushedBy());
        assertEquals(adminUser.getFullName(), job.createdBy());
        assertEquals(PublishingDirection.SENT, job.direction());
        assertNull(job.originHost());

        final PublishingJobDetailView detail = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId).getEntity();
        assertEquals(pusher.getFullName(), detail.pushedBy());
        assertEquals(adminUser.getFullName(), detail.createdBy());
        assertEquals(PublishingDirection.SENT, detail.direction());
        assertNull(detail.originHost());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: a bundle scheduled for later, created by the admin and pushed by another user, which
     *        has no publishing history yet
     * When:  it is listed
     * Should: name the pusher and the creator and say it was SENT.
     */
    @Test
    public void test_origin_scheduledBundle_namesPusherAndCreator() throws Exception {
        final User pusher = createAdminUser();
        final Environment environment = createEnvironmentWithPermission("origin-scheduled-env");
        final String bundleId = createScheduledBundle("origin-scheduled", 1,
                Date.from(Instant.now().plusSeconds(3600)), environment);
        setOwner(bundleId, adminUser);
        setPushedBy(bundleId, pusher.getUserId());

        final PublishingJobView job = findJob(callEndpoint(null, "SCHEDULED"), bundleId);
        assertNotNull(job);
        assertEquals(pusher.getFullName(), job.pushedBy());
        assertEquals(adminUser.getFullName(), job.createdBy());
        assertEquals(PublishingDirection.SENT, job.direction());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs} and
     *                 {@link PublishingResource#getPublishingJobDetails}
     * Given: a bundle this server received from another server, whose history has one group with
     *        one endpoint, both keyed by the sender's host
     * When:  it is listed and its details are read
     * Should: say it was RECEIVED from that host, with no pusher or creator.
     */
    @Test
    public void test_origin_receivedBundle_namesSenderHost() throws Exception {
        final String bundleId = createReceivedAudit("sender.example.com");

        final PublishingJobView job = findJob(callEndpoint(bundleId, null), bundleId);
        assertNotNull(job);
        assertEquals(PublishingDirection.RECEIVED, job.direction());
        assertEquals("sender.example.com", job.originHost());
        assertNull(job.pushedBy());
        assertNull(job.createdBy());

        final PublishingJobDetailView detail = publishingResource.getPublishingJobDetails(
                mockAuthenticatedRequest(), response, bundleId).getEntity();
        assertEquals(PublishingDirection.RECEIVED, detail.direction());
        assertEquals("sender.example.com", detail.originHost());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: bundles this server sent, created by the admin, with no pusher recorded (as for a
     *        bundle pushed before this feature), in each status from being prepared to finished or
     *        failed; a bundle being prepared or bundled has no endpoints in its history yet
     * When:  they are listed
     * Should: say each was SENT, give no pusher and name the creator (FR-042, scenarios 2 and 6).
     */
    @Test
    public void test_origin_sentBundleInEveryStatus_isSent_andNamesCreatorWhenPusherNotRecorded()
            throws Exception {
        for (final Status status : List.of(Status.BUNDLE_REQUESTED, Status.BUNDLING,
                Status.SENDING_TO_ENDPOINTS, Status.SUCCESS, Status.FAILED_TO_PUBLISH)) {
            final String bundleName = "origin-sent-" + status.name() + "-" + System.nanoTime();
            final String bundleId = createBundleWithStatus(bundleName, status);
            setOwner(bundleId, adminUser);

            final PublishingJobView job = findJob(callEndpoint(bundleName, null), bundleId);
            assertNotNull(status.name(), job);
            assertEquals(status.name(), PublishingDirection.SENT, job.direction());
            assertNull(status.name(), job.pushedBy());
            assertEquals(status.name(), adminUser.getFullName(), job.createdBy());
        }
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: bundles received from another server while being received and published, after
     *        publishing, and after failing to publish
     * When:  they are listed
     * Should: keep saying RECEIVED from the sender's host in every one of those statuses
     *         (scenario 3).
     */
    @Test
    public void test_origin_receivedBundleInEveryStatus_staysReceived() throws Exception {
        for (final Status status : List.of(Status.RECEIVED_BUNDLE, Status.PUBLISHING_BUNDLE,
                Status.SUCCESS, Status.FAILED_TO_PUBLISH)) {
            final String bundleId = createReceivedAudit("sender.example.com", status);

            final PublishingJobView job = findJob(callEndpoint(bundleId, null), bundleId);
            assertNotNull(status.name(), job);
            assertEquals(status.name(), PublishingDirection.RECEIVED, job.direction());
            assertEquals(status.name(), "sender.example.com", job.originHost());
        }
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: a bundle this server pushed, whose history has the shape a receiver writes, as when a
     *        server pushes to itself and the receiving side records the history last
     * When:  it is listed
     * Should: say it was SENT and name its pusher and creator: a recorded pusher means this server
     *         pushed it, and a receiver never records one.
     */
    @Test
    public void test_origin_recordedPusher_isSent_evenWithReceivedShapedHistory() throws Exception {
        final User pusher = createAdminUser();
        final String bundleId = createReceivedAudit("sender.example.com");
        final Bundle bundle = new Bundle("origin-self-push-" + System.nanoTime(), new Date(), null,
                adminUser.getUserId());
        bundle.setId(bundleId);
        bundle.setPushedBy(pusher.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);

        final PublishingJobView job = findJob(callEndpoint(bundleId, null), bundleId);
        assertNotNull(job);
        assertEquals(PublishingDirection.SENT, job.direction());
        assertEquals(pusher.getFullName(), job.pushedBy());
        assertEquals(adminUser.getFullName(), job.createdBy());
        assertNull(job.originHost());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: a bundle a user uploaded by hand, whose history is keyed by that user's id
     * When:  it is listed
     * Should: say it was RECEIVED, name the uploader as its creator and give no origin host.
     */
    @Test
    public void test_origin_uploadedBundle_namesUploader() throws Exception {
        final User uploader = createAdminUser();
        final String bundleId = createReceivedAudit(uploader.getUserId());

        final PublishingJobView job = findJob(callEndpoint(bundleId, null), bundleId);
        assertNotNull(job);
        assertEquals(PublishingDirection.RECEIVED, job.direction());
        assertEquals(uploader.getFullName(), job.createdBy());
        assertNull(job.originHost());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: a bundle whose publishing history cannot be read
     * When:  it is listed
     * Should: give no direction, so no Sent or Received tag is shown.
     */
    @Test
    public void test_origin_unreadableHistory_hasNoDirection() throws Exception {
        final String bundleName = "origin-unreadable-" + System.currentTimeMillis();
        final String bundleId = createBundleWithStatus(bundleName, Status.SUCCESS);
        new DotConnect().setSQL("UPDATE publishing_queue_audit SET status_pojo = ? WHERE bundle_id = ?")
                .addParam("<not-a-history")
                .addParam(bundleId)
                .loadResult();

        final PublishingJobView job = findJob(callEndpoint(bundleName, null), bundleId);
        assertNotNull(job);
        assertNull(job.direction());
    }

    /**
     * Method to Test: {@link PublishingResource#listPublishingJobs}
     * Given: a bundle whose stored pusher is a user that no longer exists
     * When:  it is listed
     * Should: give no pusher name rather than fail.
     */
    @Test
    public void test_origin_deletedPusher_hasNoPushedBy() throws Exception {
        final User pusher = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        final String bundleName = "origin-deleted-pusher-" + System.currentTimeMillis();
        final String bundleId = createBundleWithEnvironmentEndpoints(bundleName, Status.SUCCESS);
        setOwner(bundleId, adminUser);
        setPushedBy(bundleId, pusher.getUserId());
        UserDataGen.remove(pusher, Boolean.TRUE);

        final PublishingJobView job = findJob(callEndpoint(bundleName, null), bundleId);
        assertNotNull(job);
        assertNull(job.pushedBy());
        assertEquals(adminUser.getFullName(), job.createdBy());
    }

    /**
     * Creates a CMS Admin who is removed after the class runs.
     *
     * @return the user
     */
    private User createAdminUser() throws DotDataException {
        final User user = new UserDataGen()
                .roles(APILocator.getRoleAPI().loadCMSAdminRole(), APILocator.getRoleAPI().loadBackEndUserRole())
                .nextPersisted();
        createdUsers.add(user);
        return user;
    }

    /**
     * Makes a user the creator of a bundle. {@code BundleDataGen} always saves the bundle as its
     * default user; its {@code owner} only decides who adds the assets.
     *
     * @param bundleId the bundle
     * @param owner    the creator
     */
    private void setOwner(final String bundleId, final User owner) throws DotDataException {
        new DotConnect().setSQL("UPDATE publishing_bundle SET owner = ? WHERE id = ?")
                .addParam(owner.getUserId())
                .addParam(bundleId)
                .loadResult();
    }

    /**
     * Records who pushed a bundle, as the push and retry paths do.
     *
     * @param bundleId the bundle
     * @param userId   the pusher's id
     */
    private void setPushedBy(final String bundleId, final String userId) throws DotDataException {
        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        bundle.setPushedBy(userId);
        APILocator.getBundleAPI().updateBundle(bundle);
    }

    /**
     * The pusher stored on a bundle, read from the table.
     *
     * @param bundleId the bundle
     * @return the stored user id, or {@code null}
     */
    private String storedPushedBy(final String bundleId) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("SELECT pushed_by FROM publishing_bundle WHERE id = ?")
                .addParam(bundleId)
                .loadObjectResults();
        assertEquals(1, rows.size());
        final Object pushedBy = rows.get(0).get("pushed_by");
        return pushedBy == null ? null : pushedBy.toString();
    }

    /**
     * Publishes a bundle holding one folder, so it has an archive on disk a retry can resend, and
     * leaves the publish queue empty.
     *
     * @param bundleId   the bundle
     * @param filterName a name for its filter
     */
    private void publishFolderBundle(final String bundleId, final String filterName) throws Exception {
        final var folder = new FolderDataGen().site(new SiteDataGen().nextPersisted()).nextPersisted();
        final PublishAuditHistory historyPojo = new PublishAuditHistory();
        historyPojo.setAssets(Map.of(folder.getInode(), PusheableAsset.FOLDER.getType()));
        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatusPojo(historyPojo);
        publishAuditAPI.insertPublishAuditStatus(auditStatus);

        final PublishQueueElement queueElement = new PublishQueueElement();
        queueElement.setId(1);
        queueElement.setOperation(1);
        queueElement.setAsset(folder.getInode());
        queueElement.setEnteredDate(new Date());
        queueElement.setPublishDate(new Date());
        queueElement.setBundleId(bundleId);
        queueElement.setType(PusheableAsset.FOLDER.getType());

        final PushPublisherConfig publisherConfig = new PushPublisherConfig();
        publisherConfig.setId(bundleId);
        publisherConfig.setOperation(Operation.PUBLISH);
        publisherConfig.setLanguage(APILocator.getLanguageAPI().getDefaultLanguage().getId());
        publisherConfig.setAssets(Lists.newArrayList(queueElement));
        publisherConfig.setLuceneQueries(Lists.newArrayList());
        publisherConfig.setUser(APILocator.getUserAPI().getSystemUser());
        publisherConfig.setStartDate(new Date());
        publisherConfig.setPublishers(Lists.newArrayList(PushPublisher.class));

        final String filterKey = filterName + "_" + System.nanoTime() + "-filter.yml";
        APILocator.getPublisherAPI().addFilterDescriptor(new FilterDescriptor(filterKey, filterName + " Filter",
                ImmutableMap.of("dependencies", true, "relationships", true), true, "DOTCMS_BACK_END_USER"));

        APILocator.getPublisherAPI().publish(publisherConfig);
        PublisherAPI.getInstance().deleteElementsFromPublishQueueTable(bundleId);
    }

    /**
     * Records a bundle as a receiver records it: a publishing history only, with one group holding
     * one endpoint, both keyed by where the bundle came from (the sender's host, or the uploader's
     * id for a bundle uploaded by hand). The receiver keeps no bundle row of its own.
     *
     * @param key the sender's host or the uploader's id
     * @return the bundle id
     */
    private String createReceivedAudit(final String key) throws Exception {
        return createReceivedAudit(key, Status.SUCCESS);
    }

    /**
     * Records a bundle as a receiver records it, in the given status.
     *
     * @param key    the sender's host or the uploader's id
     * @param status the status of the history
     * @return the bundle id
     */
    private String createReceivedAudit(final String key, final Status status) throws Exception {
        final String bundleId = UUIDGenerator.generateUuid();
        createdBundleIds.add(bundleId);

        final EndpointDetail detail = new EndpointDetail();
        detail.setStatus(status.getCode());
        detail.setInfo("Published successfully");
        final Map<String, EndpointDetail> endpoints = new HashMap<>();
        endpoints.put(key, detail);
        final Map<String, Map<String, EndpointDetail>> endpointsMap = new HashMap<>();
        endpointsMap.put(key, endpoints);
        final PublishAuditHistory history = new PublishAuditHistory();
        history.setEndpointsMap(endpointsMap);

        final PublishAuditStatus auditStatus = new PublishAuditStatus(bundleId);
        auditStatus.setStatus(status);
        auditStatus.setStatusUpdated(new Date());
        auditStatus.setStatusPojo(history);
        publishAuditAPI.insertPublishAuditStatus(auditStatus);
        publishAuditAPI.updatePublishAuditStatus(bundleId, status, history);
        return bundleId;
    }

    /**
     * Given: a bundle owned by another user, and an environment the pushing user may use
     * When:  a non-admin back-end user with the Publishing Queue pushes the bundle
     * Then:  403, and no environment is saved on the bundle
     */
    @Test
    public void test_pushBundle_bundleOfAnotherUser_isForbidden() throws Exception {
        final User otherUser = createBackendUserWithPortlets("publishing-queue");
        final Environment env = createEnvironmentUsableBy(otherUser, "push-non-owner-env");
        final FilterDescriptor filter = createFilter("push-non-owner-filter");
        final String bundleId = createBundleForPush("push-non-owner-bundle");
        final PushBundleForm form = new PushBundleForm("publish",
                formatISO8601(Instant.now().plusSeconds(60)), null, List.of(env.getId()),
                filter.getKey());

        assertThrows(ForbiddenException.class, () -> publishingResource.pushBundle(
                mockAuthenticatedRequest(otherUser), response, bundleId, form));

        assertTrue("No environment should be saved on the bundle", APILocator.getEnvironmentAPI()
                .findEnvironmentsByBundleId(bundleId).isEmpty());
    }

    /**
     * Given: a bundle owned by a non-admin back-end user with the Publishing Queue, and an
     *        environment that user may use
     * When:  the owner pushes the bundle
     * Then:  the bundle is queued for that environment
     */
    @Test
    public void test_pushBundle_ownBundle_isQueued() throws Exception {
        final User owner = createBackendUserWithPortlets("publishing-queue");
        final Environment env = createEnvironmentUsableBy(owner, "push-owner-env");
        final FilterDescriptor filter = createFilter("push-owner-filter");
        final Bundle bundle = new Bundle("push-owner-bundle_" + System.currentTimeMillis(),
                null, null, owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        createdBundleIds.add(bundle.getId());
        final PushBundleForm form = new PushBundleForm("publish",
                formatISO8601(Instant.now().plusSeconds(60)), null, List.of(env.getId()),
                filter.getKey());

        final ResponseEntityPushBundleResultView result = publishingResource.pushBundle(
                mockAuthenticatedRequest(owner), response, bundle.getId(), form);

        assertEquals(List.of(env.getId()), result.getEntity().environments());
    }

    /**
     * Given: a generated bundle with no assets, owned by a non-admin back-end user with the
     *        Publishing Queue
     * When:  the owner pushes it, which dates the bundle but puts nothing in the queue or the
     *        audit table, so it is not listed as a publishing job
     * Then:  another back-end user with the Publishing Queue still cannot download it, list its
     *        assets or read its manifest, while the owner can still download it
     */
    @Test
    public void test_pushBundle_ownBundleWithNoAssets_staysReadableOnlyByOwner() throws Exception {
        final User owner = createBackendUserWithPortlets("publishing-queue");
        final User otherUser = createBackendUserWithPortlets("publishing-queue");
        final Environment env = createEnvironmentUsableBy(owner, "push-empty-env");
        final FilterDescriptor filter = createFilter("push-empty-filter");
        final Bundle bundle = new Bundle("push-empty-bundle_" + System.currentTimeMillis(),
                null, null, owner.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);
        createdBundleIds.add(bundle.getId());
        bundle.setFilterKey(filter.getKey());
        bundle.setOperation(PushPublisherConfig.Operation.PUBLISH.ordinal());
        APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);
        publishingResource.pushBundle(mockAuthenticatedRequest(owner), response, bundle.getId(),
                new PushBundleForm("publish", formatISO8601(Instant.now().plusSeconds(60)), null,
                        List.of(env.getId()), filter.getKey()));
        assertNotNull("The push should date the bundle",
                APILocator.getBundleAPI().getBundleById(bundle.getId()).getPublishDate());
        final BundleResource bundleResource = new BundleResource();

        assertEquals(Response.Status.FORBIDDEN.getStatusCode(), bundleResource.downloadBundle(
                mockAuthenticatedRequest(otherUser), response, bundle.getId()).getStatus());
        assertThrows(ForbiddenException.class, () -> bundleResource.getPublishQueueElements(
                bundle.getId(), null, mockAuthenticatedRequest(otherUser), response));
        assertThrows(ForbiddenException.class, () -> bundleResource.downloadManifest(
                bundle.getId(), mockAuthenticatedRequest(otherUser), response));
        assertEquals(Response.Status.OK.getStatusCode(), bundleResource.downloadBundle(
                mockAuthenticatedRequest(owner), response, bundle.getId()).getStatus());
    }

    /**
     * Creates an environment and grants USE on it to the user's own role.
     */
    private Environment createEnvironmentUsableBy(final User user, final String name) throws Exception {
        final Environment env = createEnvironmentWithPermission(name);
        APILocator.getPermissionAPI().save(
                new Permission(env.getPermissionId(), APILocator.getRoleAPI().getUserRole(user).getId(),
                        PermissionAPI.PERMISSION_USE, true),
                env, APILocator.systemUser(), false);
        return env;
    }

    /**
     * Creates an environment. Admin user has implicit access.
     */
    private Environment createEnvironmentWithPermission(final String name) throws Exception {
        final Environment env = new EnvironmentDataGen()
                .name(name + "_" + System.currentTimeMillis())
                .nextPersisted();

        createdEnvironmentIds.add(env.getId());
        return env;
    }

    /**
     * Creates a filter descriptor for testing.
     */
    private FilterDescriptor createFilter(final String title) {
        final FilterDescriptor filter = new FilterDescriptorDataGen()
                .title(title + "_" + System.currentTimeMillis())
                .key(title + "_" + System.currentTimeMillis() + ".yml")
                .clearFilterList(false) // Don't clear existing filters
                .nextPersisted();

        createdFilterKeys.add(filter.getKey());
        return filter;
    }

    /**
     * Creates a New bundle for push testing: no publish or expire date and no audit status, as
     * {@code POST /v1/bundles/assets} creates it. {@link BundleDataGen} stamps a publish date,
     * which would make the bundle look pushed already.
     */
    private String createBundleForPush(final String bundleName) throws DotDataException {
        final Bundle bundle = new Bundle(bundleName + "_" + System.currentTimeMillis(),
                null, null, adminUser.getUserId());
        APILocator.getBundleAPI().saveBundle(bundle);

        createdBundleIds.add(bundle.getId());
        return bundle.getId();
    }

    /**
     * Counts the bundles with the given name. A Publish &amp; Expire push creates a second bundle,
     * for the expire, with the same name as the one pushed.
     */
    private int countBundlesNamed(final String bundleName) throws DotDataException {
        return new DotConnect()
                .setSQL("SELECT COUNT(*) AS total FROM publishing_bundle WHERE name = ?")
                .addParam(bundleName)
                .getInt("total");
    }

    /**
     * Adds every bundle with the given name to the cleanup list, so expire bundles created by a
     * push are deleted too.
     */
    private void trackBundlesNamed(final String bundleName) throws DotDataException {
        new DotConnect()
                .setSQL("SELECT id FROM publishing_bundle WHERE name = ?")
                .addParam(bundleName)
                .loadObjectResults()
                .forEach(row -> {
                    final String id = (String) row.get("id");
                    if (!createdBundleIds.contains(id)) {
                        createdBundleIds.add(id);
                    }
                });
    }

    /**
     * Formats an Instant as ISO 8601 with timezone offset.
     */
    private String formatISO8601(final Instant instant) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .format(instant.atOffset(ZoneOffset.UTC));
    }
}
