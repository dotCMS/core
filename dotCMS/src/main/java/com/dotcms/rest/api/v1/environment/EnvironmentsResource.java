package com.dotcms.rest.api.v1.environment;

import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.publisher.endpoint.bean.PublishingEndPoint;
import com.dotcms.publisher.environment.bean.Environment;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.annotation.NoCache;
import com.dotcms.rest.exception.ForbiddenException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.PermissionAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.cms.factories.PublicEncryptionFactory;
import com.dotmarketing.exception.DoesNotExistException;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import javax.enterprise.context.ApplicationScoped;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Push-publishing environments for the people who manage them (the Publishing Environments dialog
 * of the Publishing Queue). Writes stay on the existing {@code /api/environment} and
 * {@code /api/v1/environments/endpoints} resources.
 *
 * @since Dec 2026
 */
@Path("/v1/environments")
@ApplicationScoped
@Tag(name = "Environment")
public class EnvironmentsResource {

    /** Setting that allows requesting an authorization token from a receiving server (Get Token). */
    static final String PROXY_TOKEN_REQUESTS = "ENABLE_PROXY_TOKEN_REQUESTS";
    private static final String AWS_S3 = "awss3";
    private static final String STATIC = "static";

    private final WebResource webResource;

    /** Creates the resource with its default collaborators. */
    public EnvironmentsResource() {
        this(new WebResource());
    }

    /**
     * Creates the resource.
     *
     * @param webResource authentication helper
     */
    EnvironmentsResource(final WebResource webResource) {
        this.webResource = webResource;
    }

    /**
     * Lists every push-publishing environment with its push mode, who can send to it and the
     * endpoints this server sends to, as the Configuration tool's Publishing Environments tab shows
     * them: to a CMS Admin or a user with the Configuration tool, whatever their roles. The role
     * filter that decides where a user may push is not applied here. Endpoint keys are never
     * returned.
     *
     * @param request  the HTTP request
     * @param response the HTTP response
     * @return every environment, ordered by name, and whether the user may use Get Token
     * @throws DotDataException if the environments cannot be read
     */
    @Operation(summary = "Lists every push-publishing environment for management",
            description = "Every environment, with push mode, who can send to it and the endpoints this server " +
                    "sends to; endpoint keys are never returned. For CMS Admins and users with the " +
                    "Configuration tool; requires a Professional license.",
            responses = {
                    @ApiResponse(responseCode = "200",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityEnvironmentsListingView.class)),
                            description = "Every environment."),
                    @ApiResponse(responseCode = "401", description = "No authenticated backend user."),
                    @ApiResponse(responseCode = "403",
                            description = "The user is neither a CMS Admin nor has the Configuration tool, or the license is below Professional.")
            })
    @GET
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityEnvironmentsListingView listEnvironments(@Context final HttpServletRequest request,
                                                                  @Context final HttpServletResponse response)
            throws DotDataException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        final User user = initData.getUser();
        checkManageAccess(user);

        final List<Environment> sorted = APILocator.getEnvironmentAPI().findAllEnvironments().stream()
                .sorted(Comparator.comparing(Environment::getName, String.CASE_INSENSITIVE_ORDER))
                .collect(Collectors.toList());
        final List<EnvironmentManagementView> environments = new ArrayList<>(sorted.size());
        for (final Environment environment : sorted) {
            environments.add(toView(environment));
        }

        return new ResponseEntityEnvironmentsListingView(EnvironmentsListingView.builder()
                .canRequestToken(user.isAdmin() && Config.getBooleanProperty(PROXY_TOKEN_REQUESTS, true))
                .environments(environments)
                .build());
    }

    /**
     * Checks whether this server can push to each endpoint of an environment: whether the receiver
     * answers and accepts the endpoint's key. Static endpoints are not checked. A recent result is
     * always reused, because the receiver logs every key it refuses, and a new address saved on an
     * endpoint is not called until a short interval after its last call. Keys are never returned.
     *
     * @param request       the HTTP request
     * @param response      the HTTP response
     * @param environmentId the environment id
     * @return the status of each endpoint this server sends to, in the listing's order
     * @throws DotDataException if the environment or its endpoints cannot be read
     */
    @Operation(summary = "Checks whether the endpoints of an environment can receive pushes",
            description = "Asks each dotCMS receiver of the environment, at the same time, whether it accepts the " +
                    "endpoint's key, with a read that changes nothing on the receiver. Results are kept for " +
                    "PUSH_PUBLISH_STATUS_CHECK_CACHE_SECONDS (default 30). A new address saved on an endpoint is " +
                    "not called until PUSH_PUBLISH_STATUS_CHECK_MIN_INTERVAL_SECONDS (default 10) after the " +
                    "endpoint's last call, and reports NOT_AVAILABLE until then. Each check waits at most " +
                    "PUSH_PUBLISH_STATUS_CHECK_TIMEOUT_MS (default 5000). Static endpoints report NOT_APPLICABLE and disabled ones DISABLED, without a call. " +
                    "For CMS Admins and users with the Configuration tool; requires a Professional license.",
            responses = {
                    @ApiResponse(responseCode = "200",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityEndpointStatusView.class)),
                            description = "The status of each endpoint."),
                    @ApiResponse(responseCode = "401", description = "No authenticated backend user."),
                    @ApiResponse(responseCode = "403",
                            description = "The user is neither a CMS Admin nor has the Configuration tool, or the license is below Professional."),
                    @ApiResponse(responseCode = "404", description = "The environment does not exist.")
            })
    @GET
    @Path("/{environmentId}/endpoints/_status")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityEndpointStatusView endpointStatus(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Environment id", required = true)
            @PathParam("environmentId") final String environmentId) throws DotDataException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        checkManageAccess(initData.getUser());

        if (APILocator.getEnvironmentAPI().findEnvironmentById(environmentId) == null) {
            throw new DoesNotExistException("Environment " + environmentId + " does not exist");
        }
        return new ResponseEntityEndpointStatusView(EndpointStatusService.getInstance().statusOf(
                APILocator.getPublisherEndPointAPI().findSendingEndPointsByEnvironment(environmentId)));
    }

    /**
     * Checks whether one endpoint of an environment can receive pushes. The dialog asks once per
     * endpoint, so a slow or unreachable receiver delays only its own answer and not the status of
     * the other endpoints.
     *
     * @param request       the HTTP request
     * @param response      the HTTP response
     * @param environmentId the environment the endpoint belongs to
     * @param endpointId    the endpoint
     * @return the endpoint's status
     * @throws DotDataException if the environment or its endpoints cannot be read
     */
    @Operation(summary = "Checks whether one endpoint of an environment can receive pushes",
            description = "Asks the endpoint's dotCMS receiver whether it accepts the endpoint's key, with a read " +
                    "that changes nothing on the receiver. Same check, limits and kept results as the status of " +
                    "every endpoint of the environment, for a single endpoint, so a slow receiver delays only its " +
                    "own answer. A Static endpoint reports NOT_APPLICABLE and a disabled one DISABLED, without a call. For CMS Admins and users with the " +
                    "Configuration tool; requires a Professional license.",
            responses = {
                    @ApiResponse(responseCode = "200",
                            content = @Content(mediaType = "application/json",
                                    schema = @Schema(implementation = ResponseEntityOneEndpointStatusView.class)),
                            description = "The status of the endpoint."),
                    @ApiResponse(responseCode = "401", description = "No authenticated backend user."),
                    @ApiResponse(responseCode = "403",
                            description = "The user is neither a CMS Admin nor has the Configuration tool, or the license is below Professional."),
                    @ApiResponse(responseCode = "404",
                            description = "The environment does not exist, or the endpoint is not one of its endpoints.")
            })
    @GET
    @Path("/{environmentId}/endpoints/{endpointId}/_status")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public ResponseEntityOneEndpointStatusView oneEndpointStatus(
            @Context final HttpServletRequest request,
            @Context final HttpServletResponse response,
            @Parameter(description = "Environment id", required = true)
            @PathParam("environmentId") final String environmentId,
            @Parameter(description = "Endpoint id", required = true)
            @PathParam("endpointId") final String endpointId) throws DotDataException {

        final InitDataObject initData = new WebResource.InitBuilder(webResource)
                .requiredBackendUser(true)
                .requiredFrontendUser(false)
                .requestAndResponse(request, response)
                .rejectWhenNoUser(true)
                .init();
        checkManageAccess(initData.getUser());

        if (APILocator.getEnvironmentAPI().findEnvironmentById(environmentId) == null) {
            throw new DoesNotExistException("Environment " + environmentId + " does not exist");
        }
        final PublishingEndPoint endpoint = APILocator.getPublisherEndPointAPI()
                .findSendingEndPointsByEnvironment(environmentId).stream()
                .filter(candidate -> candidate.getId().equals(endpointId))
                .findFirst()
                .orElseThrow(() -> new DoesNotExistException(
                        "Endpoint " + endpointId + " is not an endpoint of environment " + environmentId));
        return new ResponseEntityOneEndpointStatusView(
                EndpointStatusService.getInstance().statusOf(List.of(endpoint)).get(0));
    }

    /**
     * Refuses users who may not manage environments: anyone who is neither a CMS Admin nor has the
     * Configuration tool, and everyone below the Professional license level.
     *
     * @param user the acting user
     * @throws ForbiddenException when the user may not manage environments
     * @throws DotDataException   if the user's tools cannot be read
     */
    static void checkManageAccess(final User user) throws DotDataException {
        if (!user.isAdmin() && !APILocator.getLayoutAPI().doesUserHaveAccessToPortlet(
                PortletID.CONFIGURATION.toString(), user)) {
            throw new ForbiddenException("User " + user.getUserId() + " may not manage publishing environments");
        }
        if (LicenseUtil.getLevel() < LicenseLevel.PROFESSIONAL.level) {
            throw new ForbiddenException("Publishing environments require a Professional license");
        }
    }

    /**
     * Builds the management view of an environment.
     *
     * @param environment the environment
     * @return its view
     * @throws DotDataException if who can send to it or its endpoints cannot be read
     */
    private EnvironmentManagementView toView(final Environment environment) throws DotDataException {
        return EnvironmentManagementView.builder()
                .id(environment.getId())
                .name(environment.getName())
                .pushMode(Boolean.TRUE.equals(environment.getPushToAll()) ? "PUSH_TO_ALL" : "PUSH_TO_ONE")
                .whoCanSend(whoCanSend(environment))
                .endpoints(endpoints(environment))
                .build();
    }

    /**
     * The users and roles allowed to send to an environment, labelled as the legacy form labels
     * them: a user role by the user's name, any other role by its name.
     *
     * @param environment the environment
     * @return who can send, by name
     * @throws DotDataException if the environment's permissions cannot be read
     */
    private static List<WhoCanSendView> whoCanSend(final Environment environment) throws DotDataException {
        return APILocator.getPermissionAPI()
                .getRolesWithPermission(environment, PermissionAPI.PERMISSION_USE).stream()
                .sorted(Comparator.comparing(Role::getName, String.CASE_INSENSITIVE_ORDER))
                .map(role -> WhoCanSendView.builder()
                        .id(role.getId())
                        .name(role.getName())
                        .type(role.isUser() ? "USER" : "ROLE")
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * The endpoints this server sends to in an environment, without their keys. Receiving
     * ("Receive From") endpoints are left out, as the legacy tab leaves them out of the environment.
     *
     * @param environment the environment
     * @return its endpoints
     * @throws DotDataException if the endpoints cannot be read
     */
    private static List<EndpointManagementView> endpoints(final Environment environment) throws DotDataException {
        return APILocator.getPublisherEndPointAPI()
                .findSendingEndPointsByEnvironment(environment.getId()).stream()
                .map(EnvironmentsResource::toView)
                .collect(Collectors.toList());
    }

    /**
     * Builds the management view of an endpoint. Its key is reduced to whether one is stored.
     *
     * @param endpoint the endpoint
     * @return its view
     */
    private static EndpointManagementView toView(final PublishingEndPoint endpoint) {
        return EndpointManagementView.builder()
                .id(endpoint.getId())
                .name(String.valueOf(endpoint.getServerName()))
                .protocol(endpoint.getProtocol())
                .address(endpoint.getAddress())
                .port(endpoint.getPort())
                .enabled(endpoint.isEnabled())
                .hasKey(UtilMethods.isSet(endpoint.getAuthKey()))
                .properties(properties(endpoint))
                .build();
    }

    /**
     * The {@code key=value} configuration of a static endpoint, which is kept in its key field:
     * AWS S3 credentials masked, a static target as it is. Endpoints to dotCMS receivers have none.
     *
     * @param endpoint the endpoint
     * @return its configuration, or {@code null}
     */
    private static String properties(final PublishingEndPoint endpoint) {
        final String protocol = endpoint.getProtocol();
        if (!AWS_S3.equalsIgnoreCase(protocol) && !STATIC.equalsIgnoreCase(protocol)
                || !UtilMethods.isSet(endpoint.getAuthKey())) {
            return null;
        }

        final String decrypted = PublicEncryptionFactory.decryptString(endpoint.getAuthKey().toString());
        return AWS_S3.equalsIgnoreCase(protocol) ? EndpointSecretProperties.mask(decrypted) : decrypted;
    }
}
