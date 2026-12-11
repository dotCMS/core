package com.dotcms.rendering.velocity.events;

import com.dotcms.content.index.domain.ContentSearchResults;
import com.dotmarketing.util.Logger;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.app.event.InvalidReferenceEventHandler;
import org.apache.velocity.context.Context;
import org.apache.velocity.util.introspection.Info;

/**
 * Warns when a template reads a member of a search result that the result does not have.
 *
 * <p>Templates written for Elasticsearch call {@code $estool.esSearch} / {@code $estool.esRaw}. From
 * Phase 2 of the OpenSearch migration those calls are answered by the vendor-neutral search types,
 * which keep the Elasticsearch member names templates use, but not every one of them. A member left
 * out renders the way Velocity renders any unresolved reference (its text, or nothing with
 * {@code $!}), silently. This handler makes that visible in the log: it names the member, the type,
 * the template, the line and the page, so the template can be fixed (#38914).</p>
 *
 * <p>It never changes the output: it always answers {@code null}, which is what Velocity does with
 * no handler. It only looks at the neutral search types, so every other unresolved reference in
 * every other template is left alone. A member that exists but returns {@code null} is not
 * reported, nor is a missing key in a map (an aggregation name a template asks for that the query
 * did not declare is not a migration problem). It logs neither the query nor the request's query
 * string. Each member, template and line is warned at most once per interval.</p>
 *
 * <p>Registered with {@code eventhandler.invalidreferences.class} in {@code system.properties}.</p>
 */
public class SearchResultInvalidReferenceHandler implements InvalidReferenceEventHandler {

    /**
     * Fixed prefix of every warning, so support can find the affected pages with
     * {@code grep '\[VTL-COMPAT\]'}. Part of the contract with the migration docs: do not change it.
     */
    public static final String LOG_PREFIX = "[VTL-COMPAT]";

    /** How often, at most, the same member on the same template line is warned about. */
    private static final int WARNING_INTERVAL_MILLIS = 5 * 60 * 1000;

    private static final String NEUTRAL_SEARCH_PACKAGE = "com.dotcms.content.index.domain";

    /**
     * Called when a property ({@code $obj.member}) does not resolve or resolves to {@code null}.
     *
     * @return always {@code null}, so Velocity renders the reference as it would without a handler
     */
    @Override
    public Object invalidGetMethod(final Context context, final String reference, final Object object,
            final String property, final Info info) {
        if (isNeutralSearchResult(object) && !(object instanceof Map) && !hasProperty(object.getClass(), property)) {
            warn(context, object, property, info);
        }
        return null;
    }

    /**
     * Called when a {@code #set} target cannot be set. Not about search results.
     *
     * @return always {@code false}: no change to the default logging
     */
    @Override
    public boolean invalidSetMethod(final Context context, final String leftreference,
            final String rightreference, final Info info) {
        return false;
    }

    /**
     * Called when a method call ({@code $obj.method()}) does not resolve.
     *
     * @return always {@code null}, so Velocity renders the reference as it would without a handler
     */
    @Override
    public Object invalidMethod(final Context context, final String reference, final Object object,
            final String method, final Info info) {
        if (isNeutralSearchResult(object) && !hasMethod(object.getClass(), method)) {
            warn(context, object, method + "()", info);
        }
        return null;
    }

    /** Whether {@code object} is one of the neutral search types templates get from the search tools. */
    private static boolean isNeutralSearchResult(final Object object) {
        if (object == null) {
            return false;
        }
        if (object instanceof ContentSearchResults) {
            return true;
        }
        final Package pkg = object.getClass().getPackage();
        return pkg != null && NEUTRAL_SEARCH_PACKAGE.equals(pkg.getName());
    }

    /**
     * Whether Velocity could have read {@code property} as a bean property of {@code type}: a
     * {@code getX()}, {@code getx()} or {@code isX()} method. A bare {@code x()} accessor does not
     * count, because Velocity's property syntax cannot call it.
     */
    private static boolean hasProperty(final Class<?> type, final String property) {
        if (property == null || property.isEmpty()) {
            return false;
        }
        final String capitalized = property.substring(0, 1).toUpperCase(Locale.ROOT) + property.substring(1);
        for (final Method method : type.getMethods()) {
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            final String name = method.getName();
            if (name.equals("get" + capitalized) || name.equals("get" + property)
                    || name.equals("is" + capitalized)) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code type} has a public method named {@code methodName}, whatever its arguments. */
    private static boolean hasMethod(final Class<?> type, final String methodName) {
        for (final Method method : type.getMethods()) {
            if (method.getName().equals(methodName)) {
                return true;
            }
        }
        return false;
    }

    private static void warn(final Context context, final Object object, final String member, final Info info) {
        final String template = info == null ? "unknown template" : info.getTemplateName();
        final int line = info == null ? -1 : info.getLine();
        final String type = object.getClass().getSimpleName();
        final String key = "search-result-member:" + type + "." + member + "@" + template + ":" + line;
        final String message = String.format(LOG_PREFIX + " Template %s, line %d%s reads '%s' on %s, which the search "
                        + "result does not have, so it renders as an unresolved reference. This is "
                        + "usually an Elasticsearch-only member of $estool.esSearch()/$estool.esRaw() "
                        + "that the OpenSearch-compatible result does not cover: rewrite that part "
                        + "of the template.",
                template, line, pageOf(context), member, type);
        Logger.warnEvery(SearchResultInvalidReferenceHandler.class, key, message, WARNING_INTERVAL_MILLIS);
    }

    /**
     * The page path being rendered, or nothing when there is no request. Neither the query string nor
     * the path parameters are kept: on Tomcat the session id can travel as {@code ;jsessionid=...}.
     */
    private static String pageOf(final Context context) {
        final Object request = context == null ? null : context.get("request");
        if (request instanceof HttpServletRequest) {
            final String uri = ((HttpServletRequest) request).getRequestURI();
            final String path = uri == null ? null : uri.split(";", 2)[0];
            if (path != null && !path.isEmpty()) {
                return " (page " + path + ")";
            }
        }
        return "";
    }
}
