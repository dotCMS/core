package com.dotcms.rest;

import com.dotcms.auth.InteractiveUserPolicy;
import com.dotcms.auth.BasicAuthentication;
import com.dotcms.auth.BasicAuthentication.Mode;
import com.dotcms.auth.dotAuth.rest.DotAuthSessionCredentialProcessor;
import com.dotcms.auth.dotAuth.rest.DotAuthSessionCredentialProcessorImpl;
import com.dotcms.auth.providers.jwt.JsonWebTokenAuthCredentialProcessor;
import com.dotcms.auth.providers.jwt.services.JsonWebTokenAuthCredentialProcessorImpl;
import com.dotcms.enterprise.LicenseUtil;
import com.dotcms.enterprise.license.LicenseLevel;
import com.dotcms.rest.exception.SecurityException;
import com.dotcms.rest.validation.ServletPreconditions;
import com.dotcms.adminsite.AdminSiteAPI;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.ApiProvider;
import com.dotmarketing.business.LayoutAPI;
import com.dotmarketing.business.Role;
import com.dotmarketing.business.RoleAPI;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.web.UserWebAPI;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.InvalidLicenseException;
import com.dotmarketing.util.CompanyUtils;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.auth.PrincipalThreadLocal;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.portal.util.PortalUtil;
import com.liferay.util.StringPool;
import io.vavr.control.Try;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang.StringUtils;
import java.util.Base64;
import org.glassfish.jersey.server.ContainerRequest;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.validation.constraints.NotNull;
import javax.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.liferay.util.StringPool.BLANK;

/**
 * The Web Resource is a helper for all authentication and get the current user logged in
 * It supports several authentication method such as BASIC, Bearer (JWT), etc.
 */
public  class WebResource {

    public static final String BASIC  = "Basic ";

    // Credential-source labels (used for audit logging and to scope the anonymous fallback).
    private static final String CRED_SOURCE_REQUEST_PARAMETER = "request-parameter";
    private static final String CRED_SOURCE_DOTAUTH = "DOTAUTH";
    private static final String CRED_SOURCE_BASIC = "BASIC Authorization";

    private final UserWebAPI        userWebAPI;
    private final UserAPI           userAPI;
    private final LayoutAPI         layoutAPI;
    private final RoleAPI           roleAPI;
    private final JsonWebTokenAuthCredentialProcessor jsonWebTokenAuthCredentialProcessor;
    private final DotAuthSessionCredentialProcessor dotAuthSessionCredentialProcessor =
            DotAuthSessionCredentialProcessorImpl.getInstance();

    public WebResource() {

        this(new ApiProvider());
    }

    public WebResource(final ApiProvider apiProvider) {

        this(apiProvider, JsonWebTokenAuthCredentialProcessorImpl.getInstance());
    }

    public WebResource(final ApiProvider apiProvider,
                       final JsonWebTokenAuthCredentialProcessor jsonWebTokenAuthCredentialProcessor) {

        this.userAPI           = apiProvider.userAPI();
        this.userWebAPI        = apiProvider.userWebAPI();
        this.layoutAPI         = apiProvider.layoutAPI();
        this.roleAPI           = apiProvider.roleAPI();
        this.jsonWebTokenAuthCredentialProcessor = jsonWebTokenAuthCredentialProcessor;
    }

    /**
     * <p>Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenException.
     * @deprecated
     * @see {@link InitBuilder}
     * @param request  {@link HttpServletRequest}
     */
    @Deprecated
    public void init(final HttpServletRequest request) {
        checkForceSSL(request);
    }

    /**
     * <p>1) Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenException.
     * <p>2) If 1) does not throw an exception, returns an {@link InitDataObject} with a <code>Map</code> containing
     * the keys and values extracted from <code>params</code>
     *
     * @deprecated
     * @see {@link InitBuilder}
     * @param params   {@link String} a string containing parameters in the /key/value form
     * @param request  {@link HttpServletRequest}
     * @return an initDataObject with the resulting <code>Map</code>
     */
    @Deprecated
    public InitDataObject init(final String params, final HttpServletRequest request) {

        checkForceSSL(request);

        final InitDataObject initData = new InitDataObject();

        if(!UtilMethods.isSet(params)) {
            return initData;
        }

        initData.setParamsMap(buildParamsMap(params));
        return initData;
    }

    /**
     *
     * <p>
     *     1) Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenExceptionz
     *      If no User can be retrieved, and <code>rejectWhenNoUser</code> is <code>true</code>, it will throw an exception,
     *      otherwise returns <code>null</code>.
     * </p>
     * <br>
     * <br>There are five ways to get the User. They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user. If no user found, tries to get the Frontend logged in user.
     *
     * @deprecated
     * @see {@link InitBuilder}
     * @param request  {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param rejectWhenNoUser determines whether a SecurityException is thrown or not when authentication fails.
     * @return an initDataObject with the resulting <code>Map</code>
     * @throws SecurityException if authentication fails
     */
    @Deprecated
    public InitDataObject init(final HttpServletRequest request, final HttpServletResponse response,
                               final boolean rejectWhenNoUser) throws SecurityException {

        return init(null, request, response, rejectWhenNoUser, null);
    }

    /**
     * @deprecated
     * @see #init(HttpServletRequest, HttpServletResponse, boolean)
     * @param authenticate boolean
     * @param request {@link HttpServletRequest}
     * @param rejectWhenNoUser boolean
     * @return InitDataObject
     * @throws SecurityException if authentication fails
     */
    @Deprecated
    public InitDataObject init(final boolean authenticate, final HttpServletRequest request,
                               final boolean rejectWhenNoUser) throws SecurityException {

        return init(null, authenticate, request, rejectWhenNoUser, null);
    }

    /**
     *
     * <p>1) Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenException.
     * <p>2) If 1) does not throw an exception, returns an {@link InitDataObject} with:
     *
     * <br>a) a <code>Map</code> with the keys and values extracted from <code>params</code>.
     *
     *<br><br>if <code>authenticate</code> is set to <code>true</code>:
     * <br>b) , an authenticated {@link User}, if found.
     * If no User can be retrieved, and <code>rejectWhenNoUser</code> is <code>true</code>, it will throw an exception,
     * otherwise returns <code>null</code>.
     *
     * <br><br>There are five ways to get the User. They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user. If no user found, tries to get the Frontend logged in user.
     *
     *
     * @param params   {@link String} a string containing the URL parameters in the /key/value form
     * @param request  {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param rejectWhenNoUser determines whether a SecurityException is thrown or not when authentication fails.
     * @param requiredPortlet portlet name which the user needs to have access to
     * @return an initDataObject with the resulting <code>Map</code>
     */
    public InitDataObject init(final String params, final HttpServletRequest request, final HttpServletResponse response,
                               final boolean rejectWhenNoUser, final String requiredPortlet) throws SecurityException {

        checkForceSSL(request);
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
        final Map<String, String> paramsMap = buildParamsMap(!UtilMethods.isSet(params)?BLANK:params);
        return initWithMap(paramsMap, request, response, access, requiredPortlet);
    }

    /**
     * @deprecated
     * @see #init(String, HttpServletRequest, HttpServletResponse, boolean, String)
     *
     * <p>1) Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenException.
     * <p>2) If 1) does not throw an exception, returns an {@link InitDataObject} with:
     *
     * <br>a) a <code>Map</code> with the keys and values extracted from <code>params</code>.
     *
     *<br><br>if <code>authenticate</code> is set to <code>true</code>:
     * <br>b) , an authenticated {@link User}, if found.
     * If no User can be retrieved, and <code>rejectWhenNoUser</code> is <code>true</code>, it will throw an exception,
     * otherwise returns <code>null</code>.
     *
     * <br><br>There are five ways to get the User. They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user. If no user found, tries to get the Frontend logged in user.
     *
     *
     * @param params a string containing the URL parameters in the /key/value form
     * @param authenticate boolean
     * @param request {@link HttpServletRequest}
     * @param rejectWhenNoUser determines whether a SecurityException is thrown or not when authentication fails.
     * @param requiredPortlet portlet name which the user needs to have access to
     * @return an initDataObject with the resulting <code>Map</code>
     */
    @Deprecated
    public InitDataObject init(String params, final boolean authenticate, final HttpServletRequest request, final boolean rejectWhenNoUser, final String requiredPortlet) throws SecurityException {

        checkForceSSL(request);

        if(!UtilMethods.isSet(params)) {
            params = BLANK;
        }
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
        final Map<String, String> paramsMap = buildParamsMap(params);
        return initWithMap(paramsMap, request, new EmptyHttpResponse(), access, requiredPortlet);
    }

    /**
     * @deprecated
     * @see #init(String, String, HttpServletRequest, HttpServletResponse, boolean, String)
     * @param userId {@link String} a string with the userId/email
     * @param password {@link String} a string with password.
     * @param authenticate boolean
     * @param request {@link HttpServletRequest}
     * @param rejectWhenNoUser determines whether a SecurityException is thrown or not when authentication fails.
     * @param requiredPortlet portlet name which the user needs to have access to
     * @return an initDataObject with the resulting <code>Map</code>
     * @throws SecurityException if authentication fails
     */
    @Deprecated
    public InitDataObject init(String userId, String password, boolean authenticate, HttpServletRequest request, boolean rejectWhenNoUser, String requiredPortlet) throws SecurityException {
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
        return initWithMap(new HashMap<>(Map.of("userid", userId, "pwd", password)), request, new EmptyHttpResponse(), access, requiredPortlet);
    }

    /**
     *
     * <p>1) Checks if SSL is required. If it is required and no secure request is provided, throws a ForbiddenException.
     * <p>2) If 1) does not throw an exception, returns an {@link InitDataObject} with:
     *
     * <br>a) a <code>Map</code> with the keys and values extracted from <code>params</code>.
     *
     *<br><br>if <code>authenticate</code> is set to <code>true</code>:
     * <br>b) , an authenticated {@link User}, if found.
     * If no User can be retrieved, and <code>rejectWhenNoUser</code> is <code>true</code>, it will throw an exception,
     * otherwise returns <code>null</code>.
     *
     * <br><br>There are five ways to get the User. They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user. If no user found, tries to get the Frontend logged in user.
     *
     *
     * @param userId   {@link String} a string with the userId/email
     * @param password {@link String} a string with password.
     * @param request  {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param rejectWhenNoUser determines whether a SecurityException is thrown or not when authentication fails.
     * @param requiredPortlet portlet name which the user needs to have access to
     * @return an initDataObject with the resulting <code>Map</code>
     */
    public InitDataObject init(final String userId, final String password,
                               final HttpServletRequest request, final HttpServletResponse response,
                               final boolean rejectWhenNoUser, final String requiredPortlet) throws SecurityException {
      
      
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
      
        return initWithMap(new HashMap<>(Map.of("userid", userId, "pwd", password)), request, response, access, requiredPortlet);
    }

    /**
     * Initializes a request with an already-parsed parameter map while enforcing SSL and authentication.
     *
     * @param paramsMap parsed request parameters, including any explicitly enabled URL credentials
     * @param request incoming request
     * @param response outgoing response
     * @param access anonymous-access policy
     * @param requiredPortlet optional portlet permission requirement
     * @return initialized {@link InitDataObject} with the request identity and parameters
     * @throws SecurityException when SSL, authentication or portlet access is refused
     */
    public InitDataObject initWithMap(final Map<String, String> paramsMap,
                                       final HttpServletRequest request,
                                       final HttpServletResponse response,
                                       final AnonymousAccess access,
                                       final String requiredPortlet) throws SecurityException {

        checkForceSSL(request);
        final InitDataObject initData = new InitDataObject();
        final User user = getCurrentUser(request, response, paramsMap, access);

        if(UtilMethods.isSet(requiredPortlet)) {

            try {
                if(!layoutAPI.doesUserHaveAccessToPortlet(requiredPortlet, user)){
                    throw new SecurityException("User does not have access to required Portlet", Response.Status.UNAUTHORIZED);
                }
            } catch (DotDataException e) {
                throw new SecurityException("User does not have access to required Portlet", Response.Status.UNAUTHORIZED);
            }
        }

        initData.setParamsMap(paramsMap);
        initData.setUser(user);

        return initData;
    }

    /**
     * Initializes a protected endpoint with credentials explicitly supplied by form-body bindings.
     * Body values are not URL parameters, but still obey the Basic policy, SSL, lockout and portlet
     * checks. An independently authenticated request retains precedence over the supplied values.
     *
     * @param username form-body login name
     * @param password form-body password or API JWT
     * @param request incoming request
     * @param response outgoing response
     * @param requiredPortlet optional portlet permission requirement
     * @return initialized {@link InitDataObject}, without retaining the credentials in its parameter map
     * @throws SecurityException when SSL, authentication or portlet access is refused
     */
    InitDataObject initWithFormCredentials(final String username, final String password,
            final HttpServletRequest request, final HttpServletResponse response,
            final String requiredPortlet) {
        checkForceSSL(request);
        if (PortalUtil.getUser(request) == null
                && (StringUtils.isNotEmpty(username) || StringUtils.isNotEmpty(password))) {
            final User user = InteractiveUserPolicy.refuseIfNotEligible(
                    authenticateUser(username, password, request, response, userAPI), request, null);
            if (user == null) {
                throw new SecurityException("Invalid credentials", Response.Status.UNAUTHORIZED);
            }
            request.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
            request.setAttribute(com.liferay.portal.util.WebKeys.USER, user);
            PrincipalThreadLocal.setName(user.getUserId());
        }
        return initWithMap(new HashMap<>(), request, response, AnonymousAccess.NONE, requiredPortlet);
    }

    /**
     * @param builder {@link InitBuilder}
     * @return an {@link InitDataObject} with the resulting <code>Map</code>
     * @throws SecurityException if authentication fails
     */
    public InitDataObject init(final InitBuilder builder) throws SecurityException {

        if (!builder.authCheckOptions.contains(AuthCheckOptions.SKIP_CHECK_FORCE_SSL)) {
            checkForceSSL(builder.request);
        }

        final InitDataObject initData = new InitDataObject();
        Map<String,String> paramsMap = builder.paramsMap();

        final User user = getCurrentUser(
                builder.request, builder.response, paramsMap, builder.anonAccess,
                builder.authCheckOptions.toArray(new AuthCheckOptions[0]));

        checkAdminPermissions(builder, user);
        checkAnonymousPermissions(builder, user);
        checkPortletPermissions(builder, user);
        checkRolePermissions(builder, user);

        initData.setUser(user);
        initData.setParamsMap(paramsMap);

        return initData;
    }

    /**
     * make sure we have the right anon permissions
     * @param builder {@link InitBuilder}
     * @param user {@link User}
     */
    @VisibleForTesting
    void checkAnonymousPermissions(final InitBuilder builder, @NotNull User user) {
        if (builder.authCheckOptions.contains(AuthCheckOptions.SKIP_CHECK_ANONYMOUS_PERMISSIONS)) {
            return;
        }
        // if we are not an anonymous user
        if (user != null && !user.isAnonymousUser()) {
            return;
        }
        if(builder.anonAccess == AnonymousAccess.NONE ||  AnonymousAccess.systemSetting() == AnonymousAccess.NONE){
            throw new SecurityException(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS + " permission denied", Response.Status.UNAUTHORIZED);
        }

        if(builder.anonAccess.ordinal() > AnonymousAccess.systemSetting().ordinal()) {
            throw new SecurityException(String.format(AnonymousAccess.CONTENT_APIS_ALLOW_ANONYMOUS
                            + " permission exceeded - system set to %s but %s was required",
                    AnonymousAccess.systemSetting().name(), builder.anonAccess.name()), Response.Status.UNAUTHORIZED);
        }
    }

    /**
     * make sure we have the right Admin permissions
     * @param builder {@link InitBuilder}
     * @param user {@link User}
     */
    @VisibleForTesting
    void checkAdminPermissions(final InitBuilder builder, User user) {
        if (builder.requiredRolesSet.contains(Role.CMS_ADMINISTRATOR_ROLE) && !user.isAdmin()) {
            throw new SecurityException(
                    String.format("User " + user.getFullName() + ":" + user.getEmailAddress()
                            + " is not a %s", Role.CMS_ADMINISTRATOR_ROLE),
                    Response.Status.UNAUTHORIZED);
        }
    }

    /**
     * make sure we have the right Portal permissions
     * @param builder {@link InitBuilder}
     * @param user {@link User}
     */
    @VisibleForTesting
    void checkPortletPermissions(final InitBuilder builder, User user) {
        if(builder.requiredPortlet.isEmpty()){
            return;
        }
        for (String portlet : builder.requiredPortlet) {
            if (Try.of(() -> layoutAPI.doesUserHaveAccessToPortlet(portlet, user)).getOrElse(false)) {
                return;
            }
        }
        throw new SecurityException(user.getFullName() + ":" + user.getEmailAddress(), Response.Status.UNAUTHORIZED);
    }

    /**
     * Makes sure the user holds at least one of the roles the endpoint requires, such as the
     * back-end user role added by {@link InitBuilder#requiredBackendUser(boolean)}. Nothing is
     * checked when the builder requires no role.
     *
     * @param builder the {@link InitBuilder} carrying the required role keys
     * @param user    the {@link User} resolved for the request, possibly {@code null}
     *
     * @throws SecurityException if the user holds none of the required roles
     */
    @VisibleForTesting
    void checkRolePermissions(final InitBuilder builder, final User user) {
        if(builder.requiredRolesSet.isEmpty()){
            return;
        }
        if (hasAnyRole(this.roleAPI, user, builder.requiredRolesSet)) {
            return;
        }
        throw new SecurityException(
                String.format("User " + (user != null ? user.getFullName() + ":" + user.getEmailAddress() : user)
                        + " lacks one of the required role %s", builder.requiredRolesSet),
                Response.Status.UNAUTHORIZED);
    }

    /**
     * Tells whether the user holds at least one of the given roles. Each entry is a role key, such
     * as {@link Role#DOTCMS_BACK_END_USER}, although a role id is accepted too. The role is
     * resolved with {@link RoleAPI#loadRoleByKeyOrId(String)} before the membership check, instead
     * of handing the key to {@link RoleAPI#doesUserHaveRole(User, String)}: that overload expects
     * a role id and only found a key while the role cache happened to hold the role, so the check
     * failed every time the cache had just been cleared (for instance, by deleting any role).
     *
     * Backend and administrator roles also require the user's request-scoped eligibility, so
     * raw membership cannot bypass admin-site restrictions.
     *
     * @param roleAPI  the {@link RoleAPI} used to resolve the roles and check membership
     * @param user     the {@link User} being checked, possibly {@code null}
     * @param roleKeys the keys (or ids) of the roles, any one of which grants access
     *
     * @return {@code true} if the user holds at least one of the roles; {@code false} if the user
     * is {@code null}, holds none of them, or none of the keys resolves to a role
     */
    @VisibleForTesting
    static boolean hasAnyRole(final RoleAPI roleAPI, final User user, final Set<String> roleKeys) {
        if (null == user) {
            return false;
        }
        for (final String roleKey : roleKeys) {
            final Role role = Try.of(() -> roleAPI.loadRoleByKeyOrId(roleKey)).getOrNull();
            if (null == role) {
                continue;
            }
            if (Role.DOTCMS_BACK_END_USER.equals(role.getRoleKey()) && !user.isBackendUser()
                    || Role.CMS_ADMINISTRATOR_ROLE.equals(role.getRoleKey()) && !user.isAdmin()) {
                continue;
            }
            if (Try.of(() -> roleAPI.doesUserHaveRole(user, role)).getOrElse(false)) {
                return true;
            }
        }
        return false;
    }



    /**
     * Return the current login user.<br>
     * if exist a user login by login as then return this user not the principal user
     *
     * @param request  {@link HttpServletRequest}
     * @param response {@link HttpServletResponse}
     * @param paramsMap {@link Map}
     * @param access {@link AnonymousAccess}
     * @param authCheckOptions {@link AuthCheckOptions}
     *
     * @return the login user or the login as user if exist any
     */
    public User getCurrentUser(final HttpServletRequest  request,
                               final HttpServletResponse response,
                               final Map<String, String> paramsMap,
                               final AnonymousAccess access,
                               final AuthCheckOptions... authCheckOptions) throws SecurityException {

        return getCurrentUser(request, response, paramsMap, access, false, authCheckOptions);
    }

    /**
     * Servlet-only overload of
     * {@link #getCurrentUser(HttpServletRequest, HttpServletResponse, Map, AnonymousAccess, AuthCheckOptions...)}
     * that can fall through to the anonymous user when a header-based credential fails to
     * authenticate. {@code fallbackToAnonymousOnAuthFailure} must only be {@code true} for the
     * static/binary asset servlets (it is set exclusively by
     * {@link com.dotmarketing.servlets.ServletUtils}); JAX-RS callers must use the overload without
     * the flag so credential failures keep returning {@code 401}.
     */
    public User getCurrentUser(final HttpServletRequest  request,
                               final HttpServletResponse response,
                               final Map<String, String> paramsMap,
                               final AnonymousAccess access,
                               final boolean fallbackToAnonymousOnAuthFailure,
                               final AuthCheckOptions... authCheckOptions) throws SecurityException {

        User user = PortalUtil.getUser(request);

        if(user==null) {
            user = authenticate(request, response, paramsMap, access,
                    fallbackToAnonymousOnAuthFailure, authCheckOptions);
        } else {
            checkBackendTransport(request, user);
        }
        return user;
    }

    /**
     * @deprecated
     * @see #getCurrentUser(HttpServletRequest, HttpServletResponse, Map, AnonymousAccess, AuthCheckOptions...)
     *
     * Return the current login user.<br>
     * if exist a user login by login as then return this user not the principal user
     *
     * @param request {@link HttpServletRequest}
     * @param paramsMap {@link Map}
     * @param rejectWhenNoUser boolean
     *
     * @return the login user or the login as user if exist any
     */
    @Deprecated
    public User getCurrentUser(final HttpServletRequest request, final Map<String, String> paramsMap, final boolean rejectWhenNoUser) {
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
        return this.getCurrentUser(request, new EmptyHttpResponse(), paramsMap, access);
    }



    /**
     * @deprecated
     * @see #authenticate(HttpServletRequest, HttpServletResponse, Map, AnonymousAccess, AuthCheckOptions...)
     * Returns an authenticated {@link User}. There are five ways to get the User's credentials.
     * They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user.
     * <br>5) If no user found, tries to get the Frontend logged in user.
     */
    @Deprecated
    public User authenticate(final HttpServletRequest request,
                             final Map<String, String> params, final boolean rejectWhenNoUser) throws SecurityException {
        AnonymousAccess access = (rejectWhenNoUser) ? AnonymousAccess.NONE : AnonymousAccess.systemSetting();
        return this.authenticate(request, new EmptyHttpResponse(), params, access);
    }

    /**
     * Returns an authenticated {@link User}. There are five ways to get the User's credentials.
     * They are executed in the specified order. When found, the remaining ways won't be executed.
     * <br>1) Using username and password contained in <code>params</code>.
     * <br>2) Using username and password in Base64 contained in the <code>request</code> HEADER parameter DOTAUTH.
     * <br>3) Using username and password in Base64 contained in the <code>request</code> HEADER parameter AUTHORIZATION (BASIC Auth).
     * <br>4) From the session. It first tries to get the Backend logged in user.
     * <br>5) If no user found, tries to get the Frontend logged in user.
     */
    public User authenticate(HttpServletRequest request, final HttpServletResponse response,
                             final Map<String, String> params, final AnonymousAccess access,
                             final AuthCheckOptions... authCheckOptions) throws SecurityException {

        return authenticate(request, response, params, access, false, authCheckOptions);
    }

    /**
     * Servlet-only overload of
     * {@link #authenticate(HttpServletRequest, HttpServletResponse, Map, AnonymousAccess, AuthCheckOptions...)}.
     * When {@code fallbackToAnonymousOnAuthFailure} is {@code true}, a header-based credential
     * (BASIC/DOTAUTH) that is malformed or fails authentication does NOT abort with a {@code 401};
     * instead authentication falls through to the anonymous user, letting the downstream resource
     * permission check decide. This is used only by the static/binary asset servlets (via
     * {@link com.dotmarketing.servlets.ServletUtils}) so that an upstream Basic-Auth gating layer
     * (whose credentials the browser replays on sub-resource requests, per RFC 7617) does not break
     * anonymously-readable assets. JAX-RS endpoints must pass {@code false} (or use the overload
     * without the flag) to keep strict credential rejection. An explicit request-parameter login is
     * never downgraded, regardless of this flag.
     */
    public User authenticate(final HttpServletRequest request, final HttpServletResponse response,
                             final Map<String, String> params, final AnonymousAccess access,
                             final boolean fallbackToAnonymousOnAuthFailure,
                             final AuthCheckOptions... authCheckOptions) throws SecurityException {

        if (Arrays.stream(authCheckOptions).noneMatch(AuthCheckOptions.SKIP_CHECK_FORCE_SSL::equals)) {
            ServletPreconditions.checkSslIsEnabledIfRequired(request);
        }

        User user = null;

        Optional<UsernamePassword> userPass = getAuthCredentialsFromMap(params);
        // Track which source supplied the credential so the audit log names it and so the anonymous
        // fallback can be scoped to header-based auth only (never to explicit request-parameter logins).
        String credentialSource = userPass.isPresent() ? CRED_SOURCE_REQUEST_PARAMETER : null;

        // Both header parsers (DOTAUTH and BASIC) can throw on a malformed header; route them through
        // the same tolerant policy so the fallback option's guarantee holds for every credential header.
        if(userPass.isEmpty()) {
            userPass = parseCredentialsTolerantly(() -> getAuthCredentialsFromHeaderAuth(request),
                    CRED_SOURCE_DOTAUTH, fallbackToAnonymousOnAuthFailure);
            credentialSource = userPass.isPresent() ? CRED_SOURCE_DOTAUTH : null;
        }

        if(userPass.isEmpty()) {
            userPass = parseCredentialsTolerantly(() -> getAuthCredentialsFromBasicAuth(request),
                    CRED_SOURCE_BASIC, fallbackToAnonymousOnAuthFailure);
            credentialSource = userPass.isPresent() ? CRED_SOURCE_BASIC : null;
        }

        if(userPass.isPresent()) {
            final String source = credentialSource;
            final String attemptedUsername = userPass.get().username;
            try {
                user = InteractiveUserPolicy.refuseIfNotEligible(
                        authenticateUser(userPass.get().username, userPass.get().password, request, response, userAPI),
                        request, null);
            } catch (SecurityException e) {
                // The anonymous fallback only covers header-replayed credentials (BASIC/DOTAUTH).
                // An explicit request-parameter login (user/password) must still fail hard so it is
                // never silently downgraded to anonymous. REST callers (option off) also fail hard.
                if (!fallbackToAnonymousOnAuthFailure || CRED_SOURCE_REQUEST_PARAMETER.equals(source)) {
                    throw e;
                }
                Logger.debug(this, () -> source + " credentials are not a valid dotCMS user; "
                        + "falling through to anonymous.");
                // A correctly-formatted credential that fails authentication is a real auth failure
                // (potential credential-stuffing against the fallback path), so log at WARN and
                // include the attempted username (never the password) for forensic correlation.
                SecurityLogger.logWarn(WebResource.class, () -> source
                        + " credential failure for user [" + attemptedUsername + "] on asset request "
                        + "absorbed; proceeding as anonymous.");
                user = null;
            }
        }

        if(null == user) {
            // dotAuth session-ref bearer — short-circuits when the credential carries the
            // `dsr_` prefix; returns null for any other bearer so the JWT processor runs next.
            user = InteractiveUserPolicy.refuseIfNotEligible(
                    this.dotAuthSessionCredentialProcessor.processAuthHeaderFromSessionRef(request), request, null);
        }

        if(null == user) {
            user = InteractiveUserPolicy.refuseIfNotEligible(
                    this.jsonWebTokenAuthCredentialProcessor.processAuthHeaderFromJWT(request), request, null);
        }

        /*
        if(null == user) {
           user = this.processCookieJWT(request);
        }
         */


        if(user == null ) {
            user = InteractiveUserPolicy.refuseIfNotEligible(
                    getBackUserFromRequest(request, userWebAPI), request, null);
        }

        if(user == null) {
            user = InteractiveUserPolicy.refuseIfNotEligible(
                    getFrontEndUserFromRequest(request, userWebAPI), request, null);
        }
        
        if(user==null) {
          user = this.getAnonymousUser();
        }


        if(Arrays.stream(authCheckOptions).noneMatch(AuthCheckOptions.SKIP_CHECK_ANONYMOUS_PERMISSIONS::equals)
                && UserAPI.CMS_ANON_USER_ID.equals(user.getUserId()) && access == AnonymousAccess.NONE) {
            throw new SecurityException("Invalid User", Response.Status.UNAUTHORIZED);
        } 

        checkBackendTransport(request, user);

        request.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
        request.setAttribute(com.liferay.portal.util.WebKeys.USER, user);
        PrincipalThreadLocal.setName(user.getUserId());

        return user;
    }

    /**
     * Runs a credential-parsing step under the servlet anonymous-fallback policy. When
     * {@code fallbackToAnonymous} is active and the parser throws a {@link SecurityException}
     * (e.g. a malformed credential header — both parsers convert bad Base64 to SecurityException),
     * the exception is absorbed and an empty result is returned so authentication can continue as
     * anonymous; otherwise the exception is rethrown (strict behavior for REST callers). Only
     * {@link SecurityException} is caught: an unexpected exception (e.g. an NPE from a code defect)
     * still surfaces so the bug can be found.
     *
     * @param parser the credential-parsing step (may throw {@link SecurityException})
     * @param headerLabel human-readable header name, used only for logging
     * @param fallbackToAnonymous whether the fallback policy is active for this request
     * @return the parsed credentials, or empty when absent or when a malformed header was tolerated
     */
    private Optional<UsernamePassword> parseCredentialsTolerantly(
            final Supplier<Optional<UsernamePassword>> parser,
            final String headerLabel,
            final boolean fallbackToAnonymous) {
        try {
            return parser.get();
        } catch (SecurityException e) {
            if (!fallbackToAnonymous) {
                throw e;
            }
            Logger.debug(this, () -> "Ignoring malformed " + headerLabel
                    + " header; falling through to anonymous.");
            SecurityLogger.logInfo(WebResource.class, () -> "Malformed " + headerLabel
                    + " header on asset request absorbed; proceeding as anonymous.");
            return Optional.empty();
        }
    }

    /**
     * Get the anonymous user if it is possible, otherwise will return null.
     * @return User
     */
    public User getAnonymousUser() {

        return APILocator.getUserAPI().getAnonymousUserNoThrow();

    } // getAnonymousUser.


    /**
     * Extracts legacy URL credentials only when the security compatibility setting permits them.
     *
     * @param map parsed request parameters
     * @return credentials, or empty when absent or URL login is disabled (the default)
     */
    private static Optional<UsernamePassword> getAuthCredentialsFromMap(final Map<String, String> map) {
        if (!BasicAuthentication.allowUrlCredentials()) {
            return Optional.empty();
        }

        Optional<UsernamePassword> result = Optional.empty();

        String username = map.get(RESTParams.USER.getValue());
        String password = map.get(RESTParams.PASSWORD.getValue());

        if(StringUtils.isNotEmpty(username) && StringUtils.isNotEmpty(password)) {
            result = Optional.of(new UsernamePassword(username, password));
        }

        return result;
    }

    /**
     * Parses credentials from an {@code Authorization: Basic <base64>} header.
     * <p>
     * The auth scheme is matched case-insensitively (RFC 7235) and the decoded payload is split on
     * the first colon only, so a secret that itself contains colons (for example a token with
     * appended data) is kept whole instead of being truncated at the first colon. A payload with no
     * separator, or with an empty secret, is rejected with {@code 400}.
     *
     * @param request the request whose {@code Authorization} header is read
     * @return the parsed credentials, or empty when no Basic header is present
     * @throws SecurityException with {@code 400} when the Base64 payload is malformed or has no
     *         non-empty secret
     */
    @VisibleForTesting
    static Optional<UsernamePassword> getAuthCredentialsFromBasicAuth(final HttpServletRequest request) throws SecurityException {

        Optional<UsernamePassword> result =  Optional.empty();
        // Extract authentication credentials
        String authentication = request.getHeader(ContainerRequest.AUTHORIZATION);

        if(StringUtils.isNotEmpty(authentication)
                && authentication.regionMatches(true, 0, BASIC, 0, BASIC.length())) {
            authentication = authentication.substring(BASIC.length());
            String[] values = new String(decodeBase64Credentials(authentication), java.nio.charset.StandardCharsets.UTF_8).split(":", 2);
            if(values.length < 2 || values[1].isEmpty()) {
                // "Invalid syntax for username and password"
                throw new SecurityException("Invalid syntax for username and password", Response.Status.BAD_REQUEST);
            }
            result = Optional.of(new UsernamePassword(values[0], values[1]));
        }
        return result;
    }

    /**
     * Base64-decodes a credential header value, converting the {@link IllegalArgumentException}
     * thrown for malformed Base64 into a {@link SecurityException} so callers only have to handle a
     * single (security) exception type for a bad header.
     */
    private static byte[] decodeBase64Credentials(final String encoded) throws SecurityException {
        try {
            return Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new SecurityException("Invalid Base64 encoding for username and password",
                    Response.Status.BAD_REQUEST);
        }
    }

    /**
     * Parses credentials from the custom {@code DOTAUTH} header, whose value is the Base64-encoded
     * {@code username:secret} pair.
     * <p>
     * The decoded payload is split on the first colon only, so a secret that itself contains colons
     * is kept whole; a payload with no separator, or with an empty secret, is rejected with
     * {@code 400}.
     *
     * @param request the request whose {@code DOTAUTH} header is read
     * @return the parsed credentials, or empty when the header is absent
     * @throws SecurityException with {@code 400} when the Base64 payload is malformed or has no
     *         non-empty secret
     */
    @VisibleForTesting
    static Optional<UsernamePassword> getAuthCredentialsFromHeaderAuth(HttpServletRequest request) throws SecurityException {
        Optional<UsernamePassword> result =  Optional.empty();

        String authentication = request.getHeader("DOTAUTH");
        if(StringUtils.isNotEmpty(authentication)) {
            String[] values = new String(decodeBase64Credentials(authentication), java.nio.charset.StandardCharsets.UTF_8).split(":", 2);
            if(values.length < 2 || values[1].isEmpty()) {
                throw new SecurityException("Invalid syntax for username and password", Response.Status.BAD_REQUEST);
            }
            result = Optional.of(new UsernamePassword(values[0], values[1]));
        }
        return result;
    }

    /**
     * Authenticates a username and credential under the shared Basic authentication policy.
     * API JWTs identify their active owner without creating a browser login. Only compatibility
     * mode permits the legacy password login pipeline; rejected credentials produce a 401.
     */
    @VisibleForTesting
    static User authenticateUser(final String username, final String password,
                                 final HttpServletRequest request,
                                 final HttpServletResponse response,
                                 final UserAPI userAPI) throws SecurityException {
        User user       = null;
        final String ip = request != null ? request.getRemoteAddr() : BLANK;
        final Mode mode = BasicAuthentication.mode();
        if (mode == Mode.NONE) {
            throw new SecurityException("Username and credential authentication is disabled",
                    Response.Status.UNAUTHORIZED);
        }
        // Avoid false JWT audit failures for ordinary passwords in legacy mode.
        if (mode == Mode.JWT_TOKEN || StringUtils.countMatches(password, ".") == 2) {
            final Optional<User> tokenUser = BasicAuthentication.authenticateApiToken(username, password, ip);
            if (tokenUser.isPresent()) {
                return tokenUser.get();
            }
            if (mode != Mode.ALL) {
                throw new SecurityException("Invalid API token credentials", Response.Status.UNAUTHORIZED);
            }
        }

        if(StringUtils.isNotEmpty(username) && StringUtils.isNotEmpty(password)) { // providing login and password so let's try to authenticate

            try {

                if(APILocator.getLoginServiceAPI().doActionLogin(username, password, false, request, response)) {

                    final Company company = CompanyUtils.getDefaultCompany();

                    user = company.getAuthType().equals(Company.AUTH_TYPE_EA)?
                        userAPI.loadByUserByEmail(username, userAPI.getSystemUser(), false):
                        userAPI.loadUserById(username, userAPI.getSystemUser(), false);
                } else { // doLogin returning false

                    Logger.warn(WebResource.class, "Request IP: " + ip + ". Can't authenticate user. Username: " + username);
                    SecurityLogger.logDebug(WebResource.class, "Request IP: " + ip + ". Can't authenticate user. Username: " + username);
                    throw new SecurityException("Invalid credentials", Response.Status.UNAUTHORIZED);
                }
            } catch (SecurityException e) {

                throw e;
            } catch (Exception e) {  // doLogin throwing Exception
                Logger.warn(WebResource.class, "Request IP: " + ip + ". Can't authenticate user. Username: " + username);
                SecurityLogger.logDebug(WebResource.class, "Request IP: " + ip + ". Can't authenticate user. Username: " + username);
                throw new SecurityException("Authentication credentials are required", e, Response.Status.UNAUTHORIZED);
            }
        } else if(StringUtils.isNotEmpty(username) || StringUtils.isNotEmpty(password)) { // providing login or password
            Logger.warn(WebResource.class, "Request IP: " + ip + ". Can't authenticate user.");
            SecurityLogger.logDebug(WebResource.class, "Request IP: " + ip + ". Can't authenticate user.");
            throw new SecurityException("Authentication credentials are required", Response.Status.UNAUTHORIZED);
        }

        return user;
    }

    /**
     * This method returns the Backend logged in user from request.
     */
    private static User getBackUserFromRequest(final HttpServletRequest req, final UserWebAPI userWebAPI) {
        User user = null;

        if(req != null) { // let's check if we have a request and try to get the user logged in from it
            try {
                user = userWebAPI.getLoggedInUser(req);
            } catch (Exception e) {
                Logger.warn(WebResource.class, "Can't retrieve Backend User from session");
            }
        }
        return user;
    }

    /**
     * This method returns the Frontend logged in user from request.
     */

    private static User getFrontEndUserFromRequest(HttpServletRequest req, UserWebAPI userWebAPI) {
        User user = null;

        if(req != null) { // let's check if we have a request and try to get the user logged in from it
            try {
                user = userWebAPI.getLoggedInFrontendUser(req);
            } catch (Exception e) {
                Logger.warn(WebResource.class, "Can't retrieve user from session");
            }
        }

        return user;
    }


    /**
     * This method returns a <code>Map</code> with the keys and values extracted from <code>params</code>
     *
     *
     * @param params a string in the form of "/key/value/.../key/value"
     * @return a <code>Map</code> with the keys and values extracted from <code>params</code>
     */

    public static Map<String, String> buildParamsMap(String params) {

        if (params.startsWith(StringPool.FORWARD_SLASH)) {
            params = params.substring(1);
        }

        final String[] pathParts = params.split(StringPool.FORWARD_SLASH);
        final Map<String, String> pathMap = new HashMap<>();
        for (int i=0; i < pathParts.length/2; i++) {

            final String key = pathParts[2*i].toLowerCase();
            final String value = pathParts[2*i+1];

            if (UtilMethods.isSet(value)) {
                pathMap.put(key, value);
            }
        }

        return pathMap;
    }


    private static void checkForceSSL(final HttpServletRequest request) {

        if(Config.getBooleanProperty("FORCE_SSL_ON_RESP_API", false)
                && UtilMethods.isSet(request) && !request.isSecure()) {
            throw new SecurityException("SSL Required.", Response.Status.FORBIDDEN);
        }
    }

    /**
     * Applies backend HTTPS policy after identity resolution, including cached sessions and API
     * tokens. The global REST SSL bypass option does not bypass this admin-site policy.
     *
     * @param request the authenticated request
     * @param user the resolved {@link User}
     * @throws SecurityException if transport is forbidden or role membership cannot be checked
     */
    private static void checkBackendTransport(final HttpServletRequest request, final User user) {
        if (!Config.getBooleanProperty(AdminSiteAPI.ADMIN_SITE_ENABLED, false)) {
            return;
        }
        try {
            if (!APILocator.getAdminSiteAPI().isSecureBackendRequest(user, request)) {
                throw new SecurityException("HTTPS is required for backend requests.", Response.Status.FORBIDDEN);
            }
        } catch (DotDataException e) {
            throw new SecurityException("Unable to validate backend transport policy.", e, Response.Status.FORBIDDEN);
        }
    }

    public static Map<String,Object> processJSON(final InputStream input) throws JSONException, IOException {

        final HashMap<String,Object> map = new HashMap<>();
        final JSONObject obj        = new JSONObject(IOUtils.toString(input, StandardCharsets.UTF_8));
        final Iterator<String> keys = obj.keys();
        while(keys.hasNext()) {

            final String key   = keys.next();
            final Object value = obj.get(key);
            map.put(key, value);
        }

        return map;
    }

    @VisibleForTesting
    static final class UsernamePassword {

        final String username;
        final String password;

        private UsernamePassword(String username, String password) {
            this.username = username;
            this.password = password;
        }
    }

    /**
     * This enum includes the different options to check for the user authentication
     */
   public enum AuthCheckOptions {
        SKIP_CHECK_FORCE_SSL,
        SKIP_CHECK_ANONYMOUS_PERMISSIONS,
   }

   public static class InitBuilder {

        private final WebResource webResource;

        private String userId = null;
        private String password = null;
        private String params = BLANK;
        private HttpServletRequest request = null;
        private HttpServletResponse response = null;
        private final Set<String> requiredPortlet  = new HashSet<>();
        private final Set<String> requiredRolesSet = new HashSet<>();
        private AnonymousAccess anonAccess=AnonymousAccess.NONE;
        private boolean requireLicense = false;
        private final Set<AuthCheckOptions> authCheckOptions = new HashSet<>();

        public InitBuilder() {
          this(new WebResource());

        }
        public Map<String,String> paramsMap(){
            Map<String,String> map = buildParamsMap(UtilMethods.isSet(this.params) ? this.params : BLANK);


            if (UtilMethods.isSet(this.userId)) {
                map.put("userid", this.userId);
            }
            if(UtilMethods.isSet(this.password)) {
                map.put("pwd", this.password);
            }

            return map;


        }

        public InitBuilder(HttpServletRequest request, HttpServletResponse response) {
            this();
            this.request=request;
            this.response=response;
        }

        public InitBuilder(final WebResource webResource) {
            this.webResource = webResource;
        }

        public InitBuilder credentials(final String userId, final String password) {
            this.userId = userId;
            this.password = password;
            return this;
        }

        public InitBuilder params(final String params) {
            this.params = params;
            return this;
        }

        public InitBuilder requestAndResponse(final HttpServletRequest request,
                final HttpServletResponse response) {
            this.request = request;
            this.response = response;
            return this;
        }

        public InitBuilder requiredBackendUser(final boolean requiredBackendUser) {
            if (requiredBackendUser) {
                requiredRolesSet.add(Role.DOTCMS_BACK_END_USER);
            } else {
                requiredRolesSet.remove(Role.DOTCMS_BACK_END_USER);
            }
            return this;
        }

       public InitBuilder requireAdmin(final boolean requireAdmin) {
           if (requireAdmin) {
               requiredRolesSet.add(Role.CMS_ADMINISTRATOR_ROLE);
           } else {
               requiredRolesSet.remove(Role.CMS_ADMINISTRATOR_ROLE);
           }
           return this;
       }


        public InitBuilder requiredFrontendUser(final boolean requiredFrontendUser) {
            if (requiredFrontendUser) {
                requiredRolesSet.add(Role.DOTCMS_FRONT_END_USER);
            } else {
                requiredRolesSet.remove(Role.DOTCMS_FRONT_END_USER);
            }
            return this;
        }

        public InitBuilder requiredRoles(final String... requiredRoles) {
            requiredRolesSet.addAll(Arrays.asList(requiredRoles));
            if(requiredRolesSet.contains(Role.CMS_ADMINISTRATOR_ROLE)){
                requireAdmin(true);
            }
            return this;
        }

        public InitBuilder requiredAnonAccess(final AnonymousAccess access) {
          this.anonAccess = access;
          return this;
        }


        public InitBuilder rejectWhenNoUser(final boolean rejectWhenNoUser) {
            this.anonAccess = (rejectWhenNoUser)  ? AnonymousAccess.NONE : this.anonAccess;
            return this;
        }

        public InitBuilder requiredPortlet(final String... requiredPortlet) {
            if(requiredPortlet!=null) {
                this.requiredPortlet.addAll(Arrays.asList(requiredPortlet));
            }
            return this;
        }

        @VisibleForTesting
        public Set<String> getRequiredPortlets() {
            return Collections.unmodifiableSet(requiredPortlet);
        }

        /**
         * Returns the role keys the caller must hold for this request to be accepted, such as the
         * back-end user role added by {@link #requiredBackendUser(boolean)}.
         *
         * @return a read-only view of the required role keys
         */
        @VisibleForTesting
        public Set<String> getRequiredRoles() {
            return Collections.unmodifiableSet(requiredRolesSet);
        }

        public InitBuilder requireLicense(final boolean requireLicense){
            this.requireLicense = requireLicense;
            return this;
        }

        public InitBuilder authCheckOptions(final AuthCheckOptions... options){
            this.authCheckOptions.addAll(Arrays.asList(options));
            return this;
        }

        /**
         * Authenticates and authorizes the request, without copying credential-bearing paths into logs.
         *
         * @return the initialized request identity and parameters
         * @throws SecurityException when authentication or authorization is refused
         */
        public InitDataObject init() {

            response = (response == null ? new EmptyHttpResponse() : response);

            if (UtilMethods.isSet(userId) || UtilMethods.isSet(params)) {
                if (!UtilMethods.isSet(userId) && !UtilMethods.isSet(params)) {
                    throw new IllegalArgumentException(
                            "Missing required value building credentials you need to specify both `user` and `password` or none of them.");
                }
            }

            if (!UtilMethods.isSet(request)) {
                throw new IllegalArgumentException(
                        "A request is always required and it hasn't been set.");
            }


            if (!authCheckOptions.contains(AuthCheckOptions.SKIP_CHECK_ANONYMOUS_PERMISSIONS)
                    && anonAccess != AnonymousAccess.NONE) {

                if(UtilMethods.isSet(requiredPortlet) || UtilMethods.isSet(requiredRolesSet)){
                    Logger.debug(InitBuilder.class,
                            "Setting AnonymousAccess  to `READ` or `WRITE` implies that neither a portlet is required nor a set of roles.");
                }

                Logger.debug(InitBuilder.class,
                        () -> "Calling webResource.init(..) with AnonymousAccess set to `" + anonAccess + "`");
            }

            if(requireLicense){
                if (LicenseUtil.getLevel() < LicenseLevel.STANDARD.level) {
                    throw new InvalidLicenseException("Need an enterprise license to run this");
                }
            }

            try {
                return webResource.init(this);
            } catch (final Exception e) {
                 Logger.warnAndDebug(WebResource.class, "InitDataObject Error: " + e.getMessage(), e);
                 throw e;
            }
        }

    }

}
