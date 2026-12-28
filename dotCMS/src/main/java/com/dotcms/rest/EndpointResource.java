package com.dotcms.rest;

import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.enterprise.publishing.staticpublishing.AWSS3Publisher;
import com.dotcms.enterprise.publishing.staticpublishing.StaticPublisher;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.endpoint.bean.impl.PushPublishingEndPoint;
import com.dotcms.publisher.endpoint.business.PublishingEndPointAPI;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.publisher.pusher.PushPublisher;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.api.v1.environment.EndpointSecretProperties;
import com.dotcms.rest.api.v1.environment.EndpointStatusService;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.exception.ForbiddenException;
import com.google.common.annotations.VisibleForTesting;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.Role;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.exception.PublishingEndPointValidationException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang.StringEscapeUtils;
import org.apache.commons.lang.StringUtils;
import org.glassfish.jersey.server.JSONP;

import java.io.IOException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.CacheControl;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Endpoint for managing PP endpoints
 @author jsanca
 */
@Tag(name = "Environment")
@Path("/v1/environments/endpoints")
public class EndpointResource {

	public static final String THE_USER_KEY = "The user: ";
	private final WebResource webResource = new WebResource();
	private final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();

	/**
	 * Rejects users who cannot manage endpoints. Reading endpoints needs the same access as
	 * creating, updating or deleting them: a CMS admin, or a user with the Configuration portlet.
	 *
	 * @param user the {@link User} making the request
	 * @throws ForbiddenException if the user is neither an admin nor has the Configuration portlet
	 * @throws DotDataException if the user's portlets cannot be loaded
	 */
	private static void checkReadAccess(final User user) throws DotDataException {
		if (!user.isAdmin() && !APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(
				PortletID.CONFIGURATION.toString(), user)) {
			throw new ForbiddenException(THE_USER_KEY + user.getUserId() +
					" does not have permissions to read endpoints");
		}
	}

	/**
	 * Returns all endpoints. Only admins and users with the Configuration portlet may read them;
	 * the auth key is never included.
	 *
	 * @throws ForbiddenException if the user cannot manage endpoints
	 */
	@Operation(summary = "Returns the endpoints",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityEndpointsView.class)),
							description = "Collection of environments."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin and has no access to the Configuration portlet.")
			})
	@GET
	@Produces("application/json")
	@NoCache
	public ResponseEntityEndpointsView getEndpoints(@Context HttpServletRequest request, @Context final HttpServletResponse response)
			throws DotDataException, JSONException, DotSecurityException {

		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init();

		final User user = initData.getUser();
		checkReadAccess(user);

		Logger.debug(this, ()-> "Retrieving PublishingEndPoint for user: " + user.getUserId());

		return new ResponseEntityEndpointsView(this.publisherEndPointAPI.getAllEndPoints());
	}

	/**
	 * Returns the sending endpoints of an environment. Only admins and users with the
	 * Configuration portlet may read them; the auth key is never included.
	 *
	 * @throws ForbiddenException if the user cannot manage endpoints
	 */
	@Operation(summary = "Returns the endpoints",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityEndpointsView.class)),
							description = "Collection of environments."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin and has no access to the Configuration portlet.")
			})
	@GET
	@Path("/environment/{environmentId}")
	@Produces("application/json")
	@NoCache
	public ResponseEntityEndpointsView getEndpointsByEnvironmentId(@Context HttpServletRequest request,
																   @Context final HttpServletResponse response,
																   @PathParam("environmentId") String environmentId)
			throws DotDataException, JSONException, DotSecurityException {

		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init();

		final User user = initData.getUser();
		checkReadAccess(user);

		Logger.debug(this, ()-> "Retrieving PublishingEndPoint for user: " + user.getUserId()
				+ " environmentId: " + environmentId);

		return new ResponseEntityEndpointsView(this.publisherEndPointAPI.findSendingEndPointsByEnvironment(environmentId));
	}

    /**
	 * Get an endpoint by id
	 */
	@Operation(summary = "Returns the endpoint by id",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityEndpointView.class)),
							description = "Collection of environments."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin and has no access to the Configuration portlet.")
			})
	@GET
	@Path("/{endpointId}")
	@Produces("application/json")
	@NoCache
	public ResponseEntityEndpointView getEndpoint(@Context HttpServletRequest request,
												  @Context final HttpServletResponse response,
									 			@PathParam("endpointId") String endpointId)
			throws DotDataException, JSONException {

		final InitDataObject initData = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(request, response)
				.rejectWhenNoUser(true)
				.init();
		checkReadAccess(initData.getUser());

		Logger.debug(this, ()-> "Retrieving PublishingEndPoint for endpointId: " + endpointId);
		final PublishingEndPoint publishingEndPoint = this.publisherEndPointAPI.findEndPointById(endpointId);
		if (Objects.isNull(publishingEndPoint)) {

			throw new DoesNotExistException("Can't find endpoint with id: " + endpointId);
		}
        return new ResponseEntityEndpointView(publishingEndPoint);
	}

	/**
	 * Creates an endpoint and its permissions; a permission that cannot be resolved is skipped and
	 * logged. AWS S3 and static endpoints need a Platform license. An endpoint whose validation
	 * leaves a warning (an AWS S3 connection check that failed) is still saved, and the warning is
	 * returned in the response's {@code messages}.
	 *
	 * @param httpServletRequest  the HTTP request
	 * @param httpServletResponse the HTTP response
	 * @param endpointForm        the endpoint's values
	 * @return the created endpoint
	 * @throws DotDataException                      if the endpoint cannot be saved
	 * @throws DotSecurityException                  if the user cannot be resolved
	 * @throws PublishingEndPointValidationException if the endpoint is not valid
	 * @throws ForbiddenException                    if the user may not manage endpoints, or the
	 *                                               type needs a Platform license
	 */
	@Operation(summary = "Creates an endpoint",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityEndpointView.class)),
							description = "If creation is successfully. When an AWS S3 endpoint is saved but its "
									+ "connection check fails, messages carries a short warning."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin and has no access to the Configuration portlet, or the endpoint type (AWS S3 or static) needs a Platform license the server does not have."),
					@ApiResponse(
							responseCode = "400",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											IllegalArgumentException.class)),
							description = "If the endpoint already exists, the address is empty, a dotCMS receiver has no "
									+ "authorization token, the environment does not exist, or the endpoint's own validation refuses it"),
			})
	@POST
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON, "application/javascript"})
	public final ResponseEntityEndpointView create(@Context final HttpServletRequest httpServletRequest,
								 @Context final HttpServletResponse httpServletResponse,
								 final EndpointForm endpointForm) throws DotDataException, DotSecurityException {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		final boolean isRoleAdministrator = modUser.isAdmin() ||
						APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(
								PortletID.CONFIGURATION.toString(), modUser);

		if (isRoleAdministrator) {

			final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();
			final String endpointName = endpointForm.getName();
			final PublishingEndPoint existingServer = publisherEndPointAPI.findEndPointByName(endpointName);

			if (Objects.nonNull(existingServer)) {

				Logger.debug(getClass(), () -> "Can't save endpoint. An endpoint with the given name " + endpointName + " already exists.");
				throw new IllegalArgumentException("An endpoint with the given name " + endpointName + " already exists.");
			}

			Logger.debug(this, ()-> "Creating endpoint: " + endpointName);

			final String protocol = endpointForm.getProtocol();
			checkLicenseAllows(protocol);
			final PublishingEndPoint endpoint = publisherEndPointAPI.createEndPoint(protocol);
			checkReceiverSettings(endpoint, endpointForm,
					UtilMethods.isSet(StringUtils.trim(endpointForm.getAuthorizationToken())));
			endpoint.setServerName(new StringBuilder(endpointName));
			endpoint.setAddress(endpointForm.getAddress());
			endpoint.setPort(endpointForm.getPort());
			endpoint.setProtocol(protocol);
			endpoint.setAuthKey(new StringBuilder(
					PublicEncryptionFactory.encryptString(
							endpointForm.getAuthorizationToken())));
			endpoint.setEnabled(endpointForm.isEnabled());
			endpoint.setSending(endpointForm.isSending());
			endpoint.setGroupId(endpointForm.getEnvironmentId());

			validate(endpoint, modUser);

			//Save the endpoint.
			publisherEndPointAPI.saveEndPoint(endpoint);

			return ResponseEntityEndpointView.withValidationWarning(endpoint);
		}

		throw new ForbiddenException(THE_USER_KEY + modUser.getUserId() +
				" does not have permissions to create an environment/endpoint");
	} // create.

	/**
	 * Updates an endpoint. The stored key is never returned, so a {@code null} or blank
	 * {@code authorizationToken} keeps it while the endpoint keeps its kind, and any other value
	 * replaces it. Changing a static endpoint into a dotCMS receiver, or the reverse, needs a token.
	 * Turning an endpoint into an AWS S3 or static one needs a Platform license; one that keeps its
	 * type can still be edited after a license downgrade.
	 *
	 * @param httpServletRequest  the HTTP request
	 * @param httpServletResponse the HTTP response
	 * @param id                  the endpoint id
	 * @param endpointForm        the endpoint's new values
	 * @return the updated endpoint
	 * @throws DotDataException                     if the endpoint cannot be read or saved
	 * @throws DotSecurityException                 if the user cannot be resolved
	 * @throws PublishingEndPointValidationException if the endpoint is not valid
	 * @throws ForbiddenException                    if the user may not manage endpoints, or the
	 *                                               new type needs a Platform license
	 */
	@Operation(summary = "Updates an endpoint",
			description = "A null or blank authorizationToken keeps the stored key while the endpoint keeps its kind "
					+ "(a dotCMS receiver, AWS S3 or static); changing the kind requires a token. Any other value replaces it.",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityEndpointView.class)),
							description = "If update is success. When an AWS S3 endpoint is saved but its "
									+ "connection check fails, messages carries a short warning."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin and has no access to the Configuration portlet, or the endpoint type (AWS S3 or static) needs a Platform license the server does not have."),
					@ApiResponse(
							responseCode = "400",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											IllegalArgumentException.class)),
							description = "If another endpoint has that name, no token is sent while the endpoint type changes, "
									+ "the address is empty, a dotCMS receiver is left with no authorization token, the "
									+ "environment does not exist, or the endpoint's own validation refuses it"),
			})
	@PUT
	@Path("/{id}")
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON, "application/javascript"})
	public final ResponseEntityEndpointView update(@Context final HttpServletRequest httpServletRequest,
													  @Context final HttpServletResponse httpServletResponse,
													  @PathParam("id") final String id,
													  final EndpointForm endpointForm) throws DotDataException, DotSecurityException {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		final boolean isRoleAdministrator = modUser.isAdmin() ||
				APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(
						PortletID.CONFIGURATION.toString(), modUser);

		if (isRoleAdministrator) {

			return updateEndpoint(httpServletRequest, id, endpointForm, modUser);
		}

		throw new ForbiddenException(THE_USER_KEY + modUser.getUserId() +
				" does not have permissions to update an endpoint");
	} // update.

	/**
	 * Saves an endpoint's new values. A blank token keeps the stored key, and masked AWS S3
	 * credentials are restored from the stored ones. The endpoint's kept status is dropped, since
	 * its address or key may have changed. A warning left by validation is returned in the
	 * response's {@code messages}; the endpoint is updated either way.
	 *
	 * @param httpServletRequest the HTTP request
	 * @param id                 the endpoint id
	 * @param endpointForm       the new values
	 * @param modUser            the user saving it
	 * @return the saved endpoint
	 * @throws DotDataException                      if the endpoint cannot be read or saved
	 * @throws DotSecurityException                  if the user may not save it
	 * @throws BadRequestException                   if the endpoint's settings are refused
	 */
	private ResponseEntityEndpointView updateEndpoint(final HttpServletRequest httpServletRequest,
														 final String id,
														 final EndpointForm endpointForm,
														 final User modUser) throws DotDataException, DotSecurityException {

		final PublishingEndPointAPI publishingEndPointAPI = APILocator.getPublisherEndPointAPI();
		final String endpointName = endpointForm.getName();
		final PublishingEndPoint existingEndpoint = publishingEndPointAPI.findEndPointByName(endpointName);

		if (Objects.nonNull(existingEndpoint)
				&& !existingEndpoint.getId().equals(id)) {

			Logger.debug(getClass(), () -> "Can't save EndPoint. An Endpoint with the given name: " + endpointName + " already exists. ");
			throw new IllegalArgumentException("Can't save EndPoint. An Endpoint with the given name: " + endpointName + " already exists. ");
		}

		Logger.debug(this, ()-> "Updating endpoint: " + endpointName);

		final String protocol = endpointForm.getProtocol();
		final PublishingEndPoint current = publishingEndPointAPI.findEndPointById(id);
		// An endpoint that keeps its type can still be edited or disabled after a license downgrade.
		if (Objects.isNull(current) || !keyKind(current.getProtocol()).equals(keyKind(protocol))) {
			checkLicenseAllows(protocol);
		}
		final PublishingEndPoint endpoint = publishingEndPointAPI.createEndPoint(protocol);
		endpoint.setId(id);
		endpoint.setServerName(new StringBuilder(endpointName));
		endpoint.setAddress(endpointForm.getAddress());
		endpoint.setPort(endpointForm.getPort());
		endpoint.setProtocol(protocol);
		endpoint.setAuthKey(authKeyForUpdate(id, protocol, endpointForm.getAuthorizationToken()));
		endpoint.setEnabled(endpointForm.isEnabled());
		endpoint.setSending(endpointForm.isSending());
		endpoint.setGroupId(endpointForm.getEnvironmentId());
		// A blank token keeps the stored key, so only a receiver left with no key is refused
		checkReceiverSettings(endpoint, endpointForm, hasStoredKey(endpoint));

		validate(endpoint, modUser);

		//Update the endpoint.
		publishingEndPointAPI.updateEndPoint(endpoint);
		// The address or key may have changed, so a kept status no longer says anything.
		EndpointStatusService.getInstance().invalidate(endpoint.getId());

		return ResponseEntityEndpointView.withValidationWarning(endpoint);
	}

	/**
	 * The encrypted key an update stores. The key is never returned to clients, so they cannot send
	 * it back: a {@code null} or blank token means "keep the stored key", and any other value
	 * replaces it. An endpoint with no stored key keeps none.
	 *
	 * A stored key is kept only while the endpoint stays of the same kind: a dotCMS receiver (HTTP
	 * or HTTPS) keeps its token, but the key of an AWS S3 or static endpoint is its configuration,
	 * which no other kind can use, so changing the kind requires a new token.
	 *
	 * For an AWS S3 endpoint the token field carries its configuration, and the listing masks the
	 * credentials in it, so a credential still masked is put back from the stored configuration.
	 *
	 * @param id       the endpoint being updated
	 * @param protocol the endpoint's protocol
	 * @param token    the token the client sent, possibly {@code null} or blank
	 * @return the encrypted key to store
	 * @throws DotDataException         if the stored endpoint cannot be read
	 * @throws IllegalArgumentException if no token is sent while the endpoint changes kind
	 */
	private StringBuilder authKeyForUpdate(final String id, final String protocol, final String token)
			throws DotDataException {
		final PublishingEndPoint stored = this.publisherEndPointAPI.findEndPointById(id);
		if (UtilMethods.isSet(token) && UtilMethods.isSet(token.trim())) {
			final String toStore = AWSS3Publisher.PROTOCOL_AWS_S3.equalsIgnoreCase(protocol)
					&& Objects.nonNull(stored) && UtilMethods.isSet(stored.getAuthKey())
					? EndpointSecretProperties.restore(token,
							PublicEncryptionFactory.decryptString(stored.getAuthKey().toString()))
					: token;
			return new StringBuilder(PublicEncryptionFactory.encryptString(toStore));
		}

		if (Objects.isNull(stored) || Objects.isNull(stored.getAuthKey())) {
			return new StringBuilder();
		}
		if (!keyKind(stored.getProtocol()).equals(keyKind(protocol))) {
			throw new IllegalArgumentException("An authorization token is required when the endpoint type changes");
		}
		return new StringBuilder(stored.getAuthKey());
	}

	/**
	 * Refuses AWS S3 and static endpoints below the Platform license, which is what their
	 * publishers need: the dialog does not offer them there either.
	 *
	 * @param protocol the endpoint's protocol, possibly {@code null}
	 * @throws ForbiddenException if the protocol needs a Platform license the server does not have
	 */
	private static void checkLicenseAllows(final String protocol) {
		final String kind = keyKind(protocol);
		if ((AWSS3Publisher.PROTOCOL_AWS_S3.equals(kind) || StaticPublisher.PROTOCOL_STATIC.equals(kind))
				&& LicenseUtil.getLevel() < LicenseLevel.PLATFORM.level) {
			throw new ForbiddenException("A Platform license is required for " + kind + " endpoints");
		}
	}

	/**
	 * Checks an endpoint's token and environment before anything is saved. A dotCMS receiver, an
	 * endpoint we push to over http or https, needs an authorization token: AWS S3 and static
	 * endpoints keep their settings in the token field and are checked by their own validation.
	 * Every endpoint we push to must belong to an existing environment. An allowed sender may have
	 * no environment, as the old Publishing Environments screen saves it, but one it names must
	 * exist.
	 *
	 * @param endpoint     the endpoint created for the requested protocol
	 * @param endpointForm the values sent by the caller
	 * @param hasToken     whether the endpoint will have an authorization token: the one sent, or
	 *                     on an update the stored one a blank token keeps
	 * @throws IllegalArgumentException (400) if a receiver has no token, or the environment does
	 *                                  not exist
	 */
	private static void checkReceiverSettings(final PublishingEndPoint endpoint,
											  final EndpointForm endpointForm,
											  final boolean hasToken) throws DotDataException {

		if (endpointForm.isSending() && !UtilMethods.isSet(StringUtils.trim(endpointForm.getEnvironmentId()))) {
			return;
		}
		if (!endpointForm.isSending() && endpoint instanceof PushPublishingEndPoint && !hasToken) {
			throw new IllegalArgumentException("An authorization token is required for a dotCMS receiver");
		}
		if (null == APILocator.getEnvironmentAPI().findEnvironmentById(endpointForm.getEnvironmentId())) {
			throw new IllegalArgumentException(
					"Environment " + endpointForm.getEnvironmentId() + " does not exist");
		}
	}

	/**
	 * Whether the key an update stores is a usable token. An empty stored text is none, and so is
	 * an encrypted empty token, which an endpoint created before receivers needed a token may hold.
	 * A key that cannot be decrypted counts as stored, as the endpoint status check treats it.
	 *
	 * @param endpoint the endpoint about to be saved, with the key it will store
	 * @return {@code false} when the endpoint would be left with no token
	 */
	private static boolean hasStoredKey(final PublishingEndPoint endpoint) {
		if (endpoint.getAuthKey() == null || !UtilMethods.isSet(endpoint.getAuthKey().toString())) {
			return false;
		}
		try {
			return PushPublisher.retriveEndpointKey(endpoint)
					.map(StringUtils::trim).filter(UtilMethods::isSet).isPresent();
		} catch (final IOException | DotRuntimeException e) {
			Logger.debug(EndpointResource.class, () -> "Could not read the stored key of endpoint "
					+ endpoint.getId() + ": " + e.getMessage());
			return true;
		}
	}

	/**
	 * Runs the endpoint's own validation and turns a refusal into a 400 whose message is
	 * translated for the given {@link User}. The validation exception carries only message keys,
	 * which the generic exception mapper cannot turn into a response.
	 *
	 * @param endpoint the endpoint about to be saved
	 * @param user     the {@link User} making the change, for the message language
	 * @throws BadRequestException if the endpoint's settings are refused
	 */
	@VisibleForTesting
	static void validate(final PublishingEndPoint endpoint, final User user) {
		try {
			endpoint.validatePublishingEndPoint();
		} catch (final PublishingEndPointValidationException e) {
			throw new BadRequestException(e, e.getMessage(user));
		}
	}

	/**
	 * What kind of key an endpoint of a protocol stores: both dotCMS receivers take the same token,
	 * and each static type stores its own configuration.
	 *
	 * @param protocol the endpoint's protocol, possibly {@code null}
	 * @return {@code dotcms} for HTTP and HTTPS, otherwise the protocol itself in lower case
	 */
	private static String keyKind(final String protocol) {
		final String normalized = Objects.toString(protocol, "").trim().toLowerCase();
		return "http".equals(normalized) || "https".equals(normalized) ? "dotcms" : normalized;
	}

	private static void updateSelectEnv(HttpServletRequest httpServletRequest, User modUser, Environment environment) {
		if (UtilMethods.isSet(httpServletRequest.getSession().getAttribute(
				WebKeys.SELECTED_ENVIRONMENTS + modUser.getUserId()))) {

			//Get the selected environments from the session
			final List<Environment> lastSelectedEnvironments = (List<Environment>) httpServletRequest.getSession()
					.getAttribute( WebKeys.SELECTED_ENVIRONMENTS + modUser.getUserId() );

			if (Objects.nonNull(lastSelectedEnvironments)) {
				for (int i = 0; i < lastSelectedEnvironments.size(); ++i) {
					//Verify if the current env is on the ones stored in session
					final Environment currentEnv = lastSelectedEnvironments.get(i);
					if (currentEnv.getId().equals(environment.getId())) {
						lastSelectedEnvironments.set(i, environment);
					}
				}
			}
		}
	}

	/**
	 * Deletes an endpoint and its permissions
	 * If the permission can not be resolved will be just skipped and logged
	 *
	 * @param httpServletRequest
	 * @throws Exception
	 */
	@Operation(summary = "Deletes an endpoint",
			responses = {
					@ApiResponse(
							responseCode = "200",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ResponseEntityBooleanView.class)),
							description = "If deletion is successfully endpoint."),
					@ApiResponse(
							responseCode = "403",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											ForbiddenException.class)),
							description = "If the user is not an admin or access to the configuration layout or does have permission, it will return a 403."),
					@ApiResponse(
							responseCode = "404",
							content = @Content(mediaType = "application/json",
									schema = @Schema(implementation =
											DoesNotExistException.class)),
							description = "If the endpoint does not exits"),
			})
	@DELETE
	@Path("/{id}")
	@JSONP
	@NoCache
	@Produces({MediaType.APPLICATION_JSON, "application/javascript"})
	public final ResponseEntityBooleanView delete(@Context final HttpServletRequest httpServletRequest,
													  @Context final HttpServletResponse httpServletResponse,
													  @PathParam("id") final String id) throws DotDataException {

		final User modUser = new WebResource.InitBuilder(webResource)
				.requiredBackendUser(true)
				.requiredFrontendUser(false)
				.requestAndResponse(httpServletRequest, httpServletResponse)
				.rejectWhenNoUser(true)
				.init().getUser();

		final boolean isRoleAdministrator = modUser.isAdmin() ||
				APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(
						PortletID.CONFIGURATION.toString(), modUser);

		if (isRoleAdministrator) {

			deleteEndpoint(httpServletRequest, id);

			return new ResponseEntityBooleanView(Boolean.TRUE);
		}

		throw new ForbiddenException(THE_USER_KEY + modUser.getUserId() +
				" does not have permissions to delete an endpoint");
	} // delete	.

	/**
	 * Deletes an endpoint and drops its kept status, then removes its environment from the session
	 * when it has no endpoints left.
	 *
	 * @param request the HTTP request
	 * @param id      the endpoint id
	 * @throws DotDataException if the endpoint does not exist or cannot be deleted
	 */
	private void deleteEndpoint(final HttpServletRequest request, final String id) throws DotDataException {

		final PublishingEndPointAPI publisherEndPointAPI = APILocator.getPublisherEndPointAPI();
		final PublishingEndPoint publishingEndPoint = publisherEndPointAPI.findEndPointById(id);

		if (Objects.isNull(publishingEndPoint)) {

			Logger.debug(getClass(), () -> "Can't delete endpoint: " + id + ". An endpoint should exists. ");
			throw new DoesNotExistException("Can't delete endpoint: " + id + ". An endpoint should exists. ");
		}

		Logger.debug(this, ()-> "Deleting endpoint: " + publishingEndPoint.getServerName());

		final String environmentId = publishingEndPoint.getGroupId();

		//Delete the end point
		publisherEndPointAPI.deleteEndPointById(id);
		EndpointStatusService.getInstance().invalidate(id);

		// if the environment is now empty, lets remove it from session
		if(publisherEndPointAPI.findSendingEndPointsByEnvironment(environmentId).isEmpty()) {
			//If it was deleted successfully lets remove it from session
			if (UtilMethods.isSet(request.getSession().getAttribute(WebKeys.SELECTED_ENVIRONMENTS))) {

				//Get the selected environments from the session
				final List<Environment> lastSelectedEnvironments = (List<Environment>) request.getSession().getAttribute(WebKeys.SELECTED_ENVIRONMENTS);
				final Iterator<Environment> environmentsIterator = lastSelectedEnvironments.iterator();

				while (environmentsIterator.hasNext()) {

					final Environment currentEnv = environmentsIterator.next();
					//Verify if the current env is on the ones stored in session
					if (currentEnv.getId().equals(environmentId)) {
						//If we found it lets remove it
						environmentsIterator.remove();
					}
				}
			}
		}
	}

}
