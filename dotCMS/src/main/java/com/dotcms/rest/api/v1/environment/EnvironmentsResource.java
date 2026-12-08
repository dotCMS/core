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
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PortletID;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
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
@Tag(name = "Publishing Environments", description = "Manage push-publishing environments and their endpoints")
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

        final List<EnvironmentManagementView> environments = APILocator.getEnvironmentAPI()
                .findAllEnvironments().stream()
                .sorted(Comparator.comparing(Environment::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::toView)
                .collect(Collectors.toList());

        return new ResponseEntityEnvironmentsListingView(EnvironmentsListingView.builder()
                .canRequestToken(user.isAdmin() && Config.getBooleanProperty(PROXY_TOKEN_REQUESTS, true))
                .environments(environments)
                .build());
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
     */
    private EnvironmentManagementView toView(final Environment environment) {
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
     */
    private List<WhoCanSendView> whoCanSend(final Environment environment) {
        try {
            return APILocator.getPermissionAPI()
                    .getRolesWithPermission(environment, PermissionAPI.PERMISSION_USE).stream()
                    .sorted(Comparator.comparing(Role::getName, String.CASE_INSENSITIVE_ORDER))
                    .map(role -> WhoCanSendView.builder()
                            .id(role.getId())
                            .name(role.getName())
                            .type(role.isUser() ? "USER" : "ROLE")
                            .build())
                    .collect(Collectors.toList());
        } catch (final DotDataException e) {
            Logger.warn(this, "Could not read who can send to environment " + environment.getId() + ": " + e.getMessage());
            return List.of();
        }
    }

    /**
     * The endpoints this server sends to in an environment, without their keys. Receiving
     * ("Receive From") endpoints are left out, as the legacy tab leaves them out of the environment.
     *
     * @param environment the environment
     * @return its endpoints
     */
    private List<EndpointManagementView> endpoints(final Environment environment) {
        try {
            return APILocator.getPublisherEndPointAPI()
                    .findSendingEndPointsByEnvironment(environment.getId()).stream()
                    .map(EnvironmentsResource::toView)
                    .collect(Collectors.toList());
        } catch (final DotDataException e) {
            Logger.warn(this, "Could not read the endpoints of environment " + environment.getId() + ": " + e.getMessage());
            return List.of();
        }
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
