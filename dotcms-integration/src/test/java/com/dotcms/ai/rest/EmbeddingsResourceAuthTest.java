package com.dotcms.ai.rest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.ai.api.EmbeddingsAPI;
import com.dotcms.ai.api.EmbeddingsCallStrategy;
import com.dotcms.ai.db.EmbeddingsDTO;
import com.dotcms.ai.rest.forms.EmbeddingsForm;
import com.dotcms.datagen.EmbeddingsDTODataGen;
import com.dotcms.datagen.TestUserUtils;
import com.dotcms.datagen.UserDataGen;
import com.dotcms.mock.request.MockAttributeRequest;
import com.dotcms.mock.request.MockHttpRequestIntegrationTest;
import com.dotcms.mock.response.MockHttpResponse;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.util.ContentSearchLimit;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import com.liferay.portal.util.WebKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Tests for {@link EmbeddingsResource#embed}: access and paging. The endpoint accepts a
 * request-supplied Velocity template and renders it server-side, so it requires the same CMS
 * Administrator role as the other administrative methods on the resource ({@code DELETE /db},
 * {@code GET /indexCount}); the content to embed is read page by page.
 * <p>
 * Also covers {@link EmbeddingsResource#delete}, which removes stored rows and requires the same
 * role, for both of its body forms.
 */
public class EmbeddingsResourceAuthTest {

    private static EmbeddingsResource resource;
    private static HttpServletResponse response;
    private static User adminUser;
    private static User nonAdminUser;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        resource = new EmbeddingsResource();
        response = new MockHttpResponse().response();
        adminUser = TestUserUtils.getAdminUser();
        nonAdminUser = new UserDataGen().nextPersisted();
        APILocator.getRoleAPI().addRoleToUser(
                APILocator.getRoleAPI().loadBackEndUserRole(), nonAdminUser);
    }

    private static EmbeddingsForm form() {
        return new EmbeddingsForm.Builder()
                .query("+contentType:doesNotExist711Auth +live:true")
                .indexName("sec711auth")
                .build();
    }

    private static HttpServletRequest requestForUser(final User user) {
        final HttpServletRequest request = new MockAttributeRequest(
                new MockHttpRequestIntegrationTest("localhost", "/").request()).request();
        request.setAttribute(WebKeys.USER, user);
        return request;
    }

    /**
     * Given scenario: a back-end user without the CMS Administrator role posts to the embeddings
     *                 endpoint.
     * Expected result: the request is rejected at initialization, before any template is rendered,
     *                  the same way the administrative sibling methods reject it.
     */
    @Test(expected = SecurityException.class)
    public void test_embed_asNonAdmin_throwsSecurity() {
        resource.embed(requestForUser(nonAdminUser), response, form());
    }

    /**
     * Given scenario: an administrator posts to the embeddings endpoint with a query that matches
     *                 no content.
     * Expected result: the call is not rejected by the access check (no 401/403); the
     *                  administrative path keeps working.
     */
    @Test
    public void test_embed_asAdmin_isNotRejected() {
        final Response result = resource.embed(requestForUser(adminUser), response, form());
        assertNotNull(result);
        assertNotEquals(401, result.getStatus());
        assertNotEquals(403, result.getStatus());
    }

    /**
     * Given scenario: an administrator asks to embed matches in pages of 5 while the maximum
     *                 number of search results is configured to 2, and the search returns 2, then
     *                 1, then no more matches.
     * Expected result: every page is read with a page size of 2, and each next page starts right
     *                  after the previous one (offsets 0, 2 and 4), so no match is read twice or
     *                  skipped.
     */
    @Test
    public void test_embed_pageSizeAboveTheConfiguredMaximum_pagesWithTheMaximum() throws Exception {
        // The pages are built before stubbing: they stub mocks of their own
        final List<ContentletSearch> firstPage = searchResults(2);
        final List<ContentletSearch> secondPage = searchResults(1);
        final ContentletAPI contentletAPI = mock(ContentletAPI.class);
        when(contentletAPI.searchIndex(anyString(), anyInt(), anyInt(), anyString(), any(User.class),
                anyBoolean())).thenReturn(firstPage, secondPage, List.of());
        final EmbeddingsResource pagedResource = new EmbeddingsResource(contentletAPI);
        final EmbeddingsForm form = new EmbeddingsForm.Builder()
                .query("+contentType:doesNotExist711Auth")
                .indexName("sec711auth")
                .limit(5)
                .offset(0)
                .build();

        final String previous = Config.getStringProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, null);
        Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, "2");
        try (MockedStatic<EmbeddingsCallStrategy> strategy = mockStatic(EmbeddingsCallStrategy.class)) {
            strategy.when(EmbeddingsCallStrategy::resolveStrategy)
                    .thenReturn(mock(EmbeddingsCallStrategy.class));

            final Response result = pagedResource.embed(requestForUser(adminUser), response, form);

            assertEquals(200, result.getStatus());
            final ArgumentCaptor<Integer> limits = ArgumentCaptor.forClass(Integer.class);
            final ArgumentCaptor<Integer> offsets = ArgumentCaptor.forClass(Integer.class);
            verify(contentletAPI, times(3)).searchIndex(anyString(), limits.capture(),
                    offsets.capture(), anyString(), any(User.class), anyBoolean());
            assertEquals(List.of(2, 2, 2), limits.getAllValues());
            assertEquals(List.of(0, 2, 4), offsets.getAllValues());
        } finally {
            Config.setProperty(ContentSearchLimit.MAX_LIMIT_PROPERTY, previous);
        }
    }

    /**
     * Given scenario: a stored row in a store of its own, and a back-end user without the CMS
     *                 Administrator role who asks to delete that store by name.
     * Expected result: the request is rejected at initialization and the row is still stored.
     */
    @Test
    public void test_delete_asNonAdmin_throwsSecurityAndKeepsRows() throws Exception {
        final String storeName = "deletegate" + System.currentTimeMillis();
        persistRow(storeName);
        try {
            resource.delete(requestForUser(nonAdminUser), response,
                    new JSONObject().put("indexName", storeName));
            fail("A back-end user without the CMS Administrator role must not delete stored rows");
        } catch (final SecurityException e) {
            // expected
        } finally {
            final long remaining = countRows(storeName);
            embeddingsAPI().deleteEmbedding(new EmbeddingsDTO.Builder().withIndexName(storeName).build());
            assertEquals("The rejected request must leave the stored row in place", 1L, remaining);
        }
    }

    /**
     * Given scenario: a back-end user without the CMS Administrator role sends a delete request
     *                 whose body carries a content query.
     * Expected result: the request is rejected at initialization, before the query runs.
     */
    @Test(expected = SecurityException.class)
    public void test_deleteByQuery_asNonAdmin_throwsSecurity() throws Exception {
        resource.delete(requestForUser(nonAdminUser), response,
                new JSONObject().put("deleteQuery", "+contentType:doesNotExistDeleteGate"));
    }

    /**
     * Given scenario: a stored row in a store of its own, and an administrator who asks to delete
     *                 that store by name.
     * Expected result: 200, one row reported deleted, and the store holds no rows afterwards.
     */
    @Test
    public void test_delete_asAdmin_removesRows() throws Exception {
        final String storeName = "deletegateadmin" + System.currentTimeMillis();
        persistRow(storeName);

        final Response result = resource.delete(requestForUser(adminUser), response,
                new JSONObject().put("indexName", storeName));

        assertEquals(200, result.getStatus());
        assertEquals(1, ((Map<?, ?>) result.getEntity()).get("deleted"));
        assertEquals(0L, countRows(storeName));
    }

    /**
     * Stores one row in the given store.
     *
     * @param storeName the store to write to
     */
    private static void persistRow(final String storeName) {
        new EmbeddingsDTODataGen()
                .generate(null, storeName, "Stored text for the delete access tests")
                .nextPersisted();
    }

    /**
     * Counts the rows of the given store.
     *
     * @param storeName the store to count
     * @return the number of rows it holds
     */
    private static long countRows(final String storeName) {
        final Map<String, Object> counts = embeddingsAPI().countEmbeddingsByIndex().get(storeName);
        return counts == null ? 0L : ((Number) counts.get("fragments")).longValue();
    }

    /**
     * @return the embeddings API under test
     */
    private static EmbeddingsAPI embeddingsAPI() {
        return APILocator.getDotAIAPI().getEmbeddingsAPI();
    }

    /**
     * Builds a page of search results with the given number of entries.
     *
     * @param size the number of entries
     * @return the page
     */
    private static List<ContentletSearch> searchResults(final int size) {
        final List<ContentletSearch> results = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            final ContentletSearch result = mock(ContentletSearch.class);
            when(result.getInode()).thenReturn("inode-" + i);
            results.add(result);
        }
        return results;
    }
}
