package com.dotcms.rest.api.v2.tags;

import com.dotcms.business.WrapInTransaction;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.AnonymousAccess;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.ResponseEntityPaginatedDataView;
import com.dotcms.rest.ResponseEntityBooleanView;
import com.dotcms.rest.ResponseEntityBulkResultView;
import com.dotcms.rest.api.BulkResultView;
import com.dotcms.rest.api.FailedResultView;
import com.dotcms.util.PaginationUtil;
import com.dotcms.util.PaginationUtilParams;
import com.dotcms.util.pagination.OrderDirection;
import com.dotcms.util.pagination.TagsPaginator;
import com.dotcms.rest.ResponseEntityTagOperationView;
import com.dotcms.rest.annotation.SwaggerCompliant;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.tag.RestTag;
import com.dotcms.rest.tag.TagImportFileSchema;
import com.dotcms.rest.tag.TagsResourceHelper;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.beans.Host;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.tag.business.TagAPI;
import com.dotmarketing.tag.model.Tag;
import com.dotmarketing.tag.model.TagInode;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UtilMethods;
import com.fasterxml.jackson.jaxrs.json.annotation.JSONP;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.vavr.control.Try;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.ForbiddenException;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.dotcms.rest.tag.TagsResourceHelper.toRestTagMap;
import static com.dotmarketing.util.UUIDUtil.isUUID;

/**
 * This REST Endpoint provide CRUD operations for Tags in dotCMS.
 *
 * @author jsanca
 */
@SwaggerCompliant(value = "Content management and workflow APIs", batch = 2)
@Path("/v2/tags")
@io.swagger.v3.oas.annotations.tags.Tag(name = "Tags", description = "Content tagging and labeling")
public class TagResource {

    public static final String NO_TAGS_WERE_FOUND_BY_THE_INODE_S = "No tags with Inode %s were found.";

    private final WebResource webResource;
    private final TagAPI tagAPI;
	private final TagsResourceHelper helper;

    @SuppressWarnings("unused")
    public TagResource() {
        this(APILocator.getTagAPI(), APILocator.getHostAPI(), APILocator.getFolderAPI(), new WebResource());
    }

    /**
     * Class constructor Integration Tests, if required.
     *
     * @param tagAPI      Singleton instance of the {@link TagAPI}.
     * @param hostAPI     Singleton instance of the {@link HostAPI}.
     * @param folderAPI   Singleton instance of the {@link FolderAPI}.
     * @param webResource The {@link WebResource} object containing authentication data, parameters,
     *                    etc.
     */
    @VisibleForTesting
    protected TagResource(final TagAPI tagAPI, final HostAPI hostAPI, final FolderAPI folderAPI, final WebResource webResource) {
        this.tagAPI = tagAPI;
        this.webResource = webResource;
        this.helper = new TagsResourceHelper(tagAPI, hostAPI, folderAPI);
    }

    /**
     * Searches and lists tags with filtering, pagination, and sorting.
     * The filter parameter performs a case-insensitive search with wildcards on both sides
     * (e.g., "market" matches "Marketing", "marketplace", "supermarket").
     * When using the filter, results are ordered by match length (shortest first) to prioritize exact matches.
     * The site parameter accepts either a site ID or site name for filtering by specific sites.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param filter   Tag name filter (LIKE search).
     * @param global   Include system/global tags.
     * @param site     Filter by site (ID, name, or SYSTEM_HOST).
     * @param includePersonas Include the tags that belong to a Persona, which are left out by default.
     * @param page     Page number.
     * @param perPage  Items per page.
     * @param orderBy  Sort field.
     * @param direction Sort direction.
     *
     * @return The {@link ResponseEntityPaginatedDataView} containing the paginated list of Tags.
     */
    @Operation(
        operationId = "listTags",
        summary = "List/Search Tags",
        description = "Searches and lists tags with filtering, pagination, and sorting. " +
                      "The filter parameter performs a case-insensitive search with wildcards " +
                      "on both sides (e.g., \"market\" matches \"Marketing\", \"marketplace\", \"supermarket\"). " +
                      "When using the filter, results are ordered by match length " +
                      "(shortest first) to prioritize exact matches. " +
                      "The site parameter accepts either a site ID or site name for filtering by specific sites. " +
                      "Tags that belong to a Persona are left out unless includePersonas is true."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Tags retrieved successfully with pagination metadata",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityPaginatedDataView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Bad Request - Invalid parameters",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - Authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - Insufficient permissions",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal Server Error",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityPaginatedDataView list(
        @Context final HttpServletRequest request,
        @Context final HttpServletResponse response,
        @Parameter(description = "Tag name filter (LIKE search)", example = "market")
        @QueryParam("filter") final String filter,
        @Parameter(description = "Include system/global tags", example = "true")
        @QueryParam("global") @DefaultValue("false") final Boolean global,
        @Parameter(description = "Filter by site (ID, name, or SYSTEM_HOST)",
                   example = "48190c8c-42c4-46af-8d1a-0cd5db894797")
        @QueryParam("site") final String site,
        @Parameter(description = "Include the tags that belong to a Persona (left out by default)", example = "false")
        @QueryParam("includePersonas") @DefaultValue("false") final Boolean includePersonas,
        @Parameter(description = "Page number", example = "1")
        @QueryParam("page") @DefaultValue("1") final Integer page,
        @Parameter(description = "Items per page", example = "25")
        @QueryParam("per_page") final Integer perPage,
        @Parameter(description = "Sort field", example = "tagname")
        @QueryParam("orderBy") @DefaultValue("tagname") final String orderBy,
        @Parameter(description = "Sort direction", example = "ASC")
        @QueryParam("direction") @DefaultValue("ASC") final String direction
    ) throws DotDataException {
        // 1. Initialize and validate
        final InitDataObject initDataObject = new WebResource.InitBuilder(webResource)
                .requiredAnonAccess(AnonymousAccess.READ)
                .requestAndResponse(request, response)
                .init();

        final User user = initDataObject.getUser();

        // 2. Resolve site parameter
        final String resolvedSiteId = helper.resolveSiteParameter(site, user, request);

        Logger.debug(this, () -> UtilMethods.isSet(filter)
                ? String.format("Filtering Tag(s) '%s' from Site '%s', global=%s, includePersonas=%s, page=%d, perPage=%s",
                                filter, resolvedSiteId, global, includePersonas, page, perPage)
                : String.format("Listing ALL Tags from Site '%s', global=%s, includePersonas=%s, page=%d, perPage=%s",
                                resolvedSiteId, global, includePersonas, page, perPage));

        // 3. Use PaginationUtil with TagsPaginator
        final PaginationUtil paginationUtil = new PaginationUtil(new TagsPaginator());

        // 4. Build extra parameters for site and global filtering
        final Map<String, Object> extraParams = new HashMap<>();
        extraParams.put(TagsPaginator.FILTER_PARAM, filter);
        extraParams.put(TagsPaginator.SITE_ID_PARAM, resolvedSiteId);
        extraParams.put(TagsPaginator.GLOBAL_PARAM, global);
        extraParams.put(TagsPaginator.INCLUDE_PERSONAS_PARAM, includePersonas);

        // 5. Build pagination parameters - let PaginationUtil handle validation and defaults
        final PaginationUtilParams<RestTag, List<RestTag>> params = new PaginationUtilParams.Builder<RestTag, List<RestTag>>()
            .withRequest(request)
            .withResponse(response)
            .withUser(user)
            .withFilter(filter)
            .withPage(page != null ? page : 1)
            .withPerPage(perPage != null ? perPage : 0)  // Let PaginationUtil apply config default
            .withOrderBy(orderBy)
            .withDirection("DESC".equalsIgnoreCase(direction) ? OrderDirection.DESC : OrderDirection.ASC)
            .withExtraParams(extraParams)
            .build();

        // 6. Return paginated response using standard pattern
        return paginationUtil.getPageView(params);
    }

    /**
     * Creates one or more tags. Accepts a list of tag objects for unified single and bulk operations.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param tagForms The list of {@link TagForm} objects containing the tags to create.
     *
     * @return The {@link ResponseEntityTagCreateView} containing created and duplicate tags.
     */
    @Operation(
            operationId = "createTags",
            summary = "Create tags",
            description = "Creates one or more tags. Single tag = list with one element, multiple tags = list with multiple elements. This operation is idempotent - existing tags are returned without error."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "All submitted tags already existed. Response contains an empty 'created' list and all tags in 'duplicates'.",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityTagCreateView.class))),
            @ApiResponse(responseCode = "201",
                    description = "At least one new tag was created. New tags appear in 'created', pre-existing ones in 'duplicates'.",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityTagCreateView.class))),
    @ApiResponse(responseCode = "400",
                    description = "Bad Request - Invalid tag data with field-level error details",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - Authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - User does not have access to Tags portlet, or cannot add tags to the given owner",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "500",
                    description = "Internal Server Error - Database or system error",
                    content = @Content(mediaType = "application/json"))
    })
    @POST
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public Response createTags(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @RequestBody(description = "List of tag data to create. Single tag = list with one element, multiple tags = list with multiple elements.",
                    required = true,
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = TagForm.class))))
            final List<TagForm> tagForms) throws DotDataException, DotSecurityException {

        // Initialize and check permissions
        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();

        Logger.debug(TagResource.class,()->String.format("User '%s' is adding %d tag(s)", user.getUserId(), tagForms.size()));

        // Validate all tags upfront - fail fast with structured error
        for (final TagForm form : tagForms) {
            form.checkValid(); // ValidationException (a BadRequestException) will propagate with correct messages
        }
        for (final TagForm form : tagForms) {
            if (UtilMethods.isSet(form.getOwnerId())) {
                checkCanEditUserTags(user, form.getOwnerId());
            }
        }

        // Create all tags, tracking new vs already-existing
        final Map<String, List<Tag>> saveResult = saveTags(request, tagForms, user);

        final List<RestTag> created = saveResult.get("created").stream()
                .map(TagsResourceHelper::toRestTag).collect(Collectors.toList());
        final List<RestTag> duplicates = saveResult.get("duplicates").stream()
                .map(TagsResourceHelper::toRestTag).collect(Collectors.toList());

        final Map<String, List<RestTag>> responseMap = new HashMap<>();
        responseMap.put("created", created);
        responseMap.put("duplicates", duplicates);

        final Response.Status status = created.isEmpty() ? Response.Status.OK : Response.Status.CREATED;
        return Response.status(status)
                .entity(new ResponseEntityTagCreateView(responseMap))
                .build();
    }


    /**
     * Saves Tags in dotCMS, separating newly created tags from pre-existing ones.
     *
     * @param request   The current instance of the {@link HttpServletRequest}.
     * @param tagForms  The {@link List} of {@link TagForm} containing the Tags to save.
     * @param user      The {@link User} performing the operation.
     *
     * @return Map with "created" (new tags) and "duplicates" (already-existing tags).
     * @throws DotDataException     An error occurred when persisting Tag data.
     * @throws DotSecurityException The specified user does not have the required permissions to
     *                              perform this operation.
     */
    @WrapInTransaction
    private Map<String, List<Tag>> saveTags(final HttpServletRequest request,
                                            final List<TagForm> tagForms,
                                            final User user)
            throws DotDataException, DotSecurityException {

        final List<Tag> created = new ArrayList<>();
        final List<Tag> duplicates = new ArrayList<>();

        for (final TagForm form : tagForms) {
            final String siteId = helper.getValidateSite(form.getSiteId(), user, request);
            final String storageHostId = helper.resolveTagStorageHost(siteId);
            final Tag existing = tagAPI.getTagByNameAndHost(form.getName().toLowerCase(), storageHostId);

            final boolean persona = (form.getPersona() != null) ? form.getPersona() : false;
            final Tag tag = tagAPI.getTagAndCreate(form.getName(), form.getOwnerId(), siteId, persona, false);

            Logger.debug(TagResource.class, () -> String.format("Saving Tag '%s'", tag.getTagName()));

            if (UtilMethods.isSet(form.getOwnerId())) {
                tagAPI.addUserTagInode(tag, form.getOwnerId());
                Logger.debug(TagResource.class,
                        () -> String.format("Tag '%s' is now bound to user '%s'", tag.getTagName(), form.getOwnerId()));
            }

            if (existing != null && UtilMethods.isSet(existing.getTagId())) {
                duplicates.add(tag);
            } else {
                created.add(tag);
            }
        }

        return Map.of("created", created, "duplicates", duplicates);
    }

    /**
     * Updates a tag's name and/or site assignment.
     * You can identify the tag by its UUID or by its name.
     * When using a tag name, you must specify which site's tag you want to update via the siteId query parameter.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param idOrName The UUID or name of the tag to update.
     * @param siteId   Required when idOrName is a tag name (for identification).
     * @param tagForm  The {@link UpdateTagForm} containing the updated tag data.
     *
     * @return The {@link ResponseEntityRestTagView} containing the updated tag.
     */
    @Operation(
            operationId = "updateTag",
            summary = "Update tag",
            description = "Updates a tag's name and site assignment. You can identify the tag by its UUID or by its name. When using a tag name, you must specify which site's tag you want to update via the siteId query parameter."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Tag updated successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityRestTagView.class))),
            @ApiResponse(responseCode = "400",
                    description = "Bad Request - Invalid input data",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - Authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - User does not have access to Tags portlet, or cannot edit all the content that carries the tag",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404",
                    description = "Tag not found",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "409",
                    description = "Conflict - Tag name already exists on target site",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "500",
                    description = "Internal Server Error - Database or system error",
                    content = @Content(mediaType = "application/json"))
    })
    @PUT
    @JSONP
    @Path("/{idOrName}")
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON, "application/javascript"})
    public ResponseEntityRestTagView updateTag(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Tag UUID or tag name", required = true)
            @PathParam("idOrName") final String idOrName,
            @Parameter(description = "Site ID for name-based lookups. Required when idOrName is a tag name")
            @QueryParam("siteId") final String siteId,
            @RequestBody(description = "Updated tag data",
                    required = true,
                    content = @Content(schema = @Schema(implementation = UpdateTagForm.class)))
            final UpdateTagForm tagForm) throws DotDataException, DotSecurityException {

        // 1. Validate form upfront (like CREATE does)
        tagForm.checkValid();

        // 2. Initialize security context
        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();

        Logger.debug(TagResource.class, () -> String.format(
                "User '%s' is updating tag '%s' with data %s",
                user.getUserId(), idOrName, tagForm));

        // 3. Find the tag to update
        Tag existingTag = null;
        if (isUUID(idOrName)) {
            // Update by UUID
            existingTag = Try.of(() -> tagAPI.getTagByTagId(idOrName)).getOrNull();
        } else {
            // Update by name - require siteId query parameter
            if (!UtilMethods.isSet(siteId)) {
                throw new BadRequestException("siteId query parameter is required when updating tag by name");
            }
            // Use helper for FINDING the tag (with fallbacks)
            final String resolvedSiteId = helper.getValidateSite(siteId, user, request);
            existingTag = Try.of(() -> tagAPI.getTagByNameAndHost(idOrName, resolvedSiteId)).getOrNull();
        }

        if (existingTag == null) {
            throw new NotFoundException(String.format("Tag with id %s was not found", idOrName));
        }
        if (!tagAPI.canDeleteTag(user, existingTag.getTagId())) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to change the tag", user.getUserId()));
        }

        // 4. Validate target site exists - STRICT validation, no fallback
        final String targetSiteId;
        final Host targetHost = APILocator.getHostAPI().find(tagForm.getSiteId(), user, false);
        if (targetHost == null || UtilMethods.isNotSet(targetHost.getIdentifier())) {
            throw new BadRequestException(
                String.format("Site with ID '%s' does not exist", tagForm.getSiteId())
            );
        }
        // Only resolve tagStorage when moving to a different site. If the client passes back
        // the tag's current hostId directly (e.g. a no-op edit after a chain resolution on
        // create), skip re-resolution to prevent double-hop through the tagStorage chain.
        if (targetHost.getIdentifier().equals(existingTag.getHostId())) {
            targetSiteId = existingTag.getHostId();
        } else {
            targetSiteId = helper.resolveTagStorageHost(targetHost.getIdentifier());
        }

        // 5. Check for duplicate if name or site is changing
        if (!existingTag.getTagName().equals(tagForm.getName()) ||
                !existingTag.getHostId().equals(targetSiteId)) {

            final Tag duplicateCheck = Try.of(() ->
                    tagAPI.getTagByNameAndHost(tagForm.getName(), targetSiteId)).getOrNull();

            if (duplicateCheck != null && !duplicateCheck.getTagId().equals(existingTag.getTagId())) {
                throw new BadRequestException(
                    String.format("Tag '%s' already exists for site '%s'",
                        tagForm.getName(), targetSiteId)
                );
            }
        }

        // 6. Update the tag
        tagAPI.updateTag(existingTag.getTagId(), tagForm.getName(), true, targetSiteId);

        // 7. Get updated tag and return
        final Tag updatedTag = tagAPI.getTagByTagId(existingTag.getTagId());
        final RestTag restTag = TagsResourceHelper.toRestTag(updatedTag);

        return new ResponseEntityRestTagView(restTag);
    }


    /**
     * Retrieves all Tags owned by a given User if an owner was provided when saving such Tags.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param userId   The User ID that matches a given Tag.
     *
     * @return The {@link ResponseEntityTagMapView} containing the list of Tags that belong to a
     * User.
     */
    @Operation(
        operationId = "getTagsByUserId",
        summary = "Get tags by user ID",
        description = "Retrieves all tags owned by a specific user. Returns tags that were explicitly linked to the user during creation. Available to the user themselves, admins, and users with access to a Users portlet."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "User tags retrieved successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityTagMapView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Bad request - the user's access could not be resolved",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - no access to the Tags portlet, or not allowed to see this user's tags",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "No tags found for the specified user",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @JSONP
    @Path("/user/{userId}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityTagMapView getTagsByUserId(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "User ID to retrieve tags for", required = true) @PathParam("userId") final String userId)
            throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is requesting tags owned by User '%s'",user.getUserId(), userId));
        checkCanEditUserTags(user, userId);

        final List<Tag> tags = Try.of(() -> tagAPI.getTagsForUserByUserId(userId)).getOrElse(List.of());
        if (tags.isEmpty()) {

            final String errorMessage = Try.of(() -> LanguageUtil
                    .get(user.getLocale(), "tag.user.not.found", userId))
                    .getOrElse(String.format("No tags are owned by user '%s'",
                            userId)); //fallback message
            Logger.error(TagResource.class, errorMessage);
            throw new DoesNotExistException(errorMessage);
        }

        return new ResponseEntityTagMapView(toRestTagMap(tags));
    }

    /**
     * Retrieves a Tag by name or ID. If the provided value is a valid UUID, a search-by-ID operation
     * will be performed. If it's a name, the tag will be searched within the specified site context.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param nameOrId The name or ID of the Tag to search for.
     * @param siteId   Optional site ID for name-based searches. If not provided, uses current site context with SYSTEM_HOST fallback.
     *
     * @return The {@link Response} containing the found Tag or error information.
     */
    @Operation(
            operationId = "getTagByNameOrId",
            summary = "Get tag by name or ID",
            description = "Retrieves a single tag by its name or UUID. For name-based searches, uses site context for disambiguation."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "Tag found successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseEntityRestTagView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - Authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - User does not have access to Tags portlet",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "404",
                    description = "Tag not found",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "500",
                    description = "Internal Server Error",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @JSONP
    @Path("/{nameOrId}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityRestTagView getTagsByNameOrId(@Context final HttpServletRequest request,
                                                       @Context final HttpServletResponse response,
                                                       @Parameter(description = "Tag name or UUID", required = true)
                                                       @PathParam("nameOrId") final String nameOrId,
                                                       @Parameter(description = "Site ID for name-based searches. If not provided, uses current site context with SYSTEM_HOST fallback")
                                                       @QueryParam("siteId") final String siteId) throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        
        Logger.debug(TagResource.class, () -> String.format(
            "User '%s' is requesting tag by name or ID '%s' with siteId '%s'", 
            user.getUserId(), nameOrId, siteId));
        
        Tag tag = null;
        if (isUUID(nameOrId)) {
            // Get by ID - no site resolution needed
            tag = Try.of(() -> tagAPI.getTagByTagId(nameOrId)).getOrNull();
        } else {
            // Get by name with site resolution
            final String resolvedSiteId = helper.getValidateSite(siteId, user, request);
            tag = Try.of(() -> tagAPI.getTagByNameAndHost(nameOrId, resolvedSiteId)).getOrNull();
            
            // If tag is not found in current site and we're not already checking SYSTEM_HOST, try SYSTEM_HOST as fallback
            if (tag == null && !Host.SYSTEM_HOST.equals(resolvedSiteId)) {
                Logger.debug(TagResource.class, () -> String.format(
                    "Tag '%s' not found in site '%s', trying SYSTEM_HOST fallback", nameOrId, resolvedSiteId));
                tag = Try.of(() -> tagAPI.getTagByNameAndHost(nameOrId, Host.SYSTEM_HOST)).getOrNull();
            }
        }
        
        if (tag == null) {
            Logger.warn(TagResource.class, String.format(
                "Tag not found: nameOrId='%s', siteId='%s'", nameOrId, siteId));
            throw new DoesNotExistException(String.format("Tag not found: %s", nameOrId));
        }
        
        final RestTag restTag = TagsResourceHelper.toRestTag(tag);
        return new ResponseEntityRestTagView(restTag);
    }

    /**
     * Deletes one or more Tags by ID in a single bulk operation. Missing IDs are skipped
     * (the operation is idempotent).
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param tagIds   List of tag IDs to delete.
     *
     * @return A {@link ResponseEntityBulkResultView} with success, skipped, and failure counts.
     */
    @Operation(
        operationId = "bulkDeleteTags",
        summary = "Bulk delete tags",
        description = "Deletes one or more tags by ID. Missing IDs are silently skipped — the operation is idempotent."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Bulk delete completed. Check successCount, skippedCount, and fails for details.",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityBulkResultView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Bad Request - invalid input",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - insufficient permissions to delete tags",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityBulkResultView bulkDelete(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @RequestBody(description = "List of tag IDs to delete", required = true,
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = String.class))))
            final List<String> tagIds) throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is bulk-deleting %d tag(s)", user.getUserId(), tagIds.size()));

        long successCount = 0;
        long skippedCount = 0;
        final List<FailedResultView> fails = new ArrayList<>();

        for (final String tagId : tagIds) {
            final Tag tag = Try.of(() -> tagAPI.getTagByTagId(tagId)).getOrNull();
            if (tag == null) {
                continue;
            }
            try {
                if (tagAPI.deleteTag(user, tag.getTagId())) {
                    successCount++;
                } else {
                    fails.add(new FailedResultView(tagId, String.format(
                            "User '%s' lacks permission to delete tag '%s'", user.getUserId(), tagId)));
                }
            } catch (Exception e) {
                Logger.error(TagResource.class, String.format("Failed to delete tag '%s': %s", tagId, e.getMessage()));
                fails.add(new FailedResultView(tagId, e.getMessage()));
            }
        }

        return new ResponseEntityBulkResultView(new BulkResultView(successCount, skippedCount, fails));
    }

    /**
     * Deletes a Tag based on its ID.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param tagId    The ID of the Tag to delete.
     *
     * @return A {@link ResponseEntityBooleanView} containing the result of the delete operation.
     */
    @Operation(
        operationId = "deleteTag",
        summary = "Delete tag",
        description = "Deletes a tag based on its ID. The tag must exist and the user must have appropriate permissions."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Tag deleted successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityBooleanView.class))),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - insufficient permissions to delete tags",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "Tag not found",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @JSONP
    @Path("/{tagId}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityBooleanView delete(@Context final HttpServletRequest request,
                                            @Context final HttpServletResponse response,
                                            @Parameter(description = "ID of the tag to delete", required = true) @PathParam("tagId") final String tagId) throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class,()->String.format("User '%s' is deleting tags by ID '%s'",user.getUserId(), tagId));
        final Tag tag = Try.of(() -> tagAPI.getTagByTagId(tagId)).getOrNull();
        if (null == tag) {

            final String errorMessage = Try.of(() -> LanguageUtil
                    .get(user.getLocale(), "tag.id.not.found", tagId))
                    .getOrElse(String.format("Tag with id %s wasn't found.",
                            tagId)); //fallback message
            Logger.error(TagResource.class, errorMessage);
            throw new DoesNotExistException(errorMessage);
        }

        if (!tagAPI.deleteTag(user, tagId)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to delete tag '%s'", user.getUserId(), tagId));
        }
        return new ResponseEntityBooleanView(true);
    }

    /**
     * Binds a Tag with a given inode. The lookup can be done via tag name or tag id. if the tag
     * name matches more than one tag, all the matching tags will be bound. So, if you want to be
     * more specific, provide the Tag ID instead of its name.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param nameOrId The name or ID of the Tag to link.
     * @param inode    The inode of the Tag to be linked.
     *
     * @return The {@link ResponseEntityTagInodesMapView} containing the list of linked Tags.
     */
    @Operation(
        operationId = "linkTagsToInode",
        summary = "Link tags to inode",
        description = "Binds tags with a given inode. Lookup can be done via tag name or ID. If tag name matches multiple tags, all matching tags will be bound. Use tag ID for specific binding."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Tags linked to inode successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityTagInodesMapView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Bad request - invalid tag name/ID or inode",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - insufficient permissions to link tags",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "Tag not found by the specified name or ID",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @PUT
    @JSONP
    @Path("/tag/{nameOrId}/inode/{inode}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityTagInodesMapView linkTagsAndInode(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Name or UUID of the tag to link", required = true) @PathParam("nameOrId") final String nameOrId,
            @Parameter(description = "Inode to link the tag(s) to", required = true) @PathParam("inode") final String inode) throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is linking Tag '%s' with inode '%s'",user.getUserId(), nameOrId, inode));
        if (!tagAPI.canEditTagInodes(user, inode)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to change the tags of this inode", user.getUserId()));
        }
        final List<Tag> tags = new ArrayList<>();
        if (isUUID(nameOrId)){

            Logger.debug(TagResource.class, () -> String.format("Trying to look up tag `%s` by name or id",nameOrId));
            final Tag tag = Try.of(()->tagAPI.getTagByTagId(nameOrId)).getOrNull();
            if(null != tag) {

               tags.add(tag);
            }
        } else {

            final List<Tag> tagsByName = Try.of(()->tagAPI.getTagsByName(nameOrId)).getOrNull();
            Logger.debug(TagResource.class, () -> String.format("There are `%d` tags found under `%s`",tagsByName.size(), nameOrId));
            tags.addAll(tagsByName);
        }

        if (tags.isEmpty()) {

            Logger.error(TagResource.class, String.format("No Tags as `%s` were found",nameOrId));
            throw new NotFoundException(String.format("No tags were found by the name or id '%s'", nameOrId));
        }
        final List<TagInode> tagInodes = new ArrayList<>();
        for (final Tag tag : tags) {
            tagInodes.add(tagAPI.addUserTagInode(tag, inode));
        }
        return new ResponseEntityTagInodesMapView(tagInodes);
    }

    /**
     * Retrieves all Tags associated to a given Inode.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param inode    The inode of the Tags to search for.
     *
     * @return The {@link ResponseEntityTagInodesMapView} containing the list of Tags that match the
     * specified Inode.
     */
    @Operation(
        operationId = "getTagsByInode",
        summary = "Get tags by inode",
        description = "Retrieves all tags associated with a given inode. Returns tag-inode relationships for the specified content. Needs READ permission on the content; for a user id, the same access as reading that user's tags."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Tags retrieved successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityTagInodesMapView.class))),
        @ApiResponse(responseCode = "400",
                    description = "Bad request - the user's access could not be resolved",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - no access to the Tags portlet, or no READ permission on the inode",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "No tags found for the specified inode",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @JSONP
    @Path("/inode/{inode}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityTagInodesMapView findTagsByInode(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Inode to retrieve tags for", required = true) @PathParam("inode") final String inode)
            throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is requesting tags by inode '%s'",user.getUserId(), inode));
        if (!tagAPI.canReadTagInodes(user, inode)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to see the tags of this inode", user.getUserId()));
        }
        final List<TagInode> tagInodes = Try.of(() -> tagAPI.getTagInodesByInode(inode)).getOrElse(List.of());
        if (tagInodes.isEmpty()) {
            Logger.error(TagResource.class, String.format(NO_TAGS_WERE_FOUND_BY_THE_INODE_S,inode));
            throw new NotFoundException(String.format(NO_TAGS_WERE_FOUND_BY_THE_INODE_S, inode));
        }

        return new ResponseEntityTagInodesMapView(tagInodes);
    }

    /**
     * Breaks the link between an inode and all its associated Tags.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param inode    The inode of the Tags to delete.
     *
     * @return A {@link ResponseEntityBooleanView} containing the result of the delete operation.
     */
    @Operation(
        operationId = "deleteTagInodeAssociations",
        summary = "Delete tag-inode associations",
        description = "Breaks the link between an inode and all its associated tags. Removes all tag associations for the specified content but does not delete the tags themselves."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                    description = "Tag-inode associations deleted successfully",
                    content = @Content(mediaType = "application/json",
                                      schema = @Schema(implementation = ResponseEntityBooleanView.class))),
        @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                    description = "Forbidden - insufficient permissions to modify tag associations",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "404",
                    description = "No tag associations found for the specified inode",
                    content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                    description = "Internal server error",
                    content = @Content(mediaType = "application/json"))
    })
    @DELETE
    @JSONP
    @Path("/inode/{inode}")
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    public ResponseEntityBooleanView deleteTagInodesByInode(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Inode to remove tag associations from", required = true) @PathParam("inode") final String inode) throws DotDataException {

        final InitDataObject initDataObject = getInitDataObject(request, response);
        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is deleting Tags by inode '%s'",user.getUserId(), inode));
        if (!tagAPI.canDeleteTagInodesByInode(user, inode)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to remove the tags of inode '%s'", user.getUserId(), inode));
        }
        final List<TagInode> tagInodes = Try.of(() -> tagAPI.getTagInodesByInode(inode))
                .getOrElse(List.of());
        if (tagInodes.isEmpty()) {
            Logger.error(TagResource.class, String.format(NO_TAGS_WERE_FOUND_BY_THE_INODE_S,inode));
            throw new NotFoundException(String.format(NO_TAGS_WERE_FOUND_BY_THE_INODE_S, inode));
        }

        if (!tagAPI.deleteTagInodesByInode(user, inode)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to remove the tags of inode '%s'", user.getUserId(), inode));
        }
        Logger.debug(TagResource.class, () -> String.format("Tags with inode '%s' were removed successfully",inode));

        return new ResponseEntityBooleanView(true);
    }

    /**
     * Checks that a user may see or change the tags of a user's profile, following
     * {@link TagAPI#canEditUserTags(User, String)}.
     *
     * @param user   the {@link User} making the request
     * @param userId id of the user whose tags are read or changed
     * @throws ForbiddenException if the user can't work with those tags
     * @throws DotDataException   if the user's portlet access can't be resolved
     */
    private void checkCanEditUserTags(final User user, final String userId) throws DotDataException {
        if (!tagAPI.canEditUserTags(user, userId)) {
            throw new ForbiddenException(String.format(
                    "User '%s' lacks permission to work with the tags of another user", user.getUserId()));
        }
    }

    /**
     * Creates the Initialization Data Object, which is in charge of providing the necessary
     * authentication data, parameters, and restriction mechanisms when an any method of this
     * endpoint is called by any user. For this specific scenario, this endpoint can only be used by
     * dotCMS Back-End users with access to the {@code Tags} portlet.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     *
     * @return The {@link InitDataObject} containing the authentication and request data.
     */
    private InitDataObject getInitDataObject(final HttpServletRequest request,
                                             final HttpServletResponse response) {
        return
                new WebResource.InitBuilder(webResource)
                        .requiredBackendUser(true)
                        .requiredFrontendUser(false)
                        .requestAndResponse(request, response)
                        .rejectWhenNoUser(true)
                        .requiredPortlet(PortletID.TAGS.toString())
                        .init();
    }

    /**
     * Imports Tags from a CSV file with detailed row-level error reporting.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param form     The {@link FormDataMultiPart} containing the CSV file.
     *
     * @return A {@link ResponseEntityTagOperationView} containing import statistics and detailed error information.
     *
     * @throws DotDataException     An error occurred when persisting Tag data.
     * @throws IOException          An error occurred when reading the CSV file.
     * @throws DotSecurityException The specified user does not have the required permissions to
     *                              perform this operation.
     */
    @Operation(
        operationId = "importTags",
        summary = "Import tags from CSV file",
        description = "Imports tags from a CSV file with row-level error reporting. Returns detailed statistics and error information for each failed row."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
                description = "Import completed with detailed results",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = ResponseEntityTagOperationView.class))),
        @ApiResponse(responseCode = "400",
                description = "Bad Request - Invalid file format or content",
                content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
                description = "Unauthorized - Authentication required",
                content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
                description = "Forbidden - User does not have access to Tags portlet",
                content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
                description = "Internal Server Error - Database or system error",
                content = @Content(mediaType = "application/json"))
    })
    @POST
    @Path("/import")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public final ResponseEntityTagOperationView importTags(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @RequestBody(description = TagImportFileSchema.DESCRIPTION,
                    required = true,
                    content = @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA,
                            schema = @Schema(implementation = TagImportFileSchema.class)))
            final FormDataMultiPart form
    ) throws DotDataException, IOException, DotSecurityException {
        final InitDataObject initDataObject = getInitDataObject(request, response);

        final User user = initDataObject.getUser();
        Logger.debug(TagResource.class, () -> String.format("User '%s' is importing Tags from CSV file.", user.getUserId()));

        // Get detailed import results
        final TagsResourceHelper.TagImportResult result = helper.importTags(form, user, request);

        // Build statistics map
        final Map<String, Object> stats = Map.of(
            "totalRows", result.totalRows,
            "successCount", result.successCount,
            "duplicateCount", result.duplicateCount,
            "failureCount", result.errors.size(),
            "success", result.errors.isEmpty()
        );

        Logger.info(TagResource.class, String.format(
            "Tag import completed for user '%s': %d total, %d success, %d errors",
            user.getUserId(), result.totalRows, result.successCount, result.errors.size()));

        // Return a detailed response with statistics and errors
        return new ResponseEntityTagOperationView(
            stats,
            List.copyOf(result.errors)
    );
    }

    /**
     * Exports tags to CSV or JSON format.
     * Supports the same filtering as the list endpoint.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     * @param format   The export format (csv or json).
     * @param global   Include global/system tags.
     * @param siteId   Filter by specific host/site.
     * @param filter   Tag name filter (LIKE search).
     *
     * @throws DotDataException     An error occurred when retrieving Tag data.
     * @throws DotSecurityException The specified user does not have the required permissions.
     */
    @Operation(
        operationId = "exportTags",
        summary = "Export tags",
        description = "Export tags to CSV or JSON format. Supports the same filtering as list/search endpoint with configurable export format."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
            description = "File download initiated with appropriate content type",
            content = {
                @Content(mediaType = "text/csv"),
                @Content(mediaType = "application/json")
            }),
        @ApiResponse(responseCode = "400",
            description = "Invalid parameters",
            content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "401",
            description = "Unauthorized - Authentication required",
            content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
            description = "Forbidden - Insufficient permissions",
            content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
            description = "Internal server error",
            content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/export")
    @NoCache
    @Produces({"text/csv", "application/json"})
    public Response exportTags(
        @Context final HttpServletRequest request,
        @Context final HttpServletResponse response,
        @Parameter(description = "Export format", example = "csv",
                   schema = @Schema(allowableValues = {"csv", "json"}))
        @QueryParam("format") @DefaultValue("csv") final String format,
        @Parameter(description = "Include global tags", example = "false")
        @QueryParam("global") @DefaultValue("false") final Boolean global,
        @Parameter(description = "Filter by specific host/site", example = "48190c8c-42c4-46af-8d1a-0cd5db894797")
        @QueryParam("siteId") final String siteId,
        @Parameter(description = "Tag name filter (LIKE search)", example = "market")
        @QueryParam("filter") final String filter
    ) throws DotDataException, DotSecurityException {

        // Initialize and validate
        final InitDataObject initData = getInitDataObject(request, response);
        final User user = initData.getUser();

        // Validate format parameter
        if (!"csv".equalsIgnoreCase(format) && !"json".equalsIgnoreCase(format)) {
            throw new BadRequestException("Export format must be either 'csv' or 'json'");
        }

        Logger.debug(this, () -> String.format(
            "User '%s' exporting tags with format=%s, filter=%s, siteId=%s, global=%s",
            user.getUserId(), format, filter, siteId, global));

        // Delegate to helper with all parameters
        return helper.exportTags(request, response, format, global, siteId, filter, user);
    }

    /**
     * Downloads a CSV template file for tag imports.
     * No parameters required.
     *
     * @param request  The current instance of the {@link HttpServletRequest}.
     * @param response The current instance of the {@link HttpServletResponse}.
     */
    @Operation(
        operationId = "downloadTagImportTemplate",
        summary = "Download tag import template",
        description = "Download a CSV template file with headers and example data for tag imports. No parameters required."
    )
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200",
            description = "CSV template file download",
            content = @Content(mediaType = "text/csv")),
        @ApiResponse(responseCode = "401",
            description = "Unauthorized - Authentication required",
            content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "403",
            description = "Forbidden - Insufficient permissions",
            content = @Content(mediaType = "application/json")),
        @ApiResponse(responseCode = "500",
            description = "Template generation error",
            content = @Content(mediaType = "application/json"))
    })
    @GET
    @Path("/export/template")
    @NoCache
    @Produces("text/csv")
    public Response downloadTemplate(
        @Context final HttpServletRequest request,
        @Context final HttpServletResponse response
    ) {

        // Ensure authenticated
        final InitDataObject initData = getInitDataObject(request, response);
        final User user = initData.getUser();

        Logger.debug(this, () -> String.format(
            "User '%s' downloading tag import template", user.getUserId()));

        return helper.downloadImportTemplate(response);
    }

}
