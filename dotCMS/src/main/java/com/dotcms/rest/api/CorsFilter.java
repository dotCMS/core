package com.dotcms.rest.api;

import io.vavr.Lazy;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.ws.rs.container.ContainerRequestContext;
import javax.ws.rs.container.ContainerResponseContext;
import javax.ws.rs.container.ContainerResponseFilter;
import javax.ws.rs.core.MultivaluedMap;
import com.dotmarketing.util.Config;
import com.dotcms.rest.annotation.NoCors;
import com.dotmarketing.util.Logger;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import javax.ws.rs.ext.Provider;
import org.glassfish.jersey.server.ExtendedUriInfo;
import org.glassfish.jersey.server.model.Resource;


/**
 * @author Geoff M. Granum
 */
@Provider
public class CorsFilter implements ContainerResponseFilter {


    final public static String CORS_PREFIX = "api.cors";
    final public static String CORS_DEFAULT = "default";
    final private Lazy<Map<String, List<String[]>>> headerMap = Lazy.of(this::loadHeaders);

    Map<String, List<String[]>> loadHeaders() {
        Map<String, List<String[]>> loadingMap  = new HashMap<>();
        final List<String> props = Config.subsetContainsAsList(CORS_PREFIX);
        props.forEach(key -> {
            final String convertedKeyToEnvKey = Config.envKey(key);
            final String[] splitter = convertedKeyToEnvKey.split("_", 5);
            final String mapping = splitter[3].toLowerCase();
            final String header = fixHeaderCase(splitter[4]);
            List<String[]> keys = loadingMap.getOrDefault(mapping,  new ArrayList<>());

            keys.add(new String[] {header, Config.getStringProperty(key, "")});

            loadingMap.put(mapping, keys);

        });
        return ImmutableMap.copyOf(loadingMap);
    }







    /**
     * Adds the configured cross-origin headers to a REST response, unless the resource serving
     * the path has opted out with {@link NoCors}. The opt-out covers the browser's preflight as
     * well as the request itself. Headers a resource already set are left alone.
     *
     * @param requestContext  the request being answered
     * @param responseContext the response the headers are added to
     * @throws IOException never; required by the interface
     */
    @Override
    public void filter(ContainerRequestContext requestContext, ContainerResponseContext responseContext) throws IOException {
        final MultivaluedMap<String, Object> headers = responseContext.getHeaders();
        String resource = "unknown";
        Object matched = null;
        try{
            matched = requestContext.getUriInfo().getMatchedResources().get(0);
            resource = matched.getClass().getSimpleName().toLowerCase();
        }catch(Exception e) {
            Logger.debug(this.getClass(), () -> e.getMessage());
        }
        // A resource can decline cross-origin support outright. Checked before the mapping lookup
        // because the default mapping applies to everything that has no mapping of its own, so
        // "emit nothing" is not something the configuration can express.
        if (optsOutOfCors(matched) || matchedPathOptsOutOfCors(requestContext)) {
            return;
        }
        getHeaders(resource)
            .stream()
            .forEach(entry-> {
                List<Object> vals = new ArrayList<>();
                vals.add(entry[1]);
                headers.putIfAbsent(entry[0], vals);
            });
            

    }


    /**
     * Answers whether the matched resource has declined cross-origin headers.
     *
     * @param matchedResource the resource instance this request matched, or null when unknown
     * @return whether the resource is annotated {@link NoCors}
     */
    protected boolean optsOutOfCors(final Object matchedResource) {
        return matchedResource != null
                && matchedResource.getClass().isAnnotationPresent(NoCors.class);
    }

    /**
     * Answers whether a class serving the matched path has declined cross-origin headers, even
     * when the method that answered the request is not one of that class's own.
     *
     * <p>That is the case for a browser's preflight. Jersey answers {@code OPTIONS} with a method
     * it generates and adds to the path's resource model, so the object that served the request is
     * a Jersey class and {@link #optsOutOfCors(Object)} cannot see the annotation. The resource
     * model still lists the annotated class among the path's handlers, so it is read here, walking
     * up to the class-level path as well. If several classes share one path and any of them opted
     * out, the whole path is treated as opted out.</p>
     *
     * @param requestContext the request being answered
     * @return whether any handler class of the matched path, or of a path above it, is annotated
     *         {@link NoCors}
     */
    protected boolean matchedPathOptsOutOfCors(final ContainerRequestContext requestContext) {
        if (!(requestContext.getUriInfo() instanceof ExtendedUriInfo uriInfo)) {
            return false;
        }
        for (Resource resource = uriInfo.getMatchedModelResource(); resource != null;
                resource = resource.getParent()) {
            if (resource.getHandlerClasses().stream()
                    .anyMatch(handler -> handler.isAnnotationPresent(NoCors.class))) {
                return true;
            }
        }
        return false;
    }

    protected List<String[]> getHeaders(final String mapping) {
        List<String[]> corsHeaders = headerMap.get().containsKey(mapping) ? headerMap.get().get(mapping) : headerMap.get().get(CORS_DEFAULT);
        return corsHeaders != null ? corsHeaders : ImmutableList.of() ;

    }


    protected final String fixHeaderCase(String propertyName) {

        propertyName = propertyName.toLowerCase().replace("_","-");
        final StringWriter sw = new StringWriter();
        boolean upperCaseNextChar = true;
        for (final char c : propertyName.toCharArray()) {
            if(c==' ') {
                upperCaseNextChar = true;
            }
            else if (c == '-') {
                sw.append(c);
                upperCaseNextChar = true;
            } else {
                sw.append(upperCaseNextChar ? Character.toUpperCase(c) : Character.toLowerCase(c));
                upperCaseNextChar = false;
            }
        }
        return sw.toString();

    }


}
