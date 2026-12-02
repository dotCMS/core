package com.dotcms.rest.api.v1.user;

import com.dotcms.api.web.WebSessionContext;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.exception.ExceptionUtil;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.EmptyHttpResponse;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.ErrorResponseHelper;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityMapView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.annotation.SwaggerCompliant;
import com.dotcms.rest.api.DotRestInstanceProvider;
import com.dotcms.rest.api.v1.authentication.IncorrectPasswordException;
import com.dotcms.rest.api.v1.authentication.ResponseUtil;
import com.dotcms.rest.api.v1.site.ResponseSiteVariablesEntityView;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.mapper.ExceptionMapperUtil;
import com.dotcms.util.PaginationUtil;
import com.dotcms.util.pagination.OrderDirection;
import com.dotcms.util.pagination.UserPaginator;
import com.dotmarketing.beans.Host;
import com.dotmarketing.beans.Identifier;
import com.dotmarketing.beans.Permission;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.ApiProvider;
import com.dotmarketing.business.LoginAsSession;
import com.dotmarketing.business.NoSuchUserException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.UserFirstNameException;
import com.dotmarketing.exception.UserLastNameException;
import com.dotmarketing.portlets.categories.model.Category;
import com.dotmarketing.portlets.containers.model.Container;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.links.model.Link;
import com.dotmarketing.portlets.rules.model.Rule;
import com.dotmarketing.portlets.structure.model.Structure;
import com.dotmarketing.portlets.templates.design.bean.TemplateLayout;
import com.dotmarketing.portlets.templates.model.Template;
import com.dotmarketing.util.ActivityLogger;
import com.dotmarketing.util.AdminLogger;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.PortalException;
import com.liferay.portal.SystemException;
import com.liferay.portal.auth.PrincipalThreadLocal;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PortalUtil;
import com.liferay.portal.util.WebKeys;
import com.liferay.util.LocaleUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.control.Try;
import org.glassfish.jersey.server.JSONP;

import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.PATCH;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.container.AsyncResponse;
import javax.ws.rs.container.Suspended;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.Serializable;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.lang.reflect.InvocationTargetException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.dotcms.util.CollectionsUtils.list;
import static com.dotmarketing.business.UserHelper.validateMaximumLength;

/**
 * This end-point provides access to information associated to dotCMS users.
 *
 * @author Geoff Granum
 * @version 3.5, 3.7
 * @since Mar 29, 2016
 *
 */
@Path("/v1/users")
@SwaggerCompliant(value = "Core authentication and user management APIs", batch = 1)
@Tag(name = "Users")
public class UserResource implements Serializable {

	public static final String USER_ID = "userID";
	public static final String USER_MSG = "User ";
	public static final String USER_WITH_USER_ID_MSG = "User with userId '";
	/** Item key carrying whether the User is a CMS Administrator; returned to Role administrators. */
	private static final String ADMIN_ITEM_KEY = "admin";
	/** Values of the {@code status} query parameter of {@link #filter}, declared once in {@code FilteringParams}. */
	private static final String STATUS_ACTIVE = UserAPI.FilteringParams.STATUS_ACTIVE;
	private static final String STATUS_INACTIVE = UserAPI.FilteringParams.STATUS_INACTIVE;
	/**
	 * The session attributes a Login As writes ({@link #updateLoginAsSessionInfo}, {@link #setImpersonatedUserSite}).
	 * {@link #loginAs} reads them before it starts, so a request that does not complete can put them back.
	 */
	private static final List<String> LOGIN_AS_SESSION_ATTRIBUTES = List.of(WebKeys.PRINCIPAL_USER_ID,
			LoginAsSession.SESSION_KEY, WebKeys.USER, WebKeys.USER_ID, com.dotmarketing.util.WebKeys.CURRENT_HOST,
			com.dotmarketing.util.WebKeys.CMS_SELECTED_HOST_ID);
	private final WebResource webResource;
	private final UserAPI userAPI;
	private final HostAPI siteAPI;
	private final UserResourceHelper helper;
	private final ErrorResponseHelper errorHelper;
	private final PaginationUtil paginationUtil;
	private final RoleAPI roleAPI;

	/**
	 * CDI constructor for dependency injection.
	 */
	@Inject
	public UserResource() {
		this(new WebResource(new ApiProvider()), UserResourceHelper.getInstance(),
				new PaginationUtil(new UserPaginator()), new DotRestInstanceProvider()
																 .setUserAPI(APILocator.getUserAPI())
																 .setHostAPI(APILocator.getHostAPI())
																 .setRoleAPI(APILocator.getRoleAPI())
																 .setErrorHelper(ErrorResponseHelper.INSTANCE));
	}

	/**
	 * Full test constructor with all dependencies.
	 * Contains the main initialization logic.
	 */
	@VisibleForTesting
	protected UserResource(final WebResource webResource, final UserResourceHelper userHelper,
						   PaginationUtil paginationUtil, final DotRestInstanceProvider instanceProvider) {
		this.webResource = webResource;
		this.helper = userHelper;
		this.paginationUtil = paginationUtil;
		this.userAPI = instanceProvider.getUserAPI();
		this.siteAPI = instanceProvider.getHostAPI();
		this.errorHelper = instanceProvider.getErrorHelper();
		this.roleAPI = instanceProvider.getRoleAPI();
	}

	@Operation(
		operationId = "getCurrentUser",
		summary = "Get current user",
		description = "Returns information about the currently authenticated user"
	)
	@io.swagger.v3.oas.annotations.responses.ApiResponses(value = {
		@ApiResponse(responseCode = "200",
					description = "Current user information retrieved successfully",
					content = @Content(mediaType = "application/json",
									  schema = @Schema(implementation = RestUser.class))),
		@ApiResponse(responseCode = "401",
					description = "Unauthorized - authentication required",
					content = @Content(mediaType = "application/json")),
		@ApiResponse(responseCode = "400",
					description = "Bad request - could not provide current user",
					content = @Content(mediaType = "application/json"))
	})
	@GET
	@JSONP
	@Path("/current")
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	public RestUser self(@Context final  HttpServletRequest request, final @Context HttpServletResponse response) {

		final User user = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init().getUser();

		final RestUser.Builder currentUser = new RestUser.Builder();

		if(user != null) {
			try {
				final Role role = APILocator.getRoleAPI().getUserRole(user);

				currentUser.userId(user.getUserId())
						.givenName(user.getFirstName())
						.email(user.getEmailAddress())
						.surname(user.getLastName())
						.roleId(role.getId());

				final Role loginAsRole = APILocator.getRoleAPI().loadRoleByKey(Role.LOGIN_AS);
				if (null != loginAsRole) {

					currentUser.loginAs(APILocator.getRoleAPI().doesUserHaveRole(user, loginAsRole));
				}

				currentUser.admin(user.isAdmin());
			} catch (final DotDataException e) {
				Logger.error(this, "Could not provide current user: " + e.getMessage(), e);
				throw new BadRequestException("Could not provide current user.");
			}
		}

		return currentUser.build();
	}

	/**
	 * Updates information from the specified User. This REST Endpoint allows Users to update their own information.
	 * <p>Use example:</p>
	 * <pre>
	 *     {@code PUT} - Auth Required - http://localhost:8080/api/v1/users/current
	 * </pre>
	 * <pre>
	 *     {
	 *     		"currentPassword":"oldpass2",
	 *     		"email":"myemail@dotcms.com",
	 *     		"givenName":"Test",
	 *     		"surname":"User",
	 *     		"userId":"user-7fcb5d28-a921-4a96-b7b6-8d1730795e27",
	 *     		"newPassword":"newpasswd5"
	 *     	}
	 * </pre>
	 *
	 * @param httpServletRequest  The current {@link HttpServletRequest} instance.
	 * @param httpServletResponse The current {@link HttpServletResponse} instance.
	 * @param updateUserForm      The {@link UpdateCurrentUserForm} containing the User's information.
	 *
	 * @return The JSON response with the result of the User update process.
	 *
	 * @throws Exception Different response status codes can be returned when invalid User data is submitted. For
	 * example:
	 *                   <ul>
	 *                       <li>Invalid User's first or last name.</li>
	 *                       <li>User not having the required permissions to perform this action.</li>
	 *                       <li>User not found.</li>
	 *                       <li>Invalid User's current or new password.</li>
	 *                       <li>Generic error from server.</li>
	 *                   </ul>
	 */
	@Operation(
	    operationId = "updateCurrentUser",
	    summary = "Update current user",
	    description = "Updates information for the currently authenticated user. May require reauthentication if critical fields are changed."
	)
	@ApiResponses(value = {
	    @ApiResponse(responseCode = "200",
	                description = "User information updated successfully",
	                content = @Content(mediaType = "application/json",
	                                  schema = @Schema(implementation = ResponseEntityUserUpdateView.class))),
	    @ApiResponse(responseCode = "400",
	                description = "Bad request - invalid user data or password requirements",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "401",
	                description = "Unauthorized - authentication required",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "500",
	                description = "Internal server error",
	                content = @Content(mediaType = "application/json"))
	})
	@PUT
	@JSONP
	@Path("/current")
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public final Response updateCurrent(@Context final HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse,
								 @io.swagger.v3.oas.annotations.parameters.RequestBody(
								         description = "Current user update data including personal information and password changes",
								         required = true,
								         content = @Content(schema = @Schema(implementation = UpdateCurrentUserForm.class)))
								 final UpdateCurrentUserForm updateUserForm) throws DotDataException {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		Response response;
		final String date = DateUtil.getCurrentDate();
		final User userToUpdated;
		Locale locale = LocaleUtil.getLocale(httpServletRequest);
		final Locale systemLocale = this.userAPI.getSystemUser().getLocale();
		Map<String, Object> userMap = Collections.EMPTY_MAP;

		this.helper.log("Updating User", "Date: " + date + "; "
				+ "User:" + modUser.getUserId());

		try {

			if (null == locale) {
				locale = modUser.getLocale();
			}

			userToUpdated = this.helper.updateUser(updateUserForm, modUser, httpServletRequest, locale);
			this.helper.log("User Updated", "Date: " + date + "; "+ "User:" + modUser.getUserId());

			boolean reAuthenticationRequired =  null != updateUserForm.getNewPassword();

			if (!reAuthenticationRequired) { // if re authentication is not required, sent the current changed user
				userMap = userToUpdated.toMap();
			}

			response = Response.ok(new ResponseEntityView<>(Map.of(USER_ID, userToUpdated.getUserId(),
					"reauthenticate", reAuthenticationRequired, "user", userMap))).build(); // 200
		} catch (final UserFirstNameException e) {

			this.helper.log("Error Updating User. Invalid First Name", "Date: " + date + ";  "+ "User:" + modUser.getUserId());
			response = this.errorHelper.getErrorResponse(Response.Status.BAD_REQUEST, locale, "User-Info-Save-First-Name-Failed");
		} catch (final UserLastNameException e) {

			this.helper.log("Error Updating User. Invalid Last Name", "Date: " + date + ";  "+ "User:" + modUser.getUserId());
			response = this.errorHelper.getErrorResponse(Response.Status.BAD_REQUEST, locale, "User-Info-Save-Last-Name-Failed");
		} catch (final DotSecurityException e) {

			this.helper.log("Error Updating User. "+e.getMessage(), "Date: " + date + ";  "+ "User:" + modUser.getUserId());
			response = this.errorHelper.getErrorResponse(Response.Status.UNAUTHORIZED, locale, "User-Doesnot-Have-Permission");
		} catch (final NoSuchUserException e) {

			this.helper.log("Error Updating User. "+e.getMessage(), "Date: " + date + ";  "+ "User:" + modUser.getUserId());
			response = this.errorHelper.getErrorResponse(Response.Status.NOT_FOUND, locale, "User-Not-Found");
		} catch (final DotDataException | IncorrectPasswordException e) {
			if (UtilMethods.isSet(e.getMessageKey())) {
				this.helper.log("Error Updating User. " + e.getFormattedMessage(systemLocale), "Date: " + date + ";  "+ "User:" + modUser.getUserId());
				response = this.errorHelper.getErrorResponse(Response.Status.BAD_REQUEST, locale, e.getMessageKey());
			} else{
				this.helper.log("Error Updating User. " + e.getMessage(), "Date: " + date + ";  "+ "User:" + modUser.getUserId());
				response = ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
			}
		} catch (final Exception e) {
			this.helper.log("Error Updating User. "+e.getMessage(), "Date: " + date + ";  "+ "User:" + modUser.getUserId());
			response = ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}

		return response;
	} // update.

	/**
	 * Returns a list of dotCMS users based on the specified search criteria. Depending on the filtering values, 2
	 * types of results can be returned:
	 * <ol>
	 * 		<li>If both the {@code assetInode} and {@code permission} parameters <b>ARE specified</b>, this method will
	 * 		return a list of users that have the specified permission type on the specified asset Inode, and match the
	 * 		remaining filtering parameters as well.</li>
	 * 		<li>If either the {@code assetInode} or {@code permission} parameters <b>ARE NOT specified</b>, this method
	 * 		will return a list of users based on the remaining filtering parameters.</li>
	 * </ol>
	 * <p>
	 * The parameters for this REST call are optional -- they have their respective fallback values -- and are as
	 * follows:
	 * <ul>
	 * 		<li>{@code assetInode}</li>
	 * 		<li>{@code permission}</li>
	 * 		<li>{@code query}</li>
	 * 		<li>{@code page}</li>
	 * 		<li>{@code per_page}</li>
	 * 		<li>{@code includeAnonymous}</li>
	 * 		<li>{@code includeDefault}</li>
	 * 		<li>{@code roleKey}</li>
	 * </ul>
	 * <p>
	 * Example #1:
	 * <pre>
	 * http://localhost:8080/api/v1/users/filter?page=0&per_page=30&includeAnonymous=true&includeDefault=true
	 * </pre>
	 * <p>
	 * Example #2:
	 * <pre>
	 * http://localhost:8080/api/v1/users/filter?assetInode=6e13c345-4599-49d0-aa47-6a7e59245247&permission=1&query=John&page=0&per_page=10&includeAnonymous=false
	 * </pre>
	 *
	 * @param request          The current instance of the {@link HttpServletRequest}.
	 * @param response         The current instance of the {@link HttpServletResponse}.
	 * @param filter           Allows you to filter Users by their user ID, first name, last name, email address, or
	 *                         full name -- or parts of any of them, case-insensitively.
	 * @param page             The results page or offset, for pagination purposes.
	 * @param perPage          The size of the results page, for pagination purposes.
	 * @param orderBy          The column name that will be used to sort the paginated results. For reference, please
	 *                         check {@link SQLUtil #ORDERBY_WHITELIST(private method in SQLUtil)}.
	 * @param direction        The sorting direction for the results: {@code "ASC"} or {@code "DESC"}
	 * @param includeAnonymous If the Anonymous User must be included in the results, set this to {@code true}.
	 * @param includeDefault   If the Default User must be included in the results, set this to {@code true}.
	 * @param assetInode       The Inode of a specific asset, if you're querying Users that have a specific permission
	 *                         on it. That query cannot filter by role or status, so {@code roleKey}, {@code roleId}
	 *                         and {@code status} are rejected (400) when it is set.
	 * @param permission       The permission type that Users may have on the previous asset.
	 * @param roleKeys         Optional Role keys -- repeatable and/or comma-separated -- that restrict the results to
	 *                         Users holding any of them, e.g. {@code roleKey=DOTCMS_BACK_END_USER}. Keys are matched
	 *                         exactly. Filtering by role reveals who holds it, so it takes the same privilege as
	 *                         {@code includeRoles}; otherwise 403.
	 * @param roleIds          Optional Role IDs -- repeatable and/or comma-separated -- combined with {@code roleKeys}
	 *                         to restrict the results to Users directly holding any of them, e.g.
	 *                         {@code roleId=892ab105-f212-407f-8fb4-58ec59310a5e}. Unlike keys, IDs also reach Roles
	 *                         created without a key. Requires the same privilege as {@code includeRoles}; otherwise
	 *                         403.
	 * @param includeRoles     Opt-in flag. When {@code true}, every returned User carries a {@code roles} list with
	 *                         its <b>directly assigned</b> Roles -- inherited Roles and the User's personal Role are
	 *                         excluded -- as {@code {id, name, roleKey}} entries. Defaults to {@code false}, in which
	 *                         case the response is identical to the one returned before this flag existed. Reading
	 *                         role membership requires the same privilege as {@code GET /v1/roles/users/{id}}: CMS
	 *                         Administrator, or access to both the Roles and the Users portlets; otherwise 403.
	 *                         <p>Each item's {@code admin} flag (whether the User is a CMS Administrator) is only
	 *                         returned to callers with that same privilege; for anyone else the key is left out.</p>
	 * @param status           Optional account status the results are restricted to: {@code active} (can sign in)
	 *                         or {@code inactive} (deactivated), in any letter case. Omitted or blank, both are
	 *                         returned, as before this parameter existed. Requires being a CMS Administrator or
	 *                         having the Users portlet -- the callers who already see each item's {@code active}
	 *                         flag; otherwise 403, whatever the value.
	 *
	 * @return A {@link Response} containing the list of dotCMS users that match the filtering criteria.
	 *
	 * @throws ForbiddenException  If {@code includeRoles}, a {@code roleKey} or a {@code roleId} is requested without
	 *                             the privilege described above, or a {@code status} by a user who is neither a CMS
	 *                             Administrator nor has the Users portlet.
	 * @throws BadRequestException If a {@code roleKey} or {@code roleId} matches no Role, {@code status} is neither
	 *                             {@code active} nor {@code inactive}, or {@code roleKey}, {@code roleId} or
	 *                             {@code status} is sent together with {@code assetinode}/{@code permission}.
	 * @throws DotDataException    An error occurred when resolving the User's portlet access.
	 */
	@Operation(
		operationId = "filterUsers",
		summary = "Filter users",
		description = "Returns a list of dotCMS users based on specified search criteria with pagination support. "
				+ "Each item is the user's data map. CMS Administrators and users with access to the Users portlet "
				+ "receive the complete map; any other back-end user receives only the directory fields of each user "
				+ "(`userId`, `id`, `firstName`, `lastName`, `fullName`, `name`, `emailAddress`, `emailaddress`, "
				+ "`gravitar`, `type`). When `includeRoles=true` is passed, each item additionally "
				+ "carries a `roles` array listing the user's directly assigned roles as `{id, name, roleKey}` "
				+ "objects (`roleKey` may be null for roles created without a key); roles held through the role "
				+ "hierarchy and the user's personal role are not included. Requesting roles requires being a CMS "
				+ "Administrator or having access to both the Roles and Users portlets (403 otherwise). Without the "
				+ "flag the payload is unchanged. Results can be restricted to users directly holding any of the "
				+ "given roles through `roleKey` and/or `roleId`; filtering by role requires that same privilege. The "
				+ "`admin` flag on each item is only returned to callers with that same privilege; for anyone else "
				+ "it is left out. Results can also be restricted by account status through `status` (`active` or "
				+ "`inactive`); filtering by status requires being a CMS Administrator or having the Users portlet."
	)
	@io.swagger.v3.oas.annotations.responses.ApiResponses(value = {
		@ApiResponse(responseCode = "200",
					description = "Users retrieved successfully",
					content = @Content(mediaType = "application/json",
									  schema = @Schema(implementation = ResponseEntityListUserView.class))),
		@ApiResponse(responseCode = "400",
					description = "Bad request - a provided roleKey or roleId does not match any existing Role, or status is neither active nor inactive, or roleKey/roleId/status is combined with assetinode/permission",
					content = @Content(mediaType = "application/json")),
		@ApiResponse(responseCode = "401",
					description = "Unauthorized - authentication required",
					content = @Content(mediaType = "application/json")),
		@ApiResponse(responseCode = "403",
					description = "Forbidden - insufficient permissions, or includeRoles=true / a role filter requested without CMS Administrator / Roles+Users portlet access, or a status filter requested without CMS Administrator / Users portlet access",
					content = @Content(mediaType = "application/json"))
	})
	@GET
	@JSONP
	@Path("/filter")
	@NoCache
	@Produces({ MediaType.APPLICATION_JSON })
	public Response filter(@Context final HttpServletRequest request, @Context final HttpServletResponse response,
						   @Parameter(description = "Filter users by user ID, first name, last name, email address, or full name -- or parts of any of them") @QueryParam(UserPaginator.QUERY_PARAM) final String filter,
						   @Parameter(description = "Page number for pagination") @DefaultValue("0") @QueryParam(PaginationUtil.PAGE) final int page,
						   @Parameter(description = "Number of items per page") @DefaultValue("40") @QueryParam(PaginationUtil.PER_PAGE) final int perPage,
						   @Parameter(description = "Field to sort by. Supported: `firstName` (ties broken by last name), `emailAddress`, `lastLoginDate` (users without a recorded login sort last). Unsupported values fall back to the default order (full name ascending)") @QueryParam(PaginationUtil.ORDER_BY) String orderBy,
						   @Parameter(description = "Sorting direction: ASC or DESC") @DefaultValue("ASC") @QueryParam(PaginationUtil.DIRECTION) String direction,
						   @Parameter(description = "Include anonymous user in results") @QueryParam(UserPaginator.INCLUDE_ANONYMOUS) boolean includeAnonymous,
						   @Parameter(description = "Include default user in results") @QueryParam(UserPaginator.INCLUDE_DEFAULT) boolean includeDefault,
						   @Parameter(description = "Asset inode for permission-based filtering: with `permission`, lists the users who hold that permission on the asset. Cannot be combined with `roleKey`, `roleId` or `status` (400)") @QueryParam(UserPaginator.ASSET_INODE_PARAM) String assetInode,
						   @Parameter(description = "Permission type for asset-based filtering") @QueryParam(UserPaginator.PERMISSION_PARAM) int permission,
						   @Parameter(description = "Role key(s) to restrict results to users holding any of them; repeatable and/or comma-separated, e.g. roleKey=DOTCMS_BACK_END_USER (exact match). Requires CMS Administrator or Roles+Users portlet access (403 otherwise)") @QueryParam(UserPaginator.ROLE_KEY_PARAM) final List<String> roleKeys,
						   @Parameter(description = "Role ID(s) to restrict results to users directly holding any of them, combined with roleKey; repeatable and/or comma-separated. Also matches roles created without a key. Requires CMS Administrator or Roles+Users portlet access (403 otherwise)") @QueryParam(UserPaginator.ROLE_ID_PARAM) final List<String> roleIds,
						   @Parameter(description = "When true, each user carries a `roles` array of its directly assigned roles as {id, name, roleKey}; inherited roles and the user's personal role are excluded. Requires CMS Administrator or Roles+Users portlet access (403 otherwise). Defaults to false (payload unchanged)") @DefaultValue("false") @QueryParam(UserPaginator.INCLUDE_ROLES_PARAM) final boolean includeRoles,
						   @Parameter(description = "Restrict results to users with this account status: `active` (can sign in) or `inactive` (deactivated), case-insensitive. Omit to include both. Requires CMS Administrator or Users portlet access (403 otherwise); any other value returns 400", schema = @Schema(type = "string", allowableValues = {UserAPI.FilteringParams.STATUS_ACTIVE, UserAPI.FilteringParams.STATUS_INACTIVE})) @QueryParam(UserAPI.FilteringParams.STATUS_PARAM) final String status)
			throws DotDataException {
		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init();

		final Map<String, Object> extraParams = new HashMap<>();
		extraParams.put(UserPaginator.ASSET_INODE_PARAM, assetInode);
		extraParams.put(UserPaginator.PERMISSION_PARAM, permission);
		extraParams.put(UserAPI.FilteringParams.INCLUDE_ANONYMOUS_PARAM, includeAnonymous);
		extraParams.put(UserAPI.FilteringParams.INCLUDE_DEFAULT_PARAM, includeDefault);
		extraParams.put(UserAPI.FilteringParams.ORDER_BY_PARAM, orderBy);

		final User user = initData.getUser();
		final boolean roleAdministrator = this.isRoleAdministrator(user);
		final List<String> requestedRoleKeys = splitValues(roleKeys);
		final List<String> requestedRoleIds = splitValues(roleIds);
		// Authorization is checked before the roles are loaded
		if (!requestedRoleKeys.isEmpty() || !requestedRoleIds.isEmpty()) {
			// Filtering by role reveals who holds it: same privilege as includeRoles
			requireRoleAdministrator(user, roleAdministrator, "filter users by role");
			rejectWithAssetPermissionQuery(assetInode, "roleKey/roleId");
		}
		final List<Role> roles = new ArrayList<>(this.resolveRoleKeys(requestedRoleKeys));
		roles.addAll(this.resolveRoleIds(requestedRoleIds));
		if (UtilMethods.isSet(roles)) {
			extraParams.put(UserPaginator.ROLES_PARAM, roles);
		}
		// Only set when requested: extra params are echoed into the Link header, and the default response must stay
		// identical to the pre-flag one
		if (includeRoles) {
			// Same privilege as GET /v1/roles/users/{id}: role membership is not visible to every back-end user
			requireRoleAdministrator(user, roleAdministrator, "read user roles");
			extraParams.put(UserPaginator.INCLUDE_ROLES_PARAM, true);
		}

		// Only set when requested, so the Link header of every other caller stays the same; stored as the normalized
		// query value under the query parameter's name, so the Link header's page URLs keep the filter
		// Absent or blank means no status filter; any other text, the word "null" included, is validated below
		if (status != null && !status.isBlank()) {
			// Authorization before the value, so a caller without the privilege gets 403 whatever it sends. The
			// privilege is the one that already shows each item's active flag (UserPaginator#canReadFullProfile), so
			// the filter never tells a caller which accounts are inactive when the list would not
			requireUsersPortletOrAdministrator(user, "filter users by status");
			rejectWithAssetPermissionQuery(assetInode, "status");
			extraParams.put(UserAPI.FilteringParams.STATUS_PARAM, parseStatus(status));
		}

		// Validated last so an invalid direction never changes the status a rejected request already gets above.
		// UserPaginator reads ordering from the FilteringParams keys, not from the PaginationUtil orderBy/direction
		// arguments, so the direction is passed here too (same wiring as RoleResource#loadUsersByRoleId).
		final OrderDirection orderDirection = OrderDirection.valueOf(direction);
		extraParams.put(UserAPI.FilteringParams.ORDER_DIRECTION_PARAM, UserAPI.FilteringParams.sqlDirection(orderDirection));
		// Applied to the items rather than passed as an extra param, so the Link header stays the same for every caller
		final Function<PaginatedArrayList<Map<String, Object>>, PaginatedArrayList<Map<String, Object>>> itemsFunction =
				roleAdministrator ? null : UserResource::withoutAdminFlag;
		return this.paginationUtil.getPage(request, user, filter, page, perPage, orderBy, orderDirection, extraParams,
				itemsFunction);
	}

	/**
	 * Rejects the request unless the user is a CMS Administrator or has the Users portlet, recording the refusal in
	 * the security log.
	 *
	 * @param user   The user making the request.
	 * @param action What the user tried to do, for the log and the error message.
	 *
	 * @throws ForbiddenException If the user is neither a CMS Administrator nor has the Users portlet.
	 * @throws DotDataException   If the user's portlet access cannot be read.
	 */
	private static void requireUsersPortletOrAdministrator(final User user, final String action)
			throws DotDataException {
		if (!user.isAdmin() && !APILocator.getLayoutAPI().doesUserHaveAccessToUsersPortlet(user)) {
			final String message = USER_MSG + user.getUserId() + " must be a CMS Administrator or have the Users portlet to "
					+ action;
			SecurityLogger.logInfo(UserResource.class, message);
			throw new ForbiddenException(message);
		}
	}

	/**
	 * Rejects a list filter sent together with {@code assetinode}/{@code permission}. With those two parameters
	 * {@link UserPaginator} answers "users with this permission on this asset" through a different query that
	 * cannot filter by role or status, so the rows would ignore the filter while the total applied it. The
	 * condition matches the paginator's: the asset-permission query runs whenever {@code assetinode} is sent.
	 *
	 * @param assetInode The {@code assetinode} query parameter, or {@code null} when absent.
	 * @param filterName The list filter that was sent with it, for the error message.
	 *
	 * @throws BadRequestException If {@code assetinode} is present.
	 */
	private static void rejectWithAssetPermissionQuery(final String assetInode, final String filterName) {
		if (null != assetInode) {
			throw new BadRequestException(String.format(
					"The %s filter cannot be combined with assetinode/permission", filterName));
		}
	}

	/**
	 * Validates the {@code status} query parameter of {@link #filter} and normalizes its letter case.
	 *
	 * @param status {@code active} or {@code inactive}, in any letter case.
	 *
	 * @return {@code "active"} or {@code "inactive"}, lower case.
	 *
	 * @throws BadRequestException If the value is neither.
	 */
	private static String parseStatus(final String status) {
		final String value = status.trim();
		if (STATUS_ACTIVE.equalsIgnoreCase(value)) {
			return STATUS_ACTIVE;
		}
		if (STATUS_INACTIVE.equalsIgnoreCase(value)) {
			return STATUS_INACTIVE;
		}
		// The rejected value is not echoed back
		throw new BadRequestException(String.format("Invalid status: allowed values are '%s' and '%s'",
				STATUS_ACTIVE, STATUS_INACTIVE));
	}

	/**
	 * Removes the {@code admin} flag from every paginated User item, for callers who are not Role administrators.
	 *
	 * @param items The paginated User items, modified in place.
	 *
	 * @return The same items, without the {@code admin} key.
	 */
	private static PaginatedArrayList<Map<String, Object>> withoutAdminFlag(
			final PaginatedArrayList<Map<String, Object>> items) {
		items.forEach(item -> item.remove(ADMIN_ITEM_KEY));
		return items;
	}

	/**
	 * Tells whether the given User may administer Roles and Users: a CMS Administrator, or a User with access to
	 * both a Roles screen ({@code roles} or {@code roles-legacy}) and a Users screen ({@code users} or
	 * {@code users-legacy}). The rule itself lives in {@link com.dotmarketing.business.RoleAPI#canReadRoleMembership(User)},
	 * which {@code GET /v1/roles/users/{userIdOrEmail}} and the legacy DWR role listings apply too, so the
	 * screens can never disagree about who may read role membership.
	 *
	 * @param user The calling {@link User}.
	 *
	 * @return {@code true} if the User is a Role administrator.
	 *
	 * @throws DotDataException An error occurred when resolving the User's portlet access.
	 */
	private boolean isRoleAdministrator(final User user) throws DotDataException {
		return user.isAdmin() || APILocator.getRoleAPI().canReadRoleMembership(user);
	}

	/**
	 * Rejects the request with a 403 unless the calling User is a Role administrator, as computed by
	 * {@link #isRoleAdministrator(User)}. The denial is recorded in the security log.
	 *
	 * @param user               The calling {@link User}.
	 * @param roleAdministrator  Whether that User is a Role administrator.
	 * @param action             What the User asked to do, used in the log and error message (e.g. "read user roles").
	 *
	 * @throws ForbiddenException If the User is not a Role administrator.
	 */
	private static void requireRoleAdministrator(final User user, final boolean roleAdministrator,
												 final String action) {
		if (!roleAdministrator) {
			final String message = USER_MSG + user.getUserId() + " does not have permissions to " + action;
			SecurityLogger.logInfo(UserResource.class, message);
			throw new ForbiddenException(message);
		}
	}

	/**
	 * Flattens a repeatable query parameter whose entries may themselves be comma-separated lists, dropping blank
	 * values.
	 *
	 * @param values The raw query parameter values, potentially {@code null}.
	 *
	 * @return The individual trimmed values, or an empty list if none were provided.
	 */
	private static List<String> splitValues(final List<String> values) {
		if (!UtilMethods.isSet(values)) {
			return List.of();
		}
		return values.stream()
				.filter(Objects::nonNull)
				.flatMap(value -> Arrays.stream(value.split(",")))
				.map(String::trim)
				.filter(UtilMethods::isSet)
				.collect(Collectors.toList());
	}

	/**
	 * Resolves the requested Role keys into the {@link Role} objects expected by the
	 * {@link UserPaginator#ROLES_PARAM} parameter.
	 *
	 * @param roleKeys The individual Role keys provided by the caller, potentially empty.
	 *
	 * @return The list of resolved {@link Role} objects, or an empty list if no keys were provided.
	 *
	 * @throws BadRequestException If any of the provided keys does not match an existing Role.
	 */
	private List<Role> resolveRoleKeys(final List<String> roleKeys) {
		return roleKeys.stream()
				.map(roleKey -> {
					final Role role = Try.of(() -> this.roleAPI.loadRoleByKey(roleKey))
							.getOrElseThrow(DotRuntimeException::new);
					if (null == role || !UtilMethods.isSet(role.getId())) {
						throw new BadRequestException(String.format("Role with key '%s' was not found", roleKey));
					}
					return role;
				}).collect(Collectors.toList());
	}

	/**
	 * Resolves the requested Role IDs into the {@link Role} objects expected by the
	 * {@link UserPaginator#ROLES_PARAM} parameter.
	 *
	 * @param roleIds The individual Role IDs provided by the caller, potentially empty.
	 *
	 * @return The list of resolved {@link Role} objects, or an empty list if no IDs were provided.
	 *
	 * @throws BadRequestException If any of the provided IDs does not match an existing Role.
	 */
	private List<Role> resolveRoleIds(final List<String> roleIds) {
		return roleIds.stream()
				.map(roleId -> {
					final Role role = Try.of(() -> this.roleAPI.loadRoleById(roleId))
							.getOrElseThrow(DotRuntimeException::new);
					if (null == role || !UtilMethods.isSet(role.getId())) {
						throw new BadRequestException(String.format("Role with id '%s' was not found", roleId));
					}
					return role;
				}).collect(Collectors.toList());
	}

    /**
     * Returns a single user
     * Only admin user can retrieve someone else user
     * @param request          The current instance of the {@link HttpServletRequest}.
     * @param response         The current instance of the {@link HttpServletResponse}.
     * @param filter           Allows you to filter Users by their full name or parts of it.
     * @param page             The results page or offset, for pagination purposes.
     * @param perPage          The size of the results page, for pagination purposes.
     * @param orderBy          The column name that will be used to sort the paginated results. For reference, please
     *                         check {@link SQLUtil #ORDERBY_WHITELIST(private method in SQLUtil)}.
     * @param direction        The sorting direction for the results: {@code "ASC"} or {@code "DESC"}
     * @param includeAnonymous If the Anonymous User must be included in the results, set this to {@code true}.
     * @param includeDefault   If the Default User must be included in the results, set this to {@code true}.
     * @param assetInode       The Inode of a specific asset, if you're querying Users that have a specific permission
     *                         on it.
     * @param permission       The permission type that Users may have on the previous asset.
     *
     * @return A {@link Response} containing the list of dotCMS users that match the filtering criteria.
     */
    @Operation(
            operationId = "findUser",
            summary = "Find an user",
            description = "Returns an user"
    )
    @io.swagger.v3.oas.annotations.responses.ApiResponses(value = {
            @ApiResponse(responseCode = "200",
                    description = "User retrieved successfully",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResponseUserMapEntityView.class))),
            @ApiResponse(responseCode = "401",
                    description = "Unauthorized - authentication required",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(responseCode = "403",
                    description = "Forbidden - insufficient permissions",
                    content = @Content(mediaType = "application/json"))
    })
    @GET
    @JSONP
    @Path("/{userId}")
    @NoCache
    @Produces({ MediaType.APPLICATION_JSON })
    public ResponseUserMapEntityView findUserById(@Context final HttpServletRequest request,
                           @Context final HttpServletResponse response,
                           @PathParam("userId") @Parameter(
                                   required = true,
                                   description = "Identifier of user to retrieve",
                                   schema = @Schema(type = "string")
                           ) final String userId
        ) throws DotDataException, DotSecurityException, InvocationTargetException, IllegalAccessException, NoSuchMethodException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        final User modUser = initData.getUser();

        Logger.debug(this, ()-> "Finding the user by id: " + userId);
        final boolean isRoleAdministrator = this.isRoleAdministrator(modUser);

        if (isRoleAdministrator) {

            try {
                final User user = this.userAPI.loadUserById(userId);
                final Role role = APILocator.getRoleAPI().getUserRole(user);

                return new ResponseUserMapEntityView(Map.of(USER_ID, user.getUserId(),
                        "user", user.toMap(), "roleId", role.getId())); // 200
            } catch (NoSuchUserException e) {

                throw new DoesNotExistException("User " + userId + " does not exist", e);
            }
        }

        final String message = USER_MSG + modUser.getUserId() + " does not have permissions to retrieve users";
        Logger.error(this, message);
        throw new ForbiddenException(message);
    }

	/**
	 * Starts a Login As: the caller's session acts as the requested user until Logout As. The security log records
	 * that the caller logged in as the user only once the Login As completes. A request that is refused or fails
	 * leaves the session as it found it, so a Login As that was already active stays active and Logout As keeps
	 * working.
	 *
	 * @param request      The current {@link HttpServletRequest}.
	 * @param httpResponse The current {@link HttpServletResponse}.
	 * @param loginAsForm  The id of the user to log in as and, when that user is an administrator, the caller's
	 *                     password.
	 *
	 * @return 200 with {@code loginAs: true} when it completes; 200 with {@code loginAs: false} and an error key when
	 * it is refused for a reason the UI shows; 400, 401, 403 or 500 otherwise.
	 *
	 * @throws Exception If the request cannot be initialized.
	 */
	@Operation(
	    operationId = "loginAsUser",
	    summary = "Login as user",
	    description = "Performs user impersonation via the 'Login As' feature, allowing administrators to simulate another user's session"
	)
	@ApiResponses(value = {
	    @ApiResponse(responseCode = "200",
	                description = "Login as operation successful",
	                content = @Content(mediaType = "application/json",
	                                  schema = @Schema(implementation = ResponseEntityLoginAsView.class))),
	    @ApiResponse(responseCode = "400",
	                description = "Bad request - invalid user credentials",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "401",
	                description = "Unauthorized - authentication failed",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "403",
	                description = "Forbidden - insufficient permissions or missing Login As role",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "500",
	                description = "Internal server error",
	                content = @Content(mediaType = "application/json"))
	})
	@POST
	@Path("/loginas")
	@JSONP
	@NoCache
	@Produces({ MediaType.APPLICATION_JSON })
	@Consumes(MediaType.APPLICATION_JSON)
	public final Response loginAs(@Context final HttpServletRequest request, @Context final HttpServletResponse httpResponse,
	        @io.swagger.v3.oas.annotations.parameters.RequestBody(
	            description = "Login as credentials",
	            required = true,
	            content = @Content(schema = @Schema(implementation = LoginAsForm.class))
	        ) final LoginAsForm loginAsForm) throws Exception {
		final String loginAsUserId = loginAsForm.getUserId();
		final String loginAsUserPwd = loginAsForm.getPassword();

		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.credentials(loginAsUserId,loginAsUserPwd)
				.requestAndResponse(request, httpResponse)
				.rejectWhenNoUser(true)
				.init();

		checkUserLoginAsRole(initData.getUser());

		final String serverName = request.getServerName();
		final User currentUser = initData.getUser();
		// a request that does not complete leaves the session as it found it, including a Login As already active
		final HttpSession session = request.getSession();
		final Map<String, Object> sessionBefore = loginAsSessionAttributes(session);
		final String principalBefore = PrincipalThreadLocal.getName();
		try {
			final Map<String, Object> sessionData = this.helper.doLoginAs(currentUser, loginAsUserId, loginAsUserPwd, serverName);
			// the id as stored in the user record, not as it was posted
			final String loginAsStoredUserId = sessionData.get(WebKeys.USER_ID).toString();
			updateLoginAsSessionInfo(request, Host.class.cast(sessionData.get(com.dotmarketing.util.WebKeys
					.CURRENT_HOST)), currentUser.getUserId(), loginAsStoredUserId);
			this.setImpersonatedUserSite(request, loginAsStoredUserId);
			SecurityLogger.logInfo(UserResource.class, String.format("UserID '%s' has successfully logged in as '%s' / " +
					"Remote IP: '%s'", currentUser.getUserId(), loginAsStoredUserId, request.getRemoteAddr()));
			return Response.ok(new ResponseEntityView<>(Map.of("loginAs", true))).build();
		} catch (final DotSecurityException e) {
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An attempt to login as a different user " +
							"was made by UserID '%s' / Remote IP '%s': %s", currentUser.getUserId(), request.getRemoteAddr(),
					e.getMessage()));
			restoreLoginAsSessionAttributes(session, sessionBefore, principalBefore);
			// 403, not 401: the caller is authenticated but not allowed; a 401 makes the UI end the session.
			// The key travels in the error-key header so the UI can tell this denial from other 403s
			return ExceptionMapperUtil.createResponse(e, "loginas.error.adminrequired", Response.Status.FORBIDDEN);
		} catch (final NoSuchUserException e) {
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An attempt to login as a different user " +
							"was made by UserID '%s' / Remote IP '%s': %s", currentUser.getUserId(), request.getRemoteAddr(),
					e.getMessage()));
			restoreLoginAsSessionAttributes(session, sessionBefore, principalBefore);
			return ExceptionMapperUtil.createResponse(e, Response.Status.UNAUTHORIZED);
		} catch (final DotDataException e) {
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An attempt to login as a different user " +
							"was made by UserID '%s' / Remote IP '%s': %s", currentUser.getUserId(), request.getRemoteAddr(),
					e.getMessage()));
			restoreLoginAsSessionAttributes(session, sessionBefore, principalBefore);
			if (UtilMethods.isSet(e.getMessageKey())) {
				return Response.ok(new ResponseEntityView<>(
						list(new ErrorEntity(e.getMessageKey(), LanguageUtil.get(currentUser.getLocale(), e.getMessageKey()))),
						Map.of("loginAs", false))).build();
			}
			return ExceptionMapperUtil.createResponse(e, Response.Status.BAD_REQUEST);
		} catch (final Exception e) {
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An error occurred when processing the " +
					"Login As request from UserID '%s': %s", currentUser.getUserId(), e.getMessage()));
			restoreLoginAsSessionAttributes(session, sessionBefore, principalBefore);
			if (ExceptionUtil.causedBy(e, DotSecurityException.class)) {
				return ErrorResponseHelper.INSTANCE.getErrorResponse(Response.Status.UNAUTHORIZED, currentUser
						.getLocale(), e.getMessage());
			}
			// In case of unknown error, a Status 500 is returned
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	/**
	 * Reads the session attributes a Login As changes, so they can be put back if the request does not complete.
	 *
	 * @param session The current {@link HttpSession}.
	 *
	 * @return Each attribute in {@link #LOGIN_AS_SESSION_ATTRIBUTES} with its current value; {@code null} when it is
	 * not set.
	 */
	private static Map<String, Object> loginAsSessionAttributes(final HttpSession session) {
		final Map<String, Object> attributes = new HashMap<>();
		LOGIN_AS_SESSION_ATTRIBUTES.forEach(name -> attributes.put(name, session.getAttribute(name)));
		return attributes;
	}

	/**
	 * Puts back the session attributes read by {@link #loginAsSessionAttributes}, and the request's principal name,
	 * after a Login As that did not complete. A Login As that was already active stays active, so Logout As keeps
	 * working; a plain session goes back to the caller.
	 *
	 * @param session       The current {@link HttpSession}.
	 * @param attributes    The attributes as they were before the request.
	 * @param principalName The {@link PrincipalThreadLocal} name as it was before the request.
	 */
	private static void restoreLoginAsSessionAttributes(final HttpSession session, final Map<String, Object> attributes,
			final String principalName) {
		attributes.forEach((name, value) -> {
			if (null == value) {
				session.removeAttribute(name);
			} else {
				session.setAttribute(name, value);
			}
		});
		PrincipalThreadLocal.setName(principalName);
	}

	/**
	 * Updates the current HTTP Session data in order to simulate that the impersonated user - the Login As User - is
	 * logged into the back-end of the system. This involves refreshing the UI of the back-end to reflect the Portlets
	 * that the impersonated user has access to. While a Login As is active the session holds a {@link LoginAsSession},
	 * which Logout As reads to restore the principal user; reverting removes it. The record holds one level only: a
	 * further Login As started from the impersonated user replaces it, so Logout As then returns to that user rather
	 * than to the original principal.
	 *
	 * @param request         The {@link HttpServletRequest} object.
	 * @param site            The {@link Host} object representing the Site that the Login As user is directed to.
	 * @param principalUserId The ID of the Administrator User that is temporarily impersonating user.
	 * @param loginAsUserId   The ID of the user that is being impersonated, as stored in its user record.
	 */
	private void updateLoginAsSessionInfo(final HttpServletRequest request, final Host site, final String
			principalUserId, final String loginAsUserId) {
		final HttpSession session = request.getSession();
		if (UtilMethods.isSet(principalUserId)) {
			session.setAttribute(WebKeys.PRINCIPAL_USER_ID, principalUserId);
		} else {
			session.setAttribute(WebKeys.PRINCIPAL_USER_ID, null);
		}
		final String userToImpersonate = (UtilMethods.isSet(loginAsUserId) ? loginAsUserId : principalUserId);
		if (UtilMethods.isSet(loginAsUserId)) {
			session.setAttribute(LoginAsSession.SESSION_KEY, new LoginAsSession(principalUserId, loginAsUserId));
		} else {
			session.removeAttribute(LoginAsSession.SESSION_KEY);
		}
        session.removeAttribute(WebKeys.USER);
		session.setAttribute(WebKeys.USER_ID, userToImpersonate);
		PrincipalThreadLocal.setName(userToImpersonate);
		session.setAttribute(com.dotmarketing.util.WebKeys.CURRENT_HOST, site);
	}

	/**
	 * Reverts all the data changes made to the current HTTP Session data in order to unlink the impersonated user and
	 * bring the original Administrator User back. This process refreshes the back-end UI and brings back all the
	 * expected Portlets.
	 *
	 * @param request         The {@link HttpServletRequest} object.
	 * @param currentSite     The {@link Host} object representing the Site from where the Administrator User
	 *                        impersonated another user.
	 * @param principalUserId The ID of the Administrator User that is temporarily impersonating user.
	 */
	private void revertLoginAsSessionInfo(final HttpServletRequest request, final Host currentSite, final String
			principalUserId) {
		updateLoginAsSessionInfo(request, currentSite, principalUserId, null);
		request.getSession().removeAttribute(WebKeys.PRINCIPAL_USER_ID);
	}

	/**
	 * Sets the appropriate Site for the user that is being impersonated. The approach is the following:
	 * <ul>
	 *     <li>If the impersonated user has access to the Site previously selected by the impersonating user, then
	 *     return the same Site.</li>
	 *     <li>If the impersonated user DOES NOT have access to it, then traverse the list of Sites such a user has
	 *     access to and return the first one.</li>
	 * </ul>
	 *
	 * @param req    The {@link HttpServletRequest} object.
	 * @param userID The ID of the user that is being impersonated.
	 *
	 * @throws DotDataException     An error occurred when accessing the data source.
	 * @throws DotSecurityException The specified user does not have permissions to perform this action.
	 * @throws DotRuntimeException  There are missing session attributes, or the User doesn't have access to any Site.
	 */
	private void setImpersonatedUserSite(final HttpServletRequest req, final String userID) throws DotDataException, DotSecurityException {
		final HttpSession session = req.getSession();
		final User user = this.userAPI.loadUserById(userID);
		final String currentSiteID = (String) session.getAttribute(com.dotmarketing.util.WebKeys.CMS_SELECTED_HOST_ID);
		if (UtilMethods.isNotSet(currentSiteID)) {
			final String errorMsg = String.format("The CMS_SELECTED_HOST_ID attribute is not present in the session " +
					"for User '%s'", userID);
			Logger.error(this, errorMsg);
			throw new DotRuntimeException(errorMsg);
		}
		Host currentSite;
		try {
			currentSite = this.siteAPI.find(currentSiteID, user, false);
		} catch (final DotSecurityException e) {
			final List<Host> sites = this.siteAPI.findAll(user, 1,0,null, false);
			if (sites.isEmpty()) {
				// Review the permissions assigned to this user and assign VIEW permissions to AT LEAST one Site
				throw new DotRuntimeException(String.format("Impersonated user '%s' does not have VIEW permissions on " +
						"ANY Site in the system.", userID), e);
			}
			currentSite =  sites.get(0);
		}
		session.setAttribute(com.dotmarketing.util.WebKeys.CMS_SELECTED_HOST_ID, currentSite.getIdentifier());
	}

	/**
	 * Ends the active Login As and makes the user who started it the session user again. The principal user is
	 * taken from the {@link LoginAsSession} that {@link #loginAs} stored; a session without an active Login As
	 * gets a 400 and keeps its current user.
	 *
	 * @param httpServletRequest  The {@link HttpServletRequest} object.
	 * @param httpServletResponse The {@link HttpServletResponse} object.
	 * @return 200 with {@code logoutAs: true}, or 400 when no Login As is active.
	 */
	@Operation(
	    operationId = "logoutAsUser",
	    summary = "Logout as user",
	    description = "Ends user impersonation session and reverts back to the original administrator user"
	)
	@ApiResponses(value = {
	    @ApiResponse(responseCode = "200",
	                description = "Logout as operation successful",
	                content = @Content(mediaType = "application/json",
	                                  schema = @Schema(implementation = ResponseEntityLoginAsView.class))),
	    @ApiResponse(responseCode = "400",
	                description = "Bad request - invalid session state",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "401",
	                description = "Unauthorized - authentication required",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "500",
	                description = "Internal server error",
	                content = @Content(mediaType = "application/json"))
	})
	@PUT
	@Path("/logoutas")
	@JSONP
	@NoCache
	@Produces({ MediaType.APPLICATION_JSON })
	public final Response logoutAs(@Context final HttpServletRequest httpServletRequest, @Context final HttpServletResponse httpServletResponse) {

		new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init();

		final String serverName = httpServletRequest.getServerName();
		String principalUserId = null;
		User currentLoginAsUser = new User();
		Response response;
		try {
			currentLoginAsUser = PortalUtil.getUser(httpServletRequest);
			principalUserId = APILocator.getLoginAsAPI()
					.getPrincipalUserId(WebSessionContext.getInstance(httpServletRequest));
			final Map<String, Object> sessionData = this.helper.doLogoutAs(principalUserId, currentLoginAsUser, serverName);
			revertLoginAsSessionInfo(httpServletRequest, Host.class.cast(sessionData.get(com.dotmarketing.util.WebKeys
					.CURRENT_HOST)), principalUserId);
			response = Response.ok(new ResponseEntityView<>(Map.of("logoutAs", true))).build();
		} catch (final DotSecurityException | DotDataException e) {
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An error occurred when attempting to log " +
							"out as user '%s' by UserID '%s' / Remote IP '%s': %s", currentLoginAsUser.getUserId(),
					principalUserId, httpServletRequest.getRemoteAddr(), e.getMessage()));
			return ExceptionMapperUtil.createResponse(e, Response.Status.BAD_REQUEST);
		} catch (final Exception e) {
			// In case of unknown error, so we report it as a 500
			SecurityLogger.logInfo(UserResource.class, String.format("ERROR: An error occurred when attempting to log " +
							"out as user '%s' by UserID '%s' / Remote IP '%s': %s", currentLoginAsUser.getUserId(),
					principalUserId, httpServletRequest.getRemoteAddr(), e.getMessage()));
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
		SecurityLogger.logInfo(UserResource.class, String.format("UserID '%s' has successfully logged out as '%s' / " +
				"Remote IP: '%s'", principalUserId, currentLoginAsUser.getUserId(), httpServletRequest.getRemoteAddr
				()));
		return response;
	}

	@Operation(
	    operationId = "getLoginAsData",
	    summary = "Get login as data",
	    description = "Returns a paginated list of users that can be impersonated (excludes anonymous and default users)"
	)
	@ApiResponses(value = {
	    @ApiResponse(responseCode = "200",
	                description = "User list retrieved successfully",
	                content = @Content(mediaType = "application/json",
	                                  schema = @Schema(implementation = ResponseEntityListUserView.class))),
	    @ApiResponse(responseCode = "401",
	                description = "Unauthorized - authentication required",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "403",
	                description = "Forbidden - insufficient permissions",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "500",
	                description = "Internal server error",
	                content = @Content(mediaType = "application/json"))
	})
	@GET
	@Path("/loginAsData")
	@JSONP
	@NoCache
	@Produces({ MediaType.APPLICATION_JSON })
	public final Response loginAsData(@Context final HttpServletRequest httpServletRequest,
									  @Context final HttpServletResponse httpServletResponse,
									  @Parameter(description = "Filter for user search") @QueryParam(PaginationUtil.FILTER)   final String filter,
									  @Parameter(description = "Page number for pagination") @QueryParam(PaginationUtil.PAGE) final int page,
									  @Parameter(description = "Number of items per page") @QueryParam(PaginationUtil.PER_PAGE) final int perPage) {

		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true).init();

		Response response;
		final User user = initData.getUser();
		try {
			checkUserLoginAsRole(initData.getUser());
			final List<Role> roles = List.of(roleAPI.loadBackEndUserRole());
			final Map<String, Object> extraParams = new HashMap<>(Map.of(
					UserPaginator.ROLES_PARAM, roles,
					UserAPI.FilteringParams.INCLUDE_ANONYMOUS_PARAM, false,
					UserAPI.FilteringParams.INCLUDE_DEFAULT_PARAM, false,
					UserPaginator.REMOVE_CURRENT_USER_PARAM, true,
					UserPaginator.REQUEST_PASSWORD_PARAM, true));
			response = this.paginationUtil.getPage( httpServletRequest, user, filter, page, perPage, extraParams);
		} catch (final Exception e) {
			if (ExceptionUtil.causedBy(e, DotSecurityException.class)) {
				throw new ForbiddenException(e);
			}
			response = ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
			Logger.error(this, e.getMessage(), e);
		}
		return response;
	}

	/**
	 * Utility method that verifies whether the specified User has the required "Login As" Role.
	 *
	 * @param user The {@link User} being checked.
	 *
	 * @throws DotDataException     An error occurred when interacting with the data source.
	 * @throws DotSecurityException The specified User does not have the required "Login As" Role.
	 */
	private void checkUserLoginAsRole(final User user) throws DotDataException, DotSecurityException {
		final Role loginAsRole = this.roleAPI.loadRoleByKey(Role.LOGIN_AS);
		final boolean hasRole = Try.of(() -> this.roleAPI.doesUserHaveRole(user, loginAsRole)).getOrElse(Boolean.FALSE);
		if (!hasRole) {
			final String errorMsg = String.format("User '%s' must have the Login As role to execute this action",
					user.getUserId());
			Logger.debug(this, errorMsg);
			throw new DotSecurityException(errorMsg);
		}
	}

	@Operation(
	    operationId = "createUser",
	    summary = "Create user",
	    description = "Creates a new user. Requires a CMS Administrator. FirstName, LastName, Email and Password are required. "
	            + "The optional active flag sets the new user's status; omit it to create an active user. "
	            + "The optional male flag is applied the same way; omit it to take the default."
	)
	@ApiResponses(value = {
	    @ApiResponse(responseCode = "200",
	                description = "User created successfully",
	                content = @Content(mediaType = "application/json",
	                                  schema = @Schema(implementation = ResponseEntityUserUpdateView.class))),
	    @ApiResponse(responseCode = "400",
	                description = "Bad request - missing required fields or invalid data",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "401",
	                description = "Unauthorized - authentication required",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "403",
	                description = "Forbidden - only a CMS Administrator can create users",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "409",
	                description = "Conflict - user already exists",
	                content = @Content(mediaType = "application/json")),
	    @ApiResponse(responseCode = "500",
	                description = "Internal server error",
	                content = @Content(mediaType = "application/json"))
	})
	@POST
	@JSONP
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	@Consumes(MediaType.APPLICATION_JSON)
	public final Response create(@Context final HttpServletRequest httpServletRequest,
								 @Context final HttpServletResponse httpServletResponse,
								 @io.swagger.v3.oas.annotations.parameters.RequestBody(
								     description = "User creation data",
								     required = true,
								     content = @Content(schema = @Schema(implementation = UserForm.class))
								 ) final UserForm createUserForm) throws Exception {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		// creating users requires a CMS Administrator; checked before anything is written
		if (!modUser.isAdmin()) {
			throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to create users");
		}

        if (!UtilMethods.isSet(createUserForm.getPassword())) {
            throw new IllegalArgumentException("Password can not be null");
        }

		final User userToUpdated = this.createNewUser(
				modUser, createUserForm);
		final Role role = APILocator.getRoleAPI().getUserRole(userToUpdated);
		return Response.ok(new ResponseEntityView<>(Map.of(USER_ID, userToUpdated.getUserId(), "roleId", role.getId(),
				"user", userToUpdated.toMap()))).build(); // 200
	} // create.

	/**
	 * Creates a user from the payload and grants the requested roles, or the Front-end User role when
	 * none are sent. Only a CMS Administrator can create users; {@link #create} checks this before
	 * calling this method, so nothing is written for any other caller.
	 * <p>
	 * The password must meet the configured password policy and is stored hashed.
	 *
	 * @param modUser        The user performing the request.
	 * @param createUserForm The payload.
	 *
	 * @return The created user.
	 *
	 * @throws DotDataException     An error occurred when saving the user or its roles, or the
	 *                              password does not meet the password policy.
	 * @throws DotSecurityException The caller may not create the user or grant the requested roles.
	 * @throws ParseException       The birthday is not a valid ISO date.
	 */
	@WrapInTransaction
	protected User createNewUser(final User modUser,
								 final UserForm createUserForm)
			throws DotDataException, DotSecurityException, ParseException {

		final String userId = UtilMethods.isSet(createUserForm.getUserId())?
				createUserForm.getUserId(): "userId-" + UUIDUtil.uuid();
		validateMaximumLength(createUserForm.getFirstName(),createUserForm.getLastName(),createUserForm.getEmail(),
				createUserForm.getMiddleName(),createUserForm.getNickName(),createUserForm.getBirthday());

		// absent OR empty roles → legacy default (Front-end User); entries are role keys or role IDs
		final List<String> roleEntries = UtilMethods.isSet(createUserForm.getRoles())?
				createUserForm.getRoles():list(Role.DOTCMS_FRONT_END_USER);
		final List<Role> rolesToGrant = new ArrayList<>();
		for (final String roleEntry : roleEntries) {

			final Role role = this.roleAPI.loadRoleByKeyOrId(roleEntry);
			if (null == role) {
				Logger.debug(this, ()-> "Role '" + roleEntry + "' (key or id) does NOT exist in dotCMS. Ignoring it...");
				continue;
			}
			rolesToGrant.add(role);
		}

		final User user = this.userAPI.createUser(userId, createUserForm.getEmail());

		user.setFirstName(createUserForm.getFirstName());

		if (UtilMethods.isSet(createUserForm.getLastName())) {
			user.setLastName(createUserForm.getLastName());
		}

		if (UtilMethods.isSet(createUserForm.getBirthday())) {
			user.setBirthday(DateUtil.parseISO(createUserForm.getBirthday()));
		}

		if (UtilMethods.isSet(createUserForm.getMiddleName())) {
			user.setMiddleName(createUserForm.getMiddleName());
		}

		processLanguage(createUserForm, user);

		if (UtilMethods.isSet(createUserForm.getNickName())) {
			user.setNickName(createUserForm.getNickName());
		}

		if (UtilMethods.isSet(createUserForm.getTimeZoneId())) {
			user.setTimeZoneId(createUserForm.getTimeZoneId());
		}

		user.setPassword(new String(createUserForm.getPassword()));
		// On create there is no stored value to leave alone, so an absent flag keeps the value this
		// endpoint has always stored — false — rather than the true UserAPI#createUser seeds a new
		// user with. Only the update path reads absence as "do not touch".
		user.setMale(Boolean.TRUE.equals(createUserForm.getMale()));
		user.setCreateDate(new Date());

		// absent = the status UserAPI#createUser gives a new user; an explicit value wins over it
		if (null != createUserForm.getActive()) {
			user.setActive(createUserForm.getActive());
		}

		if (UtilMethods.isSet(createUserForm.getAdditionalInfo())) {
			user.setAdditionalInfo(createUserForm.getAdditionalInfo());
		}

		// validatePassword=true: applies the password policy and stores the password hashed
		this.userAPI.save(user, modUser, true, false);
		Logger.debug(this,  ()-> USER_WITH_USER_ID_MSG + userId + "' and email '" +
				createUserForm.getEmail() + "' has been created.");

		// same semantics UserHelper#addRole(user, key, false, false) had: unknown → ignored,
		// already held → skipped, non-assignable (editUsers=false) → addRoleToUser throws and the
		// whole create rolls back. UserHelper itself is left untouched — SAML provisioning uses it.
		for (final Role role : rolesToGrant) {

			if (!this.roleAPI.doesUserHaveRole(user, role)) {
				this.roleAPI.addRoleToUser(role, user);
			}
		}

		return user;
	}

	private static void processLanguage(final LanguageSupport createUserForm, final User user) {

		String languageTag = createUserForm.getLanguageId();
		if (UtilMethods.isSet(languageTag) && languageTag.contains("_")) {
			languageTag = languageTag.replace("_", "-");
		}

		LanguageUtil.validateLanguageTag(languageTag);
		user.setLanguageId(createUserForm.getLanguageId());
	}


	/**
	 * Update an existing user.
	 *
	 * Only Admin User or have access to Users and Roles Portlets can update an existing user
	 *
	 * @param httpServletRequest
	 * @param userForm
	 * @return User Updated
	 * @throws Exception
	 */
	@Operation(operationId = "updateUser", summary = "Update an existing user.",
			description = "Updates an existing user's information including personal details, roles, and account settings. " +
					"Only admin users or users with appropriate portlet access can perform this operation. " +
					"The optional roles list carries role KEYS and is the user's complete desired set of " +
					"user-assignable roles (editUsers=true): omit the field to leave roles untouched, send a " +
					"non-empty list to replace the user-assignable role set, or send an empty list to remove " +
					"all of the user's user-assignable roles. System-managed memberships (e.g. the user's " +
					"individual role) are never modified, keys that resolve to no role are ignored, and null " +
					"or blank entries are rejected with 400. Note that roles without a key cannot be " +
					"expressed in this list — manage those through the role-centric /v1/roles/{roleId}/users " +
					"endpoints instead. The optional active flag activates or deactivates the user; omit it to " +
					"leave the status untouched. Deactivating a user invalidates their login tokens and ends " +
					"their sessions, which is why deactivating your own account is refused with a 400. The " +
					"optional male flag follows the same rule: omit it to leave the stored value untouched.",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityUserUpdateView.class)),
							description = "If success returns a map with the user + user id."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseSiteVariablesEntityView.class)),
							description = "If the user is not an admin or access to the role + user layouts or does have permission, it will return a 403. " +
									"Changing the user's roles also requires a CMS Administrator; otherwise nothing is changed and a 403 is returned."),
					@ApiResponse(
							responseCode = "404",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseSiteVariablesEntityView.class)),
							description = "If the user to update does not exist"),
					@ApiResponse(
							responseCode = "400",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseSiteVariablesEntityView.class)),
							description = "If the user information is not valid, or the payload asks to deactivate the calling user's own account"),
			})
	@PUT
	@JSONP
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public final Response update(@Context final HttpServletRequest httpServletRequest,
								 @Context final HttpServletResponse httpServletResponse,
								 @io.swagger.v3.oas.annotations.parameters.RequestBody(
								         description = "User update data including personal information, roles, and account settings. " +
								                 "The roles list (role keys) is the complete desired set of user-assignable roles: " +
								                 "absent = untouched, empty = remove all user-assignable roles, non-empty = replace.",
								         required = true,
								         content = @Content(schema = @Schema(implementation = UserForm.class)))
								 final UserForm createUserForm) throws DotDataException, IncorrectPasswordException, SystemException, DotSecurityException, ParseException, PortalException, InvocationTargetException, IllegalAccessException, NoSuchMethodException {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		final boolean isRoleAdministrator = this.isRoleAdministrator(modUser);

		if (isRoleAdministrator) {

			final User userToUpdated = this.updateUser(
					modUser, httpServletRequest, createUserForm);

			return Response.ok(new ResponseEntityView<>(Map.of(USER_ID, userToUpdated.getUserId(),
					"user", userToUpdated.toMap()))).build(); // 200
		}

		throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to update users");
	} // create.

	/**
     * Activate an existing user.
     *
     * Only Admin User or have access to Users and Roles Portlets can update an existing user
     *
     * @param httpServletRequest
     * @return User Updated
     * @throws Exception
     */
    @Operation(operationId = "activateUser", summary = "Active an existing user.",
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If success returns a map with the user + user id."),
                    @ApiResponse(
                            responseCode = "403",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user is not an admin or access to the role + user layouts or does have permission, it will return a 403."),
                    @ApiResponse(
                            responseCode = "404",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user to update does not exist"),
                    @ApiResponse(
                            responseCode = "400",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user information is not valid"),
            })
    @PATCH
    @Path("/activate/{userId}")
    @JSONP
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public final ResponseUserMapEntityView active(@Context final HttpServletRequest httpServletRequest,
                                 @Context final HttpServletResponse httpServletResponse,
                                 @PathParam("userId") @Parameter(
                                         required = true,
                                         description = "Identifier of an user.\n\n" +
                                                 "Example value: `b9d89c80-3d88-4311-8365-187323c96436` ",
                                         schema = @Schema(type = "string"))
                                 final String userId)
            throws Exception {

        final User modUser = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requestAndResponse(httpServletRequest, httpServletResponse)
                .rejectWhenNoUser(true)
                .init().getUser();

        Logger.debug(this, ()-> "Activating user: " + modUser.getUserId());

        final boolean isRoleAdministrator = this.isRoleAdministrator(modUser);

        if (isRoleAdministrator) {

            final User userToUpdated = this.userAPI.loadUserById(userId);
            if (Objects.isNull(userToUpdated)) {

                throw new NoSuchUserException("User with id " + userId + " does not exist");
            }

            final boolean wasActive = userToUpdated.isActive();
            userToUpdated.setActive(true);
            this.userAPI.save(userToUpdated, modUser, false);

            if (!wasActive) {

                this.logStatusChange(modUser, userToUpdated);
            }

            return new ResponseUserMapEntityView(Map.of(USER_ID, userToUpdated.getUserId(),
                    "user", userToUpdated.toMap())); // 200
        }

        throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to update users");
    } // active.

    /**
     * Deactivate an existing user.
     *
     * Only Admin User or have access to Users and Roles Portlets can update an existing user
     *
     * @param httpServletRequest
     * @return User Updated
     * @throws Exception
     */
    @Operation(operationId = "deactivateUser", summary = "Deactivate an existing user.",
            description = "Deactivates a user, which invalidates their login tokens and ends their "
                    + "sessions. Deactivating your own account is refused with a 400.",
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If success returns a map with the user + user id."),
                    @ApiResponse(
                            responseCode = "403",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user is not an admin or access to the role + user layouts or does have permission, it will return a 403."),
                    @ApiResponse(
                            responseCode = "404",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user to update does not exist"),
                    @ApiResponse(
                            responseCode = "400",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation =
                                            ResponseUserMapEntityView.class)),
                            description = "If the user id is the calling user's own, which cannot be deactivated"),
            })
    @PATCH
    @Path("/deactivate/{userId}")
    @JSONP
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public final ResponseUserMapEntityView deactivate(@Context final HttpServletRequest httpServletRequest,
                                                  @Context final HttpServletResponse httpServletResponse,
                                                  @PathParam("userId") @Parameter(
                                                          required = true,
                                                          description = "Identifier of an user.\n\n" +
                                                                  "Example value: `b9d89c80-3d88-4311-8365-187323c96436` ",
                                                          schema = @Schema(type = "string"))
                                                  final String userId)
            throws Exception {

        final User modUser = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requestAndResponse(httpServletRequest, httpServletResponse)
                .rejectWhenNoUser(true)
                .init().getUser();

        Logger.debug(this, ()-> "Deactivating user: " + modUser.getUserId());

        final boolean isRoleAdministrator = this.isRoleAdministrator(modUser);

        if (isRoleAdministrator) {

            final User userToUpdated = this.userAPI.loadUserById(userId);
            if (Objects.isNull(userToUpdated)) {

                throw new NoSuchUserException("User with id " + userId + " does not exist");
            }

            // same refusal the legacy Users portlet gives, and the same one PUT /v1/users gives:
            // deactivating yourself takes your own tokens and session away, and on an instance with
            // a single administrator nobody is left who could undo it
            if (userToUpdated.getUserId().equals(modUser.getUserId())) {

                throw new BadRequestException(LanguageUtil.get(modUser.getLocale(),
                        "deactivate-your-own-user-error"));
            }

            final boolean wasActive = userToUpdated.isActive();
            userToUpdated.setActive(false);
            this.userAPI.save(userToUpdated, modUser, false);

            if (wasActive) {

                this.logStatusChange(modUser, userToUpdated);
            }

            return new ResponseUserMapEntityView(Map.of(USER_ID, userToUpdated.getUserId(),
                    "user", userToUpdated.toMap())); // 200
        }

        throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to update users");
    } // deactivate.

    /**
     * Writes the audit trail for a change of a user's account status, the way the legacy Users
     * portlet does it (DWR {@code UserAjax#saveUserAdditionalInfo}), so that enabling or disabling
     * an account through the REST API leaves the same trace and the existing log readers keep
     * working. Unlike the legacy entry, this one names the user whose status changed as well as the
     * user who changed it.
     *
     * On the update path this runs from a commit listener, so it must not throw: an exception
     * escaping a sync listener reaches the caller as a failure for a change that is already
     * committed. A log that cannot be written is worth a warning, not a failed request, so the
     * writes are guarded here. The activate and deactivate endpoints call it directly, after
     * {@code UserAPI#save} has committed a transaction of its own.
     *
     * @param modUser The user performing the request.
     * @param changed The user whose status changed, already carrying the new value.
     */
    private void logStatusChange(final User modUser, final User changed) {

        final String message = "Updating User Additional Info. 'Is User Enabled' was set to: "
                + changed.isActive() + " for User:" + changed.getUserId();
        final String detail = "Date: " + DateUtil.getCurrentDate() + "; User:" + modUser.getUserId();

        try {

            ActivityLogger.logInfo(this.getClass(), message, detail);
            AdminLogger.log(this.getClass(), message, detail);
        } catch (final Exception e) {

            Logger.warn(this, "The status change of user " + changed.getUserId()
                    + " could not be written to the audit log: " + e.getMessage(), e);
        }
    }

	/**
	 * Updates a user from the payload and, when the payload has a {@code roles} field, reconciles the
	 * user's roles with it. Changing roles requires a CMS Administrator; the role change is checked
	 * before anything is saved, so a refused request changes nothing. Sending the roles the user
	 * already holds is not a change.
	 * <p>
	 * When the payload has a password, it must meet the configured password policy and is stored
	 * hashed, and the login tokens issued to the user before the change are invalidated (both done by
	 * {@link UserAPI#save(User, User, boolean, boolean)}). Without a password, the stored one is left
	 * as it is.
	 * <p>
	 * When the payload has an {@code active} flag, the user's status is set from it, and making a
	 * user inactive invalidates their login tokens and ends their sessions (again through
	 * {@link UserAPI#save(User, User, boolean, boolean)}). Without the flag, the status is left as it is.
	 * Deactivating the calling user's own account is refused with a 400, the same refusal the legacy
	 * Users portlet gives, because it would take the caller's own session away.
	 *
	 * @param modUser        The user performing the request.
	 * @param request        The current request.
	 * @param updateUserForm The payload.
	 *
	 * @return The updated user.
	 *
	 * @throws DotDataException The user could not be saved, or the new password does not meet the
	 *                          password policy.
	 */
	@WrapInTransaction
	private User updateUser(final User modUser, final HttpServletRequest request,
							final UserForm updateUserForm) throws DotDataException, DotSecurityException,
			ParseException, SystemException, PortalException {

		final String userId = updateUserForm.getUserId();
		boolean validatePassword = false;
		final User userRecovery;
		try {

			userRecovery = this.userAPI.loadUserById
					(updateUserForm.getUserId(), modUser, false);

			if (null == userRecovery) {

				throw new NotFoundException("The user: " + userId + " not found");
			}
		} catch (NoSuchUserException e) {

			throw new NotFoundException("The user: " + userId + " not found");
		}

		final User userToSave = (User)userRecovery.clone();

		// Refusing to let a caller switch their own account off is what the legacy Users portlet
		// does (UserAjax#saveUserAdditionalInfo). Deactivating takes the caller's own login tokens
		// and session away, so on an instance with a single administrator nobody is left who could
		// undo it. Checked before anything is written, so a refused request changes nothing.
		if (Boolean.FALSE.equals(updateUserForm.getActive())
				&& userRecovery.getUserId().equals(modUser.getUserId())) {

			throw new BadRequestException(LanguageUtil.get(modUser.getLocale(),
					"deactivate-your-own-user-error"));
		}

		validateMaximumLength(updateUserForm.getFirstName(),updateUserForm.getLastName(),updateUserForm.getEmail(),
				updateUserForm.getMiddleName(),updateUserForm.getNickName(),updateUserForm.getBirthday());

		if (UtilMethods.isSet(updateUserForm.getFirstName())) {
			userToSave.setFirstName(updateUserForm.getFirstName());
		}

		if (UtilMethods.isSet(updateUserForm.getLastName())) {
			userToSave.setLastName(updateUserForm.getLastName());
		}

		if (UtilMethods.isSet(updateUserForm.getEmail())) {
			userToSave.setEmailAddress(updateUserForm.getEmail());
		}

		if (UtilMethods.isSet(updateUserForm.getBirthday())) {
			userToSave.setBirthday(DateUtil.parseISO(updateUserForm.getBirthday()));
		}

		if (UtilMethods.isSet(updateUserForm.getMiddleName())) {
			userToSave.setMiddleName(updateUserForm.getMiddleName());
		}

		processLanguage(updateUserForm, userToSave);

		if (UtilMethods.isSet(updateUserForm.getNickName())) {
			userToSave.setNickName(updateUserForm.getNickName());
		}

		if (UtilMethods.isSet(updateUserForm.getTimeZoneId())) {
			userToSave.setTimeZoneId(updateUserForm.getTimeZoneId());
		}

		// An absent flag (null) leaves the stored value as it is. The Users (Beta) portlet never
		// sends this field, so reading the omission as false overwrote the stored value on every save.
		if (null != updateUserForm.getMale()) {
			userToSave.setMale(updateUserForm.getMale());
		}

		// An absent flag (null) leaves the status as it is; an explicit value activates or
		// deactivates the user. No extra privilege check is needed here: this endpoint already
		// requires a Role administrator, the very caller the activate/deactivate endpoints require.
		// The deactivation itself takes effect in UserAPI#save, which is what invalidates the
		// user's login tokens and ends their tracked sessions.
		if (null != updateUserForm.getActive()) {
			userToSave.setActive(updateUserForm.getActive());
		}

		if (UtilMethods.isSet(updateUserForm.getAdditionalInfo())) {
			userToSave.setAdditionalInfo(updateUserForm.getAdditionalInfo());
		}

		// Password has changed, so it has to be validated
        if(UtilMethods.isSet(updateUserForm.getPassword())){

            userToSave.setPassword(new String(updateUserForm.getPassword()));
            validatePassword = true;
        }


		if (APILocator.getPermissionAPI().doesUserHavePermission
				(APILocator.getUserProxyAPI().getUserProxy(userToSave, modUser, false),
						PermissionAPI.PERMISSION_EDIT, modUser, false)) {

			// the role change is computed and validated before anything is written
			final RoleChanges roleChanges = this.computeRoleChanges(updateUserForm, userToSave);
			if (null != roleChanges) {
				this.roleAPI.checkUserRolesChange(modUser, userToSave, roleChanges.toAdd(), roleChanges.toRemove());
			}

			// with validatePassword=true, save also invalidates the login tokens issued before the change
			this.userAPI.save(userToSave, modUser, validatePassword,
					!WebAPILocator.getUserWebAPI().isLoggedToBackend(request));
			Logger.debug(this,  ()-> USER_WITH_USER_ID_MSG + userId + "' and email '" +
					updateUserForm.getEmail() + "' has been updated.");

			// only an actual change is worth an audit entry: resending the status the user already
			// has is not one. Written from a commit listener because the role update below can still
			// fail and roll this whole method back, and an inline write would leave the audit trail
			// claiming a status change that never happened. Sync rather than async, so the entry is
			// on disk before the caller gets its 200 — the same listener UserAPIImpl uses to end the
			// sessions of a user it just deactivated.
			if (userRecovery.isActive() != userToSave.isActive()) {

				HibernateUtil.addSyncCommitListener(() -> this.logStatusChange(modUser, userToSave));
			}

            if (null != roleChanges) {
                this.applyRoleChanges(roleChanges, userToSave);
                Logger.debug(this,  ()-> USER_WITH_USER_ID_MSG + userId + "' and email '" +
                        updateUserForm.getEmail() + "' , the roles have been updated.");
            }

		} else {

			throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to update users");
		}

		return userToSave;
	}

    /**
     * The roles an update would add to and remove from a user.
     *
     * @param toAdd    User-assignable roles the user does not hold yet. Decides whether the update
     *                 changes the user's roles at all.
     * @param toRemove User-assignable roles the user holds directly and that were not sent.
     * @param toGrant  Every user-assignable role sent. Granted after the removals; roles the user
     *                 still holds at that point are skipped.
     */
    private record RoleChanges(List<Role> toAdd, List<Role> toRemove, List<Role> toGrant) { }

    /**
     * Works out how the {@code roles} list sent in the payload changes the user's role memberships,
     * mirroring the legacy Users portlet behavior (DWR {@code UserAjax#updateUserRoles}): only
     * user-assignable roles ({@code editUsers = true}) are added or removed. System-managed
     * memberships — the user's individual role, the default role — are never touched. Nothing is
     * written here; see {@link #applyRoleChanges(RoleChanges, User)}.
     *
     * A {@code null} list (field absent from the payload) leaves roles untouched; an empty list
     * removes all of the user's user-assignable roles; a non-empty list becomes the user's
     * complete user-assignable role set. Each entry is a role key or a role ID (#37209 — roles
     * created in the Roles portlet may have no key); entries that resolve to no role are ignored;
     * null or blank entries are rejected with 400. Roles the user already holds, directly or through
     * a parent role, are not added again, so sending every role the user holds changes nothing.
     *
     * @param updateUserForm The payload.
     * @param userToSave     The user being updated.
     *
     * @return The roles to add and remove, or {@code null} when the payload has no {@code roles} field.
     *
     * @throws DotDataException An error occurred when reading roles.
     */
    private RoleChanges computeRoleChanges(final UserForm updateUserForm, final User userToSave) throws DotDataException {

        final List<String> roleEntries = updateUserForm.getRoles();
        if (null == roleEntries) {

            Logger.debug(this, ()-> "Not roles sent at all, nothing has been modified in terms of roles");
            return null;
        }

        // Jackson accepts null elements in a JSON array bound to List<String>; reject them up
        // front (400) like RoleUsersForm does on the role-side membership endpoints, instead of
        // silently treating garbage as an unknown key. Thrown inside @WrapInTransaction, so the
        // whole update rolls back.
        if (roleEntries.stream().anyMatch(entry -> !UtilMethods.isSet(entry))) {
            throw new BadRequestException("roles must not contain null or blank entries");
        }

        final List<Role> desiredRoles = new ArrayList<>();
        for (final String roleEntry : roleEntries) {

            final Role role = this.roleAPI.loadRoleByKeyOrId(roleEntry);
            if (null != role) {
                desiredRoles.add(role);
            } else {
                Logger.debug(this, ()-> "Role '" + roleEntry + "' (key or id) does NOT exist in dotCMS. Ignoring it...");
            }
        }

        // the payload is the source of truth for user-assignable roles: remove the ones not sent
        final Set<String> desiredRoleIds = desiredRoles.stream().map(Role::getId).collect(Collectors.toSet());
        final List<Role> toRemove = new ArrayList<>();
        for (final Role currentRole : this.roleAPI.loadRolesForUser(userToSave.getUserId(), false)) {

            if (currentRole.isEditUsers() && !desiredRoleIds.contains(currentRole.getId())) {
                toRemove.add(currentRole);
            }
        }

        // ...and grant the sent ones after the removals; the ones the user does not hold now make
        // the update a change
        final List<Role> toAdd = new ArrayList<>();
        final List<Role> toGrant = new ArrayList<>();
        final Set<String> toGrantIds = new HashSet<>();
        for (final Role desiredRole : desiredRoles) {

            if (!desiredRole.isEditUsers()) {
                Logger.debug(this, ()-> "Role '" + desiredRole.getName()
                        + "' is not user-assignable. Ignoring it...");
            } else if (toGrantIds.add(desiredRole.getId())) {
                toGrant.add(desiredRole);
                if (!this.roleAPI.doesUserHaveRole(userToSave, desiredRole)) {
                    toAdd.add(desiredRole);
                }
            }
        }

        return new RoleChanges(toAdd, toRemove, toGrant);
    }

    /**
     * Writes the role changes computed by {@link #computeRoleChanges(UserForm, User)}: removals
     * first, then every sent role is granted. Granting after the removals means a role the user only
     * held through a removed parent role is granted directly; roles the user still holds are skipped
     * by {@link com.dotmarketing.business.RoleAPI#addRoleToUser(Role, User)}.
     *
     * @param roleChanges The roles to add and remove.
     * @param userToSave  The user being updated.
     *
     * @throws DotDataException An error occurred when writing the roles.
     */
    private void applyRoleChanges(final RoleChanges roleChanges, final User userToSave) throws DotDataException {

        for (final Role role : roleChanges.toRemove()) {

            this.roleAPI.removeRoleFromUser(role, userToSave);
            SecurityLogger.logInfo(this.getClass(), "Removing role:'" + role.getName()
                    + "' from user:" + userToSave.getUserId() + " email:" + userToSave.getEmailAddress());
        }

        for (final Role role : roleChanges.toGrant()) {
            this.roleAPI.addRoleToUser(role, userToSave);
        }
    }

    /**
	 * Deletes an existing user.
	 *
	 * Only Admin User or have access to Users and Roles Portlets can update an existing user
	 *
	 * - Invalid or missing userToDelete → 400 Bad Request or 404 Not Found
	 * - Invalid userToReplace → 400 Bad Request
	 * - Unauthorized access → 403 Forbidden
	 * - Internal failures during reassignment or deletion → 500 Internal Server Error
	 *
	 * @param httpServletRequest
	 * @return User Deleted View
	 * @throws Exception
	 */
	@Operation(operationId = "deleteUser", summary = "Deletes an existing user.",
			description = "Deletes a user account and reassigns all associated content and permissions to a replacement user. Only admin users or users with appropriate portlet access can perform this operation.",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseUserDeletedEntityView.class)),
							description = "If success returns a map with the user + user id."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseUserDeletedEntityView.class)),
							description = "If the user is not an admin or access to the role + user layouts or does have permission, it will return a 403."),
					@ApiResponse(
							responseCode = "404",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseUserDeletedEntityView.class)),
							description = "If the user to update does not exist"),
					@ApiResponse(
							responseCode = "400",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseUserDeletedEntityView.class)),
							description = "If the user information is not valid"),
			})
	@DELETE
	@Path("/{userId}")
	@JSONP
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	public final void delete(@Context final HttpServletRequest httpServletRequest,
							 @Suspended final AsyncResponse asyncResponse,
							 @PathParam("userId") @Parameter(
									 required = true,
									 description = "Identifier of an user.\n\n" +
											 "Example value: `b9d89c80-3d88-4311-8365-187323c96436` ",
									 schema = @Schema(type = "string"))
							 final String userIdToDelete,
							 @QueryParam("replacementUserId") @Parameter(
									 required = true,
									 description = "Identifier of an user.\n\n" +
											 "Example value: `b9d89c80-3d88-4311-8365-187323c96436` ",
									 schema = @Schema(type = "string"))
							 final String replacementUserId)
			throws Exception {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requestAndResponse(httpServletRequest, new EmptyHttpResponse())
				.rejectWhenNoUser(true)
				.init().getUser();

		Logger.debug(this, ()-> "Deleting user " + userIdToDelete + " by the user id " + modUser.getUserId()
				+ " will the replacement: " + replacementUserId);

		final boolean isRoleAdministrator = this.isRoleAdministrator(modUser);

		if (isRoleAdministrator) {

			final String finalReplacementUserId = Objects.nonNull(replacementUserId)?replacementUserId:modUser.getUserId();

			Logger.debug(this, ()-> "Deleting user " + userIdToDelete + " replacement the user id " + finalReplacementUserId);

			if (modUser.getUserId().equals(userIdToDelete)) {

				throw new IllegalAccessException(USER_MSG + modUser.getUserId() + " can not remove itself");
			}

			final User userToUpdated = Try.of(()->this.userAPI.loadUserById(userIdToDelete)).getOrNull();
			if (Objects.isNull(userToUpdated)) {

				throw new NoSuchUserException("User with id " + userIdToDelete + " does not exist");
			}

			final User replacementUser = Try.of(()->this.userAPI.loadUserById(finalReplacementUserId)).getOrNull();
			if (Objects.isNull(replacementUser)) {

				throw new BadRequestException("User replacement with id " + finalReplacementUserId + " does not exist");
			}

			ResponseUtil.handleAsyncResponse(() -> {
				try {
					this.userAPI.delete(userToUpdated, replacementUser, modUser, false);
					return new ResponseUserDeletedEntityView(new UserDeletedView("success", userIdToDelete, finalReplacementUserId)); // 200
				} catch (Exception e) {
					asyncResponse.resume(ResponseUtil.mapExceptionResponse(e));
				}
				return null;
			}, asyncResponse);

		} else {

			throw new ForbiddenException(USER_MSG + modUser.getUserId() + " does not have permissions to update users");
		}
	} // delete.

}
