package com.dotcms.filters.interceptor.saml;

import com.dotcms.cms.login.LoginServiceAPI;
import com.dotcms.filters.interceptor.Result;
import com.dotcms.filters.interceptor.WebInterceptor;
import com.dotcms.saml.DotSamlProxyFactory;
import com.dotcms.saml.IdentityProviderConfiguration;
import com.dotcms.saml.IdentityProviderConfigurationFactory;
import com.dotcms.saml.SamlAuthenticationService;
import com.dotcms.saml.SamlConfigurationService;
import com.dotcms.saml.SamlName;
import com.dotcms.security.apps.AppsAPI;
import com.dotcms.util.RedirectUtil;
import com.dotcms.util.SecurityUtils;
import com.dotcms.util.security.Encryptor;
import com.dotcms.util.security.EncryptorFactory;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.NoSuchUserException;
import com.dotmarketing.business.UserAPI;
import com.dotmarketing.business.web.HostWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.filters.CMSFilter;
import com.dotmarketing.filters.CMSUrlUtil;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.RegEX;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.WebKeys;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.auth.PrincipalThreadLocal;
import com.liferay.portal.model.User;
import com.liferay.portal.servlet.PortletSessionPool;
import io.vavr.control.Try;
import org.apache.commons.lang.StringUtils;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.dotcms.saml.DotSamlConstants.SAML_USER_ID;

/**
 * This interceptor encapsulates the logic for Saml
 * Basically if there is any configuration set on dot apps portlet for "app-saml-config" and there is a configuration for the current host,
 * the interceptor will try to autologin the user (if there is any saml user id on the session) otherwise will redirect to the IDP login.
 * In addition if there is any saml host configuration for logout and the interceptor realized it is a logout request, will do the logout on dotCMS
 * in addition to the logout on the idp if the configuration requires.
 * @author jsanca
 */
public class SamlWebInterceptor implements WebInterceptor {

    public static final String REFERRER_PARAMETER_KEY = "referrer";
    public static final String ORIGINAL_REQUEST       = "original_request";

    /** RelayState size limit in the SAML bindings spec; longer values are still sent, since the supported IdPs accept them. */
    private static final int SAML_RELAYSTATE_MAX_BYTES = 80;

    /** Login pages: a default RelayState pointing at one would send the user back to a login form. */
    private static final List<String> LOGIN_PAGE_PATHS = List.of("/dotCMS/login", "/application/login",
            "/html/portal/login", "/c/public/login", "/c/portal_public/login", "/dotsaml/login");

    /** Built-in logout paths, also excluded when {@code logout.path.values} is configured with other paths. */
    private static final List<String> DEFAULT_LOGOUT_PATHS = List.of("/c/portal/logout", "/dotCMS/logout",
            "/dotsaml/request/logout", "/dotAdmin/logout");

    protected final Encryptor       encryptor;
    protected final LoginServiceAPI loginService;
    protected final UserAPI         userAPI;
    protected final HostWebAPI      hostWebAPI;
    protected final AppsAPI         appsAPI;
    protected final SamlWebUtils    samlWebUtils;
    protected final CMSUrlUtil      cmsUrlUtil;
    protected final IdentityProviderConfigurationFactory identityProviderConfigurationFactory;
    protected volatile SamlConfigurationService samlConfigurationService;


    public SamlWebInterceptor() {

        this(EncryptorFactory.getInstance().getEncryptor(),
                APILocator.getLoginServiceAPI(),
                APILocator.getUserAPI(),
                WebAPILocator.getHostWebAPI(),
                APILocator.getAppsAPI(),
                new SamlWebUtils(),
                CMSUrlUtil.getInstance(),
                DotSamlProxyFactory.getInstance().identityProviderConfigurationFactory());
    }

    public SamlWebInterceptor(final Encryptor       encryptor,
            final LoginServiceAPI loginService,
            final UserAPI         userAPI,
            final HostWebAPI      hostWebAPI,
            final AppsAPI         appsAPI,
            final SamlWebUtils    samlWebUtils,
            final CMSUrlUtil      cmsUrlUtil,
            final IdentityProviderConfigurationFactory identityProviderConfigurationFactory) {

        this.encryptor    = encryptor;
        this.loginService = loginService;
        this.userAPI      = userAPI;
        this.hostWebAPI   = hostWebAPI;
        this.appsAPI      = appsAPI;
        this.samlWebUtils = samlWebUtils;
        this.cmsUrlUtil   = cmsUrlUtil;
        this.identityProviderConfigurationFactory = identityProviderConfigurationFactory;
    }

    private SamlConfigurationService samlConfig() {

        if (null == samlConfigurationService) {

            this.samlConfigurationService = Try.of(()->DotSamlProxyFactory.getInstance().samlConfigurationService()).getOrNull();
        }

        return this.samlConfigurationService;
    }

    @VisibleForTesting
    protected void setSamlConfig(final SamlConfigurationService samlConfigurationService) {

        this.samlConfigurationService = samlConfigurationService;
    }

    @Override
    public Result intercept(final HttpServletRequest request,
                            final HttpServletResponse response) throws IOException {

        HttpSession session = request.getSession(false);

        if (this.samlWebUtils.isByPass(request, session)) {

            Logger.debug(this, ()->"Using SAML by pass");
            return Result.NEXT;
        }

        IdentityProviderConfiguration identityProviderConfiguration = null;

        try {

            if (null != this.samlConfig() && this.isAnySamlConfigurated()) {

                Logger.debug(this, ()-> "There is any saml configuration, analyzing the request...");
                final Host host = hostWebAPI.getCurrentHostNoThrow(request);
                identityProviderConfiguration = // gets the SAML Configuration for this site.
                        null != host?
                                this.identityProviderConfigurationFactory.findIdentityProviderConfigurationById(host.getIdentifier()): null;

                // If idpConfig is null, means this site does not need SAML processing
                if (null != identityProviderConfiguration && identityProviderConfiguration.isEnabled()) { // SAML is configurated, so continue

                    Logger.debug(this, ()-> "There is configuration for the host: " + host.getHostname());
                    // check if there is any exception filter path, to avoid to canApply all the logic.
                    if (!this.checkAccessFilters(request.getRequestURI(), host, request, this.getAccessFilterArray(identityProviderConfiguration))
                            && this.checkIncludePath(request.getRequestURI(), this.getIncludePathArray(identityProviderConfiguration))) {

                        Logger.debug(this, ()-> "The request is ok and not filtered for the url: " + request.getRequestURI());

                        if (this.samlWebUtils.isNotLogged(request)) {

                            Logger.debug(this, ()-> "The user is not log in, starting idp authentication request for: " + request.getRequestURI());

                            final AutoLoginResult autoLoginResult = this.autoLogin(request, response,
                                    null != session? session: this.getSession(request), identityProviderConfiguration);

                            // we have to assign again the session, since the doAutoLogin might be renewed.
                            session = autoLoginResult.getSession();

                            // if the auto login couldn't log in the user, then send it to the IdP login page (if it is not already logged in).
                            if (null == session || !autoLoginResult.isAutoLogin() || this.samlWebUtils.isNotLogged(request)) {

                                // Loop-guard: if auto-login actually resolved a SAML user (isAutoLogin)
                                // yet the request is STILL not logged in for this destination, re-authenticating
                                // will resolve the very same user and produce the same result — that is
                                // an infinite IdP redirect loop (e.g. a front-end-only SAML user sent
                                // to a back-end URL like /dotAdmin). Break it
                                // with a clean 403 instead of bouncing to the IdP again.
                                //
                                // Note: this is self-healing for a transient auto-login failure (e.g. a
                                // one-off doCookieLogin error rather than a genuine realm mismatch). getUser()
                                // consumes (removes) the SAML_USER_ID from the session, so isAutoLogin can only
                                // be true for the single request following an IdP round-trip: a transient failure
                                // yields one 403, and the next request has no SAML_USER_ID (isAutoLogin=false) and
                                // re-runs a full IdP authentication. So a temporary glitch cannot lock the user out.
                                if (autoLoginResult.isAutoLogin() && this.samlWebUtils.isNotLogged(request)) {

                                    Logger.warn(this, ()-> "SAML auth redirect loop detected for URI '"
                                            + request.getRequestURI() + "': the user is authenticated but not "
                                            + "authorized for this destination. Returning 403 instead of "
                                            + "redirecting to the IdP again.");
                                    SecurityLogger.logInfo(this.getClass(), "SAML auth redirect loop broken for URI: "
                                            + request.getRequestURI());
                                    // Mirror SecurityUtils.sendPermissionDenied's authenticated-403 path: clear any
                                    // stale REDIRECT_AFTER_LOGIN so it cannot resurface as an unwanted redirect on the
                                    // next login. We clear it HERE (not by relying on the JSP 403 branch) because for
                                    // /api/* destinations custom-error-page.jsp returns early before that branch runs.
                                    // Cleared inline rather than via sendPermissionDenied because the resolved User is
                                    // not in scope here and this path must never fall to the 401 branch (which would
                                    // re-set REDIRECT_AFTER_LOGIN and re-enter the loop).
                                    final HttpSession loopSession = request.getSession(false);
                                    if (null != loopSession) {
                                        loopSession.removeAttribute(WebKeys.REDIRECT_AFTER_LOGIN);
                                        loopSession.removeAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_STRING);
                                        loopSession.removeAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_PATH);
                                    }
                                    // isCommitted() guard avoids IllegalStateException / a double response.
                                    if (!response.isCommitted()) {
                                        response.sendError(HttpServletResponse.SC_FORBIDDEN);
                                    }
                                    return Result.SKIP_NO_CHAIN;
                                }

                                Logger.debug(this, ()-> "User is not log in, doing SAML Authentication request");
                                this.doAuthentication(request, response, session, identityProviderConfiguration, host.getIdentifier());
                                return Result.SKIP_NO_CHAIN;
                            }
                        } else {

                            Logger.debug(this, ()-> "The user is already log in, not need SAML on the url: " + request.getRequestURI());
                        }
                    }

                    final boolean isLogoutNeed = this.samlConfigurationService.getConfigAsBoolean(
                            identityProviderConfiguration, SamlName.DOTCMS_SAML_IS_LOGOUT_NEED);
                    // Starting the logout if it is logout
                    Logger.debug(this, ()-> "----------------------------- doFilter --------------------------------");
                    Logger.debug(this, ()-> "- isLogoutNeed = " + isLogoutNeed);
                    Logger.debug(this, ()-> "- httpServletRequest.getRequestURI() = " + request.getRequestURI());

                    if (isLogoutNeed &&
                            this.samlWebUtils.isLogoutRequest(request.getRequestURI(), this.getLogoutPathArray(identityProviderConfiguration))) {

                        if (this.doLogout(response, request, session, identityProviderConfiguration)) {

                            Logger.debug(this, "SAML Logout DONE!!!");
                            return Result.SKIP_NO_CHAIN;
                        }
                    }
                } else {

                    Logger.debug(this, ()-> "No idpConfig for site '" + request.getServerName()
                            + "'. No SAML filtering for this request: " + request.getRequestURI());
                }
            }
        } catch (final Exception exception) {

            Logger.error(this,  "Error [" + exception.getMessage() + "] Unable to get idpConfig for Site '" +
                    request.getServerName() + "'. Incoming URL: " + request.getRequestURL(), exception);
            //response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            //return Result.SKIP_NO_CHAIN;
            // todo: do a better error handling
            return Result.NEXT;
        } finally {
            if (null != identityProviderConfiguration) {
                identityProviderConfiguration.destroy();
            }
        }

        return Result.NEXT;
    } // intercept.

    private HttpSession getSession (final HttpServletRequest httpServletRequest) {

        final HttpSession session = httpServletRequest.getSession(false);
        return session != null? session: httpServletRequest.getSession(true);
    }

    /**
     * Starts a SAML login: saves the visitor's destination in the session and redirects the browser to the
     * IdP. The destination ({@code referrer} parameter, otherwise the requested URI and query string) is also
     * sent as the default RelayState when the site has no {@code auth.relaystate} template and no
     * {@link RelayStateStrategy}, so the callback can return the visitor to it even when the session does not
     * survive the IdP's cross-site POST. On the usual front-end route (a 401 redirected to
     * {@code /dotCMS/login?referrer=<path>}) the query string saved when the 401 was raised is reattached. The
     * default is only sent when it is a destination on this site (the request host, or the hostname or an alias
     * of the site) or on a host listed in the app's {@code auth.relaystate.allowed.hosts}
     * ({@link RedirectUtil#toAllowedRedirect(String, Collection, Collection)}), and not a login or logout page;
     * otherwise no RelayState is sent and the existing fallbacks apply after the callback. Setting the SAML app
     * property {@code auth.relaystate.default=false} turns the default off.
     *
     * @param request                       the intercepted request
     * @param response                      the response used to redirect to the IdP
     * @param session                       the visitor's session
     * @param identityProviderConfiguration the site's SAML configuration
     * @param siteIdentifier                the site being logged in to
     * @throws IOException when the error response cannot be sent
     */
    private void doAuthentication(final HttpServletRequest request,
                                  final HttpServletResponse response,
                                  final HttpSession session,
                                  final IdentityProviderConfiguration identityProviderConfiguration,
                                  final String siteIdentifier) throws IOException {

        Logger.debug(this, ()-> "There's no logged-in user. Processing SAML request...");
        this.doRequestLoginSecurityLog(request, identityProviderConfiguration);

        // What a 401 on a protected page saved before redirecting here, read before it is overwritten below.
        // The path saved next to the query string persists with Redis sessions; REDIRECT_AFTER_LOGIN, written by
        // the 401 error page, may not, so it is only the fallback.
        final Object savedRedirect    = null == session ? null
                : null != session.getAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_PATH)
                        ? session.getAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_PATH)
                        : session.getAttribute(WebKeys.REDIRECT_AFTER_LOGIN);
        final Object savedQueryString = null == session ? null
                : null != session.getAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_STRING)
                        ? session.getAttribute(SecurityUtils.REDIRECT_AFTER_LOGIN_QUERY_STRING)
                        : session.getAttribute(RequestDispatcher.FORWARD_QUERY_STRING);

        final String originalRequest = request.getRequestURI() +
                (UtilMethods.isSet(request.getQueryString())?
                    "?" + request.getQueryString() : StringUtils.EMPTY);

        Logger.debug(this, ()-> "OriginalRequest: " + originalRequest);

        final String redirectAfterLogin = UtilMethods.isSet(request.getParameter(REFERRER_PARAMETER_KEY))
                ?request.getParameter(REFERRER_PARAMETER_KEY) :
                // this is safe, just to make a redirection when the user get's logged.
                originalRequest;

        Logger.debug(this, ()-> "Referrer: " + request.getParameter(REFERRER_PARAMETER_KEY));
        Logger.debug(this,
                ()-> "Executing SAML Login Redirection with request, redirectAfterLogin: " + redirectAfterLogin);

        // if we don't have a redirect yet
        if (null != session) {

            Logger.debug(this, ()-> "SAML: Http Session Id: " + session.getId());
            session.setAttribute(WebKeys.REDIRECT_AFTER_LOGIN, redirectAfterLogin);
            session.setAttribute(ORIGINAL_REQUEST,             originalRequest);
        }

        try {
            // this will redirect the user to the IdP Login Page.
            final String destination = this.withSavedQueryString(redirectAfterLogin,
                    UtilMethods.isSet(request.getParameter(REFERRER_PARAMETER_KEY)), savedRedirect, savedQueryString);
            final String defaultRelayState = this.defaultRelayState(destination,
                    this.allowedRedirectHosts(request, siteIdentifier), identityProviderConfiguration);
            final String relayState = this.samlWebUtils.getRelayStateWithDefault(request, response,
                    identityProviderConfiguration, siteIdentifier, defaultRelayState);
            DotSamlProxyFactory.getInstance().samlAuthenticationService()
                    .authentication(request, response, identityProviderConfiguration, relayState);
        } catch (Exception exception) {

            Logger.error(this,  "An error occurred when redirecting to the IdP Login page: " +
                    exception.getMessage(), exception);
            Logger.debug(this, ()-> "An error occurred when redirecting to the IdP Login page. Setting 500 " +
                    "response status.");
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * On the usual front-end route a 401 on a protected page redirects to {@code /dotCMS/login?referrer=<path>},
     * and {@link SecurityUtils#sendPermissionDenied} keeps the page's query string in the session
     * ({@link SecurityUtils#REDIRECT_AFTER_LOGIN_QUERY_STRING}), next to the page's path
     * ({@link SecurityUtils#REDIRECT_AFTER_LOGIN_QUERY_PATH}). Reattach it so the destination survives the IdP
     * round trip, but only when the referrer is the very page the 401 saved; a stale query string is never
     * attached to an unrelated page, and a referrer with its own query string is left as is.
     */
    private String withSavedQueryString(final String destination, final boolean fromReferrer,
                                        final Object savedRedirect, final Object savedQueryString) {

        if (fromReferrer && null != destination && !destination.contains("?")
                && null != savedQueryString && UtilMethods.isSet(savedQueryString.toString())
                && destination.equals(savedRedirect)) {
            Logger.debug(this, () -> "SAML: reattached the query string saved by the 401 page to the default RelayState");
            return destination + "?" + savedQueryString;
        }
        return destination;
    }

    /**
     * Returns the visitor's destination as a safe RelayState, or null when none should be sent: when the default
     * is turned off ({@code auth.relaystate.default=false}), when it is neither a destination on this site nor on a
     * host listed in {@code auth.relaystate.allowed.hosts}, or when it is a login or logout page (a user whose
     * session expired and who clicked Logout must not be sent back to the logout URL after signing in). Never
     * logs the destination itself, since it can be attacker-controlled.
     */
    private String defaultRelayState(final String destination, final Collection<String> allowedHosts,
                                     final IdentityProviderConfiguration identityProviderConfiguration) {

        if (!SamlWebUtils.isDefaultRelayStateEnabled(identityProviderConfiguration)) {
            Logger.debug(this, () -> "SAML: the default RelayState is turned off ("
                    + SamlWebUtils.AUTH_RELAYSTATE_DEFAULT_KEY + "=false); no default RelayState is sent");
            return null;
        }

        final Collection<String> externalHosts = SamlWebUtils.configuredAllowedHosts(identityProviderConfiguration);
        final Optional<String> safeDestination = RedirectUtil.toAllowedRedirect(destination, allowedHosts, externalHosts);
        if (safeDestination.isEmpty()) {
            final String reason = RedirectUtil.rejectionReason(destination, allowedHosts, externalHosts)
                    .map(Enum::name).orElse("UNKNOWN");
            Logger.debug(this, () -> "SAML: the requested destination is not an allowed destination (reason " + reason
                    + "); no default RelayState is sent");
            return null;
        }
        final String path = safeDestination.get().split("[?#]", 2)[0];
        if (this.isLoginOrLogoutPage(path, identityProviderConfiguration)) {
            Logger.debug(this, () -> "SAML: the requested destination is a login or logout page; no default RelayState is sent");
            return null;
        }
        if (safeDestination.get().getBytes(StandardCharsets.UTF_8).length > SAML_RELAYSTATE_MAX_BYTES) {
            Logger.debug(this, () -> "SAML: the default RelayState is " + safeDestination.get().getBytes(StandardCharsets.UTF_8).length
                    + " bytes, over the " + SAML_RELAYSTATE_MAX_BYTES + "-byte SAML limit; sending it in full");
        }
        return safeDestination.get();
    }

    /**
     * True for the login pages and the logout paths (built-in ones plus any configured in
     * {@code logout.path.values}), ignoring letter case, since a proxy or CDN in front of dotCMS may normalize
     * the case. {@code /dotAdmin} itself is never one of them.
     */
    private boolean isLoginOrLogoutPage(final String path,
                                        final IdentityProviderConfiguration identityProviderConfiguration) {

        final Set<String> pages = new LinkedHashSet<>(LOGIN_PAGE_PATHS);
        pages.addAll(DEFAULT_LOGOUT_PATHS);
        final String[] configuredLogoutPaths = Try.of(() -> this.getLogoutPathArray(identityProviderConfiguration)).getOrNull();
        if (null != configuredLogoutPaths) {
            Arrays.stream(configuredLogoutPaths).map(String::trim).filter(UtilMethods::isSet).forEach(pages::add);
        }
        return pages.stream().anyMatch(page -> path.regionMatches(true, 0, page, 0, page.length()));
    }

    /**
     * Returns the hosts a default RelayState may point to: the request host plus the hostname and aliases of
     * the site being logged in to.
     *
     * @param request        the intercepted request
     * @param siteIdentifier the site being logged in to
     * @return the allowed hosts
     */
    @VisibleForTesting
    protected Collection<String> allowedRedirectHosts(final HttpServletRequest request, final String siteIdentifier) {
        return SamlWebUtils.siteHosts(request.getServerName(), siteIdentifier);
    }

    protected boolean isAnySamlConfigurated() {

        return
                Try.of(()->this.appsAPI.getAppDescriptor(DotSamlProxyFactory.SAML_APP_CONFIG_KEY,
                        APILocator.systemUser())).getOrElseGet(e->Optional.empty()).isPresent();
    }

    protected AutoLoginResult autoLogin(final HttpServletRequest request,
                                        final HttpServletResponse response,
                                        HttpSession session,
                                        final IdentityProviderConfiguration identityProviderConfiguration) {

        final User user          = this.getUser(request, identityProviderConfiguration);
        boolean continueFilter   = null != user; // by default continue with the filter
        HttpSession renewSession = session;

        if (continueFilter) {
            // we are going to do the autologin, so if the session is null,
            // create it!
            try {

                Logger.debug(this, "User with ID '" + user.getUserId()
                        + "' has been returned by SAML Service. User " + "Map: " + user.toMap() +
                        " on the http session id: " + (null != session?session.getId():"unknown"));
            } catch (Exception e) {

                Logger.error(this,
                        "An error occurred when retrieving data from user '" + user.getUserId() + "': " + e.getMessage(), e);
            }

            final boolean doCookieLogin = this.loginService
                    .doCookieLogin(this.encryptor.encryptString(user.getUserId()), request, response);

            Logger.debug(this, ()->"Cookie Login by LoginService = " + doCookieLogin);

            if (doCookieLogin) {

                session = request.getSession(false);
                if (null != session && null != user.getUserId()) {
                    // this is what the PortalRequestProcessor needs to check the login.
                    Logger.debug(this, ()->"Adding user ID '" + user.getUserId() + "' to the session");

                    final String uri = session.getAttribute(ORIGINAL_REQUEST) != null?
                            (String) session.getAttribute(ORIGINAL_REQUEST):
                            request.getRequestURI();

                    Logger.debug(this,() -> "SAML, uri: " + uri);

                    session.removeAttribute(ORIGINAL_REQUEST);

                    Logger.debug(this, ()->  "URI '" + uri + "' belongs to the back-end. Setting the user session data");
                    session.setAttribute(com.liferay.portal.util.WebKeys.USER_ID, user.getUserId());
                    session.setAttribute(com.liferay.portal.util.WebKeys.USER,    user);
                    PrincipalThreadLocal.setName(user.getUserId());

                    renewSession =
                            Try.of(()->this.samlConfigurationService.getConfigAsBoolean(identityProviderConfiguration, SamlName.DOT_RENEW_SESSION)).getOrElse(false)?
                                this.samlWebUtils.renewSession(request, session): session;

                    this.doAuthenticationLoginSecurityLog(request, identityProviderConfiguration, user);
                }
            }
        }

        return new AutoLoginResult(renewSession, continueFilter);
    }

    public boolean doLogout(final HttpServletResponse response, final HttpServletRequest request,
                            final HttpSession session, final IdentityProviderConfiguration identityProviderConfiguration) {

        Logger.debug(this, ()-> "------------------------------ IdP doLogout ---------------------------------");

        final Object nameID           = null != session? session.getAttribute(identityProviderConfiguration.getId() + SamlAuthenticationService.SAML_NAME_ID) : null;
        final String samlSessionIndex = null != session? (String) session.getAttribute(identityProviderConfiguration.getId() + SamlAuthenticationService.SAML_SESSION_INDEX) : null;
        boolean doLogoutDone          = false;
        Logger.debug(this, ()-> "- idpConfig = " + identityProviderConfiguration);
        Logger.debug(this, ()-> "- NameID = " + nameID);
        Logger.debug(this, ()-> "- samlSessionIndex = " + samlSessionIndex);

        try {

            if (null != nameID && null != samlSessionIndex) {

                Logger.debug(this, ()-> "The URI '" + request.getRequestURI() + "' is a logout request. Executing the logout call to SAML");
                Logger.debug(this, ()-> "Executing dotCMS logout");

                doLogout(response, request);

                Logger.debug(this, ()-> "Executing SAML redirect logout");

                DotSamlProxyFactory.getInstance().samlAuthenticationService().logout(request, response, nameID, samlSessionIndex, identityProviderConfiguration);

                Logger.info(this, ()-> "User '" + nameID + "' has logged out");

                doLogoutDone = true;
            } else {

                Logger.warn(this, ()->"Couldn't execute the logout request. The SAML NameID or the SAML session index are not in the HTTP session");
            }
        } catch (Throwable e) {

            Logger.error(this, "Error on Logout: " + e.getMessage(), e);
            // todo: do something here???
        }

        Logger.debug(this, "- doLogoutDone = " + doLogoutDone);
        return doLogoutDone;
    }

    /**
     * Do the dotCMS logout
     *
     * @param response  {@link HttpServletResponse}
     * @param request  {@link HttpServletRequest}
     */
    protected void doLogout(final HttpServletResponse response, final HttpServletRequest request) { // todo: double check this to see if there is not anything else done on dotCMS core

        Logger.debug(this, ()-> "---------------------------- Generic doLogout -------------------------------");
        final Cookie[] cookies = request.getCookies();

        if (cookies != null) {
            for (final Cookie cookie : cookies) {

                cookie.setMaxAge(0);
                cookie.setPath("/");
                response.addCookie(cookie);
            }
        }

        Logger.debug(this, ()-> "- Removing cookies...");
        final HttpSession session = request.getSession(false);
        Logger.debug(this, ()-> "- Invalidating session...");

        if (session != null) {

            Logger.debug(this, ()-> "- Session IS NOT null. Invalidating session maps...");
            final Map sessions = PortletSessionPool.remove(session.getId());

            if (sessions != null) {

                final Iterator itr = sessions.values().iterator();

                while (itr.hasNext()) {

                    final HttpSession portletSession = (HttpSession) itr.next();

                    if (portletSession != null) {

                        portletSession.invalidate();
                    }
                }
            }

            if (!session.isNew()) {

                Logger.debug(this, ()-> "- Logging out through the dotCMS Login Service...");
                this.loginService.doLogout(request, response);
            }
        }
    }

    public void doRequestLoginSecurityLog(final HttpServletRequest request,
                                          final IdentityProviderConfiguration identityProviderConfiguration) {

        try {

            final Host host  = this.hostWebAPI.getCurrentHost(request);
            final String env = this.samlWebUtils.isFrontEndLoginPage(request.getRequestURI()) ? "frontend" : "backend";
            final String log = new Date() + ": SAML login request for Site '" + host.getHostname() + "' with IdP ID: "
                    + identityProviderConfiguration.getId() + " (" + env + ") from " + request.getRemoteAddr();

            // “$TIMEDATE: SAML login request for $host (frontend|backend) from  $REQUEST_ADDR”
            SecurityLogger.logInfo(SecurityLogger.class, this.getClass()  + " - " + log);
            Logger.debug(this, log);
        } catch (Exception e) {
            Logger.error(this, e.getMessage(), e);
        }
    }

    protected void doAuthenticationLoginSecurityLog(final HttpServletRequest request,
                                                    final IdentityProviderConfiguration identityProviderConfiguration,
                                                    final User user) {
        try {

            final Host   host  = this.hostWebAPI.getCurrentHost(request);
            final String env   = this.samlWebUtils.isFrontEndLoginPage(request.getRequestURI()) ? "frontend" : "backend";
            final String log   = new Date() + ": Successfull SAML login for Site '" + host.getHostname() + "' with IdP " +
                    "ID: " + identityProviderConfiguration.getId() + " (" + env + ") from " + request.getRemoteAddr() + " for user: " +
                    user.getEmailAddress();

            // “$TIMEDATE: SAML login success for $host (frontend|backend) from $REQUEST_ADDR for user $username”
            SecurityLogger.logInfo(SecurityLogger.class, this.getClass() + " - " + log);
            Logger.debug(this, () -> log);
        } catch (Exception e) {

            Logger.error(this, e.getMessage(), e);
        }
    }

    /**
     * Perform the logic to get or create the user from the SAML and DotCMS If
     * the SAML_ART_PARAM_KEY, will resolve the Assertion by calling a Resolver
     * and will create/get/update the user on the dotcms data.
     *
     * @param request {@link HttpServletRequest}
     * @param identityProviderConfiguration {@link IdentityProviderConfiguration}
     * @return User
     */
    public User getUser(final HttpServletRequest request,
                        final IdentityProviderConfiguration identityProviderConfiguration) {

        User systemUser = null;
        User user       = null;

        final HttpSession session = request.getSession(false);
        if (session == null) {

            Logger.error(this, "Could not retrieve user from session as the session doesn't exist!");
            return null;
        }

        final String samlUserIdAttribute = identityProviderConfiguration.getId() + SAML_USER_ID;
        if (null == session.getAttribute(samlUserIdAttribute)) {
            return null;
        }

        final String samlUserId = (String) session.getAttribute(samlUserIdAttribute);
        session.removeAttribute(identityProviderConfiguration.getId() + SAML_USER_ID);

        try {
            systemUser = this.userAPI.getSystemUser();
            user       = this.userAPI.loadUserById(samlUserId, systemUser, false);
        } catch (NoSuchUserException e) {

            Logger.error(this, "No user matches ID '" + samlUserId + "'. Creating one...");
            user = null;
        } catch (Exception e) {

            Logger.error(this, "An error occurred when loading user with ID '" + samlUserId + "'", e);
            user = null;
        }

        return user;
    }

    /**
     * Get's the include urls to be analyzed by the open saml plugin, usually
     * the admin They can be a pattern
     *
     * @param identityProviderConfiguration {@link IdentityProviderConfiguration}
     * @return String []
     */
    public String[] getIncludePathArray(final IdentityProviderConfiguration identityProviderConfiguration) {

        final String accessFilterValues = this.samlConfigurationService.getConfigAsString(identityProviderConfiguration,
                SamlName.DOT_SAML_INCLUDE_PATH_VALUES);

        return UtilMethods.isSet(accessFilterValues)? accessFilterValues.split( "," ) : null;
    }

    /**
     * Returns the logout paths
     *
     * @param identityProviderConfiguration {@link IdentityProviderConfiguration}
     * @return String[]
     */
    public String[] getLogoutPathArray(final IdentityProviderConfiguration identityProviderConfiguration) {

        final String logoutPathValues = this.samlConfigurationService.getConfigAsString(identityProviderConfiguration,
                SamlName.DOT_SAML_LOGOUT_PATH_VALUES);

        return UtilMethods.isSet(logoutPathValues)? logoutPathValues.split( "," ) : null;
    }

    /**
     * Determine if the path is Backend Admin, usually it is for /c && /admin or
     * if the path is a file or path, will check if the user has permission
     *
     * @param uri
     *            {@link String}
     * @param includePaths
     *            {@link String} array
     * @return boolean
     */
    protected boolean checkIncludePath(final String uri, final String... includePaths) {

        boolean include = false;

        // this is the backend uri test.
        for (final String includePath : includePaths) {

            Logger.debug(this, ()-> "Evaluating URI '" + uri + "' with pattern: " + includePath);

            include |= RegEX.contains(uri, includePath);
        }

        Logger.debug(this, "Incoming URI '" + uri + "', include? " + include);

        return include;
    }

    /**
     * This method checks if some path does not wants to be treatment by the
     * {@link SamlWebInterceptor} An example of exception might be the destroy.jsp, so
     * on.
     *
     * @param uri
     *            {@link String}
     * @param filterPaths
     *            {@link String} array
     * @return boolean
     */
    protected boolean checkAccessFilters(final String uri, final Host host,
                                         final HttpServletRequest request, final String... filterPaths) {

        // filter it if it is an asset
        boolean filter = this.isFile(uri, host, WebAPILocator.getLanguageWebAPI().getLanguage(request).getId());

        if (null != filterPaths) {
            for (String filterPath : filterPaths) {
                filter |= uri.contains(filterPath);
            }
        }

        return filter;
    }

    private boolean isFile(final String uri, final Host host, final long languageId) {

        if (CMSFilter.IAm.FILE != this.cmsUrlUtil.resolveResourceType(null, uri, host, languageId)._1()) {

            final String uriWithoutQueryString = this.cmsUrlUtil.getUriWithoutQueryString(uri.toLowerCase());
            return  uriWithoutQueryString.endsWith(".jpg")  ||
                    uriWithoutQueryString.endsWith(".jpeg") ||
                    uriWithoutQueryString.endsWith(".png")  ||
                    uriWithoutQueryString.endsWith(".gif")  ||
                    uriWithoutQueryString.endsWith(".css")  ||
                    uriWithoutQueryString.endsWith(".js")   ||
                    uriWithoutQueryString.endsWith(".js.map")         ||
                    uriWithoutQueryString.endsWith("manifest.json")   ||
                    uriWithoutQueryString.endsWith(".ttf");
        }

        return true;
    }

    public  String[] getAccessFilterArray(final IdentityProviderConfiguration identityProviderConfiguration) {

        final String accessFilterValues = this.samlConfigurationService.getConfigAsString(
                identityProviderConfiguration, SamlName.DOT_SAML_ACCESS_FILTER_VALUES);

        return UtilMethods.isSet(accessFilterValues)?
                accessFilterValues.split(",") : null;
    }

} // E:O:F:SamlWebInterceptor.
