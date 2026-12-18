package com.dotcms.filters.interceptor.dotcms;

import com.dotcms.filters.interceptor.Result;
import com.dotcms.filters.interceptor.WebInterceptor;
import com.dotcms.security.ContentSecurityPolicyUtil;
import com.google.common.annotations.VisibleForTesting;
import com.dotcms.util.HttpRequestDataUtil;
import com.dotcms.util.SecurityUtils;
import com.dotmarketing.business.web.UserWebAPI;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.SecurityLogger;
import com.dotmarketing.util.WebKeys;
import java.io.IOException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

/**
 * Interceptor created to intercept requests to internal paths that required authentication.
 *
 * <p>Open access to internal web folders opens the door for XSS attacks.</p>
 * @author Jonathan Gamba 9/12/18
 */
public class DefaultBackEndLoginRequiredWebInterceptor implements WebInterceptor {

    private static final String ALLOWED_SUB_PATHS_WITHOUT_AUTHENTICATION = "ALLOWED_SUB_PATHS_WITHOUT_AUTHENTICATION";
    private static final String AUTHENTICATION_REQUIRED_PATHS = "AUTHENTICATION_REQUIRED_PATHS";

    private static final String DEFAULT_ALLOWED_SUB_PATHS = "/html/js/dojo,"
            + "/html/images/backgrounds,/html/images/persona,"
            + "/html/portal/login.jsp,"
            + "/DotAjaxDirector/com.dotcms.publisher.ajax.RemotePublishAjaxAction/cmd/,"
            + "/DotAjaxDirector/com.dotmarketing.sitesearch.ajax.SiteSearchAjaxAction/cmd/";
    private static String[] ALLOWED_SUB_PATHS;

    // \A -> The beginning of the input
    // All paths needs to be in lower case as the URI is lowercase before to be evaluated
    // (/|$) -> a servlet mapped as /name/* also answers the bare /name
    private static final String DEFAULT_REQUIRED_URLS = "\\A/html/,\\A/c(/|$),\\A/servlets/," +
            "\\A/categoriesservlet(/|$),\\A/dwr(/|$),\\A/dotajaxdirector," +
            "\\A/dotscheduledjobs,\\A/dotadmin/#/c/,\\A/edit/," +
            "\\A/dotadmin/c/,\\A/servlet/";

    private static final String BACK_END_LOGIN_PATH = "/dotAdmin/";

    private UserWebAPI userWebAPI;

    public DefaultBackEndLoginRequiredWebInterceptor() {
        this(WebAPILocator.getUserWebAPI());
    }

    @VisibleForTesting
    protected DefaultBackEndLoginRequiredWebInterceptor(final UserWebAPI userWebAPI) {
        this.userWebAPI = userWebAPI;
    }

    @Override
    public String[] getFilters() {
        final String loginRequiredPaths = Config
                .getStringProperty(AUTHENTICATION_REQUIRED_PATHS, DEFAULT_REQUIRED_URLS);
        return loginRequiredPaths.split(",");
    }

    @Override
    public void init() {

        //Set the list of allowed paths without authentication
        final String allowedPaths = Config
                .getStringProperty(ALLOWED_SUB_PATHS_WITHOUT_AUTHENTICATION,
                        DEFAULT_ALLOWED_SUB_PATHS);
        ALLOWED_SUB_PATHS = allowedPaths.split(",");
    }

    /**
     * Stops the chain with a 401 page when the request is not logged in to the back end, unless
     * the path the container dispatches to starts with one of the allowed public sub-paths. The
     * allow-list is matched against the dispatched path rather than the raw request URI, so a raw
     * path that begins with a public prefix but resolves elsewhere is still checked. A request for
     * the bare back-end entry point ({@code /c} or {@code /c/}) is redirected to the back-end login
     * instead of getting the 401 page, so login integrations that start from that page still run.
     *
     * @param request the incoming request
     * @param response the response, written to when the request is refused
     * @return {@link Result#NEXT} to continue, or {@link Result#SKIP_NO_CHAIN} when refused
     * @throws IOException if the 401 page cannot be written
     */
    @Override
    public Result intercept(final HttpServletRequest request, HttpServletResponse response)
            throws IOException {

        Result result = Result.NEXT;

        boolean requiresAuthentication = true;

        //Verify if the requested url requires authentication
        final String requestedURI = request.getRequestURI();
        final String dispatchPath = HttpRequestDataUtil.getDispatchPath(request);
        if (null != dispatchPath) {
            for (final String allowedSubPath : ALLOWED_SUB_PATHS) {

                if (dispatchPath.toLowerCase().startsWith(allowedSubPath.toLowerCase())) {
                    requiresAuthentication = false;
                    break;
                }
            }
        }

        if (requiresAuthentication) {

            boolean isLoggedToBackend = false;
            try {
                isLoggedToBackend = this.userWebAPI.isLoggedToBackend(request);
            } catch (Exception e) {
                //Do nothing...
                Logger.warn(this.getClass(), e.getMessage(), e);
            }

            // if we are not logged in...
            if (!isLoggedToBackend) {

                final String queryStringToAppend =
                        null != request.getQueryString() ? "?" + request.getQueryString() : "";
                final String completeRequestedURL = requestedURI + queryStringToAppend;

                SecurityLogger.logInfo(this.getClass(),
                        "LoginRequiredFilter for requested url: " + completeRequestedURL);

                final HttpSession session = request.getSession(false);
                if (null != session) {
                    session.setAttribute(WebKeys.REDIRECT_AFTER_LOGIN, SecurityUtils
                            .stripReferer(request, completeRequestedURL));
                }
                if (isBareBackEndEntryPoint(dispatchPath)) {
                    // nothing under /c is served; send the user to the back-end login instead
                    response.sendRedirect(request.getContextPath() + BACK_END_LOGIN_PATH);
                    return Result.SKIP_NO_CHAIN;
                }

                // every path guarded here is back-end and the body is dotCMS's own page
                ContentSecurityPolicyUtil.addBackendHeader(response);
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("text/html");
                response.getWriter().print(unauthorizedHtmlResponse());

                result = Result.SKIP_NO_CHAIN; // needs to stop the filter chain.
            }
        }

        return result; // if it is log in, continue!
    }

    /**
     * Tells whether the dispatched path is the bare back-end entry point, {@code /c} or
     * {@code /c/}. The container has already decoded the path, resolved dot segments, merged
     * repeated slashes and removed path parameters, so spellings such as {@code //c} or
     * {@code /c;jsessionid=1} arrive here as {@code /c}. The match is case-sensitive, like the
     * {@code /c/*} servlet mapping.
     *
     * @param dispatchPath the path the container dispatches to, may be null
     * @return true only for exactly {@code /c} or {@code /c/}
     */
    private static boolean isBareBackEndEntryPoint(final String dispatchPath) {
        return "/c".equals(dispatchPath) || "/c/".equals(dispatchPath);
    }

    /**
     * HTML response that will be mainly use for angular in order to identify we have a 401.
     * Basically from angular there is not a simpler way to identify the status of the requested URL
     * by an iframe but angular can check things like the title of the iframe and handle according
     * to that.
     */
    private String unauthorizedHtmlResponse() {

        return ""
                + "<html>\n"
                + " <head>\n"
                + "     <title>401</title>\n"
                + " </head>\n"
                + " <body>"
                + "     <h1>401 / Unauthorized</h1>\n"
                + "     <p>This server could not verify that you are authorized to access the URL "
                + "     requested. Either you supplied the wrong credentials (e.g., bad password), "
                + "     or your browser doesn't understand how to supply the credentials required.</p>\n"
                + " </body>\n"
                + "</html>";
    }

}