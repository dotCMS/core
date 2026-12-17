package com.dotcms.ai.rest;

import com.dotcms.ai.AiKeys;
import com.dotcms.ai.api.EmbeddingsCallStrategy;
import com.dotcms.ai.db.EmbeddingsDTO;
import com.dotcms.ai.rest.forms.CompletionsForm;
import com.dotcms.ai.rest.forms.EmbeddingsForm;
import com.dotcms.rest.WebResource;
import com.dotcms.util.ContentSearchLimit;
import com.google.common.annotations.VisibleForTesting;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.ResponseBuilder;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The EmbeddingsResource class provides RESTful endpoints for managing embeddings in the system.
 * It includes endpoints for creating, deleting, and retrieving embeddings, as well as additional utility operations.
 * This class requires user authentication and certain operations require specific user roles.
 */
@Path("/v1/ai/embeddings")
@Tag(name = "AI", description = "AI-powered content generation and analysis endpoints")
public class EmbeddingsResource {

    private final ContentletAPI contentletAPI;

    /**
     * Creates the resource with the default {@link ContentletAPI}.
     */
    public EmbeddingsResource() {
        this(APILocator.getContentletAPI());
    }

    /**
     * Creates the resource with the given {@link ContentletAPI}, used to look up the content to
     * embed.
     *
     * @param contentletAPI the content API to search with
     */
    @VisibleForTesting
    EmbeddingsResource(final ContentletAPI contentletAPI) {
        this.contentletAPI = contentletAPI;
    }

    /**
     * Test endpoint for the EmbeddingsResource.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse object.
     * @return a Response object containing a map with "type" as key and "embeddings" as value.
     */
    @GET
    @JSONP
    @Path("/test")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response textResource(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response) {

        return Response.ok(Map.of(AiKeys.TYPE, AiKeys.EMBEDDINGS), MediaType.APPLICATION_JSON).build();
    }

    /**
     * Endpoint to create embeddings.
     * <p>
     * Requires a back-end user with the CMS Administrator role, the same requirement as the other
     * administrative methods on this resource ({@code DELETE /db}, {@code GET /indexCount}). The
     * form may carry a {@code velocityTemplate} that is rendered server-side, so the endpoint is
     * restricted to administrators. The matching content is read page by page, with the form's
     * {@code limit} capped by {@link ContentSearchLimit} as the page size.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse object.
     * @param embeddingsForm the form data for creating embeddings.
     * @return a Response object containing the result of the embeddings creation.
     */
    @POST
    @JSONP
    @Path("/")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response embed(@Context final HttpServletRequest request,
                                @Context final HttpServletResponse response,
                                final EmbeddingsForm embeddingsForm) {

        final User user = new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init()
                .getUser();
        long startTime = System.currentTimeMillis();

        try {
            if (!UtilMethods.isSet(embeddingsForm.query)) {
                return Response.status(400).entity(Map.of(AiKeys.MESSAGE, "query cannot be null")).build();
            }

            final String requestHostId = WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request).getIdentifier();
            final EmbeddingsForm form = EmbeddingsForm.copy(embeddingsForm).requestHostId(requestHostId).build();

            // Each page is read with the capped page size, and the next page starts right after it
            final int pageSize = ContentSearchLimit.cap(form.limit);
            int added = 0;
            int newOffset = form.offset;
            for (int i = 0; i < 10000; i++) {
                // searchIndex(String luceneQuery, int limit, int offset, String sortBy, User user, boolean respectFrontendRoles)
                final List<ContentletSearch> searchResults = contentletAPI
                        .searchIndex(
                                // Prepended, not appended: a query ending in an unbalanced
                                // escape would consume the space before the clause.
                                "+live:true " + form.query,
                                pageSize,
                                newOffset,
                                AiKeys.MODDATE,
                                user,
                                false);
                if (searchResults.isEmpty()) {
                    break;
                }
                newOffset += pageSize;

                final List<String> inodes = searchResults
                        .stream()
                        .map(ContentletSearch::getInode)
                        .collect(Collectors.toUnmodifiableList());
                added += inodes.size();

                EmbeddingsCallStrategy.resolveStrategy().bulkEmbed(inodes, form);
            }

            final long totalTime = System.currentTimeMillis() - startTime;
            final Map<String, Object> map = Map.of(
                    AiKeys.TIME_TO_EMBEDDINGS, totalTime + "ms",
                    AiKeys.TOTAL_TO_EMBED, added,
                    AiKeys.INDEX_NAME, form.indexName);
            final ResponseBuilder builder = Response.ok(map, MediaType.APPLICATION_JSON);

            return builder.build();
        } catch (Exception e) {
            Logger.error(this.getClass(), e.getMessage(), e);
            return Response.status(500).entity(Map.of(AiKeys.ERROR, e.getMessage())).build();
        }
    }

    /**
     * Endpoint to delete embeddings.
     * <p>
     * Requires a back-end user with the CMS Administrator role, the same requirement as the other
     * administrative methods on this resource ({@code POST /}, {@code DELETE /db},
     * {@code GET /indexCount}). The check runs before the body is used, so it applies to both
     * forms of the request: a {@code deleteQuery}, and the selector fields that name a store or the
     * content whose rows are removed.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse object.
     * @param json the JSON object containing the data for the embeddings to be deleted.
     * @return a Response object containing the result of the embeddings' deletion.
     */
    @DELETE
    @JSONP
    @Path("/")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response delete(@Context final HttpServletRequest request,
                                 @Context final HttpServletResponse response,
                                 final JSONObject json) {

        final User user = new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init()
                .getUser();

        if (UtilMethods.isSet(() -> json.optString(AiKeys.DELETE_QUERY))){
            final int numberDeleted =
                    APILocator.getDotAIAPI().getEmbeddingsAPI().deleteByQuery(
                            json.optString(AiKeys.DELETE_QUERY),
                            Optional.ofNullable(json.optString(AiKeys.INDEX_NAME)),
                            user);
            return Response.ok(Map.of(AiKeys.DELETED, numberDeleted)).build();
        }

        final EmbeddingsDTO dto = new EmbeddingsDTO.Builder()
                .withIndexName(json.optString(AiKeys.INDEX_NAME))
                .withIdentifier(json.optString(AiKeys.IDENTIFIER))
                .withLanguage(json.optLong(AiKeys.LANGUAGE, 0))
                .withInode(json.optString(AiKeys.INODE))
                .withContentType(json.optString(AiKeys.CONTENT_TYPE))
                .withHost(json.optString(AiKeys.SITE))
                .build();
        int deleted = APILocator.getDotAIAPI().getEmbeddingsAPI().deleteEmbedding(dto);

        return Response.ok(Map.of(AiKeys.DELETED, deleted)).build();
    }

    /**
     * Endpoint to drop and recreate the embeddings table.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse object.
     * @param json the JSON object containing the data for the operation.
     * @return a Response object containing the result of the operation.
     */
    @DELETE
    @JSONP
    @Path("/db")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response dropAndRecreateTables(@Context final HttpServletRequest request,
                                                @Context final HttpServletResponse response,
                                                final JSONObject json) {

        new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        APILocator.getDotAIAPI().getEmbeddingsAPI().dropEmbeddingsTable();
        APILocator.getDotAIAPI().getEmbeddingsAPI().initEmbeddingsTable();
        return Response.ok(Map.of(AiKeys.CREATED, true)).build();
    }

    /**
     * Endpoint to count embeddings.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse response.
     * @param site the site parameter.
     * @param contentType the contentType parameter.
     * @param indexName the indexName parameter.
     * @param language the language parameter.
     * @param identifier the identifier parameter.
     * @param inode the inode parameter.
     * @param fieldVar the fieldVar parameter.
     * @return a Response object containing the count of embeddings.
     */
    @GET
    @JSONP
    @Path("/count")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response count(@Context final HttpServletRequest request,
                                @Context final HttpServletResponse response,
                                @QueryParam("site") final String site,
                                @QueryParam("contentType") final String contentType,
                                @QueryParam("indexName") final String indexName,
                                @QueryParam("language") final String language,
                                @QueryParam("identifier") final String identifier,
                                @QueryParam("inode") final String inode,
                                @QueryParam("fieldVar") final String fieldVar) {

        new WebResource.InitBuilder(request, response).requiredBackendUser(true).init().getUser();
        final CompletionsForm form = new CompletionsForm.Builder()
                .contentType(contentType)
                .site(site)
                .language(language)
                .fieldVar(fieldVar)
                .indexName(indexName)
                .prompt("NOT USED")
                .build();
        return count(request, response, form);
    }

    /**
     * Endpoint to count embeddings.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse response.
     * @param form the form data for counting embeddings.
     * @return a Response object containing the count of embeddings.
     */
    @POST
    @JSONP
    @Path("/count")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response count(@Context final HttpServletRequest request,
                                @Context final HttpServletResponse response,
                                final CompletionsForm form) {

        new WebResource.InitBuilder(request, response).requiredBackendUser(true).init().getUser();
        final EmbeddingsDTO dto = EmbeddingsDTO
                .from(Optional
                        .ofNullable(form)
                        .orElse(new CompletionsForm.Builder().prompt("NOT USED").build()))
                .build();
        return Response.ok(Map.of(AiKeys.EMBEDDINGS_COUNT, APILocator.getDotAIAPI().getEmbeddingsAPI().countEmbeddings(dto))).build();
    }

    /**
     * Endpoint to count embeddings by index.
     *
     * @param request the HttpServletRequest object.
     * @param response the HttpServletResponse response.
     * @return a Response object containing the count of embeddings by index.
     */
    @GET
    @JSONP
    @Path("/indexCount")
    @Produces(MediaType.APPLICATION_JSON)
    public final Response indexCount(@Context final HttpServletRequest request,
                                     @Context final HttpServletResponse response) {
        new WebResource.InitBuilder(request, response)
                .requiredBackendUser(true)
                .requiredRoles(Role.CMS_ADMINISTRATOR_ROLE)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        new WebResource.InitBuilder(request, response).requiredBackendUser(true).init().getUser();
        return Response.ok(Map.of(AiKeys.INDEX_COUNT, APILocator.getDotAIAPI().getEmbeddingsAPI().countEmbeddingsByIndex())).build();
    }

}
