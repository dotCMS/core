package com.dotcms.rest.api.v1.contenttype;

import static com.dotcms.util.DotPreconditions.checkNotEmpty;
import static com.dotcms.util.DotPreconditions.checkNotNull;
import static com.liferay.util.StringPool.COMMA;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.business.WrapInTransaction;
import com.dotcms.contenttype.business.ContentTypeAPI;
import com.dotcms.contenttype.business.CopyContentTypeBean;
import com.dotcms.contenttype.business.FieldAPI;
import com.dotcms.contenttype.business.FieldDiffCommand;
import com.dotcms.contenttype.business.FieldDiffItemsKey;
import com.dotcms.contenttype.business.UniqueFieldValueDuplicatedException;
import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.FieldBuilder;
import com.dotcms.contenttype.model.field.FieldVariable;
import com.dotcms.contenttype.model.type.BaseContentType;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.contenttype.transform.contenttype.ContentTypeInternationalization;
import com.dotcms.exception.ExceptionUtil;
import com.dotcms.rendering.velocity.services.PageRenderUtil;
import com.dotcms.rest.PATCH;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.Pagination;
import com.dotcms.rest.ResponseEntityPaginatedDataView;
import com.dotcms.rest.ResponseEntityListStringView;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.ResponseEntityListMapView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.InitRequestRequired;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.annotation.PermissionsUtil;
import com.dotcms.rest.annotation.SwaggerCompliant;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.mapper.ExceptionMapperUtil;
import com.dotcms.util.ConversionUtils;
import com.dotcms.util.PaginationUtil;
import com.dotcms.util.PaginationUtilParams.Builder;
import com.dotcms.util.diff.DiffItem;
import com.dotcms.util.diff.DiffResult;
import com.dotcms.util.pagination.ContentTypesPaginator;
import com.dotcms.util.pagination.OrderDirection;
import com.dotcms.util.pagination.Paginator;
import com.dotcms.workflow.helper.WorkflowHelper;
import com.dotmarketing.beans.ContainerStructure;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.common.util.SQLUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotDataValidationException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.ContentletVersionInfo;
import com.dotmarketing.portlets.htmlpageasset.business.render.ContainerRaw;
import com.dotmarketing.portlets.htmlpageasset.model.IHTMLPage;
import com.dotmarketing.portlets.workflows.business.WorkflowAPI;
import com.dotmarketing.portlets.workflows.model.SystemActionWorkflowActionMapping;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.IdentifierValidator;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.UUIDUtil;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterStyle;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.Lazy;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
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
import org.apache.commons.lang3.StringUtils;
import org.glassfish.jersey.server.JSONP;

/**
 * This REST Endpoint provides information related to Content Types in the current dotCMS repository.
 *
 * @author Will Ezell
 * @since Sep 11th, 2016
 */
@SwaggerCompliant(value = "Content management and workflow APIs", batch = 2)
@Path("/v1/contenttype")
@Tag(name = "Content Type",
		description = "Endpoints that perform operations related to content types.",
		externalDocs = @ExternalDocumentation(description = "Additional Content Type API information",
				url = "https://www.dotcms.com/docs/latest/content-type-api")
)
public class ContentTypeResource implements Serializable {

	private static final String MAP_KEY_WORKFLOWS = "workflows";
	private static final String MAP_KEY_SYSTEM_ACTION_MAPPINGS = "systemActionMappings";
	/**
	 * Query parameters of {@code GET /v1/contenttype/page} that its pagination Link header must
	 * repeat but its paginator must not read: the search was already applied when the page's types
	 * were chosen, and the paginator would treat {@code type} as a second base-type filter.
	 */
	private static final Set<String> PAGE_LINK_ONLY_PARAMETERS = Set.of("pagePathOrId", "language",
			PaginationUtil.FILTER, ContentTypesPaginator.TYPE_PARAMETER_NAME);

	private final WebResource 		webResource;
	private final ContentTypeHelper contentTypeHelper;
	private final PaginationUtil 	paginationUtil;
	private final WorkflowHelper 	workflowHelper;
	private final PermissionAPI     permissionAPI;

	private final Lazy<Set<String>> contentPaletteHiddenTypes = Lazy.of(()->Set.of(Config.getStringArrayProperty("CONTENT_PALETTE_HIDDEN_CONTENT_TYPES", new String[]{})));

	public ContentTypeResource() {
		this(ContentTypeHelper.getInstance(), new WebResource(),
				new PaginationUtil(new ContentTypesPaginator()),
				WorkflowHelper.getInstance(), APILocator.getPermissionAPI());
	}

	@VisibleForTesting
	public ContentTypeResource(final ContentTypeHelper contentletHelper, final WebResource webresource,
							   final PaginationUtil paginationUtil, final WorkflowHelper workflowHelper,
							   final PermissionAPI permissionAPI) {

		this.webResource       = webresource;
		this.contentTypeHelper = contentletHelper;
		this.paginationUtil    = paginationUtil;
		this.workflowHelper    = workflowHelper;
		this.permissionAPI     = permissionAPI;
	}

	private static final long serialVersionUID = 1L;

	public static final String SELECTED_STRUCTURE_KEY = "selectedStructure";

	@POST
	@Path("/{baseVariableName}/_copy")
	@JSONP
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "postContentTypeCopy",
			summary = "Copies a content type",
			description = "Creates a new content type by copying an existing one.\n\nReturns resulting content type.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type copied successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"errors\": [\n" +
															"    {\n" +
															"      \"errorCode\": \"string\",\n" +
															"      \"message\": \"string\",\n" +
															"      \"fieldName\": \"string\"\n" +
															"    }\n" +
															"  ],\n" +
															"  \"entity\": {\n" +
															"    \"baseType\": \"string\",\n" +
															"    \"clazz\": \"string\",\n" +
															"    \"defaultType\": true,\n" +
															"    \"description\": \"string\",\n" +
															"    \"fields\": [],\n" +
															"    \"fixed\": true,\n" +
															"    \"folder\": \"string\",\n" +
															"    \"folderPath\": \"string\",\n" +
															"    \"host\": \"string\",\n" +
															"    \"iDate\": 0,\n" +
															"    \"icon\": \"string\",\n" +
															"    \"id\": \"string\",\n" +
															"    \"layout\": [],\n" +
															"    \"metadata\": {},\n" +
															"    \"modDate\": 0,\n" +
															"    \"multilingualable\": true,\n" +
															"    \"name\": \"string1\",\n" +
															"    \"siteName\": \"string\",\n" +
															"    \"sortOrder\": 0,\n" +
															"    \"system\": true,\n" +
															"    \"systemActionMappings\": {},\n" +
															"    \"variable\": \"string\",\n" +
															"    \"versionable\": true,\n" +
															"    \"workflows\": []\n" +
															"  },\n" +
															"  \"messages\": [\n" +
															"    {\n" +
															"      \"message\": \"string\"\n" +
															"    }\n" +
															"  ],\n" +
															"  \"i18nMessagesMap\": {\n" +
															"    \"additionalProp1\": \"string\",\n" +
															"    \"additionalProp2\": \"string\",\n" +
															"    \"additionalProp3\": \"string\"\n" +
															"  },\n" +
															"  \"permissions\": [\n" +
															"    \"string\"\n" +
															"  ],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  }\n" +
															"}"
											)
									},
									schema = @Schema(implementation = ResponseEntityContentTypeOperationView.class)
							)
					),
					@ApiResponse(responseCode = "400", description = "Bad Request"),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "415", description = "Unsupported Media Type"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public final Response copyType(@Context final HttpServletRequest req,
								   @Context final HttpServletResponse res,
								   @PathParam("baseVariableName") @Parameter(
										   required = true,
										   description = "The variable name of the content type to copy.\n\n" +
														 "Example value: `htmlpageasset` (Default page content type)",
										   schema = @Schema(type = "string")
								   ) final String baseVariableName,
								   @RequestBody(
										   description = "Requires POST body consisting of a JSON object with the following properties:\n\n" +
														 "| Property |  Type  | Description |\n" +
														 "|----------|--------|-------------|\n" +
														 "| `name`   | String | **Required.** Name of new content type |\n" +
														 "| `variable` | String | Velocity variable name of the new content type |\n" +
														 "| `folder`   | String | Folder in which new content type will live |\n" +
														 "| `host`   | String | Site or host to which the new content type will belong |\n" +
														 "| `icon`   | String | System icon to represent content type |\n\n" +
														 "The copy preserves: `description`, `host`, `folder`, full `fields[]` (with new field IDs), " +
														 "layout (Row/Column markers), `metadata`, and workflow assignments. " +
														 "Unspecified values default to those of the original content type.",
										   required = true,
										   content = @Content(
												   schema = @Schema(implementation = CopyContentTypeForm.class),
												   examples = {
														   @ExampleObject(
																   value = "{\n" +
																		   "  \"name\": \"Copied Content Type Name\",\n" +
																		   "  \"variable\": \"copiedContentTypeVar\",\n" +
																		   "  \"folder\": \"SYSTEM_FOLDER\",\n" +
																		   "  \"host\": \"8a7d5e23-da1e-420a-b4f0-471e7da8ea2d\",\n" +
																		   "  \"icon\": \"event_note\"\n" +
																		   "}"
														   )
												   }
										   )
								   ) final CopyContentTypeForm copyContentTypeForm) {

		final InitDataObject initData = this.webResource.init(null, req, res, true, null);
		final User user = initData.getUser();
		Response response;

		try {

			if (null == copyContentTypeForm) {

				return ExceptionMapperUtil.createResponse(null, "The Request needs a POST body");
			}

			Logger.debug(this, ()->String.format("Creating new content type '%s' based from  '%s' ", baseVariableName,  copyContentTypeForm.getName()));
			final HttpSession session = req.getSession(false);

			// Validate input
			final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user, true);
			final ContentType type = contentTypeAPI.find(baseVariableName);

			if (null == type || (UtilMethods.isSet(type.id()) && !UUIDUtil.isUUID(type.id()))) {

				return ExceptionMapperUtil.createResponse(null, "ContentType 'id' if set, should be a uuid");
			}

			final ImmutableMap<Object, Object> responseMap = this.copyContentTypeAndDependencies(contentTypeAPI, type, copyContentTypeForm, user);

			// save the last one to the session to be compliant with #13719
			if(null != session) {
				session.removeAttribute(SELECTED_STRUCTURE_KEY);
			}

			response = Response.ok(new ResponseEntityContentTypeOperationView(responseMap)).build();
		} catch (final IllegalArgumentException e) {
			final String errorMsg = String.format("Missing required information when copying Content Type " +
					"'%s': %s", baseVariableName, ExceptionUtil.getErrorMessage(e));
			Logger.debug(this, errorMsg, e);
			response = ExceptionMapperUtil.createResponse(null, errorMsg);
		} catch (final DotStateException | DotDataException e) {
			final String errorMsg = String.format("Failed to copy Content Type '%s': %s",
					baseVariableName, ExceptionUtil.getErrorMessage(e));
			Logger.error(this, errorMsg, e);
			response = ExceptionMapperUtil.createResponse(null, errorMsg);
		} catch (final DotSecurityException e) {
			Logger.warnAndDebug(this.getClass(), String.format("User '%s' does not have permission to copy Content Type " +
					"'%s'", user.getUserId(), baseVariableName), e);
			throw new ForbiddenException(e);
		} catch (final Exception e) {
			final String errorMsg = String.format("An error occurred when copying Content Type " +
					"'%s': %s", baseVariableName, ExceptionUtil.getErrorMessage(e));
			Logger.error(this, errorMsg, e);
			response = ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}

		return response;
	}

	@VisibleForTesting
	public static void setHostAndFolderAsIdentifer (final String folderPathOrIdentifier, final String hostOrId, final User user, final CopyContentTypeBean.Builder builder) {

		Host site = APILocator.systemHost();
		if (null != hostOrId) {

			if (Host.SYSTEM_HOST.equals(hostOrId)) {

				site = APILocator.systemHost();
			} else {

				site = Try.of(() -> UUIDUtil.isUUID(hostOrId) ? APILocator.getHostAPI().find(hostOrId, user, false) :
						APILocator.getHostAPI().findByName(hostOrId, user, false)).getOrElse(APILocator.systemHost());
			}

			builder.host(null == site? APILocator.systemHost().getIdentifier():site.getIdentifier());
		}

		if (null != folderPathOrIdentifier) {

			final Host finalSite = site;
			final String folderId =
					Try.of(() -> APILocator.getFolderAPI().findFolderByPath(folderPathOrIdentifier, finalSite, user, false).getIdentifier()).getOrNull();

			builder.folder(null != folderId ? folderId : folderPathOrIdentifier);
		}
	}

	/**
	 * Copies a Content Type -- along with the new information specified for it -- as well as the
	 * references to the Workflow Schemes that the original type is using.
	 *
	 * @param contentTypeAPI      The {@link ContentTypeAPI} instance to use to save the new
	 *                            Content Type.
	 * @param type                The original {@link ContentType} to copy.
	 * @param copyContentTypeForm The {@link CopyContentTypeForm} containing the new information
	 *                            for the copied type, such as, the new name, new icon, and new
	 *                            Velocity Variable Name.
	 * @param user                The {@link User} executing this action.
	 *
	 * @return An {@link ImmutableMap} containing the data from the new Content Type, its Workflow
	 * Schemes and system action mappings.
	 *
	 * @throws DotDataException     An error occurred when saving the new information.
	 * @throws DotSecurityException The specified User doesn't have the required permissions to
	 *                              perform this action.
	 */
	@WrapInTransaction
	private ImmutableMap<Object, Object> copyContentTypeAndDependencies(final ContentTypeAPI contentTypeAPI, final ContentType type,
																		 final CopyContentTypeForm copyContentTypeForm, final User user)
			throws DotDataException, DotSecurityException {

		final CopyContentTypeBean.Builder builder = new CopyContentTypeBean.Builder()
				.sourceContentType(type).icon(copyContentTypeForm.getIcon()).name(copyContentTypeForm.getName())
				.newVariable(copyContentTypeForm.getVariable());

		setHostAndFolderAsIdentifer(copyContentTypeForm.getFolder(), copyContentTypeForm.getHost(), user, builder);
		final ContentType contentTypeSaved = contentTypeAPI.copyFromAndDependencies(builder.build());

		return ImmutableMap.builder()
				.putAll(contentTypeHelper.contentTypeToMap(
						contentTypeAPI.find(contentTypeSaved.variable()), user))
				.put(MAP_KEY_WORKFLOWS,
						this.workflowHelper.findSchemesByContentType(contentTypeSaved.id(), user))
				.put(MAP_KEY_SYSTEM_ACTION_MAPPINGS,
						this.workflowHelper.findSystemActionsByContentType(contentTypeSaved, user)
								.stream()
						.collect(Collectors.toMap(SystemActionWorkflowActionMapping::getSystemAction, mapping->mapping)))
				.build();
	}

	/**
	 * Creates one or more Content Types specified in the Content Type Form parameter. This allows
	 * users to easily create more than one Content Type in a single request.
	 *
	 * @param req  The current instance of the {@link HttpServletRequest}.
	 * @param res  The current instance of the {@link HttpServletResponse}.
	 * @param form The {@link ContentTypeForm} containing the required information to create the
	 *             Content Type(s).
	 *
	 * @return The JSON response with the Content Type(s) created.
	 *
	 * @throws DotDataException An error occurs when persisting the Content Type(s) in the
	 *                          database.
	 */
	@POST
	@JSONP
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "postContentTypeCreate",
			summary = "Creates one or more content types",
			description = "Creates one or more content types specified in the JSON payload.\n\n " +
						  "Returns a list entity containing the created content type objects.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type(s) created successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fields\": [],\n" +
															"      \"fixed\": true,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"name\": \"string\",\n" +
															"      \"owner\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"systemActionMappings\": {},\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": null,\n" +
															"  \"permissions\": []\n" +
															"}"
											)
									},
									schema = @Schema(implementation = ResponseEntityListMapView.class)
							)
					),
					@ApiResponse(responseCode = "400", description = "Bad Request"),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "415", description = "Unsupported Media Type"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public final Response createType(@Context final HttpServletRequest req,
									 @Context final HttpServletResponse res,
									 @RequestBody(
											 description = "Accepts either a single content-type object or an array. " +
														   "The body is the content-type object directly (not wrapped in a 'contentType' envelope).\n\n" +
														   "**Required properties:**\n" +
														   "- `clazz` *(string)* — the base type, as a case-insensitive base-type name: " +
														   "`CONTENT`, `WIDGET`, `FORM`, `FILEASSET`, `HTMLPAGE`, `PERSONA`, `VANITY_URL`, `KEY_VALUE`, or `DOTASSET`.\n" +
														   "- `name` *(string)* — display name\n\n" +
														   "**Common optional properties:**\n" +
														   "- `variable` *(string)* — Velocity variable name (unique, alphanumeric, starts with a letter; auto-generated if omitted)\n" +
														   "- `host` *(string)* — site identifier UUID or the literal `SYSTEM_HOST` (defaults to the default site)\n" +
														   "- `folder` *(string)* — folder identifier UUID or the literal `SYSTEM_FOLDER` (defaults to `SYSTEM_FOLDER`)\n" +
														   "- `description` *(string)*\n" +
														   "- `workflow` *(array of workflow scheme UUIDs)* — e.g. `[\"d61a59e1-a49c-46f2-a929-db2b4bfa88b2\"]` for System Workflow. " +
														   "GET responses return `workflows` (plural, array of scheme objects); that key is read-only and ignored " +
														   "on write, so send `workflow` to set the schemes. Accepted values: an array of scheme ids, variable names " +
														   "or scheme objects; a string with one id or variable name, or several comma-separated; " +
														   "`null` or `[]` for no schemes. Any other type is rejected with a 400.\n" +
														   "- `fields` *(array of field objects)* — see field schema below (`ContentTypeFieldView`)\n" +
														   "- `metadata` *(object)* — known keys: `CONTENT_EDITOR2_ENABLED` (boolean), `DOT_STYLE_EDITOR_SCHEMA` (JSON string)\n" +
														   "- `systemActionMappings` *(object)* — maps system actions (`NEW`, `EDIT`, `PUBLISH`, `UNPUBLISH`, `ARCHIVE`, `UNARCHIVE`, `DELETE`, `DESTROY`) to workflow action UUIDs\n\n" +
														   "**WIDGET content types:** Creating `clazz: WIDGET` automatically adds `widgetTitle`, `widgetUsage`, `widgetCode`, and `widgetPreexecute`. " +
														   "`widgetCode` is an `ImmutableConstantField`; set the field's `values` property on the content type. " +
														   "Putting `widgetCode` in a workflow contentlet body is silently ignored.\n\n" +
														   "**Field object schema** (each item in `fields[]`):\n" +
														   "- `clazz` *(string, required)* — the field type as a case-insensitive short name: " +
														   "`TEXT`, `TEXT_AREA`, `STORY_BLOCK_FIELD`, `WYSIWYG`, `BINARY`, `IMAGE`, `FILE`, `TAG`, `CATEGORY`, " +
														   "`CHECKBOX`, `RADIO`, `SELECT`, `MULTI_SELECT`, `DATE`, `TIME`, `DATE_TIME`, `KEY_VALUE`, `JSON_FIELD`, " +
														   "`CONSTANT`, `HIDDEN`, `CUSTOM_FIELD`, `RELATIONSHIP`, `ROW_FIELD` *(layout marker)*, `COLUMN_FIELD` *(layout marker)*. " +
														   "The fully-qualified `Immutable*` class name is also accepted.\n" +
														   "- `name`, `variable`, `dataType` (one of `TEXT`, `LONG_TEXT`, `SYSTEM`, `BOOL`, `INTEGER`, `FLOAT`, `DATE`), " +
														   "`required`, `indexed`, `listed`, `sortOrder` *(integer, position in the fields array)*\n" +
														   "- ⚠️ **`dataType` is the storage type, not the UI type.** Asset-reference fields — " +
														   "`ImmutableImageField`, `ImmutableFileField`, `ImmutableBinaryField` — use `dataType: TEXT` " +
														   "(they store a reference in a text column), **never** `SYSTEM`. Reserve `SYSTEM` for true " +
														   "layout/tab/relationship system fields (rows, columns, dividers, permission/relationship tabs).\n" +
														   "- `values` *(string)* — for Radio/Select/Checkbox: newline-separated `Display|value` pairs. " +
														   "For a boolean field use `ImmutableRadioField` + `dataType: BOOL` + `values: 'True|true\\r\\nFalse|false'` — there is no dedicated Boolean field class.\n\n" +
														   "**Layout encoding:** Rows and columns are regular field entries placed in `fields[]`. " +
														   "`ImmutableRowField` begins a new row; `ImmutableColumnField` begins a new column inside that row; " +
														   "following content fields belong to the most-recent column until the next marker.",
											 required = true,
											 content = @Content(
													 schema = @Schema(implementation = ContentTypeRequestView.class),
													 examples = {
															 @ExampleObject(
																	 value = "[\n" +
																			 "  {\n" +
																			 "    \"clazz\": \"CONTENT\",\n" +
																			 "    \"defaultType\": false,\n" +
																			 "    \"name\": \"The Content Type 1\",\n" +
																			 "    \"description\": \"THE DESCRIPTION\",\n" +
																			 "    \"host\": \"48190c8c-42c4-46af-8d1a-0cd5db894797\",\n" +
																			 "    \"owner\": \"dotcms.org.1\",\n" +
																			 "    \"variable\": \"TheContentType1\",\n" +
																			 "    \"fixed\": false,\n" +
																			 "    \"system\": false,\n" +
																			 "    \"folder\": \"SYSTEM_FOLDER\",\n" +
																			 "    \"systemActionMappings\": {\n" +
																			 "      \"NEW\": \"ceca71a0-deee-4999-bd47-b01baa1bcfc8\",\n" +
																			 "      \"PUBLISH\": \"ceca71a0-deee-4999-bd47-b01baa1bcfc8\"\n" +
																			 "    },\n" +
																			 "    \"workflow\": [\n" +
																			 "      \"d61a59e1-a49c-46f2-a929-db2b4bfa88b2\"\n" +
																			 "    ]\n" +
																			 "  },\n" +
																			 "  {\n" +
																			 "    \"clazz\": \"CONTENT\",\n" +
																			 "    \"defaultType\": false,\n" +
																			 "    \"name\": \"The Content Type 2\",\n" +
																			 "    \"description\": \"THE DESCRIPTION\",\n" +
																			 "    \"host\": \"48190c8c-42c4-46af-8d1a-0cd5db894797\",\n" +
																			 "    \"owner\": \"dotcms.org.1\",\n" +
																			 "    \"variable\": \"TheContentType2\",\n" +
																			 "    \"fixed\": false,\n" +
																			 "    \"system\": false,\n" +
																			 "    \"folder\": \"SYSTEM_FOLDER\",\n" +
																			 "    \"workflow\": [\n" +
																			 "      \"d61a59e1-a49c-46f2-a929-db2b4bfa88b2\"\n" +
																			 "    ]\n" +
																			 "  }\n" +
																			 "]"
															 )
													 }
											 )
									 ) final ContentTypeForm form)
			throws DotDataException {
		final InitDataObject initData =
				new WebResource.InitBuilder(webResource)
						.requestAndResponse(req, res)
						.requiredBackendUser(false)
						.requiredFrontendUser(false)
						.rejectWhenNoUser(true)
						.init();
		final User user = initData.getUser();
		// Outside the try so the 400 is not turned into a 500 by the catch-all below.
		ContentTypeHelper.checkWorkflowShape(null == form ? null : form.getRequestJson());
		try {
			checkNotNull(form, "The 'form' parameter is required");
			Logger.debug(this, ()->String.format("Creating Content Type(s): %s", form.getRequestJson()));
			final HttpSession session = req.getSession(false);
			final Iterable<ContentTypeForm.ContentTypeFormEntry> typesToSave = form.getIterable();
			final List<Map<String, Object>> savedContentTypes = new ArrayList<>();

			for (final ContentTypeForm.ContentTypeFormEntry entry : typesToSave) {
				final ContentType type = contentTypeHelper.evaluateContentTypeRequest(
						entry.contentType, user, true
				);

				if (UtilMethods.isSet(type.id()) && !UUIDUtil.isUUID(type.id())) {
					return ExceptionMapperUtil.createResponse(null, String.format("Content Type ID " +
							"'%s' is either not set, or is not a valid UUID", type.id()));
				}

				final Tuple2<ContentType, List<SystemActionWorkflowActionMapping>>  tuple2 =
						this.saveContentTypeAndDependencies(type, initData.getUser(),
								entry.workflows,
							form.getSystemActions(), APILocator.getContentTypeAPI(user, true), true);
				final ContentType contentTypeSaved = tuple2._1;
				final ImmutableMap<String, Object> responseMap = ImmutableMap.<String, Object>builder()
						.putAll(contentTypeHelper.contentTypeToMap(contentTypeSaved, user))
						.put(MAP_KEY_WORKFLOWS,
								this.workflowHelper.findSchemesByContentType(contentTypeSaved.id(),
										initData.getUser()))
						.put(MAP_KEY_SYSTEM_ACTION_MAPPINGS, tuple2._2.stream()
								.collect(Collectors.toMap(SystemActionWorkflowActionMapping::getSystemAction, mapping->mapping)))
						.build();
				savedContentTypes.add(responseMap);
				// save the last one to the session to be compliant with #13719
				if(null != session){
                  session.removeAttribute(SELECTED_STRUCTURE_KEY);
				}
			}
			return Response.ok(new ResponseEntityListMapView(savedContentTypes)).build();
		} catch (final IllegalArgumentException e) {
			final String errorMsg = String.format("Missing required information when creating Content Type(s): " +
					"%s", ExceptionUtil.getErrorMessage(e));
			Logger.debug(this, errorMsg, e);
			return ExceptionMapperUtil.createResponse(null, errorMsg);
		}catch (final DotStateException | DotDataException e) {
			final String errorMsg = String.format("Failed to create Content Type(s): %s", ExceptionUtil.getErrorMessage(e));
			Logger.error(this, errorMsg, e);
			return ExceptionMapperUtil.createResponse(null, errorMsg);
		} catch (final DotSecurityException e) {
			Logger.warnAndDebug(this.getClass(), String.format("User '%s' does not have permission to create " +
					"Content Type(s)", user.getUserId()), e);
			throw new ForbiddenException(e);
		} catch (final Exception e) {
			final String errorMsg = String.format("An error occurred when creating Content Type(s): " +
					"%s", ExceptionUtil.getErrorMessage(e));
			Logger.error(this, errorMsg, e);
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	/**
	 * Updates the Content Type based on the given ID or Velocity variable name.
	 *
	 * @param idOrVar The ID or Velocity variable name of the Content Type to update.
	 * @param form    The {@link ContentTypeForm} containing the required information to update the
	 *                Content Type.
	 * @param req     The current instance of the {@link HttpServletRequest}.
	 * @param res     The current instance of the {@link HttpServletResponse}.
	 *
	 * @return The JSON response with the updated information of the Content Type.
	 */
	@PUT
	@Path("/id/{idOrVar}")
	@JSONP
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({ MediaType.APPLICATION_JSON })
	@Operation(
			operationId = "putContentTypeUpdate",
			summary = "Updates a content type",
			description = "Updates the content type based on the given ID or Velocity variable name.\n\n" +
			"⚠️ **Destructive semantics.** (with two exceptions). This endpoint treats the request body as the full desired state. " +
			"Any editable property (including items in `fields[]`) absent from the body will be removed. " +
			"**Exception: `metadata`** — if the `metadata` key is absent from the request body, the server " +
			"preserves the existing metadata unchanged. To explicitly clear all metadata, send `\"metadata\": null`.\n\n" +
			"**Exception: workflow schemes** — only `workflow` (array of scheme UUIDs or scheme objects) sets them. " +
			"If `workflow` is absent, the existing schemes are preserved unchanged; the `workflows` array GET returns is " +
			"read-only and ignored on write. Accepted `workflow` values: an array of scheme ids, variable names or scheme objects; " +
			"a string with one id or variable name, or several comma-separated (`\"a,b\"`); `null` or `[]` to remove every scheme. " +
			"Any other type (number, boolean, object) is rejected with a 400.\n\n" +
			"**Recommended update pattern:**\n" +
			"1. `GET /api/v1/contenttype/id/{idOrVar}` to fetch the current object.\n" +
			"2. Mutate the returned object in place. To change the schemes, send `workflow` (see accepted values above); editing `workflows` has no effect.\n" +
			"3. PUT the entire mutated object back.\n\n" +
			"This is also the only supported way to add, remove, or modify individual fields — " +
			"the `/api/v1/contenttype/{typeId}/fields/**` family is deprecated in favor of this full-CT PUT.\n\n" +
			"⚠️ **`systemActionMappings` is validated on write.** Each entry's `workflowAction.id` must still exist; " +
			"if a mapping points to a deleted workflow action, the entire PUT fails with " +
			"`\"The workflow action with the id <uuid> does not exists\"`. When round-tripping the object, prune " +
			"`systemActionMappings` entries you do not intend to update — or omit the `systemActionMappings` property " +
			"entirely if no mapping changes are needed.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type updated successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": {\n" +
															"    \"baseType\": \"string\",\n" +
															"    \"clazz\": \"string\",\n" +
															"    \"defaultType\": true,\n" +
															"    \"fields\": [],\n" +
															"    \"fixed\": true,\n" +
															"    \"folder\": \"string\",\n" +
															"    \"folderPath\": \"string\",\n" +
															"    \"host\": \"string\",\n" +
															"    \"iDate\": 0,\n" +
															"    \"icon\": \"string\",\n" +
															"    \"id\": \"string\",\n" +
															"    \"layout\": [],\n" +
															"    \"metadata\": {},\n" +
															"    \"modDate\": 0,\n" +
															"    \"multilingualable\": true,\n" +
															"    \"name\": \"string\",\n" +
															"    \"siteName\": \"string\",\n" +
															"    \"sortOrder\": 0,\n" +
															"    \"system\": true,\n" +
															"    \"systemActionMappings\": {},\n" +
															"    \"variable\": \"string\",\n" +
															"    \"versionable\": true,\n" +
															"    \"workflows\": []\n" +
															"  },\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": null,\n" +
															"  \"permissions\": []\n" +
															"}"
											)
									},
									schema = @Schema(implementation = ResponseEntityContentTypeDetailView.class)
							)
					),
					@ApiResponse(responseCode = "400", description = "Bad Request"),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "404", description = "Not Found"),
					@ApiResponse(responseCode = "415", description = "Unsupported Media Type"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public Response updateType(@PathParam("idOrVar") @Parameter(
										required = true,
										description = "The ID or Velocity variable name of the content type to update.\n\n" +
												"Example value: `htmlpageasset` (Default page content type)",
										schema = @Schema(type = "string")
								) final String idOrVar,
								@RequestBody(
										description = "The minimum required properties for a successful update are " +
												"`clazz`, `id`, and `name`.\n\n" +
												"May also optionally include the following special properties:\n\n" +
												"| Property | Value | Description |\n" +
												"|-|-|-|\n" +
												"| `systemActionMappings` | JSON Object | Maps " +
												"[Default Workflow Actions](https://www.dotcms.com/docs/latest/managing-" +
												"workflows#DefaultActions) (as keys) " +
												"to workflow action identifiers (as values) for this content type.|\n" +
												"| `workflow` | List of Strings, String or null | A list of identifiers of workflow " +
												"schemes to be associated with the content type. When absent, the current " +
												"schemes are kept; `workflows` (the scheme objects GET returns) is ignored. " +
												"Also accepts a single id or variable name, a comma-separated string of them, " +
												"or `null` (no schemes); any other type is rejected with a 400.|",
										required = true,
										content = @Content(
												schema = @Schema(implementation = ContentTypeRequestView.class),
												examples = {
														@ExampleObject(
																value = "{\n" +
																		"  \"clazz\": \"com.dotcms.contenttype.model.type" +
																		".ImmutableSimpleContentType\",\n" +
																		"  \"defaultType\": false,\n" +
																		"  \"id\": \"39fecdb0-46cc-40a9-a056-f2e1a80ea78c\",\n" +
																		"  \"name\": \"The Content Type 2\",\n" +
																		"  \"description\": \"THE DESCRIPTION 2\",\n" +
																		"  \"host\": \"48190c8c-42c4-46af-8d1a-0cd5db894797\",\n" +
																		"  \"owner\": \"dotcms.org.1\",\n" +
																		"  \"variable\": \"TheContentType1\",\n" +
																		"  \"fixed\": false,\n" +
																		"  \"system\": false,\n" +
																		"  \"folder\": \"SYSTEM_FOLDER\",\n" +
																		"  \"workflow\": [\n" +
																		"    \"d61a59e1-a49c-46f2-a929-db2b4bfa88b2\"\n" +
																		"  ]\n" +
																		"}"
														)
												}
										)
								) final ContentTypeForm form,
								@Context final HttpServletRequest req, @Context final HttpServletResponse res) {
		final InitDataObject initData =
				new WebResource.InitBuilder(webResource)
						.requestAndResponse(req, res)
						.requiredBackendUser(false)
						.requiredFrontendUser(false)
						.rejectWhenNoUser(true)
						.init();
		final User user = initData.getUser();
		final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user, true);
		// Outside the try so the 400 is not turned into a 500 by the catch-all below.
		ContentTypeHelper.checkWorkflowShape(null == form ? null : form.getRequestJson());
		try {
			checkNotNull(form, "The 'form' parameter is required");
			ContentType contentType = contentTypeHelper.evaluateContentTypeRequest(
					idOrVar, form.getContentType(), user, false
			);
			Logger.debug(this, () -> String.format("Updating content type: '%s'", form.getRequestJson()));
			checkNotEmpty(contentType.id(), BadRequestException.class,
					"Content Type 'id' attribute must be set");

			contentType = contentTypeHelper.preserveMetadataIfAbsent(
					contentType, form.getRequestJson(), contentTypeAPI);
			// Like metadata above: a body without a `workflow` key leaves the schemes as they are.
			final List<WorkflowFormEntry> workflows =
					ContentTypeHelper.requestContainsWorkflow(form.getRequestJson())
							? form.getWorkflows() : null;

			final Tuple2<ContentType, List<SystemActionWorkflowActionMapping>> tuple2 =
					this.saveContentTypeAndDependencies(contentType, user,
							workflows, form.getSystemActions(),
							contentTypeAPI, false);
			final ImmutableMap.Builder<String, Object> builderMap =
					ImmutableMap.<String, Object>builder()
							.putAll(contentTypeHelper.contentTypeToMap(tuple2._1, user))
							.put(MAP_KEY_WORKFLOWS,
									this.workflowHelper.findSchemesByContentType(
											contentType.id(), initData.getUser()))
							.put(MAP_KEY_SYSTEM_ACTION_MAPPINGS, tuple2._2.stream()
									.collect(Collectors.toMap(
											SystemActionWorkflowActionMapping::getSystemAction,
											mapping -> mapping)));
			return Response.ok(new ResponseEntityContentTypeDetailView(builderMap.build())).build();
		} catch (final NotFoundInDbException e) {
			Logger.debug(this, e, () -> String.format("Content Type with ID or var name '%s' was not found", idOrVar));
			return ExceptionMapperUtil.createResponse(e, Response.Status.NOT_FOUND);
		} catch (final IllegalArgumentException e) {
			return ExceptionMapperUtil.createResponse(null, e.getMessage());
		} catch (final DotStateException | DotDataException e) {
			final String errorMsg = String.format("Failed to update Content Type with ID or var name " +
					"'%s': %s", idOrVar, ExceptionUtil.getErrorMessage(e));
			Logger.error(this, errorMsg, e);
			return ExceptionMapperUtil.createResponse(null, errorMsg);
		} catch (final DotSecurityException e) {
			Logger.warnAndDebug(this.getClass(), String.format("User '%s' does not have permission to update Content Type with ID or var name " +
					"'%s'", user.getUserId(), idOrVar), e);
			throw new ForbiddenException(e);
		} catch (final Exception e) {
			Logger.error(this, String.format("An error occurred when updating Content Type with ID or var name " +
					"'%s': %s", idOrVar, ExceptionUtil.getErrorMessage(e)), e);
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	/**
	 * Saves the specified Content Type and properly handles additional data associated to it, such
	 * as Workflow information.
	 * <p>
	 * Multi-Select and Checkbox options sent with the Content Type are checked for commas in their
	 * values before anything is saved (see {@link #validateOptionValuesHaveNoComma}).
	 *
	 * @param contentType          The {@link ContentType} to save.
	 * @param user                 The {@link User} executing this action.
	 * @param workflows            The Workflow Schemes to associate to the Content Type, or
	 *                             {@code null} to leave its current schemes untouched.
	 * @param systemActionMappings The {@link List} of {@link Tuple2} containing the
	 *                             {@link WorkflowAPI.SystemAction} and the {@link String}
	 *                             representing the Workflow Action ID.
	 * @param contentTypeAPI       The {@link ContentTypeAPI} instance to use.
	 * @param isNew                A {@link Boolean} indicating if the Content Type is new or not.
	 *
	 * @return A {@link Tuple2} containing the saved {@link ContentType} and the {@link List} of
	 * {@link SystemActionWorkflowActionMapping} associated to it.
	 *
	 * @throws DotSecurityException The specified User doesn't have the required permissions to
	 *                              perform this action.
	 * @throws DotDataException     An error occurs when persisting the Content Type in the
	 *                              database.
	 */
	@WrapInTransaction
	private Tuple2<ContentType, List<SystemActionWorkflowActionMapping>> saveContentTypeAndDependencies (final ContentType contentType,
																								   final User user,
																								   @Nullable final List<WorkflowFormEntry> workflows,
																								   final List<Tuple2<WorkflowAPI.SystemAction,String>> systemActionMappings,
																								   final ContentTypeAPI contentTypeAPI,
																								   final boolean isNew) throws DotSecurityException, DotDataException, UniqueFieldValueDuplicatedException {

		this.validateOptionValuesHaveNoComma(contentType, user, isNew);
		ContentType contentTypeSaved = contentTypeAPI.save(contentType);
		if (null != workflows) {
			this.contentTypeHelper.saveSchemesByContentType(contentTypeSaved, workflows);
		}

		if (!isNew) {
			this.handleFields(contentTypeSaved.id(), contentType.fieldMap(
					this.contentTypeHelper::generateFieldKey
			), user, contentTypeAPI);
		}

		// Make sure we have the correct layout for the content type
		contentTypeSaved = this.contentTypeHelper.fixLayoutIfNecessary(
				contentTypeSaved.id(), user
		);

		// Processing the content type action mappings
		final List<SystemActionWorkflowActionMapping> systemActionWorkflowActionMappings =
				this.contentTypeHelper.processWorkflowActionMapping(
						contentTypeSaved, user, systemActionMappings, isNew
				);

		return Tuple.of(contentTypeSaved, systemActionWorkflowActionMappings);
	}

	/**
	 * Rejects the request when a Multi-Select or Checkbox field sent with the Content Type has a
	 * comma in an option value, before anything is saved. Their selected options are stored as one
	 * comma-separated string, so such a value would be split apart on read.
	 * <p>
	 * When the Content Type is being created, every field is new and is checked. When it is being
	 * updated, each field is looked up in the stored Content Type, by id or by variable, and is
	 * only checked when it is new or its options changed, so a Content Type saved before this rule
	 * can still be updated, or pushed again from the CLI, while its options stay as they are.
	 *
	 * @param contentType The {@link ContentType} from the request, with its fields.
	 * @param user        The {@link User} executing this action.
	 * @param isNew       {@code true} when the Content Type is being created.
	 *
	 * @throws DotDataValidationException An option value contains a comma; the message names every
	 *                                    offending option.
	 * @throws DotDataException           An error occurred when reading the stored fields.
	 * @throws DotSecurityException       The user cannot edit the Content Type.
	 */
	private void validateOptionValuesHaveNoComma(final ContentType contentType, final User user,
			final boolean isNew) throws DotDataException, DotSecurityException {

		final FieldAPI fieldAPI = APILocator.getContentTypeFieldAPI();
		for (final Field field : contentType.fields()) {
			// A new type has nothing stored yet, even when the request brings its own id
			fieldAPI.validateOptionValuesHaveNoComma(FieldBuilder.builder(field)
					.contentTypeId(isNew ? null : contentType.id()).build(), user);
		}
	}

	/**
	 * We need to handle in this way b/c when the content type exists the fields are not being
	 * updated
	 *
	 * @param contentTypeId           the content type id
	 * @param newContentTypeFieldsMap the content type fields found in the request
	 * @param user                    the user performing the action
	 * @param contentTypeAPI          the content type api
	 * @throws DotDataException     if there is an error with the data
	 * @throws DotSecurityException if the user does not have the required permissions
	 */
	@WrapInTransaction
	private void handleFields(final String contentTypeId,
			final Map<String, Field> newContentTypeFieldsMap, final User user,
			final ContentTypeAPI contentTypeAPI) throws DotDataException, DotSecurityException, UniqueFieldValueDuplicatedException {

		final ContentType currentContentType = contentTypeAPI.find(contentTypeId);

		final DiffResult<FieldDiffItemsKey, Field> diffResult = new FieldDiffCommand(contentTypeId).
				applyDiff(
						currentContentType.fieldMap(this.contentTypeHelper::generateFieldKey),
						newContentTypeFieldsMap
				);

		if (!diffResult.getToDelete().isEmpty()) {
			APILocator.getContentTypeFieldAPI().deleteFields(
					diffResult.getToDelete().values().stream().
							map(Field::id).
							collect(Collectors.toList()), user
			);
		}

		if (!diffResult.getToAdd().isEmpty()) {
			APILocator.getContentTypeFieldAPI().saveFields(
					new ArrayList<>(diffResult.getToAdd().values()), user
			);
		}

		if (!diffResult.getToUpdate().isEmpty()) {
			handleUpdateFieldAndFieldVariables(user, diffResult);
		}
	}

	/**
	 * Handles the update of fields and field variables based on the difference result.
	 *
	 * @param user          The user performing the update.
	 * @param diffResult    The result of the field differences.
	 * @throws DotSecurityException If a security exception occurs.
	 * @throws DotDataException     If a data exception occurs.
	 */
	private void handleUpdateFieldAndFieldVariables(
			final User user, final DiffResult<FieldDiffItemsKey, Field> diffResult)
            throws DotSecurityException, DotDataException, UniqueFieldValueDuplicatedException {

		final List<Field> fieldToUpdate = new ArrayList<>();
		final List<Tuple2<Field, List<DiffItem>>> fieldVariableToUpdate = new ArrayList<>();

		for (final Map.Entry<FieldDiffItemsKey, Field> entry : diffResult.getToUpdate().entrySet()) {

			final Map<Boolean, List<DiffItem>> diffPartition = // split the differences between the ones that are for the field and the ones that are for field variables
					entry.getKey().getDiffItems().stream().collect(Collectors.partitioningBy(diff -> diff.getVariable().startsWith("fieldVariable.")));
			final List<DiffItem> fieldVariableList = diffPartition.get(Boolean.TRUE);  // field variable diffs
			final List<DiffItem> fieldList         = diffPartition.get(Boolean.FALSE); // field diffs
			if (UtilMethods.isSet(fieldList)) {
				Logger.debug(this, () -> "Updating the field : " + entry.getValue().variable() + " diff: "
						+ fieldList);
				fieldToUpdate.add(entry.getValue());
			}

			if (UtilMethods.isSet(fieldVariableList)) {
				Logger.debug(this, () -> "Updating the field - field Variables : " + entry.getValue().variable() + " diff: " + fieldVariableList);
				fieldVariableToUpdate.add(Tuple.of(entry.getValue(), fieldVariableList));
			}
		}

		if (UtilMethods.isSet(fieldToUpdate)) { // any diff on fields, so update the fields (but not update field variables :( )
			APILocator.getContentTypeFieldAPI().saveFields(fieldToUpdate, user);
		}

		// any diff on field variables, lets see what kind of diffs are.
		if (UtilMethods.isSet(fieldVariableToUpdate)) {
			handleUpdateFieldVariables(user, fieldVariableToUpdate);
		}
	}

	/**
	 * Handles the update of field variables for a given user and a list of field variable tuples.
	 *
	 * @param user                  The user object for which the field variables will be updated.
	 * @param fieldVariableToUpdate List of tuples containing the field and a list of diff items to
	 *                              update.
	 * @throws DotDataException     If there is an error accessing the data.
	 * @throws DotSecurityException If there is a security error.
	 */
	private void handleUpdateFieldVariables(
			final User user, final List<Tuple2<Field, List<DiffItem>>> fieldVariableToUpdate)
            throws DotDataException, DotSecurityException, UniqueFieldValueDuplicatedException {

		for (final Tuple2<Field, List<DiffItem>> fieldVariableTuple : fieldVariableToUpdate) {
			handleUpdateFieldVariables(user, fieldVariableTuple);
		}
	}

	/**
	 * Handles the update of field variables for a user and field variable tuple.
	 *
	 * @param user               the user performing the update
	 * @param fieldVariableTuple the tuple containing the field and list of diff items
	 * @throws DotDataException     if there is an issue with data access
	 * @throws DotSecurityException if there is a security issue
	 */
	private void handleUpdateFieldVariables(
			final User user, final Tuple2<Field, List<DiffItem>> fieldVariableTuple)
            throws DotDataException, DotSecurityException, UniqueFieldValueDuplicatedException {

		final Map<String, FieldVariable> fieldVariableMap =
				fieldVariableTuple._1().fieldVariablesMap();
		for (final DiffItem diffItem : fieldVariableTuple._2()) {

			final var detail = diffItem.getDetail();

			// normalizing the real varname
			final String fieldVariableVarName = StringUtils.replace(diffItem.getVariable(),
					"fieldVariable.", StringPool.BLANK);
			if ("delete".equals(detail) &&
					fieldVariableMap.containsKey(fieldVariableVarName)) {

				APILocator.getContentTypeFieldAPI()
						.delete(fieldVariableMap.get(fieldVariableVarName));
			}

			// if add or update, it is pretty much the same
			if ("add".equals(detail) || "update".equals(detail)) {

				if ("update".equals(detail) &&
						!fieldVariableMap.containsKey(fieldVariableVarName)) {
					// on update get the current field and gets the id
					continue;
				}

				APILocator.getContentTypeFieldAPI()
						.save(fieldVariableMap.get(fieldVariableVarName), user);
			}
		}
	}

	@DELETE
	@Path("/id/{idOrVar}")
	@JSONP
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "deleteContentType",
			summary = "Deletes a content type",
			description = "Deletes the content type based on the provided ID or Velocity variable name.\n\n" +
			"⚠️ **Note:** The `entity` field in the response is a **JSON-encoded string**, not an object. " +
			"Typed clients must call `JSON.parse(entity)` before use to get `{ \"deleted\": \"<typeId>\" }`. " +
			"This differs from other endpoints in the same family where `entity` is a direct object.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type deleted successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": \"{\\\"deleted\\\":\\\"string\\\"}\",\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": null,\n" +
															"  \"permissions\": []\n" +
															"}"
											)
									},
									schema = @Schema(implementation = ResponseEntityContentTypeJsonView.class)
							)
					),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "404", description = "Content type not found"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public Response deleteType(@PathParam("idOrVar") @Parameter(
										required = true,
										description = "The ID or Velocity variable name of the content type to delete.",
										schema = @Schema(type = "string")
								) final String idOrVar,
							   @Context final HttpServletRequest req, @Context final HttpServletResponse res) throws JSONException {

		final InitDataObject initData = this.webResource.init(null, req, res, true, null);
		final User user = initData.getUser();

		final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user, true);

		try {
			ContentType type;
			try {
				type = contentTypeAPI.find(idOrVar);
			} catch (NotFoundInDbException nfdb) {
				return Response.status(404).build();
			}

			contentTypeAPI.delete(type);

			JSONObject joe = new JSONObject();
			joe.put("deleted", type.id());

			return Response.ok(new ResponseEntityContentTypeJsonView(joe.toString())).build();
		} catch (final DotSecurityException e) {
			throw new ForbiddenException(e);
		} catch (final Exception e) {
			Logger.error(this, String.format("Error deleting content type identified by (%s) ",idOrVar), e);
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	/**
	 * Returns a Content Type by its ID or Velocity variable name. Requests without a user follow
	 * the anonymous access setting for the content APIs.
	 *
	 * @param idOrVar    The ID or Velocity variable name of the Content Type.
	 * @param req        The current instance of the {@link HttpServletRequest}.
	 * @param res        The current instance of the {@link HttpServletResponse}.
	 * @param languageId The Language ID, used for internationalization purposes.
	 * @param paramLive  Whether live versions of language variables are used.
	 *
	 * @return The Content Type in its JSON format.
	 *
	 * @throws DotDataException An error occurred when interacting with the database.
	 */
	@GET
	@Path("/id/{idOrVar}")
	@JSONP
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "getContentTypeIdVar",
			summary = "Retrieves a single content type",
			description = "Returns one content type based on the provided ID or Velocity variable name.\n\n" +
					"The response includes a `fields[]` array describing every field on the type. " +
					"Each field has a `clazz` property (e.g. `ImmutableBinaryField`, `ImmutableImageField`, `ImmutableTextField`) " +
					"that determines what values the field accepts. This is particularly important for file-like fields: " +
					"`ImmutableBinaryField` only accepts a `temp_<id>` from `POST /api/v1/temp`; " +
					"`ImmutableImageField` accepts a `temp_<id>` or a dotAsset `identifier`. " +
					"Always inspect `fields[].clazz` before attempting to set binary or image field values via the workflow fire endpoint.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type retrieved successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fields\": [],\n" +
															"      \"fixed\": false,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"name\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"variable\": \"string\",\n" +
															"      \"systemActionMappings\": {},\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  },\n" +
															"  \"permissions\": []\n" +
															"}\n"
											)
									},
									schema = @Schema(implementation = ResponseEntityContentTypeDetailView.class)
							)
					),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "404", description = "Not Found"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public Response getType(
			@PathParam("idOrVar") @Parameter(
					required = true,
					description = "The ID or Velocity variable name of the content type to retrieve.\n\n" +
								  "Variable name example: `htmlpageasset` (Default page content type)",
					schema = @Schema(type = "string")) final String idOrVar,
			@Context final HttpServletRequest req,
			@Context final HttpServletResponse res,
			@QueryParam("languageId") @Parameter(
					description = "The language ID for localization.",
					schema = @Schema(type = "integer")) final Long languageId,
			@QueryParam("live") @Parameter(
					description = "Determines whether live versions of language variables are used in the returned object.",
					schema = @Schema(type = "boolean")) final Boolean paramLive) throws DotDataException {
		final InitDataObject initData = this.webResource.init(null, req, res, false, null);
		return retrieveContentType(initData, req, idOrVar, languageId, paramLive, false, null);
	}

	/**
	 * Returns a Content Type with the Velocity code of its Custom Fields rendered, as the back-end
	 * content editor shows them. Requires a logged-in back-end user.
	 *
	 * @param idOrVar         The ID or Velocity variable name of the Content Type.
	 * @param req             The current instance of the {@link HttpServletRequest}.
	 * @param res             The current instance of the {@link HttpServletResponse}.
	 * @param languageId      The Language ID, used for internationalization purposes.
	 * @param paramLive       Whether live versions of language variables are used.
	 * @param contentletInode Optional contentlet inode whose values are available to the Custom
	 *                        Fields while they are rendered.
	 *
	 * @return The Content Type in its JSON format, with a {@code rendered} attribute on each
	 * rendered Custom Field.
	 *
	 * @throws DotDataException An error occurred when interacting with the database.
	 */
	@GET
	@Path("/render/id/{idOrVar}")
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON, "application/javascript"})
	@Operation(
			operationId = "getContentTypeRenderedCustomFieldIdVar",
			summary = "Retrieves a single content type with their rendered custom fields",
			description = "Returns a content type based on the provided ID or Velocity variable " +
					"name. Additionally, the Velocity code in all of its custom fields will be parsed. " +
					"Requires a logged-in back-end user.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content type retrieved successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fields\": [],\n" +
															"      \"fixed\": false,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"name\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"variable\": \"string\",\n" +
															"      \"systemActionMappings\": {},\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  },\n" +
															"  \"permissions\": []\n" +
															"}\n"
											)
									}
							)
					),
					@ApiResponse(responseCode = "401", description = "Unauthorized"),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "404", description = "Not Found"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public Response getTypeWithRenderedCustomFields(
			@PathParam("idOrVar") @Parameter(
					required = true,
					description = "The ID or Velocity variable name of the content type to retrieve.\n\n" +
								  "Variable name example: `htmlpageasset` (Default page content type)",
					schema = @Schema(type = "string")) final String idOrVar,
			@Context final HttpServletRequest req,
			@Context final HttpServletResponse res,
			@QueryParam("languageId") @Parameter(
					description = "The language ID for localization.",
					schema = @Schema(type = "integer")) final Long languageId,
			@QueryParam("live") @Parameter(
					description = "Determines whether live versions of language variables are used in the returned object.",
					schema = @Schema(type = "boolean")) final Boolean paramLive,
			@QueryParam("inode") @Parameter(
					description = "Optional contentlet inode. When provided, contentlet-specific " +
								  "Velocity variables ($inode, $identifier, $lang, etc.) will be " +
								  "available when rendering Custom Fields.",
					schema = @Schema(type = "string")) final String contentletInode) throws DotDataException {
		final InitDataObject initData = new WebResource.InitBuilder(this.webResource)
				.requestAndResponse(req, res)
				.requiredBackendUser(true)
				.rejectWhenNoUser(true)
				.init();
		req.setAttribute("contentTypeId", idOrVar);
		return retrieveContentType(initData, req, idOrVar, languageId, paramLive, true, contentletInode);
	}

	/**
	 * Retrieves a content type based on the provided ID or Velocity variable name, for a request
	 * that the calling endpoint has already initialized and authorized.
	 *
	 * @param initData           The request data from the calling endpoint, holding the user the
	 *                           Content Type is retrieved for.
	 * @param idOrVar            The ID or Velocity variable name of the {@link ContentType} to
	 *                           retrieve.
	 * @param httpRequest        The current instance of the {@link HttpServletRequest}.
	 * @param languageId         The Language ID, used for internationalization purposes.
	 * @param paramLive          Determines whether live versions of language variables are used in
	 *                           the returned object.
	 * @param renderCustomFields If the Velocity code in all Custom Fields must be parsed, set this
	 *                           to {@code true}.
	 * @param contentletInode    Optional contentlet inode for providing contentlet-specific
	 *                           Velocity variables when rendering Custom Fields.
	 *
	 * @return The specified {@link ContentType} in its JSON format.
	 *
	 * @throws DotDataException An error occurred when interacting with the database.
	 */
	private Response retrieveContentType(final InitDataObject initData,
										 final HttpServletRequest httpRequest, final String idOrVar,
										 final Long languageId, final Boolean paramLive,
										 final boolean renderCustomFields,
										 final String contentletInode) throws DotDataException {
		final User user = initData.getUser();
		final ContentTypeAPI tapi = APILocator.getContentTypeAPI(user, true);
		Response response = Response.status(404).build();
		final HttpSession session = httpRequest.getSession(false);
		try {
			Logger.debug(this, () -> "Getting the Type: " + idOrVar);
			final ContentType type = tapi.find(idOrVar);
			if (null == type) {
				// Humoring sonarlint, this block should never be reached as the find method will
				// throw an exception if the type is not found.
				throw new NotFoundInDbException(
						String.format("Content type with ID or var name '%s' was not found", idOrVar));
			}
			if (null != session) {
				session.setAttribute(SELECTED_STRUCTURE_KEY, type.inode());
			}
			final boolean live = paramLive == null ?
					(PageMode.get(Try.of(HttpServletRequestThreadLocal.INSTANCE::getRequest).getOrNull())).showLive
					: paramLive;

			final ContentTypeInternationalization contentTypeInternationalization =
					languageId != null ?
					new ContentTypeInternationalization(languageId, live, user) : null;
			final ImmutableMap<String, Object> resultMap = ImmutableMap.<String, Object>builder()
					.putAll(contentTypeHelper.contentTypeToMap(type,
							contentTypeInternationalization, renderCustomFields, user,
							contentletInode))
					.put(MAP_KEY_WORKFLOWS, this.workflowHelper.findSchemesByContentType(
							type.id(), initData.getUser()))
					.put(MAP_KEY_SYSTEM_ACTION_MAPPINGS,
							this.workflowHelper.findSystemActionsByContentType(
											type, initData.getUser()).stream()
									.collect(Collectors.toMap(SystemActionWorkflowActionMapping::getSystemAction,
											mapping -> mapping))).build();

			response = ("true".equalsIgnoreCase(httpRequest.getParameter("include_permissions"))) ?
					Response.ok(new ResponseEntityView<>(resultMap,
							PermissionsUtil.getInstance().getPermissionsArray(type,
									initData.getUser()))).build() :
					Response.ok(new ResponseEntityView<>(resultMap)).build();
		} catch (final DotSecurityException e) {
			throw new ForbiddenException(e);
		} catch (final NotFoundInDbException e) {
			// nothing to do here, will throw a 404
		}
		return response;
	}

	/**
	 * Returns the list of Content Type objects that match the specified filter and the optional pagination criteria.
	 * <p>Example:</p>
	 * <pre>
	 * {@code
	 *     {{serverURL}}/api/v1/contenttype/_filter
	 * }
	 * </pre>
	 * JSON body:
	 * <pre>
	 * {@code
	 *     {
	 *         "filter" : {
	 *             "data" : "calendarEvent,Vanityurl,webPageContent,DotAsset,persona",
	 *             "query": ""
	 *         },
	 *         "page": 0,
	 *         "perPage": 5
	 *     }
	 * }
	 * </pre>
	 *
	 * @param req  The current {@link HttpServletRequest} instance.
	 * @param res  The current {@link HttpServletResponse} instance.
	 * @param form The {@link FilteredContentTypesForm} containing the required information and optional pagination
	 *             parameters.
	 *
	 * @return The JSON response with the Content Types matching the specified Velocity Variable Names.
	 */
	@POST
	@Path("/_filter")
	@JSONP
	@NoCache
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "postContentTypeFilter",
			summary = "Filters content types",
			description = "Returns the list of content type objects that match the specified filter, with optional pagination criteria.\n\n" +
			"For simple substring filtering without pagination control, `GET /api/v1/contenttype?filter=<string>` " +
			"is equivalent and simpler. Use `_filter` when you need pagination, ordering, and direction together.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content types filtered successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fixed\": false,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"nEntries\": 0,\n" +
															"      \"name\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  },\n" +
															"  \"permissions\": []\n" +
															"}\n"
											)
									},
									schema = @Schema(implementation = ResponseEntityListContentTypeView.class)
							)
					),
					@ApiResponse(responseCode = "400", description = "Bad Request"),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "415", description = "Unsupported Media Type"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public final Response filteredContentTypes(@Context final HttpServletRequest req,
											   @Context final HttpServletResponse res,
											   @RequestBody(
													   description = "Requires POST body consisting of a JSON object with the following properties:\n\n" +
															   "| Property |  Type  | Description |\n" +
															   "|----------|--------|-------------|\n" +
															   "| `filter`   | JSON Object | Contains three properties: <table><tr><td>`query`</td><td>A simple query returning " +
															   								"full or partial matches.</td></tr><tr><td>`types`</td><td>A comma-separated list " +
															   								"of specific content type variables.</td></tr><tr><td>`sites`</td><td>A comma-separated list " +
															   								"of site identifiers or keys.</td></tr></table> |\n" +
															   "| `page` | Integer | Which page of results to show. Defaults to `1`. |\n" +
															   "| `perPage`   | Integer | Number of results to display per page. Defaults to `10`. |\n" +
															   "| `orderBy`   | String | Sorting parameter: `name` (default), `velocity_var_name`, `mod_date`, or `sort_order`. |\n" +
															   "| `direction`   | String | `ASC` (default) or `DESC` for ascending or descending. |",
													   required = true,
													   content = @Content(
															   schema = @Schema(implementation = FilteredContentTypesForm.class),
															   examples = {
																	   @ExampleObject(
																			   value = "{\n" +
																					   "  \"filter\": {\n" +
																					   "    \"query\": \"\",\n" +
																					   "    \"types\": \"Blog,Activity\",\n" +
																					   "    \"sites\": \"demo.dotcms.com,SYSTEM_HOST\"\n" +
																					   "  },\n" +
																					   "  \"page\": 1,\n" +
																					   "  \"perPage\": 10,\n" +
																					   "  \"orderBy\": \"name\",\n" +
																					   "  \"direction\": \"ASC\"\n" +
																					   "}"
																	   )
															   }
													   )
											   ) final FilteredContentTypesForm form) {
		if (null == form) {
			return ExceptionMapperUtil.createResponse(null, "Requests to '_filter' need a POST JSON body");
		}
		final InitDataObject initData = this.webResource.init(null, req, res, true, null);
		final User user = initData.getUser();
		Response response;
		final String types = getFilterValue(form, "types", StringPool.BLANK);
		final List<String> typeVarNames = UtilMethods.isSet(types) ? Arrays.asList(types.split(COMMA)) : null;
		final String filter = getFilterValue(form, "query", StringPool.BLANK);
		final String sites = getFilterValue(form, "sites", StringPool.BLANK);
		final Map<String, Object> extraParams = new HashMap<>();
		if (UtilMethods.isSet(typeVarNames)) {
			extraParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
		}
		try {
			if (UtilMethods.isSet(sites)) {
				// SECURITY: Validate sites parameter to prevent SQL injection (same validation as GET method)
				List<String> siteList = Arrays.asList(sites.split(COMMA));
				
				// SECURITY: Prevent DoS attacks with excessive number of sites
				if (siteList.size() > 100) {
					Logger.warn(this, "Too many sites requested in ContentTypeResource POST filter: " + siteList.size());
					throw new DotDataException("Too many sites specified. Maximum 100 sites allowed per request.");
				}
				
				for (String site : siteList) {
					if (!IdentifierValidator.isValid(site, IdentifierValidator.SITE_PROFILE)) {
						// SECURITY: Do not log or return user input to prevent information disclosure
						Logger.warn(this, "Invalid site identifier rejected in ContentTypeResource POST filter");
						throw new DotDataException("Invalid site identifier format");
					}
				}
				extraParams.put(ContentTypesPaginator.SITES_PARAMETER_NAME, siteList);
			}
			final PaginationUtil paginationUtil =
					new PaginationUtil(new ContentTypesPaginator(APILocator.getContentTypeAPI(user)));
			response = paginationUtil.getPage(req, user, filter, form.getPage(), form.getPerPage(), form.getOrderBy(),
					OrderDirection.valueOf(form.getDirection()), extraParams);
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
	 * Lists the base types that have at least one non-system content type the current user can
	 * read. Content Drive's New menu offers only these, so it never leads to an empty list of
	 * content types (#38089).
	 *
	 * @param request  the HTTP servlet request
	 * @param response the HTTP servlet response
	 * @return the base type names, in the order {@code GET /basetypes} lists them; possibly empty
	 * @throws DotDataException     if the content types or their permissions can't be read
	 * @throws DotSecurityException if the user can't list content types
	 * @throws LanguageException    if the base type labels can't be read
	 */
	@GET
	@Path("/basetypes/_available")
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON})
	@Operation(
			operationId = "getAvailableBaseTypes",
			summary = "Lists the base types the user has content types of",
			description = "Returns the names of the base types that have at least one non-system "
					+ "content type the current user can read: the same content types the general "
					+ "listing would show for that base type. Base types are in the order "
					+ "`GET /basetypes` lists them, and only those offered on this license. Empty "
					+ "when the user can read no content type.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(
							responseCode = "200",
							description = "The base types the user has content types of (possibly empty).",
							content = @Content(
									mediaType = MediaType.APPLICATION_JSON,
									schema = @Schema(implementation = ResponseEntityListStringView.class),
									examples = @ExampleObject(value = "{\n"
											+ "  \"entity\": [\"CONTENT\", \"FILEASSET\", \"HTMLPAGE\"],\n"
											+ "  \"errors\": [],\n"
											+ "  \"i18nMessagesMap\": {},\n"
											+ "  \"messages\": [],\n"
											+ "  \"permissions\": []\n"
											+ "}")
							)
					),
					@ApiResponse(responseCode = "401", description = "Unauthorized: Invalid or missing user authentication."),
					@ApiResponse(responseCode = "500", description = "Internal Server Error: The content types could not be read.")
			}
	)
	public ResponseEntityListStringView getAvailableBaseTypes(
			@Context final HttpServletRequest request,
			@Context final HttpServletResponse response)
			throws DotDataException, DotSecurityException, LanguageException {

		final InitDataObject initData = new WebResource.InitBuilder(this.webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init();

		return new ResponseEntityListStringView(
				this.contentTypeHelper.getAvailableBaseTypes(initData.getUser()));
	}

	@GET
	@Path("/basetypes")
	@JSONP
	@InitRequestRequired
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "getContentTypeBaseTypes",
			summary = "Retrieves base content types",
			description = "Returns a list of base content types.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Base content types retrieved successfully",
							content = @Content(mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"index\": \"int\",\n" +
															"      \"label\": \"string\",\n" +
															"      \"name\": \"string\",\n" +
															"      \"types\": null\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": null,\n" +
															"  \"permissions\": []\n" +
															"}"
											)
									},
									schema = @Schema(implementation = ResponseEntityBaseContentTypesView.class)
							)
					),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public final Response getRecentBaseTypes(@Context final HttpServletRequest request) {
		Response response;
		try {
			final List<BaseContentTypesView> types = contentTypeHelper.getTypes(request);
			response = Response.ok(new ResponseEntityBaseContentTypesView(types)).build();
		} catch (Exception e) { // this is an unknown error, so we report as a 500.
			response = ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}

		return response;
	} // getTypes.

	/**
	 * Returns a list of {@link ContentType} objects based on the filtering criteria. This is how
	 * you can call this endpoint:
	 * <pre>{@code
	 * GET http://localhost:8080/api/v1/contenttype?sites=48190c8c-42c4-46af-8d1a-0cd5db894797,SYSTEM_HOST,&per_page=40&&orderby=variabledirection=DESC
	 * }</pre>
	 * <p>If you want results composed of 10 items per page and you want the third page, and you
	 * don't have the Site's Identifier, you can call this URL:</p>
	 * <pre>{@code
	 * GET http://localhost:8080/api/v1/contenttype?sites=demo.dotcms.com&page=3&per_page=10
	 * }</pre>
	 *
	 * @param httpRequest  The current instance of the {@link HttpServletRequest}.
	 * @param httpResponse The current instance of the {@link HttpServletResponse}.
	 * @param filter       Filtering parameter used to pass down the Content Types name, Velocity
	 *                     Variable Name, or Inode. You can pass down part of the characters.
	 * @param page         The selected results page, for pagination purposes.
	 * @param perPage      The number of results to return per page, for pagination purposes.
	 * @param orderByParam The column name that will be used to sort the paginated results. For
	 *                     reference, please check
	 *                     {@link com.dotmarketing.common.util.SQLUtil#ORDERBY_WHITELIST}.
	 * @param direction    The direction of the sorting. It can be either "ASC" or "DESC".
	 * @param type         The Velocity variable name of the Content Type  to retrieve.
	 * @param siteId       The identifier of the Site where the requested Content Types live.
	 * @param sites        A comma-separated list of Site identifiers or Site Keys where the
	 *                     requested Content Types live.
     * @param ensureContentTypesParam
     *                     A comma-separated list of Content Types guaranteed to be included in the
     *                     Content Type list response if they exist and are valid.
	 * @return A JSON response with the paginated list of Content Types.
	 *
	 * @throws DotDataException An error occurred when retrieving information from the database.
	 */
	@GET
	@JSONP
	@NoCache
	@Produces(MediaType.APPLICATION_JSON)
	@Operation(
			operationId = "getContentType",
			summary = "Retrieves a list of content types",
			description = "Returns a list of content type objects based on the filtering criteria.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content types retrieved successfully",
							content = @Content(
									mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fixed\": true,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"nEntries\": 0,\n" +
															"      \"name\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  },\n" +
															"  \"permissions\": []\n" +
															"}\n"
											)
									}
							)
					),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
    public final Response getContentTypes(@Context final HttpServletRequest httpRequest,
            @Context final HttpServletResponse httpResponse,
            @QueryParam(PaginationUtil.FILTER) @Parameter(schema = @Schema(type = "string"),
                    description = "String to filter/search for specific content types; leave blank to return all."
            ) final String filter,
            @QueryParam(PaginationUtil.PAGE) @Parameter(schema = @Schema(type = "integer"),
                    description = "Page number in response pagination.\n\nDefault: `1`"
            ) final int page,
            @QueryParam(PaginationUtil.PER_PAGE) @Parameter(schema = @Schema(type = "integer"),
                    description = "Number of results per page for pagination.\n\nDefault: `10`"
            ) final int perPage,
            @DefaultValue("upper(name)") @QueryParam(PaginationUtil.ORDER_BY) @Parameter(
                    schema = @Schema(type = "string"),
                    description = "Column(s) to sort the results. Multiple columns can be " +
                            "combined in a comma-separated list. Column names can also be set " +
                            "within a SQL string function, such as `upper()`.\n\n" +
                            "Some possible values:\n\n" +
                            "`name`, `velocity_var_name`, `mod_date`, `sort_order`\n\n" +
                            "`description`, `structuretype`, `category`, `inode`"
            ) String orderByParam,
            @DefaultValue("ASC") @QueryParam(PaginationUtil.DIRECTION) @Parameter(
                    schema = @Schema(
                            type = "string",
                            allowableValues = {"ASC", "DESC"},
                            defaultValue = "ASC",
                            required = true
                    ),
                    description = "Sort direction: choose between ascending or descending."
            ) String direction,
            @QueryParam("type") @Parameter(
                    schema = @Schema(
                            type = "array",
                            allowableValues = {
                                    "ANY", "CONTENT", "WIDGET",
                                    "FORM", "FILEASSET", "HTMLPAGE", "PERSONA",
                                    "VANITY_URL", "KEY_VALUE", "DOTASSET"
                            }
                    ),
                    style = ParameterStyle.FORM,
                    description = "Variable name of [base content type](https://www.dotcms.com/docs/latest/base-content-types)."
            ) List<String> type,
            @QueryParam(ContentTypesPaginator.HOST_PARAMETER_ID) @Parameter(schema = @Schema(type = "string"),
                    description = "Filter by site identifier."
            ) final String siteId,
            @QueryParam(ContentTypesPaginator.SITES_PARAMETER_NAME) @Parameter(schema = @Schema(type = "string"),
                    description = "Multi-site filter: Takes comma-separated list of site identifiers or keys."
            ) final String sites,
            @QueryParam(ContentTypesPaginator.ENSURE) @Parameter(schema = @Schema(type = "string"),
                    description = "Guarantee Content Types to be included in the response: " +
                            "Comma-separated content type keys (e.g. `activity, blog, product`)."
            ) String ensureContentTypesParam,
            @QueryParam(ContentTypesPaginator.SYSTEM_PARAMETER_NAME) @Parameter(
                    schema = @Schema(type = "boolean", defaultValue = "true"),
                    description = "Whether to include system Content Types (e.g. Host, Favorite " +
                            "Page) in the response.\n\nWhen `true` or omitted, system Content " +
                            "Types are included (default, backward-compatible). When `false`, " +
                            "they are excluded. Combines with `filter`."
            ) final Boolean system) throws DotDataException {

		final User user = new WebResource.InitBuilder(this.webResource)
				.requestAndResponse(httpRequest, httpResponse)
				.rejectWhenNoUser(true)
				.init().getUser();
		final String orderBy = this.getOrderByRealName(orderByParam);

		try {
			final Map<String, Object> extraParams = new HashMap<>();
			if (null != type) {
                //Remove empty strings and duplicates, preserve order
				final List<String> filteredTypes = type.stream()
					.filter(UtilMethods::isSet)
					.collect(Collectors.toList());
				if (!filteredTypes.isEmpty()) {
					extraParams.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, new LinkedHashSet<>(filteredTypes));
				}
			}

			if (null != siteId) {
				extraParams.put(ContentTypesPaginator.HOST_PARAMETER_ID,siteId);
			}

			if (UtilMethods.isSet(sites)) {
				// SECURITY: Validate sites parameter to prevent SQL injection
				List<String> siteList = Arrays.asList(sites.split(COMMA));
				
				// SECURITY: Prevent DoS attacks with excessive number of sites
				if (siteList.size() > 100) {
					Logger.warn(this, "Too many sites requested in ContentTypeResource: " + siteList.size());
					throw new DotDataException("Too many sites specified. Maximum 100 sites allowed per request.");
				}
				
				for (String site : siteList) {
					if (!IdentifierValidator.isValid(site, IdentifierValidator.SITE_PROFILE)) {
						// SECURITY: Do not log or return user input to prevent information disclosure
						Logger.warn(this, "Invalid site identifier rejected in ContentTypeResource");
						throw new DotDataException("Invalid site identifier format");
					}
				}
				extraParams.put(ContentTypesPaginator.SITES_PARAMETER_NAME, siteList);
			}

            if (ensureContentTypesParam != null) {
                extraParams.put(ContentTypesPaginator.ENSURE,
                        contentTypeHelper.getEnsuredContentTypes(ensureContentTypesParam));
            }

            if (null != system) {
                extraParams.put(ContentTypesPaginator.SYSTEM_PARAMETER_NAME, system);
            }

			final PaginationUtil paginationUtil = new PaginationUtil(new ContentTypesPaginator(APILocator.getContentTypeAPI(user)));
			return paginationUtil.getPage(httpRequest, user, filter, page, perPage, orderBy,
					OrderDirection.valueOf(direction), extraParams);
		} catch (final IllegalArgumentException e) {
			throw new DotDataException(String.format("An error occurred when listing Content Types: " +
					"%s", ExceptionUtil.getErrorMessage(e)));
		} catch (final Exception e) {
			if (ExceptionUtil.causedBy(e, DotSecurityException.class)) {
				throw new ForbiddenException(e);
			}
			Logger.error(this, String.format("An error occurred when listing Content Types: " +
					"%s", ExceptionUtil.getErrorMessage(e)), e);
			return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	private String getOrderByRealName(final String orderbyParam) {
		return com.dotcms.contenttype.util.ContentTypeFieldNames.normalize(orderbyParam);
	}



	/**
	 * Utility method used to return a specific parameter from the Content Type Filtering Form. If not present, a
	 * default value will be returned.
	 *
	 * @param form         The {@link FilteredContentTypesForm} in the request.
	 * @param param        The parameter being requested.
	 * @param defaultValue The default value in case the parameter is not present or set.
	 *
	 * @return The form parameter or the specified default value.
	 */
	@SuppressWarnings("unchecked")
	private <T> T getFilterValue(final FilteredContentTypesForm form, final String param, T defaultValue) {
		if (null == form || null == form.getFilter() || form.getFilter().isEmpty()) {
			return defaultValue;
		}
		return UtilMethods.isSet(form.getFilter().get(param)) ? (T) form.getFilter().get(param) : defaultValue;
	}

	/**
	 * Returns a list of {@link ContentType} objects based on the page containers/types on the layout
	 * <pre>{@code
	 * GET http://localhost:8080/api/v1/contenttype/page?pagePathOrId=48190c8c-42c4-46af-8d1a-0cd5db894797
	 * }</pre>
	 * <p>If you want results composed of 10 items per page and you want the third page, and you
	 * don't have the Site's Identifier, you can call this URL:</p>
	 * <pre>{@code
	 * GET http://localhost:8080/api/v1/contenttype/page?pagePathOrId=48190c8c-42c4-46af-8d1a-0cd5db894797
	 * }</pre>
	 *
	 * @param httpRequest  The current instance of the {@link HttpServletRequest}.
	 * @param httpResponse The current instance of the {@link HttpServletResponse}.
	 * @param filter       Text that a Content Type's name or Velocity Variable Name must contain,
	 *                     ignoring case and taken literally; leave blank to keep every type.
	 * @param page         The selected results page, for pagination purposes.
	 * @param perPage      The number of results to return per page, for pagination purposes.
	 * @param orderByParam The column name that will be used to sort the paginated results. For
	 *                     reference, please check
	 *                     {@link com.dotmarketing.common.util.SQLUtil#ORDERBY_WHITELIST}.
	 * @param direction    The direction of the sorting. It can be either "ASC" or "DESC".
	 * @param types        The base types to keep, as repeated {@code type} parameters or one
	 *                     comma-separated value (the form the Link header's URLs use).
	 * @param siteId       The identifier of the Site where the requested Content Types live.
	 *
	 * @return A JSON response with the paginated list of Content Types. Its Link header URLs repeat
	 *         the page, language, search text and base types, so following one returns another
	 *         page of the same search.
	 *
	 * @throws DotDataException An error occurred when retrieving information from the database.
	 */
	@GET
	@Path("/page")
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON})
	@Tag(name = "getPagesContentTypes", description = "Returns the content types valid for a page based on the container/types on the layout")
	@Operation(
			operationId = "getPagesContentTypes",
			summary = "Retrieves a list of content types for a page",
			description = "Returns a list of content type objects based on the filtering criteria.",
			tags = {"Content Type"},
			responses = {
					@ApiResponse(responseCode = "200", description = "Content types retrieved successfully",
							content = @Content(
									mediaType = "application/json",
									examples = {
											@ExampleObject(
													value = "{\n" +
															"  \"entity\": [\n" +
															"    {\n" +
															"      \"baseType\": \"string\",\n" +
															"      \"clazz\": \"string\",\n" +
															"      \"defaultType\": true,\n" +
															"      \"description\": \"string\",\n" +
															"      \"fixed\": true,\n" +
															"      \"folder\": \"string\",\n" +
															"      \"folderPath\": \"string\",\n" +
															"      \"host\": \"string\",\n" +
															"      \"iDate\": 0,\n" +
															"      \"icon\": \"string\",\n" +
															"      \"id\": \"string\",\n" +
															"      \"layout\": [],\n" +
															"      \"metadata\": {},\n" +
															"      \"modDate\": 0,\n" +
															"      \"multilingualable\": true,\n" +
															"      \"nEntries\": 0,\n" +
															"      \"name\": \"string\",\n" +
															"      \"siteName\": \"string\",\n" +
															"      \"sortOrder\": 0,\n" +
															"      \"system\": true,\n" +
															"      \"variable\": \"string\",\n" +
															"      \"versionable\": true,\n" +
															"      \"workflows\": []\n" +
															"    }\n" +
															"  ],\n" +
															"  \"errors\": [],\n" +
															"  \"i18nMessagesMap\": {},\n" +
															"  \"messages\": [],\n" +
															"  \"pagination\": {\n" +
															"    \"currentPage\": 0,\n" +
															"    \"perPage\": 0,\n" +
															"    \"totalEntries\": 0\n" +
															"  },\n" +
															"  \"permissions\": []\n" +
															"}\n"
											)
									}
							)
					),
					@ApiResponse(responseCode = "403", description = "Forbidden"),
					@ApiResponse(responseCode = "500", description = "Internal Server Error")
			}
	)
	public final ResponseEntityPaginatedDataView getPagesContentTypes(@Context final HttpServletRequest httpRequest,
										  @Context final HttpServletResponse httpResponse,

										   @QueryParam("pagePathOrId") @Parameter(schema = @Schema(type = "string"),
												   description = "The URL or Identifier of the page to filter content types for the palette"
										   ) final String pagePathOrId,
										   @DefaultValue("-1") @QueryParam("language") @Parameter(
												   schema = @Schema(type = "string"),
												   description = "Optional Language id"
										   ) String language,
										   @QueryParam(PaginationUtil.FILTER) @Parameter(schema = @Schema(type = "string"),
												   description = "String to filter/search for specific content types; leave blank to return all."
										   ) final String filter,
										  @DefaultValue("1") @QueryParam(PaginationUtil.PAGE) @Parameter(schema = @Schema(type = "integer"),
												  description = "Page number in response pagination.\n\nDefault: `1`"
										  ) final int page,
										  @DefaultValue("10")  @QueryParam(PaginationUtil.PER_PAGE) @Parameter(schema = @Schema(type = "integer"),
												  description = "Number of results per page for pagination.\n\nDefault: `10`"
										  ) final int perPage,
										  @DefaultValue("usage") @QueryParam(PaginationUtil.ORDER_BY) @Parameter(
												  schema = @Schema(type = "string"),
												  description = "Column(s) to sort the results. Multiple columns can be " +
														  "combined in a comma-separated list. Column names can also be set " +
														  "within a SQL string function, such as `upper()`.\n\n" +
														  "Some possible values:\n\n" +
														  "`name`, `velocity_var_name`, `mod_date`, `sort_order`\n\n" +
														  "`description`, `structuretype`, `category`, `inode`"
										  ) String orderByParam,
										  @DefaultValue("ASC") @QueryParam(PaginationUtil.DIRECTION) @Parameter(
												  schema = @Schema(
														  type = "string",
														  allowableValues = {"ASC", "DESC"},
														  defaultValue = "ASC",
														  required = true
												  ),
												  description = "Sort direction: choose between ascending or descending."
										  ) String direction,
										   @QueryParam("type") @Parameter(
												  schema = @Schema(
														  type = "array",
														  allowableValues = {
														  	"ANY", "CONTENT", "WIDGET",
														  	"FORM", "FILEASSET", "HTMLPAGE", "PERSONA",
														  	"VANITY_URL", "KEY_VALUE", "DOTASSET"
														  }
												  ),
												  style = ParameterStyle.FORM,
												  description = "List of variable names of [base content type](https://www.dotcms.com/docs/latest/base-content-types)."
										  ) List<String> types,
										  @QueryParam(ContentTypesPaginator.HOST_PARAMETER_ID) @Parameter(schema = @Schema(type = "string"),
												  description = "Filter by site identifier."
										  ) final String siteId) throws DotDataException, DotSecurityException {

		final User user = new WebResource.InitBuilder(this.webResource)
				.requestAndResponse(httpRequest, httpResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		if (Objects.isNull(pagePathOrId)) {

			throw new BadRequestException("The 'pagePathOrId' parameter is required.");
		}

		Logger.debug(this, ()-> "Getting Content Types for page: " + pagePathOrId);

		final Map<String, Object> extraParams = new HashMap<>();
		final PageMode pageMode = PageMode.get(httpRequest);
		final long languageId   = getLanguageId(language);
		final Host site = getSite(siteId, user, pageMode.respectAnonPerms); // wondering if this should be current or default
		final String orderBy = this.getOrderByRealName(orderByParam);
		final boolean isUsage = "usage".equalsIgnoreCase(orderBy);
        // A Link header URL carries the base types as one comma-separated "type" value
        final List<String> baseTypeNames = UtilMethods.isSet(types)
                ? types.stream().flatMap(names -> Arrays.stream(names.split(","))).collect(Collectors.toList())
                : List.of();
        final Collection<BaseContentType> baseContentTypes = baseTypeNames.isEmpty() ? BaseContentType.allBaseTypes() : BaseContentType.fromNames(baseTypeNames);
        final List<ContentType> contentTypes = findPageContainersContentTypesVarNamesByPathOrIdAndFilter(pagePathOrId, site, languageId, pageMode, user, filter);
        //Curated list of varNames ensures they belong into the passed BaseTypes
        final List<String> typeVarNames = contentTypes.stream()
                .filter(contentType -> baseContentTypes.contains(contentType.baseType()))
                // Excludes system contentTypes
                .filter(contentType -> !contentType.system())
                .map(ContentType::variable)
                .collect(Collectors.toList());

		// Parameters only the paginator reads; the Link header URLs never carry them
		final Map<String, Object> paginatorParams = new HashMap<>();
		if (isUsage && UtilMethods.isSet(typeVarNames)) {
			doUsage(siteId, direction, user, typeVarNames, paginatorParams);
		}

		if (UtilMethods.isSet(siteId)) {
			extraParams.put(ContentTypesPaginator.HOST_PARAMETER_ID,siteId);
		}

        if (UtilMethods.isSet(typeVarNames)) {
			Logger.debug(this, "Found Content Types for page: " + pagePathOrId +
					" in site: " + (Objects.nonNull(site) ? site.getHostname() : "null") +
					" with languageId: " + languageId + " and pageMode: " + pageMode +
					" with types: " + typeVarNames);
            //Types param (in plural) is used to filter concrete content-types, This param must be a List
            paginatorParams.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, typeVarNames);
            //unfortunately, if we mix both params "Type" and "Types", the search results get broader not narrower,
            //so we need to filter the results by a curated list that includes only content-types within the BaseTypes constraints
		}

        // No filter goes to the paginator: typeVarNames already holds only the matching types, and
        // the paginator doubles the filter's apostrophes before its parameterized LIKE, so a name
        // with one ("Editor's Pick") would never match again (#38742). The Link header copies
        // extraParams into its URLs unchanged, so the search and the page go there instead, for a
        // "next" link to repeat this search; the paginator below drops them. They go in as
        // one-element lists because PaginationUtil passes every String extra parameter through
        // SQLUtil.sanitizeParameter, which logs an error for ordinary text such as "News and
        // Events", and these values never reach SQL.
        extraParams.put("pagePathOrId", List.of(pagePathOrId));
        extraParams.put("language", List.of(language));
        if (UtilMethods.isSet(filter)) {
            extraParams.put(PaginationUtil.FILTER, List.of(filter));
        }
        if (!baseTypeNames.isEmpty()) {
            extraParams.put(ContentTypesPaginator.TYPE_PARAMETER_NAME, baseTypeNames);
        }
        final Builder<Map<String, Object>, PaginatedArrayList<?>> builder = new Builder<>();
        builder.withRequest(httpRequest)
                .withResponse(httpResponse)
                .withDirection(OrderDirection.valueOf(direction))
                .withPerPage(perPage)
                .withPage(page)
                .withOrderBy(orderBy)
                .withUser(user)
                .withExtraParams(extraParams);
        if (typeVarNames.isEmpty()) {
            //Null Paginator returns empty result set
            return new PaginationUtil((usr, limit, offset, params) -> new PaginatedArrayList<>())
            .getPageView(
                builder.build()
            );
        }

        final ContentTypesPaginator paginator = new ContentTypesPaginator(APILocator.getContentTypeAPI(user));
        final PaginationUtil util = new PaginationUtil((usr, limit, offset, params) -> {
            params.keySet().removeAll(PAGE_LINK_ONLY_PARAMETERS);
            params.putAll(paginatorParams);
            if (!isUsage) {
                return paginator.getItems(usr, limit, offset, params);
            }
            // Usage is not a column: typeVarNames is already sorted by usage, so this page is cut
            // from it and its types are fetched unsorted, while the total stays the whole list
            final List<String> pageVarNames = paginate(typeVarNames, offset / limit + 1, limit);
            params.put(ContentTypesPaginator.TYPES_PARAMETER_NAME, pageVarNames);
            params.put(Paginator.ORDER_BY_PARAM_NAME, SQLUtil.DOT_NOT_SORT);
            final PaginatedArrayList<Map<String, Object>> items = pageVarNames.isEmpty()
                    ? new PaginatedArrayList<>()
                    : paginator.getItems(usr, limit, 0, params);
            items.setTotalResults(typeVarNames.size());
            return items;
        });
        return util.getPageView(builder.build());
	}

    @PATCH
    @Path("/id/{idOrVar}/metadata")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @NoCache
    @Operation(
            operationId = "updateContentTypeMetadata",
            summary = "Updates the metadata of a Content Type",
            description = "Merges the provided key/value pairs into the Content Type's `metadata` " +
                    "map without touching fields, workflows, or any other structural property. " +
                    "Keys present in the body are added or overwritten; keys absent from the body " +
                    "are left unchanged. To remove a key, set its value explicitly to `null`.\n\n" +
                    "Known metadata keys:\n" +
                    "- `CONTENT_EDITOR2_ENABLED` *(boolean)* — enables the new content editor\n" +
                    "- `DOT_STYLE_EDITOR_SCHEMA` *(JSON string)* — Style Editor schema definition",
            tags = {"Content Type"},
            responses = {
                    @ApiResponse(responseCode = "200", description = "Metadata updated successfully",
                            content = @Content(mediaType = MediaType.APPLICATION_JSON,
                                    schema = @Schema(implementation = ResponseEntityContentTypeDetailView.class))),
                    @ApiResponse(responseCode = "400", description = "Bad request — invalid JSON body"),
                    @ApiResponse(responseCode = "401", description = "User not authenticated"),
                    @ApiResponse(responseCode = "403", description = "User does not have permission to edit this Content Type"),
                    @ApiResponse(responseCode = "404", description = "Content Type not found"),
                    @ApiResponse(responseCode = "500", description = "Internal server error")
            }
    )
    public final Response updateContentTypeMetadata(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @PathParam("idOrVar") @Parameter(
                    required = true,
                    description = "The ID or Velocity variable name of the Content Type to update.\n\n" +
                            "Example value: `htmlpageasset` (Default page content type)",
                    schema = @Schema(type = "string")
            ) final String idOrVar,
            @RequestBody(
                    description = "A flat JSON object whose keys are merged into the Content Type's " +
                            "existing metadata. Set a key's value to `null` to remove it. " +
                            "An absent or empty body is treated as a no-op — the current metadata " +
                            "is returned unchanged with HTTP 200.",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(type = "object", description = "Metadata key/value pairs to merge"),
                            examples = @ExampleObject(
                                    value = "{\n" +
                                            "  \"DOT_STYLE_EDITOR_SCHEMA\": \"{\\\"contentType\\\":\\\"htmlpageasset\\\"," +
                                            "\\\"sections\\\":[{\\\"title\\\":\\\"New Section\\\",\\\"fields\\\":" +
                                            "[{\\\"type\\\":\\\"dropdown\\\",\\\"label\\\":\\\"Color\\\"," +
                                            "\\\"id\\\":\\\"color\\\",\\\"config\\\":{\\\"options\\\":" +
                                            "[{\\\"label\\\":\\\"Red\\\",\\\"value\\\":\\\"red\\\"}]}}]}]}\"\n" +
                                            "}"
                            )
                    )
            ) final Map<String, Object> metadataPatch) {

        final User user = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init()
                .getUser();

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user, true);
        try {
            if (!UtilMethods.isSet(idOrVar)) {
                return Response.status(Response.Status.NOT_FOUND).build();
            }

            if (metadataPatch == null || metadataPatch.isEmpty()) {
                Logger.warn(this, "No metadata patch found for " + idOrVar);
                final ContentType existing = contentTypeAPI.find(idOrVar);
                return Response.ok(new ResponseEntityContentTypeDetailView(
                        new HashMap<>(contentTypeHelper.contentTypeToMap(existing, user)))).build();
            }

            final ContentType saved = contentTypeHelper.mergeAndSaveMetadata(idOrVar, metadataPatch, contentTypeAPI);
            return Response.ok(new ResponseEntityContentTypeDetailView(
                    new HashMap<>(contentTypeHelper.contentTypeToMap(saved, user)))).build();
        } catch (final NotFoundInDbException e) {
            Logger.warn(this, String.format("Content Type '%s' was not found", idOrVar));
            return Response.status(Response.Status.NOT_FOUND)
                    .entity(new ResponseEntityContentTypeDetailView(
                            List.of(new ErrorEntity("CONTENT_TYPE_NOT_FOUND", "Content type not found", idOrVar))
                    )).build();
        } catch (final BadRequestException e) {
            Logger.warn(this, String.format("Bad metadata patch for Content Type '%s': %s", idOrVar, e.getMessage()));
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ResponseEntityContentTypeDetailView(
                            List.of(new ErrorEntity("INVALID_METADATA", e.getMessage(), "DOT_STYLE_EDITOR_SCHEMA"))
                    )).build();
        } catch (final DotSecurityException e) {
            throw new ForbiddenException(e);
        } catch (final Exception e) {
            Logger.error(this, String.format("Error updating metadata for Content Type '%s'", idOrVar), e);
            return ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR);
        }
    }

	private static long getLanguageId(final String language) {

		final long userLanguageId = LanguageUtil.getLanguageId(language);
        return userLanguageId > 0 ? userLanguageId : APILocator.getLanguageAPI().getDefaultLanguage().getId();
	}

	private static Host getSite(final String siteId, final User user, final boolean respectAnonPerms) throws DotDataException, DotSecurityException {
		return UtilMethods.isSet(siteId) ?
				APILocator.getHostAPI().find(siteId, user, respectAnonPerms) :
				APILocator.getHostAPI().findDefaultHost(user, respectAnonPerms);
	}

	/**
	 * Sorts the whole list of type variable names by how many contents each type has, and puts
	 * those counts and the matching comparator into the paginator's parameters, so the types of a
	 * page come back in the same order. The list is sorted in place; pages are cut from it later.
	 *
	 * @param siteId          the site whose contents are counted, or {@code null} for all of them
	 * @param direction       {@code ASC} for the least used first, otherwise the most used first
	 * @param user            the user the counts are read as
	 * @param typeVarNames    the variable names to sort
	 * @param paginatorParams the parameters given to the paginator, never to the Link header
	 */
	private void doUsage(final String siteId,
						 final String direction,
						 final User user, final List<String> typeVarNames,
						 final Map<String, Object> paginatorParams) {

		final boolean isAscending =  OrderDirection.ASC.name().equalsIgnoreCase(direction);
		final Map<String, Long> entriesByContentTypes = APILocator.getContentTypeAPI
				(user, true).getEntriesByContentTypes(siteId);
		this.sort(typeVarNames, isAscending, user, entriesByContentTypes);
		paginatorParams.put(ContentTypesPaginator.ENTRIES_BY_CONTENT_TYPES, entriesByContentTypes);
		final Comparator<Map<String, Object>> comparator = Comparator
				.comparing((Map<String, Object> contentTypeMap) ->
						ConversionUtils.toLong(contentTypeMap.getOrDefault(ContentTypesPaginator.N_ENTRIES_FIELD_NAME, -1L),-1L));
		paginatorParams.put(ContentTypesPaginator.COMPARATOR, isAscending?comparator:comparator.reversed());
	}

	public List<String> paginate(final List<String> typeVarNames, final int page, final int perPage) {

		if (typeVarNames == null || typeVarNames.isEmpty() || perPage <= 0 || page <= 0) {
			return Collections.emptyList();
		}

		int total = typeVarNames.size();
		int fromIndex = Math.min((page - 1) * perPage, total);
		int toIndex = Math.min(fromIndex + perPage, total);

		return typeVarNames.subList(fromIndex, toIndex);
	}

	private void sort(final List<String> typeVarNames, final boolean ascending,
					  final User user, final Map<String, Long> entriesByContentTypes)  {

		final Comparator<String> comparator = Comparator
				.comparing((String contentTypeVarName) ->
						entriesByContentTypes.getOrDefault(contentTypeVarName.toLowerCase(), -1l));

		typeVarNames.sort(ascending ? comparator : comparator.reversed());
	}

	/**
	 * Finds the content types the page's containers accept, without repeats and without the
	 * types hidden from the content palette, keeping those whose name or variable contains the
	 * filter, ignoring case. The name counts as well as the variable because the palette is
	 * searched by the name it shows, and a variable drops the spaces and punctuation a name
	 * keeps (#38742).
	 *
	 * @param pagePathOrId the page's path, identifier or inode; a URL-mapped detail path also works
	 * @param site         the site to resolve a path against
	 * @param languageId   the page's language
	 * @param pageMode     the mode the page is read in (live or working)
	 * @param user         the user reading the page
	 * @param filter       the text to search for; {@code null} keeps every type
	 * @return the matching content types the page's containers accept
	 * @throws BadRequestException when no page matches {@code pagePathOrId}
	 */
	private List<ContentType> findPageContainersContentTypesVarNamesByPathOrIdAndFilter(final String pagePathOrId,
																				   final Host site,
																				   final long languageId,
																				   final PageMode pageMode,
																				   final User user,
																				   final String filter) throws DotDataException, DotSecurityException {

		Logger.debug(this, ()-> "Getting Content Types for page: " + pagePathOrId +
				" in site: " + (Objects.nonNull(site) ? site.getHostname() : "null") +
				" with languageId: " + languageId + " and pageMode: " + pageMode);

		IHTMLPage htmlPage = Try.of(()->APILocator.getHTMLPageAssetAPI().getPageByPath(
				pagePathOrId, site, languageId, pageMode.showLive)).getOrNull();if (Objects.isNull(htmlPage)) { // try fallback by identifier

			final Optional<ContentletVersionInfo> contentletVersionInfoOpt = APILocator.getVersionableAPI().getContentletVersionInfo(pagePathOrId, languageId);
			if (contentletVersionInfoOpt.isPresent()) {
				htmlPage = APILocator.getHTMLPageAssetAPI().findPage(pageMode.showLive?
								contentletVersionInfoOpt.get().getLiveInode(): contentletVersionInfoOpt.get().getWorkingInode(),
						user, pageMode.respectAnonPerms);
			} else {
				// try as an inode.
				htmlPage = APILocator.getHTMLPageAssetAPI().findPage(pagePathOrId, user, pageMode.respectAnonPerms);
			}
		}

		if (Objects.isNull(htmlPage)) { // still null, so the page does not exist

			//Let's check if it is a detail page
			//First we get the content types whose url map match the path
			List<ContentType> contentTypes = APILocator.getContentTypeAPI(user,
					pageMode.respectAnonPerms).findByUrlMapPattern(pagePathOrId);
			if (!contentTypes.isEmpty()) {
				//Then, we get the first detail page found
				for (ContentType contentType : contentTypes) {
					final Optional<ContentletVersionInfo> detailPageVersionInfo = APILocator.getVersionableAPI()
							.getContentletVersionInfo(contentType.detailPage(), languageId);
					if (detailPageVersionInfo.isPresent()) {
						htmlPage = APILocator.getHTMLPageAssetAPI().findPage(pageMode.showLive ?
										detailPageVersionInfo.get().getLiveInode()
										: detailPageVersionInfo.get().getWorkingInode(),
								user, pageMode.respectAnonPerms);

						if (!Objects.isNull(htmlPage)) {
							break;
						}
					}
				}

			}

			if (Objects.isNull(htmlPage)) {
				throw new BadRequestException(
						String.format("Page with path or ID '%s' was not found", pagePathOrId));
			}
		}

        final ContentTypeAPI contentTypeAPI = APILocator.getContentTypeAPI(user);
        // Retrieves the containers associated with the page, then extracts the content types for each container filtering the ones do not allow
		return new PageRenderUtil(htmlPage, user, pageMode, languageId, site)
				.getContainersRaw().stream().map(ContainerRaw::getContainerStructures)
				.flatMap(Collection::stream)
				.map(ContainerStructure::getContentTypeVar)
				.filter(Objects::nonNull)
				.filter(Predicate.not(this.contentPaletteHiddenTypes.get()::contains))
                .distinct()
                .map(varName -> Try.of(()->contentTypeAPI.find(varName)).getOrNull() )
                .filter(Objects::nonNull)
				.filter(contentType -> filter == null
						|| contentType.name().toLowerCase().contains(filter.toLowerCase())
						|| contentType.variable().toLowerCase().contains(filter.toLowerCase()))
				.collect(Collectors.toList());
	} // findPageContainersContentTypesVarnamesByPathOrIdAndFilter

    /** Page size of {@code GET /_writable} when none is asked for, as {@code GET /} uses. */
    static final int DEFAULT_WRITABLE_PER_PAGE = 40;

    /**
     * Lists, a page at a time, the content types the current user can write to, sorted by name.
     * For a selector that must not offer types the user can only read: Content Drive's CSV import
     * uses it, leaving out Host, to list what a user can import into (#37896).
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param filter   text the name or variable must contain, ignoring case; optional
     * @param page     the page to return, starting at 1; defaults to 1
     * @param perPage  how many content types a page holds; defaults to 40
     * @param exclude  comma-separated variables of content types to leave out; optional
     * @return the page of writable content types, with the page, its size and the total number of
     *         matching types
     * @throws DotDataException     if the content types or their permissions can't be read
     * @throws DotSecurityException if the user can't list content types
     */
    @GET
    @Path("/_writable")
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON})
    @Operation(
            operationId = "getWritableContentTypes",
            summary = "Lists the content types the user can write to",
            description = "Returns, a page at a time, the content types the current user has WRITE "
                    + "permission on, sorted by name, in a short form (id, variable, name, base "
                    + "type, icon). Unlike the general listing, which filters by READ, it only "
                    + "offers types the user can create content in. The permission rule and the "
                    + "exclusions are applied before paging, so the total counts matching types "
                    + "exactly.",
            tags = {"Content Type"},
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "A page of the content types the user can write to (possibly empty).",
                            content = @Content(
                                    mediaType = MediaType.APPLICATION_JSON,
                                    schema = @Schema(implementation = ResponseEntityContentTypeSummaryListView.class)
                            )
                    ),
                    @ApiResponse(responseCode = "400", description = "Bad Request: page or per_page is below 1."),
                    @ApiResponse(responseCode = "401", description = "Unauthorized: Invalid or missing user authentication."),
                    @ApiResponse(responseCode = "500", description = "Internal Server Error: The content types could not be read.")
            }
    )
    public ResponseEntityContentTypeSummaryListView getWritableContentTypes(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Text the content type's name or variable must contain, ignoring case.")
            @QueryParam("filter") final String filter,
            @Parameter(description = "The page to return, starting at 1.",
                    schema = @Schema(type = "integer", defaultValue = "1"))
            @QueryParam("page") final Integer page,
            @Parameter(description = "How many content types a page holds.",
                    schema = @Schema(type = "integer", defaultValue = "40"))
            @QueryParam("per_page") final Integer perPage,
            @Parameter(description = "Comma-separated variables of content types to leave out, "
                    + "ignoring case (for example `Host`).")
            @QueryParam("exclude") final String exclude)
            throws DotDataException, DotSecurityException {

        final InitDataObject initData = new WebResource.InitBuilder(this.webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final int pageNumber = page == null ? 1 : page;
        final int pageSize = perPage == null ? DEFAULT_WRITABLE_PER_PAGE : perPage;
        if (pageNumber < 1 || pageSize < 1) {
            throw new BadRequestException("page and per_page must be 1 or more");
        }

        final List<String> excluded = UtilMethods.isSet(exclude)
                ? Arrays.stream(exclude.split(",")).map(String::trim)
                        .filter(UtilMethods::isSet).collect(Collectors.toList())
                : List.of();
        final List<ContentTypeSummaryView> types = this.contentTypeHelper
                .getWritableContentTypes(initData.getUser(), filter, excluded);
        final int from = (int) Math.min((long) (pageNumber - 1) * pageSize, types.size());
        final int to = (int) Math.min((long) from + pageSize, types.size());

        return new ResponseEntityContentTypeSummaryListView(types.subList(from, to),
                new Pagination.Builder()
                        .currentPage(pageNumber)
                        .perPage(pageSize)
                        .totalEntries(types.size())
                        .build());
    }
}
