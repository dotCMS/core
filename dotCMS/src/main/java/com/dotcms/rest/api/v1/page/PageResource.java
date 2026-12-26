package com.dotcms.rest.api.v1.page;

import static com.dotcms.util.DotPreconditions.checkNotNull;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.Consumes;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.keyvalue.MultiKey;
import org.glassfish.jersey.server.JSONP;

import com.dotcms.content.index.domain.ContentSearchResults;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityBooleanView;
import com.dotcms.rest.ResponseEntityMapView;
import com.dotcms.rest.ResponseEntityPaginatedDataView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.api.v1.page.ImmutablePageRenderParams.Builder;
import com.dotcms.rest.api.v1.personalization.PersonalizationPersonaPageViewPaginator;
import com.dotcms.rest.api.v1.workflow.WorkflowResource;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.mapper.ExceptionMapperUtil;
import com.dotcms.util.ContentSearchLimit;
import com.dotcms.util.ConversionUtils;
import com.dotcms.util.PaginationUtil;
import com.dotcms.util.TimeMachineUtil;
import com.dotcms.util.pagination.ContentTypesPaginator;
import com.dotcms.util.pagination.OrderDirection;
import com.dotcms.vanityurl.business.VanityUrlAPI;
import com.dotcms.vanityurl.model.CachedVanityUrl;
import com.dotcms.vanityurl.model.VanityUrlResult;
import com.dotcms.variant.VariantAPI;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.MultiTree;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.PermissionLevel;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.web.HostWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.cms.urlmap.URLMapInfo;
import com.dotmarketing.cms.urlmap.UrlMapContextBuilder;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.StalePageSaveException;
import com.dotmarketing.factories.PageTreeReadFilter;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.exception.ExceptionUtil;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.business.DotContentletStateException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.contentlet.transform.DotTransformerBuilder;
import com.dotmarketing.portlets.contentlet.util.ContentletUtil;
import com.dotmarketing.portlets.htmlpageasset.business.render.HTMLPageAssetNotFoundException;
import com.dotmarketing.portlets.htmlpageasset.business.render.HTMLPageAssetRenderedAPI;
import com.dotmarketing.portlets.htmlpageasset.business.render.PageContextBuilder;
import com.dotmarketing.portlets.htmlpageasset.business.render.PageLivePreviewVersionBean;
import com.dotmarketing.portlets.htmlpageasset.business.render.VanityURLView;
import com.dotmarketing.portlets.htmlpageasset.business.render.page.EmptyPageView;
import com.dotmarketing.portlets.htmlpageasset.business.render.page.PageView;
import com.dotmarketing.portlets.htmlpageasset.model.HTMLPageAsset;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.languagesmanager.model.Language;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.portlets.workflows.model.WorkflowAction;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.LuceneQueryUtils;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.StringUtils;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.model.User;

import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Provides different methods to access information about HTML Pages in dotCMS. For example,
 * users of this end-point can get the metadata of an HTML Page (i.e., information about the
 * different data structures that make up a page), the final render of a page, etc.
 *
 * @author Jose Castro
 * @version 4.2
 * @since Oct 6, 2017
 */


@Path("/v1/page")
@Tag(name = "Page",
        description = "Page rendering, layout management, and content operations",
        externalDocs = @ExternalDocumentation(description = "Additional Page API information",
                                                url = "https://www.dotcms.com/docs/latest/page-rest-api-layout-as-a-service-laas"))

public class PageResource {

    // publishDate is an alias for the timeMachine query parameter
    public static final String PUBLISH_DATE = "publishDate";
    //Time Machine, Request and session attributes
    public static final String TM_DATE = "tm_date";
    public static final String TM_LANG = "tm_lang";
    public static final String TM_HOST = "tm_host";
    public static final String DOT_CACHE = "dotcache";
    public static final String IS_PAGE_RESOURCE = "pageResource";

    /** Most pages the path search returns in one call. */
    static final int PAGE_SEARCH_LIMIT = 10;

    private final PageResourceHelper pageResourceHelper;
    private final WebResource webResource;
    private final HTMLPageAssetRenderedAPI htmlPageAssetRenderedAPI;
    private final ContentletAPI esapi;
    private final HostWebAPI hostWebAPI;
    /**
     * Creates an instance of this REST end-point.
     */
    @SuppressWarnings("unused")
    public PageResource() {
        this(
                PageResourceHelper.getInstance(),
                new WebResource(),
                APILocator.getHTMLPageAssetRenderedAPI(),
                APILocator.getContentletAPI(),
                WebAPILocator.getHostWebAPI()
        );
    }

    @VisibleForTesting
    PageResource(
            final PageResourceHelper pageResourceHelper,
            final WebResource webResource,
            final HTMLPageAssetRenderedAPI htmlPageAssetRenderedAPI,
            final ContentletAPI esapi,
            final HostWebAPI hostWebAPI) {

        this.pageResourceHelper = pageResourceHelper;
        this.webResource = webResource;
        this.htmlPageAssetRenderedAPI = htmlPageAssetRenderedAPI;
        this.esapi = esapi;
        this.hostWebAPI = hostWebAPI;
    }

    /**
     * Returns the source-file references for all assets involved in rendering the specified page.
     * No file content, rendered HTML, or container code is included — only identifiers and paths.
     *
     * <p>The URI is a path segment, mirroring {@code /render/{uri}}: plain URIs such as
     * {@code index} or {@code about/team} are accepted. To address a specific site, use the
     * {@code host_id} query parameter — the host-qualified {@code //hostname/path} form is not
     * supported because dotCMS's NormalizationFilter rejects URIs that contain {@code //}.
     *
     * <p>To retrieve individual asset content, use the following endpoints:
     * <ul>
     *   <li>Theme folder file listing: {@code GET /api/v1/folder/sitename/{site}/uri/{uri}}</li>
     *   <li>DB container code: {@code GET /api/v1/containers/working?containerId=<id>&includeContentType=true}</li>
     *   <li>FILE container VTL content: {@code GET /api/v2/assets}</li>
     * </ul>
     *
     * @param request     The {@link HttpServletRequest} object.
     * @param response    The {@link HttpServletResponse} object.
     * @param uri         Required. Page URI path segment (e.g. {@code index} or {@code about/team}).
     *                    Must be a plain path without an embedded host.
     * @param hostId      Optional. Explicit host identifier; defaults to the default site.
     * @param languageId  Optional. Language identifier; defaults to the default language.
     * @param personaId   Optional. Persona contentlet identifier for personalization lookup.
     * @param variantName Optional. Variant name; defaults to {@code DEFAULT}.
     * @param modeParam   Optional. {@link PageMode} string; defaults to {@code PREVIEW_MODE}.
     * @return A {@link ResponseEntityPageRenderSourcesView} with render-source references.
     * @throws DotDataException     An error occurred when accessing information in the database.
     * @throws DotSecurityException The user does not have READ permission on the page.
     */
    @Operation(
            operationId = "getPageRenderSources",
            summary = "Get render sources for a page",
            description = "Returns references only (path + identifier, no file content, no container code) "
                    + "mapping a rendered page to its source files. The page is identified by a URI "
                    + "path segment, exactly like `GET /api/v1/page/render/{uri}`.\n\n"
                    + "The URI must be a plain path (e.g. `index`, `about/team`). To address a "
                    + "specific site, use the `host_id` query parameter.\n\n"
                    + "Includes the page reference, theme VTL files, all containers referenced by the "
                    + "template (only content types actually placed under the applied persona/variant "
                    + "are included), and widget contentlets placed on the page.\n\n"
                    + "**Widget source field:**\n"
                    + "Each widget entry includes a `source` field:\n"
                    + "- `FILE` — the widget's Velocity lives in a file asset; `path` and `identifier` "
                    + "are populated. Retrieve the VTL content via `GET /api/v2/assets`.\n"
                    + "- `CODE` — the widget's Velocity is inline (in the content type's `widgetCode` "
                    + "field and/or the contentlet's own fields). No `path`/`identifier` are returned. "
                    + "Retrieve the content type definition via "
                    + "`GET /api/v1/contenttype/id/{contentTypeVar}` and the placed contentlet via "
                    + "`GET /api/v1/content/id/{contentletId}`.\n\n"
                    + "**Other source lookups:**\n"
                    + "- Theme folder files: `GET /api/v1/folder/sitename/{site}/uri/{uri}`\n"
                    + "- DB container code: "
                    + "`GET /api/v1/containers/working?containerId=<id>&includeContentType=true`\n"
                    + "- FILE container VTL content: `GET /api/v2/assets`",
            tags = {"Page"}
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Render sources retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityPageRenderSourcesView.class))),
            @ApiResponse(responseCode = "400", description = "Invalid request parameter (e.g. an unknown mode value)"),
            @ApiResponse(responseCode = "403", description = "User does not have READ permission on the page"),
            @ApiResponse(responseCode = "404", description = "Page not found, wrong language, or unknown host")
    })
    @NoCache
    @GET
    @Path("/_render-sources/{uri: .*}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getRenderSources(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Page URI path (e.g. 'index' or 'about/team'). "
                    + "Must be a plain path without an embedded host; use host_id to target a specific site.",
                    required = true)
            @PathParam("uri") final String uri,
            @Parameter(description = "Explicit host identifier; if omitted the default site is used")
            @QueryParam("host_id") final String hostId,
            @Parameter(description = "Language identifier; defaults to the default language")
            @QueryParam("language_id") final String languageId,
            @Parameter(description = "Persona contentlet identifier for personalization lookup")
            @QueryParam("persona_id") final String personaId,
            @Parameter(description = "Variant name; defaults to DEFAULT")
            @QueryParam(VariantAPI.VARIANT_KEY) final String variantName,
            @Parameter(description = "Page mode: EDIT_MODE, PREVIEW_MODE, LIVE; defaults to PREVIEW_MODE")
            @QueryParam(WebKeys.PAGE_MODE_PARAMETER) final String modeParam)
            throws DotDataException, DotSecurityException {

        // Normalize the @PathParam value: JAX-RS strips the leading slash when binding
        // {uri: .*}, so "index" arrives as "index" but the helper needs "/index".
        // Host resolution is via host_id query param or the default host — the //host/uri
        // form is not supported because dotCMS's NormalizationFilter rejects URIs that
        // contain "//" before they reach this resource.
        final String path = !UtilMethods.isSet(uri)
                ? "/"
                : (uri.startsWith("/") ? uri : "/" + uri);

        // Reject an unknown mode explicitly: PageMode.get() silently falls back to PREVIEW_MODE,
        // which would serve a page in a mode the caller never asked for with no indication.
        if (UtilMethods.isSet(modeParam)
                && Arrays.stream(PageMode.values()).noneMatch(m -> m.name().equalsIgnoreCase(modeParam))) {
            throw new BadRequestException("Invalid mode '" + modeParam
                    + "'. Valid values: EDIT_MODE, PREVIEW_MODE, LIVE");
        }

        Logger.debug(this, () -> String.format(
                "getRenderSources: uri=%s path=%s host_id=%s language_id=%s persona=%s variant=%s mode=%s",
                uri, path, hostId, languageId, personaId, variantName, modeParam));

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        final User user = initData.getUser();

        try {
            final PageRenderSourcesView view = pageResourceHelper.getRenderSources(
                    path, hostId, languageId, personaId, variantName, modeParam, user,
                    htmlPageAssetRenderedAPI);
            return Response.ok(new ResponseEntityPageRenderSourcesView(view)).build();
        } catch (final com.dotmarketing.exception.DoesNotExistException e) {
            // Covers HTMLPageAssetNotFoundException (subclass) and host-not-found cases
            throw new NotFoundException(e.getMessage());
        }
    }

    /**
     * Returns the metadata -- i.e.; the objects that make up an HTML Page -- in the form of a JSON
     * object based on the specified URI. If such a URI maps to a Vanity URL, the response will
     * change based on its response code:
     * <ul>
     *     <li>If a {@code 200 Forward} states is set, the JSON metadata will include the actual
     *     page that the Vanity URL is referencing.</li>
     *     <li>If a {@code 302 Temporary Redirect} or {@code 301 Permanent Redirect} is set, the
     *     JSON metadata will include an "empty" page JSON, and the Vanity URL properties exposed by
     *     the {@link CachedVanityUrl}.</li>
     * </ul>
     * Here's an example of how this method works:
     * <pre>
     * Format:
     * http://localhost:8080/api/v1/page/json/{page-url-or-vanity-url}
     * <br/>
     * Example:
     * http://localhost:8080/api/v1/page/json/about-us/locations/index
     * </pre>
     *
     * @param originalRequest The {@link HttpServletRequest} object.
     * @param response        The {@link HttpServletResponse} object.
     * @param uri             The path to the HTML Page whose information will be retrieved.
     * @param modeParam       {@link PageMode}
     * @param personaId       {@link com.dotmarketing.portlets.personas.model.Persona}'s identifier
     *                        to render the page
     * @param languageId      {@link com.dotmarketing.portlets.languagesmanager.model.Language}'s Id
     *                        to render the page
     * @param deviceInode     {@link }'s inode to render the page
     *
     * @return All the objects on an associated HTML Page.
     *
     * @throws DotDataException     An error occurred when accessing information in the database.
     * @throws DotSecurityException The currently logged-in user does not have the necessary
     *                              permissions to call this action.
     */
    @Operation(
            operationId = "getPageJsonByUri",
            summary = "Get page metadata as JSON by URI",
            description = "Returns the metadata (the objects that make up an HTML Page) in JSON format based on the "
                    + "specified URI. If the URI maps to a Vanity URL, a 200 Forward returns the actual page metadata, "
                    + "while a 301/302 redirect returns an empty page JSON with the Vanity URL properties. "
                    + "Supports Time Machine via the publishDate parameter (ISO 8601 format).\n\n"
                    + "The URI must be a plain page path (no embedded host). To read a page on a NON-default site, "
                    + "pass the `host_id` query parameter (backend users only); without it the current/default site "
                    + "is used. The `//host/uri` path form is NOT supported."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Page metadata retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityEmptyPageView.class))),
            @ApiResponse(responseCode = "400", description = "Bad request"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @NoCache
    @GET
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Path("/json/{uri: .*}")
    public Response loadJson(@Context final HttpServletRequest originalRequest,
            @Context final HttpServletResponse response,
            @Parameter(description = "Path to the HTML Page or Vanity URL (e.g., 'about-us/locations/index'). "
                    + "Must be a plain path with no embedded host; use host_id to target a specific site.", required = true)
            @PathParam("uri") final String uri,
            @Parameter(description = "Explicit site to read against, given as a host identifier (UUID). "
                    + "Backend users only; if omitted the current/default site is used.")
            @QueryParam("host_id") final String hostId,
            @Parameter(description = "Page mode for rendering (e.g., EDIT_MODE, PREVIEW_MODE, LIVE)")
            @QueryParam(WebKeys.PAGE_MODE_PARAMETER) final String modeParam,
            @Parameter(description = "Persona identifier to render the page with personalization")
            @QueryParam(WebKeys.CMS_PERSONA_PARAMETER) final String personaId,
            @Parameter(description = "Language ID for the page content")
            @QueryParam("language_id") final String languageId,
            @Parameter(description = "Device inode for responsive rendering dimensions")
            @QueryParam("device_inode") final String deviceInode,
            @Parameter(description = "Time Machine date in ISO 8601 format to view page as it was at a specific point in time")
            @QueryParam(PUBLISH_DATE) final String timeMachineDateAsISO8601
            ) throws DotDataException, DotSecurityException {
        Logger.debug(this, () -> String.format(
                "Rendering page as JSON: uri -> %s , mode -> %s , language -> %s , persona -> %s , device_inode -> %s, timeMachineDate -> %s",
                uri, modeParam, languageId, personaId, deviceInode, timeMachineDateAsISO8601));
        final HttpServletRequest request = this.pageResourceHelper.decorateRequest (originalRequest);
        // Force authentication
        final InitDataObject initData =
                new WebResource.InitBuilder(webResource)
                        .requestAndResponse(request, response)
                        .rejectWhenNoUser(true)
                        .init();
        final User user = initData.getUser();
        final Builder builder = ImmutablePageRenderParams.builder();
        builder
                .originalRequest(originalRequest)
                .request(request)
                .response(response)
                .user(user)
                .uri(uri)
                .asJson(true);

        final PageRenderParams renderParams = optionalRenderParams(modeParam,
                languageId, deviceInode, timeMachineDateAsISO8601, builder);
        return getPageRender(renderParams);
    }

    /**
     * Returns the metadata -- i.e.; the objects that make up an HTML Page, including the rendered
     * HTML code from the page and its containers -- in the form of a JSON object based on the
     * specified URI. If such a URI maps to a Vanity URL, the response will change based on its
     * response code:
     * <ul>
     *     <li>If a {@code 200 Forward} states is set, the JSON metadata will include the actual
     *     page that the Vanity URL is referencing.</li>
     *     <li>If a {@code 302 Temporary Redirect} or {@code 301 Permanent Redirect} is set, the
     *     JSON metadata will include an "empty" page JSON, and the Vanity URL properties exposed by
     *     the {@link CachedVanityUrl}.</li>
     * </ul>
     * Here's an example of how this method works:
     * <pre>
     * Format:
     * http://localhost:8080/api/v1/page/render/{page-url-or-vanity-url}?mode={mode}&com.dotmarketing.persona.id={personaId}&language_id={languageId}&device_inode={deviceInode}
     * <br/>
     * Example:
     * http://localhost:8080/api/v1/page/render/about-us/locations/index?language_id=1
     * </pre>
     *
     * @param originalRequest The {@link HttpServletRequest} object.
     * @param response        The {@link HttpServletResponse} object.
     * @param uri             The path to the HTML Page whose information will be retrieved, or a
     *                        Vanity URL.
     * @param modeParam       The current {@link PageMode} used to render the page.
     * @param personaId       The {@link com.dotmarketing.portlets.personas.model.Persona}'s
     *                        identifier used to render the page.
     * @param languageId      The
     *                        {@link com.dotmarketing.portlets.languagesmanager.model.Language}'s ID
     *                        to render the page.
     * @param deviceInode     The {@link java.lang.String}'s inode to render the page. This is used
     *                        to render the page with specific width and height dimensions.
     *
     * @return The HTML Page's metadata -- or the associated Vanity URL data -- in JSON format.
     *
     * @throws DotDataException     An error occurred when accessing information in the database.
     * @throws DotSecurityException The currently logged-in user does not have the necessary
     *                              permissions to call this action.
     */
    @Operation(
            operationId = "getPageRenderByUri",
            summary = "Get rendered page metadata by URI",
            description = "Returns the metadata of an HTML Page including its rendered HTML code and container content "
                    + "in JSON format based on the specified URI. If the URI maps to a Vanity URL, a 200 Forward returns "
                    + "the actual rendered page, while a 301/302 redirect returns an empty page JSON with Vanity URL properties. "
                    + "Supports Time Machine via the publishDate parameter (ISO 8601 format).\n\n"
                    + "The URI must be a plain page path (no embedded host). To render a page on a NON-default site, "
                    + "pass the `host_id` query parameter (backend users only); without it the current/default site "
                    + "is used. The `//host/uri` path form is NOT supported."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Rendered page retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityPageView.class))),
            @ApiResponse(responseCode = "400", description = "Bad request"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @NoCache
    @GET
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Path("/render/{uri: .*}")
    public Response render(@Context final HttpServletRequest originalRequest,
            @Context final HttpServletResponse response,
            @Parameter(description = "Path to the HTML Page or Vanity URL (e.g., 'about-us/locations/index'). "
                    + "Must be a plain path with no embedded host; use host_id to target a specific site.", required = true)
            @PathParam("uri") final String uri,
            @Parameter(description = "Explicit site to render against, given as a host identifier (UUID). "
                    + "Backend users only; if omitted the current/default site is used.")
            @QueryParam("host_id") final String hostId,
            @Parameter(description = "Page mode for rendering (e.g., EDIT_MODE, PREVIEW_MODE, LIVE)")
            @QueryParam(WebKeys.PAGE_MODE_PARAMETER) final String modeParam,
            @Parameter(description = "Persona identifier to render the page with personalization")
            @QueryParam(WebKeys.CMS_PERSONA_PARAMETER) final String personaId,
            @Parameter(description = "Language ID for the page content")
            @QueryParam(WebKeys.LANGUAGE_ID_PARAMETER) final String languageId,
            @Parameter(description = "Device inode for responsive rendering dimensions")
            @QueryParam("device_inode") final String deviceInode,
            @Parameter(description = "Time Machine date in ISO 8601 format to view page as it was at a specific point in time")
            @QueryParam(PUBLISH_DATE) final String timeMachineDateAsISO8601
    ) throws DotSecurityException, DotDataException {
        Logger.debug(this, () -> String.format(
                "Rendering page: uri -> %s , mode -> %s , language -> %s , persona -> %s , device_inode -> %s , timeMachineDate -> %s",
                uri, modeParam, languageId, personaId, deviceInode, timeMachineDateAsISO8601));
        final HttpServletRequest request = this.pageResourceHelper.decorateRequest(originalRequest);
        // Force authentication
        final InitDataObject initData =
                new WebResource.InitBuilder(webResource)
                        .requestAndResponse(request, response)
                        .rejectWhenNoUser(true)
                        .init();
        final User user = initData.getUser();


        final Builder builder = ImmutablePageRenderParams.builder();
        builder.originalRequest(originalRequest)
                .request(request)
                .response(response)
                .user(user)
                .uri(uri);
        final PageRenderParams renderParams = optionalRenderParams(modeParam,
                languageId, deviceInode, timeMachineDateAsISO8601, builder);
        return getPageRender(renderParams);
    }

    /**
     * Returns the metadata -- i.e.; the objects that make up an HTML Page -- in the form of a JSON
     * @param modeParam      The current {@link PageMode} used to render the page.
     * @param languageId    The {@link com.dotmarketing.portlets.languagesmanager.model.Language}'s
     * @param deviceInode  The {@link java.lang.String}'s inode to render the page.
     * @param timeMachineDateAsISO8601 {@link String} with the date to set the Time Machine to in ISO8601 format.
     * @param builder The builder to use to create the {@link PageRenderParams}.
     * @return The {@link PageRenderParams} object.
     */
    private PageRenderParams optionalRenderParams(final String modeParam,
            final String languageId, final String deviceInode,
            final String timeMachineDateAsISO8601,
            Builder builder) {
        if (null != languageId){
            builder.languageId(languageId);
        }
        if (null != modeParam){
            builder.modeParam(modeParam);
        }
        if (null != deviceInode){
            builder.deviceInode(deviceInode);
        }
        TimeMachineUtil.parseTimeMachineDate(timeMachineDateAsISO8601).ifPresentOrElse(
                builder::timeMachineDate,
                () -> Logger.debug(this, () -> String.format(
                        "Date %s is not older than the grace window. Skipping Time Machine setup.",
                        timeMachineDateAsISO8601))
        );
        return builder.build();
    }

    /**
     * Returns the building blocks of an HTML Page including either its rendered version, or just
     * its metadata in the form of a JSON object. Vanity URLs are taken into account, in which case
     * Temporary or Permanent Redirects will include an "empty" page object; whereas a Forward will
     * return the metadata of the page that the Vanity URL points to.
     * @param renderParams The parameters used to render the page.
     * @return The HTML Page's metadata -- or the associated Vanity URL data -- in JSON format.
     *
     * @throws DotDataException     An error occurred when accessing information in the database.
     * @throws DotSecurityException The currently logged-in user does not have the necessary
     *                              permissions to call this action.
     */
    private Response getPageRender(final PageRenderParams renderParams) throws DotDataException,
            DotSecurityException {

        final HttpServletRequest request = renderParams.request();
        final HttpServletResponse response = renderParams.response();

        //Let's set up the Time Machine if needed
        setUpTimeMachineIfPresent(renderParams);

            String resolvedUri = renderParams.uri();
            final Optional<CachedVanityUrl> cachedVanityUrlOpt =
                    this.pageResourceHelper.resolveVanityUrlIfPresent(
                            renderParams.originalRequest(), renderParams.uri(),
                            renderParams.languageId());
            if (cachedVanityUrlOpt.isPresent()) {
                response.setHeader(VanityUrlAPI.VANITY_URL_RESPONSE_HEADER,
                        cachedVanityUrlOpt.get().vanityUrlId);
                if (cachedVanityUrlOpt.get().isTemporaryRedirect() || cachedVanityUrlOpt.get()
                        .isPermanentRedirect()) {
                    Logger.debug(this, () -> String.format("Incoming Vanity URL is a %d Redirect",
                            cachedVanityUrlOpt.get().response));

                    final CachedVanityUrl cachedVanityUrl = cachedVanityUrlOpt.get();
                    final String finalForwardTo = cachedVanityUrlOpt.get().handle(renderParams.uri()).getRewrite();
                    final CachedVanityUrl finalCachedVanityUrl = new CachedVanityUrl( cachedVanityUrl.vanityUrlId,
                    cachedVanityUrl.url, cachedVanityUrl.languageId, cachedVanityUrl.siteId, finalForwardTo, cachedVanityUrl.response, cachedVanityUrl.order);


                    final EmptyPageView emptyPageView =
                            new EmptyPageView.Builder().vanityUrl(finalCachedVanityUrl).build();

                    return Response.ok(new ResponseEntityView<>(emptyPageView)).build();
                } else {
                    final VanityUrlResult vanityUrlResult = cachedVanityUrlOpt.get()
                            .handle(renderParams.uri());
                    resolvedUri = vanityUrlResult.getRewrite();
                    Logger.debug(this,
                            () -> String.format("Incoming Vanity URL resolved to URI: %s",
                                    vanityUrlResult.getRewrite()));
                }
            }
            final Optional<String> modeParam = renderParams.modeParam();
            final PageMode mode = modeParam.isPresent()
                    ? PageMode.get(modeParam.get())
                    : this.htmlPageAssetRenderedAPI.getDefaultEditPageMode(renderParams.user(),
                            request, resolvedUri);
            PageMode.setPageMode(renderParams.request(), mode);
            final Optional<String> deviceInode = renderParams.deviceInode();
            if (deviceInode.isPresent() && StringUtils.isSet(deviceInode.get())) {
                request.getSession()
                        .setAttribute(WebKeys.CURRENT_DEVICE,deviceInode.get());
            } else {
                final HttpSession session = request.getSession(false);
                if (null != session) {
                    session.removeAttribute(WebKeys.CURRENT_DEVICE);
                }
            }
            final PageView pageRendered;
            final PageContextBuilder pageContextBuilder = PageContextBuilder.builder()
                    .setUser(renderParams.user())
                    .setPageUri(resolvedUri)
                    .setPageMode(mode);
            cachedVanityUrlOpt.ifPresent(cachedVanityUrl
                    -> pageContextBuilder.setVanityUrl(
                    new VanityURLView.Builder().vanityUrl(cachedVanityUrl).build()));
            if (renderParams.asJson()) {
                pageRendered = this.htmlPageAssetRenderedAPI.getPageMetadata(
                        pageContextBuilder
                                .setParseJSON(true)
                                .build(),
                        request, response
                );
            } else {
                pageRendered = this.htmlPageAssetRenderedAPI.getPageRendered(
                        pageContextBuilder.build(), request, response
                );
            }
            final Host site = APILocator.getHostAPI()
                    .find(pageRendered.getPage().getHost(), renderParams.user(),
                            PageMode.get(request).respectAnonPerms);
            request.setAttribute(WebKeys.CURRENT_HOST, site);
            request.getSession().setAttribute(WebKeys.CURRENT_HOST, site);
            return Response.ok(new ResponseEntityView<>(pageRendered)).build();

    }

    /**
     * Sets up the Time Machine if the request includes a Time Machine date.
     * @param renderParams The parameters used to render the page.
     */
    private void setUpTimeMachineIfPresent(final PageRenderParams renderParams) {
        final Optional<Instant> timeMachineDate = renderParams.timeMachineDate();
        if(timeMachineDate.isPresent()){
            final String timeMachineEpochMillis = String.valueOf(timeMachineDate.get().toEpochMilli());
            final Optional<Host> host = currentHost(renderParams);
            if(host.isEmpty()){
                throw new IllegalArgumentException("Unable to set a host for the Time Machine");
            }
            final HttpServletRequest request = renderParams.request();
            final HttpSession session = request.getSession(false);
            if (null != session) {
               session.setAttribute(TM_DATE, timeMachineEpochMillis);
               session.setAttribute(TM_LANG, renderParams.languageId());
               session.setAttribute(DOT_CACHE, "refresh");
               session.setAttribute(TM_HOST, host.get());
               session.setAttribute(IS_PAGE_RESOURCE, true);
            }
               request.setAttribute(TM_DATE, timeMachineEpochMillis);
               request.setAttribute(TM_LANG, renderParams.languageId());
               request.setAttribute(DOT_CACHE, "refresh");
               request.setAttribute(TM_HOST, host.get());
               request.setAttribute(IS_PAGE_RESOURCE, true);
        } else {
            resetTimeMachine(renderParams.request());
        }
    }

    /**
     * Removes the Time Machine attributes from the session.
     * @param request The current instance of the {@link HttpServletRequest}.
     */
    private void resetTimeMachine(final HttpServletRequest request) {
        final HttpSession session = request.getSession(false);
        if (null != session) {
            session.removeAttribute(TM_DATE);
            session.removeAttribute(TM_LANG);
            session.removeAttribute(TM_HOST);
            session.removeAttribute(DOT_CACHE);
            // we do not remove the IS_PAGE_RESOURCE attribute
            //It'll get removed from the old from the time machine portal
        }
    }

    /**
     * Returns the metadata of an HTML Page based on the specified URI. If such a URI maps to a
     * @param renderParams The parameters used to render the page.
     * @return current host if any, otherwise the default host.
     */
    private Optional<Host> currentHost(final PageRenderParams renderParams) {
         Host currentHost = hostWebAPI.getCurrentHostNoThrow(renderParams.request());
        if (null == currentHost) {
            try {
                currentHost = hostWebAPI.findDefaultHost(renderParams.user(), false);
            } catch ( DotSecurityException | DotDataException e) {
                Logger.error(this, "Error getting default host", e);
            }
        }
        return Optional.ofNullable(currentHost);
    }

    /**
     * Saves a Template and links it with an HTML Page. If the page already has an Anonymous
     * Template linked to it, it will be updated in these new changes. Otherwise, a new Anonymous
     * Template is created and the previously linked Template will remain unchanged. When the form asks for
     * every page, the linked Template itself is changed and published instead.
     *
     * @param request          The current instance of the {@link HttpServletRequest}.
     * @param response         The current instance of the {@link HttpServletResponse}.
     * @param pageId           The ID of the page that the Template will be linked to.
     * @param variantNameParam The name of the Variant associated to the page.
     * @param form             The {@link PageForm} containing the information of the Template.
     *
     * @return The {@link Response} entity containing the updated {@link PageView} object for the
     * specified page.
     *
     * @throws DotSecurityException The currently logged-in user does not have the necessary
     *                              permissions to perform this action.
     */
    @NoCache
    @POST
    @Path("/{pageId}/layout")
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Consumes({MediaType.APPLICATION_JSON})
    @Operation(operationId = "postPageLayoutHTMLLink",
        summary = "Links template and page",
        description = "Takes a saved template and links it to an HTML page.\n\n" +
                    "Any pages with a template already linked will update with the new link.\n\n" +
                    "Otherwise a new template will be created without making any changes to previous templates.\n\n" +
                    "Send 'scope' TEMPLATE to change the page's template instead, for every page that uses it. " +
                    "The template is published in the same step.\n\n" +
                    "Returns the rendered page.\n\n",
        tags = {"Page"},
        responses = {
                @ApiResponse(responseCode = "200", description = "Page template linked to HTML and saved successfully",
                        content = @Content(mediaType = "application/json",
                                schema = @Schema(implementation = ResponseEntityPageView.class)
                                )
                        ),
                @ApiResponse(responseCode = "400", description = "Bad request or data exception, or the layout cannot be " +
                        "changed for every page"),
                @ApiResponse(responseCode = "403", description = "The user may not edit the page, or may not edit and " +
                        "publish its template when 'scope' is TEMPLATE"),
                @ApiResponse(responseCode = "404", description = "Page not found"),
                @ApiResponse(responseCode = "409", description = "The template changed since it was loaded")
                })
    public Response saveLayout(
                @Context final HttpServletRequest request,
                @Context final HttpServletResponse response,
                @PathParam("pageId") @Parameter(description = "ID for the page will link to") final String pageId,
                @QueryParam("variantName") final String variantNameParam,
                @RequestBody(description = "POST body consists of a JSON object containing " + 
                                        "one property called 'PageForm', which contains information " +
                                        "about the layout of a page's template ",
                                required = true,
                                content = @Content(
                                        schema = @Schema(implementation = PageForm.class)
                                        )
                                )
                final PageForm form) 
                throws DotSecurityException {                

        final String variantName = UtilMethods.isSet(variantNameParam) ? variantNameParam :
                VariantAPI.DEFAULT_VARIANT.name();

        Logger.debug(this, () -> String.format("Saving layout: pageId -> %s , layout -> %s , variantName -> %s", pageId,
                form != null ? form.getLayout() : null, variantName));
        checkNotNull(form, BadRequestException.class, "The 'PageForm' JSON data is required");

        final InitDataObject auth = webResource.init(request, response, true);
        final User user = auth.getUser();
        try {
            if (form.getScope() == LayoutScope.TEMPLATE && LayoutScopeHelper.isInVariant()) {
                // Before the page is loaded, because loading it to save creates its version in the variant
                throw new BadRequestException("The layout cannot be changed for every page from a variant");
            }
            HTMLPageAsset page = (HTMLPageAsset) this.pageResourceHelper.getPageToEdit(user, pageId, request);

            page = this.pageResourceHelper.saveTemplate(user, page, form);

            final PageView renderedPage = this.htmlPageAssetRenderedAPI.getPageRendered(
                    PageContextBuilder.builder()
                            .setUser(user)
                            .setPage(page)
                            .setPageMode(PageMode.PREVIEW_MODE)
                            .build(),
                    request,
                    response
            );

            return Response.ok(new ResponseEntityView<>(renderedPage)).build();
        } catch (final DoesNotExistException e) {
            if (e.getCause() != null) {
                // getPage wraps a failed lookup or variant checkout/checkin as not found; keep its stack
                Logger.error(this.getClass(), "Page with Identifier '" + pageId + "' could not be loaded when saving its layout", e);
            } else {
                Logger.warnAndDebug(this.getClass(), "Page with Identifier '" + pageId + "' was not found when saving its layout", e);
            }
            return ExceptionMapperUtil.createResponse("", "Unable to find page with Identifier: " + pageId, Response.Status.NOT_FOUND);
        } catch (final BadRequestException | DotDataException e) {
            final String errorMsg = String.format("%s on PageResource.saveLayout. Parameters: [ %s ], [ %s ], [ %s ]: ",
                    e.getClass().getCanonicalName(), request, pageId, form);
            Logger.error(this, errorMsg, e);
            return ExceptionMapperUtil.createResponse(e, Response.Status.BAD_REQUEST);
        }
    }

    /**
     * Tells what a layout change on a page can apply to: only this page, or every page that uses its template.
     *
     * @param request     The {@link HttpServletRequest} object.
     * @param response    The {@link HttpServletResponse} object.
     * @param pageId      The ID of the page being edited.
     * @param variantName The name of the Variant being edited.
     * @return The {@link ResponseEntityLayoutScopeView} with the template, the number of pages and the scopes.
     * @throws DotDataException     The page or its template could not be read.
     * @throws DotSecurityException The user cannot edit the page.
     */
    @NoCache
    @GET
    @Path("/{pageId}/layout/scope")
    @Produces({MediaType.APPLICATION_JSON})
    @Operation(operationId = "getPageLayoutScope",
            summary = "Tells what a layout change can apply to",
            description = "Returns the template behind a page, how many pages use it, and whether a layout change can "
                    + "apply to this page only or to every page. The number includes pages the user cannot see.",
            tags = {"Page"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "Scopes returned",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityLayoutScopeView.class))),
                    @ApiResponse(responseCode = "401", description = "The user is not signed in to the back end"),
                    @ApiResponse(responseCode = "403", description = "The user cannot edit the page"),
                    @ApiResponse(responseCode = "404", description = "Page not found")
            })
    public ResponseEntityLayoutScopeView getLayoutScope(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @PathParam("pageId") @Parameter(description = "Identifier of the page", required = true) final String pageId,
            @QueryParam("variantName") @Parameter(description = "Variant being edited. Defaults to DEFAULT.")
            final String variantName) throws DotDataException, DotSecurityException {

        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();
        final HTMLPageAsset page = this.pageResourceHelper.findPageToRead(user, pageId, request);

        return new ResponseEntityLayoutScopeView(this.pageResourceHelper.getLayoutScope(page, user));
    }

    /**
     * Counts the content that leaves the pages if some Containers are removed from the layout. It changes
     * nothing. It is a POST because the list of Containers can be long.
     *
     * @param request     The {@link HttpServletRequest} object.
     * @param response    The {@link HttpServletResponse} object.
     * @param pageId      The ID of the page being edited.
     * @param variantName The name of the Variant being edited.
     * @param form        The Containers, and what the change applies to.
     * @return The {@link ResponseEntityLayoutImpactView} with the numbers.
     * @throws DotDataException     The content could not be counted.
     * @throws DotSecurityException The user cannot edit the page.
     */
    @NoCache
    @POST
    @Path("/{pageId}/layout/impact")
    @Produces({MediaType.APPLICATION_JSON})
    @Consumes({MediaType.APPLICATION_JSON})
    @Operation(operationId = "postPageLayoutImpact",
            summary = "Counts the content a layout change removes",
            description = "Returns how many content items leave how many pages if the given Containers are removed from "
                    + "the layout. Nothing is changed. The numbers include pages the user cannot see.",
            tags = {"Page"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "Content counted",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityLayoutImpactView.class))),
                    @ApiResponse(responseCode = "400", description = "The request has no body"),
                    @ApiResponse(responseCode = "401", description = "The user is not signed in to the back end"),
                    @ApiResponse(responseCode = "403", description = "The user cannot edit the page"),
                    @ApiResponse(responseCode = "404", description = "Page not found")
            })
    public ResponseEntityLayoutImpactView getLayoutImpact(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @PathParam("pageId") @Parameter(description = "Identifier of the page", required = true) final String pageId,
            @QueryParam("variantName") @Parameter(description = "Variant being edited. Defaults to DEFAULT.")
            final String variantName,
            @RequestBody(description = "The Containers about to be removed, and what the change applies to",
                    required = true,
                    content = @Content(schema = @Schema(implementation = LayoutImpactForm.class)))
            final LayoutImpactForm form) throws DotDataException, DotSecurityException {

        checkNotNull(form, BadRequestException.class, "The Containers about to be removed are required");
        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();
        final HTMLPageAsset page = this.pageResourceHelper.findPageToRead(user, pageId, request);

        return new ResponseEntityLayoutImpactView(this.pageResourceHelper.getLayoutImpact(page, form, user));
    }

    /**
     * Save a template.
     *
     * @see Template#isAnonymous()
     *
     * @param request The {@link HttpServletRequest} object.
     * @param form The {@link PageForm}
     * @return
     */
    @NoCache
    @POST
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Consumes({MediaType.APPLICATION_JSON})
    @Path("/layout")
    @Operation(operationId = "postPageLayout",
                summary = "Saves a page template",
                description = "Handles saving of a page template using provided data. " +
                                "Method processes the request and returns HTTP response indicating a complete save operation.",
                tags = {"Page"},
                responses = {
                        @ApiResponse(responseCode = "200", description = "Page template saved successfully",
                                content = @Content(mediaType = "application/json", 
                                        schema = @Schema(implementation = ResponseEntityTemplateView.class)
                                        )
                                ),
                        @ApiResponse(responseCode = "400", description = "Bad request or data exception"),
                        @ApiResponse(responseCode = "404", description = "Page not found")
                })
    public Response saveLayout(
                @Context final HttpServletRequest request,
                @Context final HttpServletResponse response,
                @RequestBody(description = "POST body consists of a JSON object containing " +
                                        "one property called 'PageForm', which contains a " +
                                        "template layout for the page",
                                required = true,
                                content = @Content(
                                        schema = @Schema(implementation = PageForm.class)
                                        )
                                )
                final PageForm form) 
                throws DotDataException {

        final InitDataObject auth = webResource.init(request, response, true);
        final User user = auth.getUser();

        Response res = null;

        try {

            final Template templateSaved = this.pageResourceHelper.saveTemplate(user, form);
            res = Response.ok(new ResponseEntityView<>(templateSaved)).build();

        } catch (DotSecurityException e) {
            final String errorMsg = String.format("DotSecurityException on PageResource.saveLayout, parameters:  %s, %s: ",
                    request, form);
            Logger.warnAndDebug(this.getClass(), errorMsg, e);
            throw new ForbiddenException(e);
        } catch (BadRequestException e) {
            Logger.debug(this, e, () -> String.format("%s on PageResource.saveLayout, parameters:  %s, %s: ",
                    e.getClass().getCanonicalName(), request, form));
            res = ExceptionMapperUtil.createResponse(e, Response.Status.BAD_REQUEST);
        }

        return res;
    }

    /**
     * Updates all the contents in an HTML Page. This method is used to update changes when both adding or removing
     * Contentlets from Containers. Also, It takes a JSON object -- serialized as a {@link PageContainerForm} object -- in
     * the following format:
     * <pre>
     *     {@code
     *     [
     *          {
     *              "identifier": "{CONTAINER-1-ID}",
     *              "uuid": "dotParser_{UNIQUE-ID}",
     *              "modified": "{ADDED-OR-REMOVED-CONTENTLET-ID}", // Optional
     *              "contentletsId": [
     *                  "CONTENTLET-IDENTIFIER-1",
     *                  "CONTENTLET-IDENTIFIER-2",
     *                  "CONTENTLET-IDENTIFIER-3",
     *                  "..."
     *              ]
     *          },
     *          {
     *              "identifier": "{CONTAINER-2-ID}",
     *              "uuid": "dotParser_{UNIQUE-ID}",
     *              "modified": "{ADDED-OR-REMOVED-CONTENTLET-ID}", // Optional
     *              "contentletsId": [
     *                  "CONTENTLET-IDENTIFIER-4",
     *                  "CONTENTLET-IDENTIFIER-5",
     *                  "CONTENTLET-IDENTIFIER-6",
     *                  "..."
     *              ]
     *          }
     *      ]
     *     }
     * </pre>
     *
     * @param request The current instance of the {@link HttpServletRequest}.
     * @param pageId The ID of the HTML Page whose contents are being updated.
     * @param pageContainerForm The {@link PageContainerForm} containing the basic information of every Container and
     *                          their respective Contentlets.
     * @return The {@link Response} entity.
     */
    @Operation(
            operationId = "addContentToPage",
            summary = "Replace the content mapping of a page",
            description = "Replaces all container-to-contentlet assignments for the page (DEFAULT variant, "
                    + "or a named variant when 'variantName' is provided). This is a full replacement, not a patch: "
                    + "omitting a container slot removes its content. The body is a bare JSON array of container "
                    + "entries; each entry maps one container instance to its ordered list of contentlets. "
                    + "Duplicate entries are merged automatically. To build the payload, fetch "
                    + "GET /api/v1/page/json/{uri} first (faster than /render — no Velocity execution): use "
                    + "'page.containers' for the path-based identifier and "
                    + "'page.layout.body.rows[].columns[].containers[]' for the uuid of each slot."
    )
    @POST
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("{pageId}/content")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "Contentlets saved successfully",
                    content = @Content(
                            mediaType = "application/json",
                            examples =  @ExampleObject(value = "{\n"
                                    + "    \"entity\": [\n"
                                    + "        {\n"
                                    + "            \"containerId\": \"some-container-id\",\n"
                                    + "            \"contentletId\": \"some-contentlet-id\",\n"
                                    + "            \"uuid\": \"some-uuid\"\n"
                                    + "        },\n"
                                    + "        {\n"
                                    + "            \"containerId\": \"other-container-id\",\n"
                                    + "            \"contentletId\": \"other-contentlet-id\",\n"
                                    + "            \"uuid\": \"other-uuid\"\n"
                                    + "        }\n"
                                    + "    ],\n"
                                    + "    \"errors\": [],\n"
                                    + "    \"i18nMessagesMap\": {},\n"
                                    + "    \"messages\": [],\n"
                                    + "    \"pagination\": null,\n"
                                    + "    \"permissions\": []\n"
                                    + "}"
                            )
                    )
            ),
            @ApiResponse(responseCode = "400", description = "Bad request or data exception"),
            @ApiResponse(responseCode = "409", description = "Conflict — net content loss exceeds the configured threshold; refresh and retry"),
    })
    public final Response addContent(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Identifier of the HTML Page to update", required = true)
            @PathParam("pageId") final String pageId,
            @Parameter(description = "Variant name for A/B testing (defaults to DEFAULT)")
            @QueryParam("variantName") final String variantNameParam,
            @RequestBody(description = "Array of container entries. Full replacement: "
                    + "omitting a slot removes its content from the page.",
                    required = true,
                    content = @Content(
                            mediaType = "application/json",
                            array = @ArraySchema(schema = @Schema(implementation = PageContainerEntryView.class)),
                            examples = @ExampleObject(value = "[\n"
                                    + "  {\n"
                                    + "    \"identifier\": \"//demo.dotcms.com/application/containers/default/\",\n"
                                    + "    \"uuid\": \"10\",\n"
                                    + "    \"contentletsId\": [\"7b33f0b474ba3b82c3a908b81dce5e2c\"]\n"
                                    + "  }\n"
                                    + "]")))
            final PageContainerForm pageContainerForm)
            throws DotSecurityException, DotDataException {

        final String variantName = UtilMethods.isSet(variantNameParam) ? variantNameParam :
                VariantAPI.DEFAULT_VARIANT.name();

        Logger.debug(this, ()->String.format("Saving page's content: %s",
                pageContainerForm != null ? pageContainerForm.getRequestJson() : null));

        final InitDataObject initData = webResource.init(request, response,true);

        if (pageContainerForm == null) {
            throw new BadRequestException("Layout is required");
        }

        try {
            final User user = initData.getUser();

            final IHTMLPage page = pageResourceHelper.getPage(user, pageId, request);

            APILocator.getPermissionAPI().checkPermission(page, PermissionLevel.EDIT, user);

            final Language language = WebAPILocator.getLanguageWebAPI().getLanguage(request);
            this.validateContainerEntries(pageContainerForm.getContainerEntries());

            // Save content and Get the saved contentlets
            final List<ContentView> savedContent;
            try {
                savedContent = pageResourceHelper.saveContent(
                        pageId, this.reduce(pageContainerForm.getContainerEntries()), language, variantName, user);
            } catch (StalePageSaveException e) {
                Logger.warn(this, String.format("Page content save rejected for pageId '%s' by user '%s': %s",
                        pageId, user.getUserId(), e.getMessage()));
                return ExceptionMapperUtil.createResponse(
                        "Save rejected: net content loss exceeds the configured threshold. Please refresh and try again.",
                        Response.Status.CONFLICT);
            }

            return Response.ok(new ResponseEntityContentView(savedContent)).build();
        } catch(HTMLPageAssetNotFoundException e) {
            final String errorMsg = String.format("HTMLPageAssetNotFoundException on PageResource.addContent, pageId: %s: ",
                    pageId);
            Logger.error(this, errorMsg, e);
            return ExceptionMapperUtil.createResponse(e, Response.Status.NOT_FOUND);
        }
    }

    protected void validateContainerEntries(final List<ContainerEntry> containerEntries) {
        final Map<String, Set<String>> containerContentTypesMap = new HashMap<>();
        for (final ContainerEntry containerEntry : containerEntries) {

            final String containerId = containerEntry.getContainerId();

            if (!UtilMethods.isSet(containerId)) {
                throw new BadRequestException("A container identifier is required");
            }

            final Set<String> contentTypeSet    = containerContentTypesMap.computeIfAbsent(containerId,  key -> this.getContainerContentTypes(containerId));
            final List<String> contentletIdList = containerEntry.getContentIds();
            for (final String contentletId : contentletIdList) {

                if (!UtilMethods.isSet(contentletId)) {
                    throw new BadRequestException("A contentlet identifier is required for the container");
                }

                final Contentlet contentlet;
                try {
                    // This lookup excludes deleted (archived) versions. It wraps everything it
                    // catches in a DotContentletStateException, so we must inspect the cause:
                    // a NotFoundInDbException means the content is archived or does not exist --
                    // both are skipped silently (treated identically to avoid leaking whether an
                    // identifier exists, and so a page still referencing archived content stays
                    // saveable). Any other cause is a genuine failure and must be surfaced rather
                    // than silently dropping the contentlet. See issue #35993.
                    contentlet = APILocator.getContentletAPI().findContentletByIdentifierAnyLanguageAnyVariant(contentletId);
                } catch (final DotContentletStateException e) {
                    if (ExceptionUtil.causedBy(e, NotFoundInDbException.class)) {
                        // Expected/benign case (archived or non-existent). Checks the full cause
                        // chain (not just the direct cause) so an added intermediate wrapper does
                        // not silently turn this into a client error. Logged without the exception
                        // so we don't emit a stack trace -- or the wrapped lookup message -- on
                        // every page save that references archived content.
                        Logger.warn(this, "Skipping contentlet '" + contentletId
                                + "' on page content save: archived or not found");
                        continue;
                    }
                    // Genuine lookup/DB failure wrapped as DotContentletStateException: log full
                    // detail server-side and return a generic message so internal identifiers /
                    // SQL fragments are not leaked in the response.
                    Logger.error(this, "Error validating contentlet '" + contentletId
                            + "' on page content save", e);
                    throw new BadRequestException("Error validating one or more contentlets for the page");
                } catch (final DotDataException e) {
                    // findContentletByIdentifierAnyLanguageAnyVariant declares this checked
                    // exception (in practice it wraps failures in DotContentletStateException,
                    // handled above). Handle it the same way so this method throws only unchecked
                    // exceptions and never forwards a raw message to the client.
                    Logger.error(this, "Error validating contentlet '" + contentletId
                            + "' on page content save", e);
                    throw new BadRequestException("Error validating one or more contentlets for the page");
                }

                if (null == contentlet) {
                    Logger.warn(this, "Skipping contentlet '" + contentletId
                            + "' on page content save: working version not found");
                    continue;
                }

                if (contentlet.getBaseType().get().equals(BaseContentType.CONTENT)
                        && !contentTypeSet.contains(contentlet.getContentType().variable())) {
                    // The content-type variable is public schema metadata (already exposed via the
                    // Content Types API), so it is safe to include and helps the caller identify the
                    // offending content.
                    throw new BadRequestException("Content type '" + contentlet.getContentType().variable()
                            + "' is not allowed in this container");
                }
            }
        }
    }

    private Set<String> getContainerContentTypes (final String containerId) {

        try {
            final Container container = APILocator.getContainerAPI().findContainer(containerId,APILocator.systemUser(),false,false)
                    .orElseThrow(() -> new DoesNotExistException("Container with ID :" + containerId + " not found"));
            final List<ContentType> contentTypes = APILocator.getContainerAPI().getContentTypesInContainer(container);
            return null != contentTypes? contentTypes.stream().map(ContentType::variable).collect(Collectors.toSet()) : Collections.emptySet();
        } catch (final DotSecurityException e) {
            // The system user lacking read permission on the container is a server-side
            // misconfiguration, not a client bad request -- surface it as 403 (generic message;
            // full detail logged server-side) rather than 400.
            Logger.error(this, "No permission to read container '" + containerId + "'", e);
            throw new ForbiddenException(e, "Not allowed to read the container");
        } catch (final DotDataException e) {
            // Log full detail server-side; return a generic message so internal identifiers /
            // SQL fragments are not leaked in the response.
            //
            // DoesNotExistException is intentionally NOT caught here: a missing container must
            // surface as a 404 carrying its message. The id in that message is the caller's own
            // input (not sensitive), and the 404 + message is an established API contract verified
            // by the Define_Contentlets_StyleProperties postman test.
            Logger.error(this, "Error retrieving content types for container '" + containerId + "'", e);
            throw new BadRequestException("Error retrieving content types for the container");
        }
    }

    /**
     * If a container is being sent dupe, the entries will be reduced to one and the non-repeated contentlets will be combined.
     * @param containerEntries List
     * @return List
     */
    private List<ContainerEntry> reduce(final List<ContainerEntry> containerEntries) {
        final Map<MultiKey, Set<String>> containerEntryMap = new HashMap<>();

        for (final ContainerEntry containerEntry : containerEntries) {
            final Set<String> contentletIdList = containerEntryMap.computeIfAbsent(
                    new MultiKey(containerEntry.getPersonaTag(),
                            containerEntry.getContainerId(), containerEntry.getContainerUUID()),
                    k -> new LinkedHashSet<>());

            contentletIdList.addAll(containerEntry.getContentIds());
        }

        return containerEntryMap.entrySet().stream()
                .map(entry -> new ContainerEntry(
                        (String) entry.getKey().getKeys()[0],
                        (String) entry.getKey().getKeys()[1],
                        (String) entry.getKey().getKeys()[2],
                        new ArrayList<>(entry.getValue())))
                .collect(Collectors.toList());
    }
    /**
     *
     * @param request
     * @param response
     * @param uri
     * @param modeStr
     * @return
     */
    @Operation(
            operationId = "renderPageHtmlOnly",
            summary = "Render page as raw HTML",
            description = "Returns the rendered HTML content of a page without the JSON metadata wrapper. "
                    + "Useful for retrieving the raw HTML output of a page for embedding or server-side rendering.\n\n"
                    + "The page is identified by a plain URI path (e.g. `index`, `about/team`). To render a page "
                    + "on a NON-default site, pass the `host_id` query parameter (backend users only); without it the "
                    + "current/default site is used. The `//host/uri` path form is NOT supported — the URI must not "
                    + "embed a host."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Page HTML rendered successfully",
                    content = @Content(mediaType = "application/html",
                            schema = @Schema(implementation = String.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @NoCache
    @GET
    @Produces({"application/html", "application/javascript"})
    @Path("/renderHTML/{uri: .*}")
    public Response renderHTMLOnly(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Plain page URI path (e.g. 'index' or 'about/team'). "
                    + "Must not embed a host; use host_id to target a specific site.", required = true)
            @PathParam("uri") final String uri,
            @Parameter(description = "Explicit site to render against, given as a host identifier (UUID). "
                    + "Backend users only; if omitted the current/default site is used.")
            @QueryParam("host_id") final String hostId,
            @Parameter(description = "Page mode for rendering (default: LIVE_ADMIN)")
            @QueryParam("mode") @DefaultValue("LIVE_ADMIN") final String modeStr)
            throws DotDataException, DotSecurityException {

        Logger.debug(this, String.format("Rendering page: uri -> %s mode-> %s", uri, modeStr));

        // Force authentication
        final InitDataObject auth = webResource.init(request,  response,true);
        final User user = auth.getUser();
        Response res = null;

        final PageMode mode = PageMode.get(modeStr);
        PageMode.setPageMode(request, mode);
        try {

            final String html = this.htmlPageAssetRenderedAPI.getPageHtml(
                    PageContextBuilder.builder()
                            .setUser(user)
                            .setPageUri(uri)
                            .setPageMode(mode)
                            .build(),
                    request,
                    response
            );
            final Response.ResponseBuilder responseBuilder = Response.ok(html);

            res = responseBuilder.build();
        } catch (HTMLPageAssetNotFoundException e) {
            final String messageFormat =
                    "HTMLPageAssetNotFoundException on PageResource.renderHTMLOnly, parameters: request -> %s, uri -> %s mode -> %s: ";
            final String errorMsg = String.format(messageFormat, request, uri, mode);
            Logger.error(this, errorMsg, e);
            res = ExceptionMapperUtil.createResponse(e, Response.Status.NOT_FOUND);
        }

        return res;
    }

    /**
     * Returns the pages whose path contains the given text. At most {@value #PAGE_SEARCH_LIMIT}
     * pages are returned.
     *
     * @param request the current request
     * @param response the current response
     * @param path text the page path must contain; when it starts with {@code //}, the segment
     *             after it is the site name and the rest is the path text. Required.
     * @param liveQueryParam if true, only live versions are returned; if false, both live and
     *                       working versions; when absent, the current page mode decides
     * @param onlyLiveSites if true, only pages from live sites are returned
     * @return the matching pages, as printable contentlet maps
     * @throws DotDataException if the search fails
     * @throws DotSecurityException if the user is not allowed to run the search
     * @throws BadRequestException if {@code path} is missing or blank, or names no site after
     *                             {@code //}
     */
    @Operation(
            operationId = "searchPages",
            summary = "Search pages by path",
            description = "Returns all pages whose path matches the given filter. If the path starts with '//', "
                    + "the segment after the double-slash is treated as the site name for filtering. "
                    + "Results can be filtered to live versions only and/or pages from live sites only."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Pages matching the search criteria",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityContentletMapsView.class))),
            @ApiResponse(responseCode = "400", description = "The path is missing or blank, or names no site after '//'"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions")
    })
    @NoCache
    @GET
    @Produces({"application/html", "application/javascript"})
    @Path("search")
    public Response searchPage(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Path to filter pages by; prefix with '//' to include site name (e.g., '//demo.dotcms.com/about')", required = true)
            @QueryParam("path") final String path,
            @Parameter(description = "If true, return only live versions; if false, return both live and working versions")
            @QueryParam("live") final Boolean liveQueryParam,
            @Parameter(description = "If true, filter results to only include pages from live sites")
            @QueryParam("onlyLiveSites") final boolean onlyLiveSites)
            throws DotDataException, DotSecurityException {

        final InitDataObject initData = webResource.init(null,  request, response,
                true, null);
        final User user = initData.getUser();

        final boolean live = (liveQueryParam == null) ? PageMode.get(request).showLive : liveQueryParam;

        if (!UtilMethods.isSet(path)) {
            throw new BadRequestException("The 'path' query parameter is required");
        }

        final String esQuery = getPageByPathESQuery(path);

        final ContentSearchResults<Contentlet> esresult = esapi.search(esQuery, live, user, live);
        final Set<Map<String, Object>> contentletMaps = applyFilters(onlyLiveSites, esresult)
                .stream()
                .map(contentlet -> {
                    try {
                        return ContentletUtil.getContentPrintableMap(user, contentlet);
                    } catch (DotDataException | IOException e) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        return Response.ok(new ResponseEntityView(contentletMaps)).build();
    }

    /**
     * Returns the page render version for live and preview working version
     * In addition returns a boolean flag "diff" if the live and preview are different or not (this is just a simple equals)
     * @param request
     * @param response
     * @param pageId
     * @param languageId
     * @return Response
     * @throws DotDataException
     * @throws DotSecurityException
     */
    @Operation(
            operationId = "getPageRenderVersions",
            summary = "Get live and preview render versions of a page",
            description = "Returns the page render for both the live and preview (working) versions. "
                    + "Includes a boolean 'diff' flag indicating whether the live and preview versions differ."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Page render versions retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityPageLivePreviewVersionView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @GET
    @Path("/{pageId}/render/versions")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response getHtmlVersionsPage (@Context final HttpServletRequest  request,
                                   @Context final HttpServletResponse response,
                                   @Parameter(description = "Identifier of the HTML Page", required = true)
                                   @PathParam("pageId")  final String  pageId,
                                   @Parameter(description = "Language ID (defaults to the system default language)")
                                   @QueryParam("langId") final String languageId) throws DotSecurityException, DotDataException, ExecutionException, InterruptedException {

        final User user = this.webResource.init(request, response, true).getUser();
        final long finalLanguageId = ConversionUtils.toLong(languageId, ()->APILocator.getLanguageAPI().getDefaultLanguage().getId());

        final PageLivePreviewVersionBean pageLivePreviewVersionBean =
                this.htmlPageAssetRenderedAPI.getPageRenderedLivePreviewVersion(pageId, user, finalLanguageId, request, response);

        return Response.ok(new ResponseEntityView(pageLivePreviewVersionBean)).build();
    }

    /**
     * Returns the tree associated to the page. The caller must be a back-end user with READ
     * permission on the page. Only rows whose contentlet the caller can read are returned; see
     * {@link PageTreeReadFilter}.
     *
     * @param request  the current request
     * @param response the current response
     * @param pageId   identifier of the page
     * @return the page's multi-tree rows
     * @throws DotDataException      if the page or its tree cannot be loaded
     * @throws DoesNotExistException if no page has the given identifier, or the user cannot read it
     */
    @Operation(
            operationId = "getPageContentTree",
            summary = "Get the multi-tree content structure of a page",
            description = "Returns the multi-tree data associated with a page, which represents the mapping "
                    + "between containers, contentlets, and their positions on the page. Each entry includes "
                    + "the page ID, container ID, contentlet ID, relation type, tree order, personalization, and variant ID. "
                    + "Only entries whose contentlet the user can read are returned; entries whose contentlet "
                    + "cannot be loaded are returned to CMS administrators only."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Content tree retrieved successfully, limited to the entries the user can read",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityMulitreeView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required, or the user is not a back-end user"),
            @ApiResponse(responseCode = "404", description = "Page not found, or the user cannot read it")
    })
    @GET
    @Path("/{pageId}/content/tree")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityView<List<MulitreeView>> getContentTree (@Context final HttpServletRequest  request,
                                                   @Context final HttpServletResponse response,
                                                   @Parameter(description = "Identifier of the HTML Page", required = true)
                                                   @PathParam("pageId") final String  pageId) throws SystemException, PortalException, DotDataException, DotSecurityException {

        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();
        checkPageReadPermission(pageId, user);

        Logger.debug(this, ()-> "Getting multitree per page: " + pageId);

        final List<MultiTree> multiTrees = new PageTreeReadFilter(user).filter(
                APILocator.getMultiTreeAPI().getMultiTrees(pageId));

        final List<MulitreeView> mulitreeViews = null != multiTrees? multiTrees.stream().map(multiTree ->
                new MulitreeView(multiTree.getHtmlPage(), multiTree.getContainer(),
                        multiTree.getContentlet(), multiTree.getRelationType(), multiTree.getTreeOrder(),
                        multiTree.getPersonalization(), multiTree.getVariantId())).collect(Collectors.toList()):
                Collections.emptyList();

        return new ResponseEntityView<>(mulitreeViews);
    } // getContentTree

    /**
     * Returns the list of personas with a flag that determine if the persona has been customized on a page or not.
     * { persona:Persona, personalized:boolean, pageId:String  }
     * The caller must be a back-end user with READ permission on the page. The page size is capped
     * by {@link ContentSearchLimit} before the page offset and the pagination headers are worked out.
     *
     * @param request  the current request
     * @param response the current response
     * @param perPage  the page size asked for
     * @param pageId   identifier of the page
     * @return paginated personas with their personalization flag for the page
     * @throws DotDataException      if the page or the personas cannot be loaded
     * @throws DoesNotExistException if no page has the given identifier, or the user cannot read it
     */
    @Operation(
            operationId = "getPersonalizedPersonasOnPage",
            summary = "Get personalized personas for a page",
            description = "Returns a paginated list of personas with a flag indicating whether each persona has been "
                    + "customized (personalized) on the specified page. Useful for identifying which personas have "
                    + "page-specific content variations. Only content the user can read counts towards the flag."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Personas with personalization flags retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityListPersonalizationPersonaPageView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required, or the user is not a back-end user"),
            @ApiResponse(responseCode = "404", description = "Page not found, or the user cannot read it")
    })
    @GET
    @Path("/{pageId}/personas")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response getPersonalizedPersonasOnPage (@Context final HttpServletRequest  request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Filter text to narrow persona results")
            @QueryParam(PaginationUtil.FILTER)   final String filter,
            @Parameter(description = "Page number for pagination (zero-based)")
            @QueryParam(PaginationUtil.PAGE)     final int page,
            @Parameter(description = "Number of results per page. Values above the configured maximum "
                    + "(10000 by default) are lowered to it")
            @QueryParam(PaginationUtil.PER_PAGE) final int perPage,
            @Parameter(description = "Field to order results by (default: title)")
            @DefaultValue("title") @QueryParam(PaginationUtil.ORDER_BY) final String orderbyParam,
            @Parameter(description = "Sort direction: ASC or DESC (default: ASC)")
            @DefaultValue("ASC") @QueryParam(PaginationUtil.DIRECTION)  final String direction,
            @Parameter(description = "Host identifier to scope persona lookup")
            @QueryParam("hostId") final String  hostId,
            @Parameter(description = "Identifier of the HTML Page", required = true)
            @PathParam("pageId")  final String  pageId,
            @Parameter(description = "Whether to respect front-end roles for permission checks")
            @QueryParam("respectFrontEndRoles") Boolean respectFrontEndRolesParams) throws SystemException, PortalException, DotDataException, DotSecurityException {

        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();
        checkPageReadPermission(pageId, user);
        final boolean respectFrontEndRoles = respectFrontEndRolesParams != null ? respectFrontEndRolesParams : PageMode.get(request).respectAnonPerms;

        Logger.debug(this, ()-> "Getting page personas per page: " + pageId);

        final Map<String, Object> extraParams =
                ImmutableMap.<String, Object>builder()
                        .put(PersonalizationPersonaPageViewPaginator.PAGE_ID, pageId)
                        .put("hostId", UtilMethods.isSet(hostId)?hostId: WebAPILocator.getHostWebAPI().getCurrentHost(request).getIdentifier())
                        .put("respectFrontEndRoles",respectFrontEndRoles).build();


        final PaginationUtil paginationUtil = new PaginationUtil(new PersonalizationPersonaPageViewPaginator());

        return paginationUtil.getPage(request, user, filter, page, ContentSearchLimit.cap(perPage), orderbyParam,
                OrderDirection.valueOf(direction), extraParams);
    } // getPersonalizedPersonasOnPage

    /**
     * Confirms that a page with the given identifier exists and that the user can read it. A page
     * the user cannot read gets the same answer as an identifier that matches no page. The page is
     * looked up by identifier in any language, working and archived versions included, so pages
     * that have not been published yet, or have been archived, are handled the same way as
     * published ones. Front-end roles are not taken into account, as these endpoints are for
     * back-end users.
     *
     * @param pageId identifier of the page
     * @param user   the user making the request
     * @throws DoesNotExistException if no page has the given identifier, or the user does not have
     *                               READ permission on it
     * @throws DotDataException      if the page or its permissions cannot be loaded
     */
    private void checkPageReadPermission(final String pageId, final User user)
            throws DotDataException {

        final Contentlet page = UtilMethods.isSet(pageId) ?
                APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(pageId, true) : null;
        if (null == page || !Boolean.TRUE.equals(page.isHTMLPage())
                || !APILocator.getPermissionAPI().doesUserHavePermission(
                        page, PermissionAPI.PERMISSION_READ, user, false)) {
            throw new DoesNotExistException("Page not found");
        }
    }

    /**
     * Builds the content index request that finds the pages whose path contains the given text.
     * <p>
     * A value starting with {@code //} names a site first: {@code //demo.dotcms.com/about-us}
     * matches pages of {@code demo.dotcms.com} whose path contains {@code about-us}. Both parts
     * are matched as literal text, and the request always asks for the first
     * {@value #PAGE_SEARCH_LIMIT} hits.
     *
     * @param pathParam the path text, optionally prefixed with {@code //<site name>/}
     * @return the request body, as JSON
     * @throws BadRequestException if the value starts with {@code //} but names no site
     */
    private String getPageByPathESQuery(final String pathParam) {
        String hostName = null;
        String path;

        if (pathParam.startsWith("//")) {
            final String[] pathSplit = pathParam.split("/");
            if (pathSplit.length < 3 || !UtilMethods.isSet(pathSplit[2])) {
                throw new BadRequestException("The 'path' query parameter names no site after '//'");
            }
            hostName = pathSplit[2];
            path = String.join("/", Arrays.copyOfRange(pathSplit, 3, pathSplit.length));
        } else {
            path = pathParam;
        }

        final StringBuilder luceneQuery = new StringBuilder("+basetype:5 +path:*")
                .append(literalTerm(path)).append("* ");
        if (null != hostName) {
            luceneQuery.append("+conhostName:").append(literalTerm(hostName)).append(' ');
        }
        luceneQuery.append("languageid:1^10");

        return new JSONObject()
                .put("query", new JSONObject()
                        .put("query_string", new JSONObject().put("query", luceneQuery.toString())))
                .put("size", PAGE_SEARCH_LIMIT)
                .put("from", 0)
                .toString();
    }

    /**
     * Turns a value into a single literal term of a {@code query_string} query, so it is matched
     * as plain text: {@code <} and {@code >} are left out, because the query syntax reads them as
     * range signs and offers no way to keep them literal, and every other character with a
     * meaning in the query syntax, and every whitespace character, is preceded by a backslash.
     * Neither sign can appear in a page path or a site name.
     *
     * @param value the text to match
     * @return the value, ready to place after {@code field:} in the query
     */
    private static String literalTerm(final String value) {
        return LuceneQueryUtils.escape(value.replaceAll("[<>]", ""))
                .replaceAll("(\\s)", "\\\\$1");
    }

    private Collection<Contentlet> applyFilters(
            final boolean workingSite,
            final ContentSearchResults<Contentlet> esresult) throws DotDataException {

        final Collection<Contentlet> contentlets = this.removeMultiLangVersion(esresult);
        return workingSite ? filterByWorkingSite(contentlets) : contentlets;
    }

    private Collection<Contentlet> filterByWorkingSite(final Collection<Contentlet> contentlets)
            throws DotDataException {

        final User systemUser = APILocator.getUserAPI().getSystemUser();

        final Map<String, Host> hosts = contentlets.stream()
                .map(Contentlet::getHost)
                .distinct()
                .map(hostId -> {
                    try {
                        return APILocator.getHostAPI().find(hostId, systemUser, false);
                    } catch (DotDataException | DotSecurityException e) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(Host::getIdentifier, host -> host));

        return contentlets.stream()
                .filter(contentlet -> {
                    try {
                        return hosts.get(contentlet.getHost()).isLive();
                    } catch (DotDataException | DotSecurityException e) {
                        return false;
                    }
                })
                .collect(Collectors.toSet());
    }

    private Collection<Contentlet> removeMultiLangVersion(final Collection<Contentlet> contentlets) {
        final Map<String, Contentlet> result = new HashMap<>();

        for (final Contentlet contentlet : contentlets) {
            final String contenletId = contentlet.getIdentifier();

            if (!result.containsKey(contenletId)) {
                result.put(contenletId, contentlet);
            }
        }

        return result.values();
    }

    /**
     * Copy the contentlet sent over the CopyContentletForm
     * The contentlet should be part of the multitree on the page sent in the form, also the content should exists to be copied.
     * In the returned copy, Story Block references to contentlets the user cannot read keep only
     * the keys that identify them.
     * @param request {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param copyContentletForm {@link CopyContentletForm}
     * @return Contentlet Map
     */
    @Operation(
            operationId = "copyPageContent",
            summary = "Copy a contentlet on a page",
            description = "Creates a copy of a contentlet that is part of the multi-tree on a page. "
                    + "The contentlet must exist and be associated with the page specified in the form. "
                    + "Returns the copied contentlet as a map of properties."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Contentlet copied successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityMapView.class))),
            @ApiResponse(responseCode = "400", description = "Bad request - form is required or contentlet not found"),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions")
    })
    @PUT
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/copyContent")
    public final  ResponseEntityView<Map<String, Object>> copyContent(
                                      @Context final HttpServletRequest request,
                                      @Context final HttpServletResponse response,
                                      @RequestBody(description = "Form containing the contentlet and page information for the copy operation",
                                              required = true,
                                              content = @Content(schema = @Schema(implementation = CopyContentletForm.class)))
                                      final CopyContentletForm copyContentletForm)
            throws DotSecurityException, DotDataException {

        Logger.debug(this, ()-> "Copying the contentlet: " + copyContentletForm);

        if (copyContentletForm == null) {

            throw new BadRequestException("Form is required");
        }

        final InitDataObject initData = webResource.init(request, response,true);
        final PageMode pageMode       = PageMode.get(request);
        final User user               = initData.getUser();
        final Language language       = WebAPILocator.getLanguageWebAPI().getLanguage(request); // todo: not sure if this should be received on the form.
        final Contentlet copiedContentlet = this.pageResourceHelper.copyContentlet(copyContentletForm, user, pageMode, language);
        // The copy holds the Story Block references as stored; the caller only gets the ones they
        // can read
        final Contentlet readerCopy = (Contentlet) APILocator.getStoryBlockAPI()
                .limitReferencesToReader(new Contentlet(copiedContentlet), user, pageMode.respectAnonPerms).getValue();
        final Map<String, Object> entity = (Map<String, Object>)new DotTransformerBuilder().defaultOptions().content(readerCopy).build()
                .toMaps().stream().findFirst().orElse(Collections.emptyMap());
        return new ResponseEntityView<>(entity);
    }

    /**
     * Do a deep copy of a page:
     * 1. Creates a page copy
     * 2. For each contentlet on the multitree related on the page, creates a copy.
     * @param request {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param copyContentletForm {@link CopyContentletForm}
     * @return Contentlet Map
     */
    @Operation(
            operationId = "deepCopyPage",
            summary = "Deep copy a page and all its content",
            description = "Creates a deep copy of a page: (1) creates a copy of the page itself, and "
                    + "(2) for each contentlet in the multi-tree related to the page, creates a copy. "
                    + "Returns the copied page as a map of properties."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Page deep copied successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityMapView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @PUT
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Path("/{pageId}/_deepcopy")
    public final  ResponseEntityView<Map<String, Object>> deepCopyPage(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Identifier of the HTML Page to deep copy", required = true)
            @PathParam("pageId") final String pageId)
            throws DotSecurityException, DotDataException {

        Logger.debug(this, ()-> "Copying the page: " + pageId);

        final InitDataObject initData = webResource.init(request, response,true);
        final PageMode pageMode       = PageMode.get(request);
        final User user               = initData.getUser();
        final IHTMLPage  page         = this.pageResourceHelper.getPage(user, pageId, request);
        final Language language       = WebAPILocator.getLanguageWebAPI().getLanguage(request); // todo: not sure if this should be received on the form.

        if (null == page) {

            throw new DoesNotExistException("The page: " +  pageId + " does not exists.");
        }

        final Contentlet copiedContentlet = this.pageResourceHelper.copyPage(page, user, pageMode, language);

        return new ResponseEntityView<>(new DotTransformerBuilder().defaultOptions().content(copiedContentlet).build()
                .toMaps().stream().findFirst().orElse(Collections.emptyMap()));
    } // deepCopyPage.

    /**
     * Returns all content types associated to page (base type page + all content type with url map)
     *
     * @param originalRequest The {@link HttpServletRequest} object.
     * @param response The {@link HttpServletResponse} object.
     * @param page {@link Integer} number of pages
     * @param perPage @{@link Integer} how many pages
     * @param orderbyParam {@link String} order by (default title)
     * @param direction {@link String} ASC
     * @return All the content types that match
     */
    @Operation(
            operationId = "getPageContentTypes",
            summary = "Get content types associated with pages",
            description = "Returns all content types associated with pages, including both the base HTMLPAGE type and "
                    + "all content types with URL map patterns. Results are paginated and can be filtered and sorted."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Page content types retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityPaginatedDataView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "403", description = "User does not have required permissions")
    })
    @NoCache
    @GET
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Path("/types")
    public Response getPageTypes(@Context final HttpServletRequest originalRequest,
                             @Context final HttpServletResponse response,
                             @Parameter(description = "Filter text for content type names")
                             @DefaultValue("") @QueryParam(PaginationUtil.FILTER)   final String filter,
                             @Parameter(description = "Page number for pagination (zero-based)")
                             @QueryParam(PaginationUtil.PAGE)     final int page,
                             @Parameter(description = "Number of results per page")
                             @QueryParam(PaginationUtil.PER_PAGE) final int perPage,
                             @Parameter(description = "Field to order results by (default: UPPER(name))")
                             @DefaultValue("UPPER(name)") @QueryParam(PaginationUtil.ORDER_BY) final String orderbyParam,
                             @Parameter(description = "Sort direction: ASC or DESC (default: ASC)")
                             @DefaultValue("ASC") @QueryParam(PaginationUtil.DIRECTION)  final String direction) throws DotSecurityException, DotDataException {

        final InitDataObject auth = webResource.init(originalRequest, response, true);
        final User user = auth.getUser();
        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user);

        Logger.debug(this, ()-> "Getting page types, page: " +page + ",per page: " + perPage +
                ",order by" + orderbyParam + ", direction: " + direction);


        final List<ContentType> pageTypes    = contentTypeAPI.findByBaseType(BaseContentType.HTMLPAGE, "mod_date", 100, 0);
        final List<String> typeVarNames = new ImmutableList.Builder<String>()
                .addAll(pageTypes.stream().map(ContentType::variable).collect(Collectors.toList()))
                .addAll(contentTypeAPI.findUrlMapped().stream().map(ContentType::variable).collect(Collectors.toList())).build();
        final Map<String, Object> extraParams = new HashMap<>();
        extraParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
            final PaginationUtil paginationUtil =
                    new PaginationUtil(new ContentTypesPaginator(contentTypeAPI));
        return paginationUtil.getPage(originalRequest, user, filter, page, perPage, orderbyParam,
                    OrderDirection.valueOf(direction), extraParams);
    }

    /**
     * Returns true if the page exist and the current user has 'type' permission over it
     * Parameters:
     * - type: is optional, by default is READ
     * - path: page path
     *
     * @param originalRequest The {@link HttpServletRequest} object.
     * @param response The {@link HttpServletResponse} object.
     * @param type {@link String} type: READ by default @see {@link PermissionLevel}
     * @param path {@link String} page path
     * @return All the content types that match
     */
    @Operation(
            operationId = "checkPagePermission",
            summary = "Check user permission on a page",
            description = "Returns true if the page exists and the current user has the specified permission type over it. "
                    + "Supports both regular HTML pages and URL-mapped content. The permission type defaults to READ if not specified."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Permission check result",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityBooleanView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "404", description = "Page not found at the specified path")
    })
    @NoCache
    @POST
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Path("/_check-permission")
    public ResponseEntityBooleanView checkPagePermission(@Context final HttpServletRequest request,
                                                         @Context final HttpServletResponse response,
                                                         @RequestBody(description = "Form with page path, host ID, language ID, and permission type to check",
                                                                 required = true,
                                                                 content = @Content(schema = @Schema(implementation = PageCheckPermissionForm.class)))
                                                         final PageCheckPermissionForm pageCheckPermissionForm) throws DotSecurityException, DotDataException {

        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();

        final PageMode mode = PageMode.get(request);
        Logger.debug(this, ()-> "Checking Page Permission type" + pageCheckPermissionForm.getType()
                +" for the page path: " + pageCheckPermissionForm.getPath() + ", host id: " + pageCheckPermissionForm.getHostId()
                + ", lang: " + pageCheckPermissionForm.getLanguageId());

        final long languageId  = -1 != pageCheckPermissionForm.getLanguageId()? pageCheckPermissionForm.getLanguageId():
                WebAPILocator.getLanguageWebAPI().getLanguage(request).getId();
        final Host currentHost = UtilMethods.isSet(pageCheckPermissionForm.getHostId())?
                WebAPILocator.getHostWebAPI().find(pageCheckPermissionForm.getHostId(), user, PageMode.get(request).respectAnonPerms):
                WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);

        final Optional<URLMapInfo> urlMapInfoOptional = APILocator.getURLMapAPI().processURLMap(
                UrlMapContextBuilder.builder()
                        .setHost(currentHost)
                        .setLanguageId(languageId)
                        .setMode(mode)
                        .setUri(pageCheckPermissionForm.getPath())
                        .setUser(user)
                        .setGraphQL(false)
                        .build());

        final Permissionable page = urlMapInfoOptional.isPresent()? urlMapInfoOptional.get().getContentlet():
                 APILocator.getHTMLPageAssetAPI().getPageByPath(
                    pageCheckPermissionForm.getPath(), currentHost, languageId, mode.showLive);

        if (null != page) {

            return new ResponseEntityBooleanView(APILocator.getPermissionAPI().
                    doesUserHavePermission(page, pageCheckPermissionForm.getType().getType(),
                            user, false));
        }

        throw new DoesNotExistException("The page: " + pageCheckPermissionForm.getPath() + " do not exist");
    } // checkPagePermission.

    /**
     * Returns true if the page exist and the current user has 'type' permission over it
     * Parameters:
     * - type: is optional, by default is READ
     * - path: page path
     *
     * @param originalRequest The {@link HttpServletRequest} object.
     * @param response The {@link HttpServletResponse} object.
     * @param type {@link String} type: READ by default @see {@link PermissionLevel}
     * @param path {@link String} page path
     * @return All the content types that match
     */
    @Operation(
            operationId = "findAvailablePageActions",
            summary = "Find available workflow actions for a page",
            description = "Returns the page data along with the list of available workflow actions for the specified page path. "
                    + "Supports both regular HTML pages and URL-mapped content. The response includes the page contentlet "
                    + "properties and the workflow actions that the current user can perform."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Available workflow actions retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityPageWorkflowActionsView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "404", description = "Page not found at the specified path and language")
    })
    @NoCache
    @POST
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Path("/actions")
    public ResponseEntityPageWorkflowActionsView findAvailableActions(@Context final HttpServletRequest request,
                                                         @Context final HttpServletResponse response,
                                                         @RequestBody(description = "Form with page path, host ID, language ID, and render mode for action lookup",
                                                                 required = true,
                                                                 content = @Content(schema = @Schema(implementation = FindAvailableActionsForm.class)))
                                                         final FindAvailableActionsForm findAvailableActionsForm) throws DotSecurityException, DotDataException {

        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true).requiredBackendUser(true).init().getUser();

        final PageMode mode = PageMode.get(request);
        Logger.debug(this, () -> String.format("Finding available actions for page path: '%s' / Site ID: '%s' / Lang ID: %s",
                findAvailableActionsForm.getPath(), findAvailableActionsForm.getHostId(), findAvailableActionsForm.getLanguageId()));

        final long languageId  = -1 != findAvailableActionsForm.getLanguageId()? findAvailableActionsForm.getLanguageId():
                WebAPILocator.getLanguageWebAPI().getLanguage(request).getId();
        final Host currentHost = UtilMethods.isSet(findAvailableActionsForm.getHostId())?
                WebAPILocator.getHostWebAPI().find(findAvailableActionsForm.getHostId(), user, PageMode.get(request).respectAnonPerms):
                WebAPILocator.getHostWebAPI().getCurrentHostNoThrow(request);

        final Optional<URLMapInfo> urlMapInfoOptional = APILocator.getURLMapAPI().processURLMap(
                UrlMapContextBuilder.builder()
                        .setHost(currentHost)
                        .setLanguageId(languageId)
                        .setMode(mode)
                        .setUri(findAvailableActionsForm.getPath())
                        .setUser(user)
                        .setGraphQL(false)
                        .build());

        final Contentlet page = urlMapInfoOptional.isPresent()? urlMapInfoOptional.get().getContentlet():
                (Contentlet)APILocator.getHTMLPageAssetAPI().getPageByPath(
                        findAvailableActionsForm.getPath(), currentHost, languageId, mode.showLive);

        if  (null != page) {

            final List<WorkflowAction> actions = APILocator.getWorkflowAPI()
                    .findAvailableActions(page, user, findAvailableActionsForm.getRenderMode());

            return new ResponseEntityPageWorkflowActionsView(new PageWorkflowActionsView(
                    new DotTransformerBuilder().defaultOptions().content(page).build()
                            .toMaps().stream().findFirst().orElse(Collections.emptyMap()),

                    actions.stream().map(WorkflowResource::convertToWorkflowActionView).collect(Collectors.toList())
            ));
        }
        throw new DoesNotExistException(String.format("HTML Page path '%s' with language ID '%s' in Site " +
                        "'%s' does not exist", findAvailableActionsForm.getPath(),
                findAvailableActionsForm.getLanguageId(), findAvailableActionsForm.getHostId()));
    } // findAvailableActions.

    /**
     * Receives the Identifier of an HTML Page, returns all the available languages in dotCMS and,
     * for each of them, adds a flag indicating whether the page is available in that language or
     * not. This may be particularly useful when requiring the system to provide a specific action
     * when a page is NOT available in a given language. Here's an example of how you can use it:
     * <pre>
     *     GET <a href="http://localhost:8080/api/v1/page/${PAGE_ID}/languages">http://localhost:8080/api/v1/page/${PAGE_ID}/languages</a>
     * </pre>
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param pageId   The Identifier of the HTML Page whose available languages will be checked.
     *
     * @return A {@link Response} object containing the list of languages and the flag indicating
     * whether the page is available in such a language or not.
     *
     * @throws DotDataException An error occurred when interacting with the database.
     * @deprecated This method is deprecated and will be removed in future versions. Please use the
     * more generic REST Endpoint
     * {@link com.dotcms.rest.api.v1.content.ContentResource#getExistingLanguagesForContent(String, User)} instead.
     */
    @Operation(
            operationId = "checkPageLanguageVersions",
            summary = "Check page availability by language (deprecated)",
            description = "Returns all available languages in dotCMS, each with a flag indicating whether the page "
                    + "is available in that language. This endpoint is deprecated -- use the more generic "
                    + "ContentResource.getExistingLanguagesForContent endpoint instead.",
            deprecated = true
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Language availability list retrieved successfully (deprecated endpoint)",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityLanguagesForPageView.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required"),
            @ApiResponse(responseCode = "404", description = "Page not found")
    })
    @GET
    @Path("/{pageId}/languages")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    @Deprecated(since = "Nov 7th, 24", forRemoval = true)
    public Response checkPageLanguageVersions(@Context final HttpServletRequest request,
                                              @Context final HttpServletResponse response,
                                              @Parameter(description = "Identifier of the HTML Page to check language versions for", required = true)
                                              @PathParam("pageId") final String pageId) throws DotDataException {
        final User user = new WebResource.InitBuilder(webResource).requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requiredBackendUser(true)
                .init().getUser();
        Logger.debug(this, () -> String.format("Check the languages that page '%s' is available on", pageId));
        final List<ExistingLanguagesForPageView> languagesForPage =
                this.pageResourceHelper.getExistingLanguagesForPage(pageId, user);
        return Response.ok(new ResponseEntityView<>(languagesForPage)).build();
    }

    /**
     * Updates style properties for contentlets within containers on a specific page.
     * This endpoint allows updating CSS/styling properties for contentlets without modifying
     * the page structure (containers, contentlets order, or content).
     *
     * @param request The current HTTP servlet request
     * @param response The current HTTP servlet response
     * @param pageId The identifier of the HTML Page whose contentlet styles are being updated
     * @param contentWithStylesForms List of container entries with contentlet style updates
     * @return Response containing the list of updated contentlets with their new style properties
     */
    @PUT
    @Path("/{pageId}/styles")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @NoCache
    @Operation(
        summary = "Update contentlet styles in a page",
        description = "Updates style properties for contentlets within containers on a specific page. " +
                     "Only updates the styleProperties field without modifying page structure."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Contentlet styles updated successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityContentView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Invalid request - empty container entries or invalid contentlet references",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - user does not have EDIT permission on the page",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "Page not found",
                    content = @Content(mediaType = "application/json"))
    })
    public Response updateStyles(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Page identifier", required = true)
            @PathParam("pageId") final String pageId,
            @RequestBody(description = "List of containers with contentlet style updates. " +
                                      "Each container includes its ID, UUID, and dynamic properties where " +
                                      "contentlet IDs are keys with their style properties as values.",
                        required = true,
                        content = @Content(schema = @Schema(implementation = ContentWithStylesForm.class)))
            final List<ContentWithStylesForm> contentWithStylesForms)
            throws DotSecurityException, DotDataException {

        Logger.debug(this, () -> String.format("Updating contentlet styles for page: %s", pageId));

        validateContentWithStylesForms(contentWithStylesForms);

        // Initialize request context with authentication
        final User user = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init()
                .getUser();

        try {
            final IHTMLPage page = pageResourceHelper.getPage(user, pageId, request);

            APILocator.getPermissionAPI().checkPermission(page, PermissionLevel.EDIT, user);

            // Reduce duplicate containers and convert to internal format (ContainerEntry)
            final List<ContainerEntry> reducedContainerEntries = reduceStyleForms(contentWithStylesForms);

            // Validate container entries (contentlets exist and are valid for their containers)
            validateContainerEntries(reducedContainerEntries);

            // Update style properties in database
            final List<ContentView> updatedStyles =
                pageResourceHelper.saveContentletStyles(pageId, reducedContainerEntries, user);

            return Response.ok(new ResponseEntityContentView(updatedStyles)).build();

        } catch (final HTMLPageAssetNotFoundException e) {
            final String errorMsg = String.format("Page not found with ID: %s", pageId);
            Logger.error(this, errorMsg, e);
            return ExceptionMapperUtil.createResponse(e, Response.Status.NOT_FOUND);
        }
    }

    /**
     * Validates the content with styles forms, having valid container entries and style properties.
     *
     * @param contentWithStylesForms The list of content with styles forms to validate.
     */
    private static void validateContentWithStylesForms(List<ContentWithStylesForm> contentWithStylesForms) {

        // Include style properties in the response ONLY if Style Editor FF is enabled
        final String styleEditorFlag = "FEATURE_FLAG_UVE_STYLE_EDITOR";
        final boolean isStyleEditorEnabled = Config.getBooleanProperty(styleEditorFlag, true);

        if (!isStyleEditorEnabled) {
            ContentletStylingErrorEntity.throwSingleError(
                    "FEATURE_FLAG_OFF",
                    "Feature Flag Style Editor is not enabled",
                    styleEditorFlag
            );
        }

        if (CollectionUtils.isEmpty(contentWithStylesForms)) {
            ContentletStylingErrorEntity.throwSingleError(
                    "EMPTY_FORM",
                    "Container entries list cannot be empty",
                    null
            );
        } else {
            // Validate all forms and collect errors for better user experience
            final List<ContentletStylingErrorEntity> allErrors = new ArrayList<>();

            for (final ContentWithStylesForm form : contentWithStylesForms) {
                allErrors.addAll(form.validate());
            }

            // Throw all validation errors at once if any exist
            if (!allErrors.isEmpty()) {
                ContentletStylingErrorEntity.throwStylingBadRequest(new ArrayList<>(allErrors));
            }
        }
    }

    /**
     * Reduces duplicate containers by combining their contentlet style mappings.
     * Converts ContentWithStylesForm (REST input) to ContainerEntry (internal format).
     * If the same container (personaTag + containerId + uuid) appears multiple times, their
     * styles are merged. When the same contentlet appears in multiple entries, the last one wins
     * (overwrites).
     *
     * @param stylesForms List of style forms that may contain duplicates
     * @return List of deduplicated ContainerEntry objects ready for processing
     */
    private List<ContainerEntry> reduceStyleForms(final List<ContentWithStylesForm> stylesForms) {
        // Helper class to accumulate contentlet IDs and their styles during reduction
        class ContainerStylesData {

            final Set<String> contentletIds = new LinkedHashSet<>();
            final Map<String, Map<String, Object>> contentletStylesMap = new HashMap<>();
        }

        // Map key: personaTag|containerId|uuid → accumulated contentlet styles
        final Map<MultiKey, ContainerStylesData> containerMap = new HashMap<>();

        // Merge duplicate containers
        for (final ContentWithStylesForm styleForm : stylesForms) {
            // Create unique key for this container (personaTag + containerId + uuid)
            final MultiKey containerKey = new MultiKey(styleForm.getPersonaTag(),
                    styleForm.getContainerId(), styleForm.getUuid());

            // Get or create accumulator for this container
            final ContainerStylesData accumulatedData = containerMap.computeIfAbsent(
                    containerKey,
                    k -> new ContainerStylesData()
            );

            // Collect all contentlet IDs
            accumulatedData.contentletIds.addAll(styleForm.getContentletStyles().keySet());

            // Merge styles - if same contentlet appears multiple times, last one wins
            accumulatedData.contentletStylesMap.putAll(styleForm.getContentletStyles());
        }

        // Convert to ContainerEntry list
        return containerMap.entrySet().stream()
                .map(entry -> {
                    final String personaTag = (String) entry.getKey().getKeys()[0];
                    final String containerId = (String) entry.getKey().getKeys()[1];
                    final String containerUuid = (String) entry.getKey().getKeys()[2];
                    final ContainerStylesData data = entry.getValue();

                    return new ContainerEntry(
                            personaTag,
                            containerId,
                            containerUuid,
                            new ArrayList<>(data.contentletIds),
                            data.contentletStylesMap
                    );
                })
                .collect(Collectors.toList());
    }

} // E:O:F:PageResource
