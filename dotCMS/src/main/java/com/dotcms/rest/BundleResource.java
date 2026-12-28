package com.dotcms.rest;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotcms.api.system.event.Visibility;
import com.dotcms.api.system.event.message.MessageSeverity;
import com.dotcms.api.system.event.message.MessageType;
import com.dotcms.api.system.event.message.SystemMessageEventUtil;
import com.dotcms.api.system.event.message.builder.SystemMessage;
import com.dotcms.api.system.event.message.builder.SystemMessageBuilder;
import com.dotcms.cdi.CDIUtils;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotSubmitter;
import com.dotcms.publisher.bundle.bean.Bundle;
import com.dotcms.publisher.bundle.business.BundleAPI;
import com.dotcms.publisher.bundle.business.BundleDeleteResult;
import com.dotcms.publisher.business.DotPublisherException;
import com.dotcms.publisher.business.PublishAuditAPI;
import com.dotcms.publisher.business.PublishAuditStatus;
import com.dotcms.publisher.business.PublishAuditStatus.Status;
import com.dotcms.publisher.business.PublishQueueElement;
import com.dotcms.publisher.business.PublishQueueElementTransformer;
import com.dotcms.publisher.business.PublisherAPIImpl;
import com.dotcms.publisher.receiver.BundleOrigin;
import com.dotcms.publisher.receiver.BundlePluginAccess;
import com.dotcms.publisher.receiver.BundlePublisher;
import com.dotcms.publishing.BundlerUtil;
import com.dotcms.publishing.FilterDescriptor;
import com.dotcms.publishing.PublisherConfig;
import com.dotcms.publishing.manifest.ManifestUtil;
import com.dotcms.publishing.output.TarGzipBundleOutput;
import org.apache.commons.io.IOUtils;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.api.v1.publishing.PublishingJobsHelper;
import com.dotcms.rest.api.v1.system.permission.AssetPermissionHelper;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotcms.rest.exception.NotFoundException;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.rest.exception.mapper.ExceptionMapperUtil;
import com.dotcms.rest.param.ISODateParam;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.LayoutAPI;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Permissionable;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.DateUtil;
import com.dotmarketing.util.FileUtil;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import com.liferay.util.LocaleUtil;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.vavr.CheckedFunction0;
import io.vavr.Tuple;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import java.io.Reader;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.StreamingOutput;
import org.apache.commons.lang.StringEscapeUtils;
import org.glassfish.jersey.media.multipart.BodyPart;
import org.glassfish.jersey.media.multipart.ContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.glassfish.jersey.server.JSONP;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.ServerErrorException;
import javax.ws.rs.container.AsyncResponse;
import javax.ws.rs.container.Suspended;
import javax.ws.rs.core.CacheControl;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import org.apache.commons.io.FileUtils;

import static com.dotcms.publisher.business.PublishAuditAPIImpl.NO_LIMIT_ASSETS;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.FAILED_TO_BUNDLE;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.FAILED_TO_PUBLISH;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.FAILED_TO_SEND_TO_ALL_GROUPS;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.FAILED_TO_SEND_TO_SOME_GROUPS;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.FAILED_TO_SENT;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.SUCCESS;
import static com.dotcms.publisher.business.PublishAuditStatus.Status.SUCCESS_WITH_WARNINGS;

@Path("/bundle")
@Tag(name = "Bundle")
public class BundleResource {

    /**
     * The tools that give access to the bundle file endpoints: the legacy Publishing Queue or
     * Publishing Queue (Beta), whose screen downloads, generates and uploads bundles too (FR-046).
     */
    private static final String[] PUBLISHING_QUEUE_PORTLETS = {
            PortletID.PUBLISHING_QUEUE.toString(), PortletID.PUBLISHING_QUEUE_BETA.toString()};

    public  static final String BUNDLE_THREAD_POOL_SUBMITTER_NAME = "bundlepolling";
    private final WebResource            webResource            = new WebResource();
    private final BundleAPI              bundleAPI              = APILocator.getBundleAPI();
    private final SystemMessageEventUtil systemMessageEventUtil = SystemMessageEventUtil.getInstance();
    private final AssetPermissionHelper  assetPermissionHelper  =
            CDIUtils.getBean(AssetPermissionHelper.class).orElseGet(AssetPermissionHelper::new);

    private final PublishQueueElementTransformer publishQueueElementTransformer =
            new PublishQueueElementTransformer();

    /**
     * Returns the assets in a bundle. The caller needs access to the Publishing Queue; a bundle
     * that is not listed as a publishing job can only be read by its owner or a CMS Administrator.
     *
     * @param bundleId   the bundle id
     * @param limitParam the maximum number of assets to return for a bundle that has left the queue
     * @param request    the current request
     * @param response   the current response
     * @return the assets in the bundle
     */
    @Path("/{bundleId}/assets")
    @GET
    @Produces({MediaType.APPLICATION_JSON})
    public Response getPublishQueueElements(@PathParam("bundleId") final String bundleId,
            @QueryParam("limit") final Integer limitParam,
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response) throws DotDataException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requiredPortlet(PortletID.PUBLISHING_QUEUE.toString(),
                        PortletID.PUBLISHING_QUEUE_BETA.toString())
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        try {
            PublishAuditStatus publishAuditStatus = PublishAuditAPI.getInstance()
                    .getPublishAuditStatus(bundleId, 0);

            final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
            if (!UtilMethods.isSet(publishAuditStatus) && !UtilMethods.isSet(bundle)) {
                throw new NotFoundException(String.format("Bundle %s not exists", bundleId));
            }
            if (UtilMethods.isSet(bundle)) {
                checkCanReadBundle(bundle, initData.getUser(), "Bundle assets");
            }

            final List<PublishQueueElement> queueElements = PublisherAPIImpl.getInstance()
                    .getQueueElementsByBundleId(bundleId);

            final List<Map<String, Object>> detailedAssets;

            if (UtilMethods.isSet(queueElements)) {
                detailedAssets = publishQueueElementTransformer.transform(queueElements);
            } else {
                final int limit = UtilMethods.isSetOrGet(limitParam, NO_LIMIT_ASSETS);
                publishAuditStatus = PublishAuditAPI.getInstance()
                        .getPublishAuditStatus(bundleId, limit);

                if (!UtilMethods.isSet(publishAuditStatus)) {
                    detailedAssets = ImmutableList.of();
                } else {
                    final Map<String, String> assets = publishAuditStatus.getStatusPojo().getAssets();
                    detailedAssets = assets.entrySet().stream()
                            .map(entry -> publishQueueElementTransformer.getMap(entry.getKey(), entry.getValue()))
                            .collect(Collectors.toList());
                }
            }

            return Response.ok(detailedAssets).build();
        } catch (DotPublisherException e) {
            throw new BadRequestException(e, bundleId, e.getMessage());
        }
    }

    /**
     * Returns the unsent bundles (not yet sent to any environment) of a user, optionally
     * filtered by name. A regular user may only list their own; a CMS Administrator may list
     * anyone's.
     *
     * <p>Each item carries {@code id}, {@code name}, {@code assetCount} — the number of
     * assets queued in the bundle — and {@code createdBy}, the full name of its owner.
     * {@code assetCount} is left out when the count can't be read, so the list itself still
     * loads; {@code createdBy} is left out when the owner no longer exists.</p>
     *
     * @param request  the HTTP request; reads the {@code name}, {@code start} and {@code count}
     *                 query parameters
     * @param response the HTTP response
     * @param params   path parameters; {@code userid} selects whose bundles to list
     * @return a JSON object with the bundles under {@code items}
     * @throws DotStateException if the user can't be resolved
     * @throws DotDataException  if the bundles can't be read
     * @throws JSONException     if the response can't be built
     */
    @GET
    @Path ("/getunsendbundles/{params:.*}")
    @Produces ("application/json")
    public Response getUnsendBundles (@Context HttpServletRequest request, @Context final HttpServletResponse response, @PathParam ("params") String params )
            throws DotDataException, JSONException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .params(params)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );

        //Reading the parameters
        String userId = initData.getParamsMap().get( "userid" );

        // Authorization: a caller may only list their own unsent bundles. The path userId is
        // client-supplied, so without this check any backend user could enumerate another user's
        // draft bundles by editing the URL. CMS Administrators may query any user's bundles.
        final User currentUser = initData.getUser();
        if ( UtilMethods.isSet( userId ) && !userId.equals( currentUser.getUserId() ) && !currentUser.isAdmin() ) {
            throw new ForbiddenException( String.format(
                    "User '%s' is not allowed to list bundles owned by user '%s'",
                    currentUser.getUserId(), userId ) );
        }

        String bundleName = request.getParameter( "name" );
        String startParam = request.getParameter( "start" );
        String countParam = request.getParameter( "count" );

        int start = 0;
        if ( UtilMethods.isSet( startParam ) ) {
            start = Integer.valueOf( startParam );
        }

        int offset = -1;
        if ( UtilMethods.isSet( countParam ) ) {
            offset = Integer.valueOf( countParam );
        }

        if ( UtilMethods.isSet( bundleName ) ) {
            if ( bundleName.equals( "*" ) ) {
                bundleName = null;
            } else {
                bundleName = bundleName.replaceAll( "\\*", "" );
            }
        }

        JSONArray jsonBundles = new JSONArray();

        //Find the unsend bundles
        List<Bundle> bundles;
        if ( bundleName == null ) {
            //Find all the bundles for this user
            bundles = APILocator.getBundleAPI().getUnsendBundles( userId, offset, start );
        } else {
            //Filter by name
            bundles = APILocator.getBundleAPI().getUnsendBundlesByName( userId, bundleName, offset, start );
        }

        // One grouped COUNT for the whole page instead of one query per bundle. A failure only
        // costs the counts: the list is still useful without them.
        final List<String> bundleIds = bundles.stream().map(Bundle::getId).collect(Collectors.toList());
        final Map<String, Integer> assetCounts = Try.of(() -> PublisherAPIImpl.getInstance()
                        .countQueueElementsByBundleIds(bundleIds))
                .onFailure(e -> Logger.warn(this, "Unable to count the assets of the unsent bundles: "
                        + e.getMessage(), e))
                .getOrNull();

        // An admin's list names many owners; each is looked up once.
        final PublishingJobsHelper.UserNames creators = new PublishingJobsHelper.UserNames();
        for ( Bundle b : bundles ) {

            JSONObject jsonBundle = new JSONObject();
            jsonBundle.put( "id", b.getId() );
            jsonBundle.put( "name", StringEscapeUtils.unescapeJava(b.getName()));
            if ( assetCounts != null ) {
                jsonBundle.put( "assetCount", assetCounts.getOrDefault( b.getId(), 0 ) );
            }
            final String createdBy = creators.nameOf( b.getOwner() );
            if ( createdBy != null ) {
                jsonBundle.put( "createdBy", createdBy );
            }
            //Added to the response list
            jsonBundles.add( jsonBundle );
        }

        //Prepare the response
        JSONObject jsonResponse = new JSONObject();
        jsonResponse.put( "identifier", "id" );
        jsonResponse.put( "label", "name" );
        jsonResponse.put( "items", jsonBundles.toArray() );
        jsonResponse.put( "numRows", bundles.size() );

        CacheControl nocache=new CacheControl();
        nocache.setNoCache(true);
        return Response.ok(jsonResponse.toString()).cacheControl(nocache).build();
    }

	/**
	 * Renames a bundle. Only the owner of the bundle or a CMS Administrator may rename it.
	 *
	 * @param request  the current request, carrying the new name in {@code bundleName}
	 * @param response the current response
	 * @param params   path parameters, carrying the bundle id in {@code bundleid}
	 * @return {@code true} when the bundle was renamed, {@code false} when it was not found or
	 *         could not be saved
	 * @throws IOException if the new name cannot be decoded
	 */
	@GET
	@Path("/updatebundle/{params:.*}")
	@Produces("application/json")
	public Response updateBundle(@Context HttpServletRequest request, @Context final HttpServletResponse response, @PathParam("params") String params) throws IOException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .params(params)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();


        //Creating an utility response object
	    ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );
	
		String bundleId = initData.getParamsMap().get("bundleid");
		String bundleName = URLDecoder.decode(request.getParameter("bundleName"), "UTF-8");
		try {
	
			if(!UtilMethods.isSet(bundleId)) {
	            return responseResource.response( "false" );
			}
	
			final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
			if (null == bundle) {
				return responseResource.response( "false" );
			}
			checkCanModifyBundle(bundle, initData.getUser(), "Bundle rename");
			bundle.setName(bundleName);
			APILocator.getBundleAPI().updateBundle(bundle);
	
		} catch (DotDataException e) {
			Logger.error(getClass(), "Error trying to update Bundle. Bundle ID: " + bundleId);
	        return responseResource.response( "false" );
		}
	
	    return responseResource.response("true");
	}

	@GET
	@Path("/deletepushhistory/{params:.*}")
	@Produces("application/json")
	public Response deletePushHistory(@Context HttpServletRequest request, @Context final HttpServletResponse response, @PathParam("params") String params) {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .params(params)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );

        String assetId = initData.getParamsMap().get("assetid");

		try {

			if(!UtilMethods.isSet(assetId)) {
                return responseResource.response( "false" );
			}

			checkCanEditAsset(initData.getUser(), assetId);
			APILocator.getPushedAssetsAPI().deletePushedAssets(assetId);

		} catch (DotDataException e) {
			Logger.error(getClass(), "Error trying to delete Pushed Assets for asset Id: " + assetId);
            return responseResource.response( "false" );
		}

        return responseResource.response( "true" );
	}

	@GET
	@Path("/deleteenvironmentpushhistory/{params:.*}")
	@Produces("application/json")
	public Response deleteEnvironmentPushHistory(@Context HttpServletRequest request, @Context final HttpServletResponse response, @PathParam("params") String params) {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .params(params)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        //Creating an utility response object
        ResourceResponse responseResource = new ResourceResponse( initData.getParamsMap() );

		String environmentId = initData.getParamsMap().get("environmentid");

		try {

			if(!UtilMethods.isSet(environmentId)) {
                return responseResource.response( "false" );
			}

			checkCanManageEnvironments(initData.getUser());
			APILocator.getPushedAssetsAPI().deletePushedAssetsByEnvironment(environmentId);

		} catch (DotDataException e) {
			Logger.error(getClass(), "Error trying to delete Pushed Assets for environment Id: " + environmentId);
            return responseResource.response( "false" );
		}

        return responseResource.response( "true" );
	}

	/**
	 * Makes sure the user may delete the push history of an asset. Administrators always can;
	 * anyone else needs publish permission on the asset.
	 *
	 * @param user    the user making the request
	 * @param assetId the id of the asset whose push history is being deleted
	 * @throws DotDataException   if the permissions cannot be read
	 * @throws NotFoundException  if the id does not match any supported asset
	 * @throws ForbiddenException if the user does not have publish permission on the asset
	 */
	private void checkCanEditAsset(final User user, final String assetId) throws DotDataException {
		if (user.isAdmin()) {
			return;
		}
		final Permissionable asset = findPermissionable(assetId);
		if (asset == null) {
			throw new NotFoundException(String.format("Asset '%s' was not found", assetId));
		}
		if (!APILocator.getPermissionAPI().doesUserHavePermission(asset, PermissionAPI.PERMISSION_PUBLISH, user, false)) {
			throw new ForbiddenException(String.format(
					"User '%s' is not allowed to delete the push history of asset '%s'",
					user.getUserId(), assetId));
		}
	}

	/**
	 * Finds the asset a push history entry belongs to. Content types, menu links, categories,
	 * folders, sites, contentlets, templates and containers are supported, tried in that order.
	 *
	 * @param assetId the id the push history is recorded under
	 * @return the asset, or {@code null} when the id matches none of the supported types
	 */
	private Permissionable findPermissionable(final String assetId) {
		final User systemUser = APILocator.systemUser();
		return Stream.<CheckedFunction0<Permissionable>>of(
						() -> APILocator.getContentTypeAPI(systemUser).find(assetId),
						() -> APILocator.getMenuLinkAPI().findWorkingLinkById(assetId, systemUser, false),
						() -> APILocator.getCategoryAPI().find(assetId, systemUser, false),
						() -> assetPermissionHelper.resolveAsset(assetId))
				.map(lookup -> Try.of(lookup).getOrNull())
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null);
	}

	/**
	 * Makes sure the user may delete the push history of a publishing environment. Administrators
	 * and users with access to the Configuration tool, where environments are managed, can.
	 *
	 * @param user the user making the request
	 * @throws DotDataException   if the user's tools cannot be read
	 * @throws ForbiddenException if the user is not allowed
	 */
	private void checkCanManageEnvironments(final User user) throws DotDataException {
		final LayoutAPI layoutAPI = APILocator.getLayoutAPI();
		final boolean canManage = user.isAdmin()
				|| layoutAPI.doesUserHaveAccessToPortlet(PortletID.CONFIGURATION.toString(), user)
				|| layoutAPI.doesUserHaveAccessToPortlet(PortletID.CONFIGURATION_BETA.toString(), user);
		if (!canManage) {
			throw new ForbiddenException(String.format(
					"User '%s' is not allowed to delete the push history of an environment",
					user.getUserId()));
		}
	}

	/**
	 * Makes sure the user may change the bundle: only its owner or a CMS Administrator may.
	 *
	 * @param bundle     the bundle being changed
	 * @param user       the user making the request
	 * @param entryPoint the endpoint making the change, named in the log when the user is refused
	 * @throws DotDataException   if the user's roles cannot be read
	 * @throws ForbiddenException if the user is neither the owner of the bundle nor a CMS Administrator
	 */
	private void checkCanModifyBundle(final Bundle bundle, final User user, final String entryPoint)
			throws DotDataException {
		try {
			this.bundleAPI.checkCanModifyBundle(bundle, user);
		} catch (final DotSecurityException e) {
			Logger.warn(this, String.format(
					"%s refused for user '%s' on bundle '%s': only the bundle owner or a CMS Administrator may use it",
					entryPoint, user.getUserId(), bundle.getId()));
			throw new ForbiddenException(e, e.getMessage());
		}
	}

	/**
	 * Makes sure the user may read the bundle. A bundle listed as a publishing job is shown in the
	 * Publishing Queue to everyone with access to that tool, which the endpoints calling this
	 * already require. Any other bundle is only shown to its owner and to CMS Administrators, so
	 * reading one takes the same. This includes a bundle that was pushed with no assets: the push
	 * dates it, but it never becomes a job.
	 *
	 * @param bundle     the bundle being read
	 * @param user       the user making the request
	 * @param entryPoint the endpoint reading the bundle, named in the log when the user is refused
	 * @throws DotDataException   if the user's roles or the bundle's job records cannot be read
	 * @throws ForbiddenException if the bundle is not listed as a publishing job and the user is
	 *                            neither its owner nor a CMS Administrator
	 */
	private void checkCanReadBundle(final Bundle bundle, final User user, final String entryPoint)
			throws DotDataException {
		try {
			this.bundleAPI.checkCanAccessBundle(bundle, user);
		} catch (final DotSecurityException e) {
			Logger.warn(this, String.format(
					"%s refused for user '%s' on bundle '%s': only the bundle owner or a CMS Administrator may use it",
					entryPoint, user.getUserId(), bundle.getId()));
			throw new ForbiddenException(e, e.getMessage());
		}
	}

	/**
	 * Derives the bundle id from an uploaded file name with the rule the importer applies (see
	 * {@link BundlePublisher#bundleIdOf(String)}), so the id that is checked is the id that is
	 * imported.
	 *
	 * @param bundleName the sanitized name of the uploaded file
	 * @return the bundle id
	 * @throws BadRequestException if the name is not acceptable as a bundle archive name
	 */
	private String bundleIdOf(final String bundleName) {
		return BundlePublisher.bundleIdOf(bundleName)
				.orElseThrow(() -> new BadRequestException("Invalid bundle file name"));
	}

	/**
	 * Makes sure an upload may be stored under the given bundle id: a file named after a bundle
	 * that exists here is only accepted from its owner or a CMS Administrator (see
	 * {@link BundleAPI#checkCanUploadBundle(String, User)}).
	 *
	 * @param bundleId the id the upload would be stored under
	 * @param user     the user uploading
	 * @throws DotDataException   if the bundle or the user's roles cannot be read
	 * @throws ForbiddenException if the id belongs to a bundle the user may not change
	 */
	private void checkCanUploadBundle(final String bundleId, final User user)
			throws DotDataException {
		try {
			this.bundleAPI.checkCanUploadBundle(bundleId, user);
		} catch (final DotSecurityException e) {
			Logger.warn(this, String.format(
					"Bundle upload refused for user '%s' on bundle '%s': only the bundle owner or a CMS Administrator may use it",
					user.getUserId(), bundleId));
			throw new ForbiddenException(e, e.getMessage());
		}
	}

    /**
     * Deletes all bundles by identifier
     * Note: the response will be notified by socket message, which counts the bundles that do not
     * exist or that the caller may not delete as failed. The synchronous response lists the
     * bundles being removed, the ones that do not exist and the ones left alone because the
     * caller is not an admin and does not own them.
     * @param request   {@link HttpServletRequest}
     * @param response  {@link HttpServletResponse}
     * @param deleteBundlesByIdentifierForm {@link DeleteBundlesByIdentifierForm} contains the set of bundle ids to delete.
     */
	@DELETE
    @Path("/ids")
    @Produces("application/json")
    public Response deleteBundlesByIdentifiers(@Context   final HttpServletRequest request,
                                               @Context   final HttpServletResponse response,
                                               final DeleteBundlesByIdentifierForm  deleteBundlesByIdentifierForm) throws DotDataException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        if (!UtilMethods.isSet(deleteBundlesByIdentifierForm) || !UtilMethods.isSet(deleteBundlesByIdentifierForm.getIdentifiers())) {
            throw new IllegalArgumentException("List of body to delete is mandatory");
        }

        Logger.info(this, "Deleting the bundles: " + deleteBundlesByIdentifierForm.getIdentifiers()
                + " by the user: " + initData.getUser().getUserId());

        // Must run before the delete is submitted: once the background delete starts, bundles
        // that existed when the request arrived may already be gone. Only the synchronous response
        // uses this; the background delete still gets every identifier and refuses the bundles the
        // caller may not delete, so its notification counts them as failed.
        final List<String> existingBundles    = new ArrayList<>();
        final List<String> notExistingBundles = new ArrayList<>();
        final List<String> notOwnedBundles    = new ArrayList<>();
        for (final String identifier : deleteBundlesByIdentifierForm.getIdentifiers()) {
            final Bundle bundle = this.bundleAPI.getBundleById(identifier);
            if (!UtilMethods.isSet(bundle)) {
                notExistingBundles.add(identifier);
                continue;
            }
            try {
                this.bundleAPI.checkCanModifyBundle(bundle, initData.getUser());
                existingBundles.add(identifier);
            } catch (final DotSecurityException e) {
                notOwnedBundles.add(identifier);
            }
        }

        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        final Locale locale    = LocaleUtil.getLocale(request);

        dotSubmitter.execute(() -> {

            try {

                final Tuple2<Integer, Set<String>> result = this.deleteBundleByIdentifier(deleteBundlesByIdentifierForm.getIdentifiers(), initData);
                if (!UtilMethods.isSet(result._2)) { // no errors

                    this.sendSuccessDeleteBundleMessage(result._1, initData, locale);
                } else {

                    this.sendWarningDeleteBundleMessage(result._1, result._2, initData, locale);
                }
            } catch (DotDataException e) {

                Logger.error(this.getClass(),
                        "Exception on deleteBundlesByIdentifiers, couldn't delete the identifiers: "
                                + deleteBundlesByIdentifierForm.getIdentifiers() +
                                ", exception message: " + e.getMessage(), e);

                this.sendErrorDeleteBundleMessage(initData, locale, e);
            }
        });

        return buildResponseToDeleteEndpoint(existingBundles, notExistingBundles, notOwnedBundles);
    } // deleteBundlesByIdentifiers.

    /**
     * Builds the synchronous response of the delete-by-identifiers endpoint from the state of the
     * bundles before the background delete was submitted.
     *
     * @param existingBundles    identifiers of the bundles that existed when the request arrived
     *                           and that the caller may delete
     * @param notExistingBundles identifiers of the bundles that did not exist when the request arrived
     * @param notOwnedBundles    identifiers of the bundles that exist but the caller may not delete,
     *                           because they are not an admin and do not own them
     * @return a 200 response whose entity message names the bundles being removed, the ones not
     *         found and the ones the caller does not own
     */
    private static Response buildResponseToDeleteEndpoint(final List<String> existingBundles,
                                                          final List<String> notExistingBundles,
                                                          final List<String> notOwnedBundles) {

        final List<String> parts = new ArrayList<>();

        if (!existingBundles.isEmpty()) {
            parts.add(String.format(
                        "Removing the follow bundles in a separated process, the result of the operation will be notified: %s",
                        String.join(", ", existingBundles)));
        }

        if (!notExistingBundles.isEmpty()) {
            parts.add(String.format(
                    "The following bundles were not deleted because they don't exist: %s",
                    String.join(", ", notExistingBundles)));
        }

        if (!notOwnedBundles.isEmpty()) {
            parts.add(String.format(
                    "The following bundles were not deleted because you do not own them: %s",
                    String.join(", ", notOwnedBundles)));
        }

        return Response.ok(new ResponseEntityView(new StringBuffer(String.join(", ", parts)))).build();
    }

    private void sendErrorDeleteBundleMessage(final InitDataObject initData,
                                              final Locale locale,
                                              final Exception e) {

        final String message = Try.of(()->LanguageUtil.get(locale, "bundle.deleted.error.msg", e.getMessage()))
                .onFailure(ex -> Logger.error(this, e.getMessage()))
                .getOrElse("An error occurred deleting bundles, please check the log, error message: " + e.getMessage());

        this.systemMessageEventUtil.pushMessage(new SystemMessageBuilder()
                .setMessage(message)
                .setLife(DateUtil.TEN_SECOND_MILLIS)
                .setSeverity(MessageSeverity.ERROR).create(), List.of(initData.getUser().getUserId()));
    }

    private void sendWarningDeleteBundleMessage(final int bundleDeletesSize,
                                                final Set<String> failBundleSet,
                                                final InitDataObject initData,
                                                final Locale locale) throws DotDataException {

        final String userId  = initData.getUser().getUserId();
        final String message = Try.of(()->LanguageUtil.get(locale, "bundle.deleted.warning.msg", bundleDeletesSize, failBundleSet.size()))
                .onFailure(e -> Logger.error(this, e.getMessage()))
                .getOrElse(bundleDeletesSize + " Bundles Deleted Successfully, failed " + failBundleSet.size());

        Logger.error(this, " Bundles Deleted Successfully, failed " + failBundleSet.size());
        Logger.error(this, " Bundles Failed " + failBundleSet);

        this.systemMessageEventUtil.pushMessage(new SystemMessageBuilder()
                .setMessage(message)
                .setLife(DateUtil.SEVEN_SECOND_MILLIS)
                .setSeverity(MessageSeverity.WARNING).create(), List.of(userId));

        APILocator.getSystemEventsAPI().push(SystemEventType.DELETE_BUNDLE,
                new Payload(
                        message,
                        Visibility.USER,
                        userId
                )
        );
    }

    private void sendSuccessDeleteBundleMessage(final int bundleDeletesSize,
                                                final InitDataObject initData,
                                                final Locale locale) throws DotDataException {

	    final String userId  = initData.getUser().getUserId();
        final String message = Try.of(()->LanguageUtil.get(locale, "bundle.deleted.success.msg", bundleDeletesSize))
                .onFailure(e -> Logger.error(this, e.getMessage()))
                .getOrElse(bundleDeletesSize + " Bundles Deleted Successfully");

        this.systemMessageEventUtil.pushMessage(new SystemMessageBuilder()
                .setMessage(message)
                .setLife(DateUtil.SEVEN_SECOND_MILLIS)
                .setSeverity(MessageSeverity.INFO).create(), List.of(userId));

        APILocator.getSystemEventsAPI().push(SystemEventType.DELETE_BUNDLE,
                new Payload(
                        message,
                        Visibility.USER,
                        userId
                )
        );
    }

    /**
     * Deletes the given bundles one by one, each in its own transaction, as the request's user.
     *
     * @param bundleIds identifiers of the bundles to delete
     * @param initData  the request data holding the {@link User} who asked for the delete
     * @return how many bundles were deleted, and the identifiers of the ones that failed, which
     *         include the bundles that do not exist and the ones the user may not delete
     */
    private Tuple2<Integer, Set<String>> deleteBundleByIdentifier(final List<String> bundleIds, final InitDataObject initData) throws DotDataException {

	    int successCount        = 0;
	    final Set<String> fails = new LinkedHashSet<>();
        for (final String bundleId : bundleIds) {

            try {

                this.bundleAPI.deleteBundleAndDependencies(bundleId, initData.getUser());
                successCount++;
            } catch (Exception e) {
                Logger.debug(this,e, () -> "Exception on deleting bundle with id: " + bundleId);
                fails.add(bundleId);
            }
        }

        return Tuple.of(successCount, fails);
    }

    /**
     * Deletes bundles older than a date. (unsent are not going to be deleted)
     * Note: the response will be notified by socket message
     * @param request   {@link HttpServletRequest}
     * @param response  {@link HttpServletResponse}
     * @param olderThan {@link ISODateParam} an ISO date, should be before now to be valid
     */
    @DELETE
    @Path("/olderthan/{olderThan}")
    @Produces("application/json")
    public Response deleteBundlesOlderThan(@Context   final HttpServletRequest request,
                                       @Context   final HttpServletResponse response,
                                       @PathParam("olderThan") final ISODateParam olderThan) {

        if(olderThan.after(new Date())) {

            throw new IllegalArgumentException("To avoid deleting bundles that publish in the future, the date can not be after the current date");
        }

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final Locale locale    = LocaleUtil.getLocale(request);

        Logger.info(this, "Deleting the bundles older than: " + olderThan
                + " by the user: " + initData.getUser().getUserId());

        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        dotSubmitter.execute(() -> {

            try {

                final BundleDeleteResult bundleDeleteResult =
                        this.bundleAPI.deleteBundleAndDependenciesOlderThan(olderThan, initData.getUser());

                sendDeleteResultsMessage(initData, locale, bundleDeleteResult);
            } catch (Exception e) {

                Logger.error(this.getClass(),
                        "Exception on deleteBundlesOlderThan, couldn't delete bundles older than: " + olderThan +
                                ", exception message: " + e.getMessage(), e);

                this.sendErrorDeleteBundleMessage(initData, locale, e);
            }
        });

        return Response.ok(new ResponseEntityView(
                "Removing bundles in a separated process, the result of the operation will be notified")).build();
    } // deleteBundlesOlderThan.

    /**
     * Deletes all failed and succeed bundles
     * Note: the response will be notified by socket message
     * @param request   {@link HttpServletRequest}
     * @param response  {@link HttpServletResponse}
     */
    @DELETE
    @Path("/all")
    @Produces("application/json")
    public Response deleteAll(@Context   final HttpServletRequest request,
                              @Context   final HttpServletResponse response) {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final Locale locale    = LocaleUtil.getLocale(request);

        Logger.info(this, "Deleting all bundles by the user: " + initData.getUser().getUserId());

        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        dotSubmitter.execute(() -> {

            try {

                final PublishAuditStatus.Status [] statuses = Config.getCustomArrayProperty("bundle.delete.all.statuses",
                        PublishAuditStatus.Status::valueOf, PublishAuditStatus.Status.class,
                        Status::values);

                final BundleDeleteResult bundleDeleteResult = this.bundleAPI.deleteAllBundles(initData.getUser(), statuses);
                sendDeleteResultsMessage(initData, locale, bundleDeleteResult);
            } catch (DotDataException e) {

                Logger.error(this.getClass(),
                        "Exception on deleteAll, couldn't delete bundles, exception message: " + e.getMessage(), e);
                this.sendErrorDeleteBundleMessage(initData, locale, e);
            }
        });

        return Response.ok(new ResponseEntityView(
                "Removing bundles in a separated process, the result of the operation will be notified")).build();
    } // deleteAll.

    /**
     * Deletes all failed  bundles
     * Note: the response will be notified by socket message
     * @param request   {@link HttpServletRequest}
     * @param response  {@link HttpServletResponse}
     */
    @DELETE
    @Path("/all/fail")
    @Produces("application/json")
    public Response deleteAllFail(@Context   final HttpServletRequest request,
                              @Context   final HttpServletResponse response) {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final Locale locale    = LocaleUtil.getLocale(request);

        Logger.info(this, "Deleting all failed bundles by the user: " + initData.getUser().getUserId());

        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        dotSubmitter.execute(() -> {

            try {

                final PublishAuditStatus.Status [] statuses = Config.getCustomArrayProperty("bundle.delete.fail.statuses",
                        PublishAuditStatus.Status::valueOf, PublishAuditStatus.Status.class,
                        ()-> new PublishAuditStatus.Status[] {FAILED_TO_SEND_TO_ALL_GROUPS, FAILED_TO_SEND_TO_SOME_GROUPS,
                                FAILED_TO_BUNDLE, FAILED_TO_SENT, FAILED_TO_PUBLISH});
                final BundleDeleteResult bundleDeleteResult = this.bundleAPI.deleteAllBundles(initData.getUser(), statuses);
                sendDeleteResultsMessage(initData, locale, bundleDeleteResult);
            } catch (DotDataException e) {

                Logger.error(this.getClass(),
                        "Exception on deleteAllFail, couldn't delete the fail bundles, exception message: " + e.getMessage(), e);
                this.sendErrorDeleteBundleMessage(initData, locale, e);
            }
        });

        return Response.ok(new ResponseEntityView(
                "Removing bundles in a separated process, the result of the operation will be notified")).build();
    } // deleteAllFail.

    private void sendDeleteResultsMessage(InitDataObject initData, Locale locale,
            BundleDeleteResult bundleDeleteResult) throws DotDataException {
        if (UtilMethods.isSet(bundleDeleteResult.getFailedBundleSet())) {

            this.sendWarningDeleteBundleMessage(bundleDeleteResult.getDeleteBundleSet().size(),
                    bundleDeleteResult.getFailedBundleSet(), initData, locale);
        } else {

            this.sendSuccessDeleteBundleMessage(bundleDeleteResult.getDeleteBundleSet().size(),
                    initData, locale);
        }
    }

    /**
     * Deletes all success bundles
     * Note: the response will be notified by socket message
     * @param request   {@link HttpServletRequest}
     * @param response  {@link HttpServletResponse}
     */
    @DELETE
    @Path("/all/success")
    @Produces("application/json")
    public Response deleteAllSuccess(@Context final HttpServletRequest request,
                                      @Context final HttpServletResponse response) {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final Locale locale    = LocaleUtil.getLocale(request);

        Logger.info(this, "Deleting all success bundles by the user: " + initData.getUser().getUserId());

        final DotSubmitter dotSubmitter = DotConcurrentFactory
                .getInstance().getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
        dotSubmitter.execute(() -> {

            try {

                final PublishAuditStatus.Status [] statuses = Config.getCustomArrayProperty("bundle.delete.success.statuses",
                        PublishAuditStatus.Status::valueOf, PublishAuditStatus.Status.class,
                        ()-> new PublishAuditStatus.Status[] {SUCCESS, SUCCESS_WITH_WARNINGS});
                final BundleDeleteResult bundleDeleteResult = this.bundleAPI.deleteAllBundles(initData.getUser(), statuses);
                sendDeleteResultsMessage(initData, locale, bundleDeleteResult);
            } catch (DotDataException e) {

                Logger.error(this.getClass(),
                        "Exception on deleteAllSuccess, couldn't delete the success bundles, exception message: " + e.getMessage(), e);
                this.sendErrorDeleteBundleMessage(initData, locale, e);
            }
        });

        return Response.ok(new ResponseEntityView(
                "Removing bundles in a separated process, the result of the operation will be notified")).build();
    } // deleteAllSuccess.


    /**
     * Downloads the generated file of a bundle. The caller needs access to the Publishing Queue,
     * through either the legacy or the new portlet; a bundle that is not listed as a publishing job
     * can only be downloaded by its owner or a CMS Administrator. The file must sit in the bundles
     * directory once links are resolved.
     *
     * @param request  the current request
     * @param response the current response
     * @param bundleId the bundle id
     * @return the bundle file, 404 when the bundle or its file does not exist, or 403 when the user
     *         may not read the bundle
     */
    @Path("/_download/{bundleId}")
    @GET
    @JSONP
    @NoCache
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public final Response downloadBundle(@Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @PathParam("bundleId") final String bundleId) {

        final InitDataObject initData =
                new WebResource.InitBuilder(webResource)
                        .requiredBackendUser(true)
                        .requestAndResponse(request, response)
                        .rejectWhenNoUser(true)
                        .requiredPortlet(PUBLISHING_QUEUE_PORTLETS)
                        .init();
        try {
            final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
            if (!UtilMethods.isSet(bundle)) {
                throw new DoesNotExistException("Bundle with ID: " + bundleId + " not found");
            }
            checkCanReadBundle(bundle, initData.getUser(), "Bundle download");
            final File bundleFile = BundlerUtil.findBundleArchive(bundle.getId())
                    .orElseThrow(() -> new DoesNotExistException(
                            "The bundle has not been generated for the provided bundle ID: "
                                    + bundleId));
            final String bundleName = bundle.getName().replaceAll("[^\\w.-]", "_");
            response.setHeader( "Content-Disposition", "attachment; filename=" +bundleName  +"-"+ bundle.getId() + ".tar.gz" );
            return Response.ok(bundleFile, "application/x-tgz").build();
        }catch (DoesNotExistException e){
            Logger.error(this,e.getMessage());
            return ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.NOT_FOUND);
        }catch (ForbiddenException e){
            return ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.FORBIDDEN);
        }catch (Exception e){
            Logger.error(this,e.getMessage());
            return ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.INTERNAL_SERVER_ERROR);
        }
    }
    
    /**
     * Sets the filter and operation of a bundle and generates its file, which the response
     * carries. Only the owner of the bundle or a CMS Administrator may do this; the bundle keeps
     * its owner.
     *
     * @param request       the current request
     * @param response      the current response
     * @param asyncResponse resumed with the generated file, or with 403 or 404
     * @param form          the bundle id, filter and operation
     */
    @Path("/_generate")
    @POST
    @JSONP
    @NoCache
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public final void generateBundle(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response,
                                        @Suspended final AsyncResponse asyncResponse,
                                       final GenerateBundleForm form) {


        final InitDataObject initData =
                new WebResource.InitBuilder(webResource)
                        .requiredBackendUser(true)
                        .requestAndResponse(request, response)
                        .rejectWhenNoUser(true)
                        .requiredPortlet(PUBLISHING_QUEUE_PORTLETS)
                        .init();
        final User user = initData.getUser();
        try {
            final Bundle bundle = APILocator.getBundleAPI().getBundleById(form.bundleId);
            if (!UtilMethods.isSet(bundle)) {
                throw new DoesNotExistException("Bundle with ID: " + form.bundleId + " not found");
            }
            
            checkCanModifyBundle(bundle, user, "Bundle generation");

            //set Filter to the bundle
            final FilterDescriptor filter = APILocator.getPublisherAPI().getFilterDescriptorByKey(form.filterKey);
            bundle.setFilterKey(filter.getKey());
            //set ForcePush value of the filter to the bundle
            bundle.setForcePush(
                    (boolean) filter.getFilters().getOrDefault(FilterDescriptor.FORCE_PUSH_KEY,false));
            bundle.setOperation(form.operation.ordinal());
            //Update Bundle
            APILocator.getBundleAPI().updateBundle(bundle);

            //Generate the bundle file for this given operation

            final BundleGenerator generator = new BundleGenerator(bundle, user,asyncResponse);

            final DotSubmitter submitter =
                    DotConcurrentFactory.getInstance().getSubmitter("generateBundle",
                            new DotConcurrentFactory.SubmitterConfigBuilder().poolSize(2)
                                    .maxPoolSize(4).queueCapacity(500).build()
                    );
            submitter.submit(generator);
            final String bundleName = bundle.getName().replaceAll("[^\\w.-]", "_");
            response.setContentType( "application/x-tgz" );
            response.setHeader( "Content-Disposition", "attachment; filename=" + bundleName  +"-"+ bundle.getId() + ".tar.gz" );
        }catch (DoesNotExistException e){
            Logger.error(this,e.getMessage());
            asyncResponse.resume(ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.NOT_FOUND));
        }catch (ForbiddenException e){
            asyncResponse.resume(ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.FORBIDDEN));
        }catch (Exception e){
            Logger.error(this,e.getMessage());
            asyncResponse.resume(ExceptionMapperUtil.createResponse("",e.getMessage(),Response.Status.INTERNAL_SERVER_ERROR));
        }
        

    } // uploadBundleSync.
    
    
    class BundleGenerator implements Runnable {


        public BundleGenerator(final Bundle bundle,  final User user, final AsyncResponse asyncResponse) {
            super();
            this.bundle = bundle;
            this.user = user;
            this.asyncResponse = asyncResponse;
            
        }

        File bundleFile;
        final Bundle bundle;
        final User user;
        final AsyncResponse asyncResponse;
        
        @Override
        public void run() {
            bundleFile = APILocator.getBundleAPI().generateTarGzipBundleFile(bundle);
            
            final SystemMessageBuilder systemMessageBuilder = new SystemMessageBuilder();

            final String message = "Bundle <strong>" + bundle.getName() + "</strong> can be downloaded here: <a href='/api/bundle/_download/" + bundle.getId() + "'>download</a>";

            final SystemMessage systemMessage = systemMessageBuilder.setMessage(message).setType(MessageType.SIMPLE_MESSAGE)
                            .setSeverity(MessageSeverity.SUCCESS).setLife(1000*60*12).create();

            SystemMessageEventUtil.getInstance().pushMessage(systemMessage, ImmutableList.of(user.getUserId()));

            final Response response = Response.ok(bundleFile, MediaType.APPLICATION_OCTET_STREAM).build();

            this.asyncResponse.resume(response);
        }
    }
    
    /**
     * Checks that a user who uploaded a bundle file may bring in the plugins it carries.
     * If the bundle has a plugins folder and the user has no access to the plugins portlet, the
     * stored file is removed and the request is rejected.
     *
     * @param user    The user that uploaded the bundle.
     * @param archive The stored bundle file.
     * @throws SecurityException with 401 if the bundle carries plugins and the user cannot deploy them.
     */
    private void checkPluginAccess(final User user, final File archive) {
        if (!BundlePluginAccess.canDeployPlugins(user) && BundlePluginAccess.carriesPlugins(archive)) {
            FileUtils.deleteQuietly(archive);
            Logger.warn(this, "Bundle upload rejected: the user has no access to deploy plugins");
            throw new SecurityException(user.getFullName() + ":" + user.getEmailAddress(),
                    Response.Status.UNAUTHORIZED);
        }
    }

    /**
     * Receives a bundle file and processes it right away. The caller needs access to the
     * Publishing Queue, through either the legacy or the Beta portlet; if the bundle carries
     * plugins the caller also needs access to the plugins portlet. The file name must be a plain
     * bundle id followed by {@code .tar.gz}, or the request is answered with 400. A file named
     * after a bundle that exists here is refused with 403 unless the caller owns that bundle or is
     * a CMS Administrator, whether or not the bundle has been sent, and a file whose id has only
     * an audit record is refused with 403 unless the caller is the uploader that record names or
     * a CMS Administrator (see {@link BundleAPI#checkCanUploadBundle(String, User)}). Both checks
     * run before anything is written.
     *
     * @param request   The current request.
     * @param response  The current response.
     * @param multipart The uploaded bundle file.
     * @return The bundle name and the resulting publishing status.
     * @throws DotPublisherException If the audit of the bundle cannot be updated.
     */
    @Path("/sync")
    @POST
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML, MediaType.TEXT_PLAIN})
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public final Response uploadBundleSync(@Context final HttpServletRequest request,
                                       @Context final HttpServletResponse response,
                                       @RequestBody(
                                               description = PublishingBundleUploadSchema.DESCRIPTION,
                                               required = true,
                                               content = @Content(
                                                       mediaType = MediaType.MULTIPART_FORM_DATA,
                                                       schema = @Schema(implementation = PublishingBundleUploadSchema.class)))
                                       FormDataMultiPart multipart) throws DotPublisherException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requireLicense(true)
                .init();

        for (final BodyPart part : multipart.getBodyParts()) {

            try(InputStream inputStream = part.getEntity() instanceof InputStream ?
                    (InputStream)  part.getEntity()
                    : Try.of(() -> part.getEntityAs(InputStream.class)).getOrNull()) {

                final String fileName = this.validateInputsAndGetFileName(part, inputStream);
                if (fileName == null) {

                    continue;
                }

                final String bundleName = BundlerUtil.sanitizeBundleName(fileName);
                final String bundlePath = ConfigUtils.getBundlePath() + File.separator;
                final String bundleFolder = this.bundleIdOf(bundleName);

                this.checkCanUploadBundle(bundleFolder, initData.getUser());

                FileUtil.writeToFile(inputStream, bundlePath + bundleName);

                this.checkPluginAccess(initData.getUser(), new File(bundlePath + bundleName));

                final String endpointId   = initData.getUser().getUserId();
                response.setContentType("text/html; charset=utf-8");
                PublishAuditStatus previousStatus = PublishAuditAPI
                        .getInstance().updateAuditTable(endpointId, endpointId, bundleFolder);

                final PublisherConfig config = !previousStatus.getStatus().equals(Status.PUBLISHING_BUNDLE)?
                        new PushPublisherJob().processBundle(bundleName, previousStatus, BundleOrigin.USER_UPLOAD, initData.getUser().getUserId()): null;

                final String finalStatus = config != null ?
                        config.getPublishAuditStatus().getStatus().name():
                        Status.RECEIVED_BUNDLE.name();

                return Response.ok(ImmutableMap.of("bundleName", bundleName, "status", finalStatus))
                        .build();
            } catch (IOException | DotDataException e) {
                Logger.error(this, "Unable to import Bundle", e);
                throw new ServerErrorException("Unable to import Bundle", Response.Status.INTERNAL_SERVER_ERROR, e);
            }

        }

        return Response.ok().build();
    } // uploadBundleSync.

    /**
     * Receives a bundle file and processes it in the background. The caller needs access to the
     * Publishing Queue, through either the legacy or the Beta portlet; if the bundle carries
     * plugins the caller also needs access to the plugins portlet. The file name must be a plain
     * bundle id followed by {@code .tar.gz}, or the request is answered with 400. A file named
     * after a bundle that exists here is refused with 403 unless the caller owns that bundle or is
     * a CMS Administrator, whether or not the bundle has been sent, and a file whose id has only
     * an audit record is refused with 403 unless the caller is the uploader that record names or
     * a CMS Administrator (see {@link BundleAPI#checkCanUploadBundle(String, User)}). Both checks
     * run before anything is written.
     *
     * @param request       The current request.
     * @param response      The current response.
     * @param asyncResponse Resumed with the bundle name and the resulting publishing status.
     * @param multipart     The uploaded bundle file.
     * @throws DotPublisherException If the audit of the bundle cannot be updated.
     */
    @POST
    @JSONP
    @NoCache
    @Produces({MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML, MediaType.TEXT_PLAIN})
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public final void uploadBundleAsync(@Context final HttpServletRequest request, @Context final HttpServletResponse response,
                                       @Suspended final AsyncResponse asyncResponse,
                                        @RequestBody(
                                                description = PublishingBundleUploadSchema.DESCRIPTION,
                                                required = true,
                                                content = @Content(
                                                        mediaType = MediaType.MULTIPART_FORM_DATA,
                                                        schema = @Schema(implementation = PublishingBundleUploadSchema.class)))
                                        FormDataMultiPart multipart) throws DotPublisherException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requiredPortlet(PUBLISHING_QUEUE_PORTLETS)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .requireLicense(true)
                .init();

        for (final BodyPart part : multipart.getBodyParts()) {

            try(InputStream inputStream = part.getEntity() instanceof InputStream ? (InputStream) part
                    .getEntity()
                    : Try.of(() -> part.getEntityAs(InputStream.class)).getOrNull()) {

                final String fileName;
                try {
                    fileName = this.validateInputsAndGetFileName(part, inputStream);
                } catch (final BadRequestException e) {
                    asyncResponse.resume(ExceptionMapperUtil.createResponse("", e.getMessage(),
                            Response.Status.BAD_REQUEST));
                    return;
                }
                if (fileName == null) {
                    continue;
                }

                final String bundleName = BundlerUtil.sanitizeBundleName(fileName);
                final String bundlePath = ConfigUtils.getBundlePath() + File.separator;
                final String bundleFolder;
                try {
                    bundleFolder = this.bundleIdOf(bundleName);
                    this.checkCanUploadBundle(bundleFolder, initData.getUser());
                } catch (final BadRequestException e) {
                    asyncResponse.resume(ExceptionMapperUtil.createResponse("", e.getMessage(),
                            Response.Status.BAD_REQUEST));
                    return;
                } catch (final ForbiddenException e) {
                    asyncResponse.resume(ExceptionMapperUtil.createResponse("", e.getMessage(),
                            Response.Status.FORBIDDEN));
                    return;
                }

                FileUtil.writeToFile(inputStream, bundlePath + bundleName);

                this.checkPluginAccess(initData.getUser(), new File(bundlePath + bundleName));

                final String endpointId = initData.getUser().getUserId();
                response.setContentType("text/html; charset=utf-8");
                final PublishAuditStatus previousStatus = PublishAuditAPI
                        .getInstance().updateAuditTable(endpointId, endpointId, bundleFolder);

                if (!previousStatus.getStatus().equals(Status.PUBLISHING_BUNDLE)) {

                    final DotSubmitter dotSubmitter = DotConcurrentFactory.getInstance()
                            .getSubmitter(BUNDLE_THREAD_POOL_SUBMITTER_NAME);
                    dotSubmitter.execute(() -> {

                        final PublisherConfig config = new PushPublisherJob()
                                .processBundle(bundleName, previousStatus, BundleOrigin.USER_UPLOAD, initData.getUser().getUserId());

                        final String finalStatus =
                                config != null ? config.getPublishAuditStatus().getStatus().name()
                                        : Status.RECEIVED_BUNDLE.name();

                        asyncResponse.resume(
                                Response.ok(ImmutableMap.of("bundleName", bundleName, "status", finalStatus)).build()
                        );
                    });
                } else {

                    asyncResponse.resume(
                            Response.ok(ImmutableMap.of("bundleName", bundleName, "status", Status.RECEIVED_BUNDLE.name())).build()
                    );
                }

                return;
            } catch (IOException | DotDataException e) {
                Logger.error(this, "Unable to import Bundle", e);
                asyncResponse.resume(ExceptionMapperUtil.createResponse(e, Response.Status.INTERNAL_SERVER_ERROR));
            }
        }

        asyncResponse.resume(
                Response.ok(Response.ok().build()).build()
        );
    } // uploadBundleAsync.

    /**
     * Downloads the manifest of a generated bundle. The caller needs access to the Publishing
     * Queue; a bundle that is not listed as a publishing job can only be read by its owner or a
     * CMS Administrator.
     *
     * @param bundleId the bundle id
     * @param request  the current request
     * @param response the current response
     * @return the manifest as a CSV attachment
     * @throws DotDataException if the bundle cannot be read
     * @throws IOException      if the bundle file cannot be read
     */
    @Path("/{bundleId}/manifest")
    @GET
    @Produces({MediaType.APPLICATION_JSON, MediaType.APPLICATION_OCTET_STREAM})
    public Response downloadManifest(@PathParam("bundleId") final String bundleId,
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response)
            throws DotDataException, IOException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requiredPortlet(PortletID.PUBLISHING_QUEUE.toString(),
                        PortletID.PUBLISHING_QUEUE_BETA.toString())
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();

        final Bundle bundle = APILocator.getBundleAPI().getBundleById(bundleId);
        if (!UtilMethods.isSet(bundle)) {
            throw new DoesNotExistException("Bundle with ID: " + bundleId + " not found");
        }
        checkCanReadBundle(bundle, initData.getUser(), "Bundle manifest");

        final File bundleTarGzipFile = TarGzipBundleOutput.getBundleTarGzipFile(bundleId);

        if (!bundleTarGzipFile.exists()) {
            throw new DoesNotExistException("The bundle not exists: " + bundleId);
        }

        final Optional<Reader> manifestInputStreamOptional = ManifestUtil.getManifestInputStream(bundleTarGzipFile);

        if (manifestInputStreamOptional.isEmpty()) {
                throw new DoesNotExistException("Manifest not exists in bundle: " + bundleId);
        }

        final String manifestFileName = String.format("manifest_%s.csv", bundleId);

        final ContentDisposition contentDisposition = ContentDisposition.type("attachment")
                .fileName(manifestFileName)
                .build();

        return javax.ws.rs.core.Response
                .ok( (StreamingOutput) output -> {
                    try (final Reader reader = manifestInputStreamOptional.get()) {
                        IOUtils.copy(reader, output);
                        output.flush();
                    }
                })
                .type(MediaType.APPLICATION_OCTET_STREAM_TYPE)
                .header( "Content-Disposition", contentDisposition ).build();
    }

    /**
     * Reads the file name of an uploaded part. A part that is not a file (no content, no content
     * disposition or no file name) is skipped by answering {@code null}; a file whose name is
     * refused (it starts with a dot or names a hidden path segment) is not skipped but answered
     * with 400, so the request cannot report success without having imported anything.
     *
     * @param part        the multipart body part
     * @param inputStream the part's content, or {@code null} when it has none
     * @return the file name, or {@code null} when the part is not a file
     * @throws BadRequestException if the part is a file whose name is refused
     */
    private String validateInputsAndGetFileName(final BodyPart part, final InputStream inputStream) {

        if (inputStream == null) {

            Logger.warn(this, () -> "Skipping part since input stream is null on body part: " + part);
            return null;
        }

        final ContentDisposition meta = part.getContentDisposition();
        if (meta == null) {

            Logger.warn(this, () -> "Skipping part since Content Disposition is null on body part: " + part);
            return null;
        }

        final String fileName = meta.getFileName();
        if (UtilMethods.isNotSet(fileName)) {

            Logger.warn(this, () -> "Skipping part since it has no file name on body part: " + part);
            return null;
        }

        if (fileName.startsWith(".") || fileName.contains("/.")) {

            Logger.warn(this, () -> "Refusing upload since the file name is not acceptable on body part: " + part);
            throw new BadRequestException("Invalid bundle file name");
        }

        return fileName;
    }

}
