package com.dotcms.rest.api.v1.observability;

import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.cluster.NodeCallTokens;
import com.dotcms.rest.annotation.NoCache;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.util.Logger;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;
import io.swagger.v3.oas.annotations.Hidden;
import io.vavr.control.Try;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.GET;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.UriInfo;

/**
 * The internal endpoint another node of this installation calls for an every-node query; not a public API, so it is
 * hidden from the API description. It accepts only a node-call token in the {@link NodeCallTokens#HEADER} header,
 * never a session or an API token: the token must be signed by this installation, unexpired, for this node and this
 * query, and unused. The user it names must still be an active CMS Administrator. Any failed check answers 403 with
 * no detail; an unknown query and a turned-off feature answer 404. Each query answers from what the node already
 * holds, runs no check and makes no database call beyond loading the user (FR-014).
 */
@Path("/v1/observability/_node")
@Hidden
public class NodeQueryResource {

    /** The queries this node answers, by name: the parameters and the requesting user give the answer. */
    private final Map<String, BiFunction<Map<String, String>, User, Object>> queries;
    private final NodeCallTokens tokens;
    private final Supplier<String> ownServerId;
    private final Function<String, User> users;
    private final Predicate<User> isAdministrator;

    /** The endpoint as the server builds it, answering health, metrics and logs. */
    public NodeQueryResource() {
        this(NodeCallTokens.getInstance(), () -> NodeIdentity.getInstance().serverId(),
                id -> Try.of(() -> APILocator.getUserAPI().loadUserById(id)).getOrNull(),
                user -> isActiveAdministrator(user, APILocator.getRoleAPI()), Map.of(
                        "health", (params, user) -> new ObservabilityResource().healthView(),
                        "metrics", (params, user) -> new ObservabilityResource().metricsView(),
                        "logs", (params, user) -> new ObservabilityLogResource().nodeLogs(params, user)));
    }

    /**
     * @param tokens          checks the node-call tokens
     * @param ownServerId     this node's server id
     * @param users           loads a user by id, {@code null} when there is none
     * @param isAdministrator whether a user may read observability data
     * @param queries         the queries answered, by name
     */
    @VisibleForTesting
    NodeQueryResource(final NodeCallTokens tokens, final Supplier<String> ownServerId,
            final Function<String, User> users, final Predicate<User> isAdministrator,
            final Map<String, BiFunction<Map<String, String>, User, Object>> queries) {
        this.tokens = tokens;
        this.ownServerId = ownServerId;
        this.users = users;
        this.isAdministrator = isAdministrator;
        this.queries = queries;
    }

    /**
     * Answers one query for another node.
     *
     * @param request the current request
     * @param query   the query name
     * @param uriInfo the request address, whose parameters go to the query
     * @return the query's answer, 403 when the call is refused
     */
    @GET
    @Path("/{query}")
    @NoCache
    @Produces(MediaType.APPLICATION_JSON)
    public Response query(@Context final HttpServletRequest request, @PathParam("query") final String query,
            @Context final UriInfo uriInfo) {
        if (!ObservabilityFeature.isEnabled() || !queries.containsKey(query)) {
            throw new NotFoundException();
        }
        final Optional<User> user = tokens.verify(request.getHeader(NodeCallTokens.HEADER), ownServerId.get(), query)
                .map(users).filter(isAdministrator);
        if (user.isEmpty()) {
            return Response.status(Response.Status.FORBIDDEN).build();
        }
        Logger.debug(this, () -> "Node query " + query + " answered for user " + user.get().getUserId());
        final Map<String, String> params = new LinkedHashMap<>();
        uriInfo.getQueryParameters().forEach((name, values) -> {
            if (!values.isEmpty()) {
                params.put(name, values.get(0));
            }
        });
        return Response.ok(queries.get(query).apply(params, user.get())).build();
    }

    /**
     * Whether the user is active and holds the CMS Administrator role. Checked on role membership directly: the
     * administrator's request already passed the admin-site check on the node that asked, and this call comes from
     * that node's address rather than the administrator's.
     *
     * @param user the user, possibly {@code null}
     * @param roles the role API
     * @return {@code true} for an active CMS Administrator
     */
    @VisibleForTesting
    static boolean isActiveAdministrator(final User user, final RoleAPI roles) {
        if (user == null || !user.isActive()) {
            return false;
        }
        return Try.of(() -> roles.doesUserHaveRole(user, roles.loadCMSAdminRole())).getOrElse(false);
    }
}
