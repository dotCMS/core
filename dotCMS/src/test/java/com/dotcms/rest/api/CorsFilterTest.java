package com.dotcms.rest.api;

import com.dotcms.inference.rest.ChatCompletionsResource;
import com.dotcms.inference.rest.EmbeddingsResource;
import com.dotcms.inference.rest.ImagesResource;
import com.dotcms.inference.rest.ModelsResource;
import com.dotcms.rest.annotation.NoCors;
import org.glassfish.jersey.internal.MapPropertiesDelegate;
import org.glassfish.jersey.server.ApplicationHandler;
import org.glassfish.jersey.server.ContainerRequest;
import org.glassfish.jersey.server.ContainerResponse;
import org.glassfish.jersey.server.ResourceConfig;
import org.junit.Test;

import javax.ws.rs.GET;
import javax.ws.rs.HttpMethod;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import java.net.URI;
import java.util.List;
import java.util.concurrent.ExecutionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Covers the {@link NoCors} opt-out, which is the only thing standing between the
 * {@code /api/inference/v1} family and the cross-origin headers dotCMS emits by default.
 *
 * <p>Worth its own test because the gap it closes is invisible: {@code api.cors.default.*} ships
 * enabled, so a resource that says nothing is served {@code Access-Control-Allow-Origin: *} and
 * nothing in the resource's own code hints at it. A regression here would not fail any of this
 * family's other tests — they call the resource methods directly and never reach a response
 * filter — and would quietly tell browsers that a page on another origin may call the family,
 * with a long-lived bearer token or with a logged-in user's session.</p>
 */
public class CorsFilterTest {

    /** A resource that has said nothing about CORS, as most of dotCMS has. */
    private static class OrdinaryResource {
    }

    @NoCors
    private static class OptedOutResource {
    }

    /**
     * Given each resource of the inference family
     * When the CORS filter decides whether to add its headers
     * Then every one of them is exempt
     *
     * <p>Asserted per class rather than on one of them: the annotation is applied by hand
     * to each resource, so a fifth operation added later without it is exactly the mistake this
     * catches, and testing a single representative would not.</p>
     */
    @Test
    public void test_everyInferenceResource_optsOutOfCors() {
        final CorsFilter filter = new CorsFilter();

        for (final Object resource : new Object[]{
                new ChatCompletionsResource(),
                new EmbeddingsResource(),
                new ImagesResource(),
                new ModelsResource()}) {
            assertTrue(resource.getClass().getSimpleName()
                            + " must not receive cross-origin headers: it accepts a long-lived "
                            + "bearer token and the dotCMS session, and advertising CORS would let "
                            + "another origin's page use either",
                    filter.optsOutOfCors(resource));
        }
    }

    /**
     * Given a resource that has not opted out, and the unmatched case
     * When the CORS filter decides
     * Then the opt-out does not apply, so dotCMS's default behaviour is untouched
     *
     * <p>The other half of that guarantee, and the one that keeps this change additive: the
     * exemption has to be something a resource asks for, not something the filter now does to
     * everyone. A null stands in for a request that matched no resource, which the filter already
     * tolerates.</p>
     */
    @Test
    public void test_resourcesThatDidNotOptOut_areUnaffected() {
        final CorsFilter filter = new CorsFilter();

        assertFalse("A resource that never asked to be exempt must keep dotCMS's default "
                + "cross-origin behaviour", filter.optsOutOfCors(new OrdinaryResource()));
        assertFalse("An unmatched request must not blow up the filter",
                filter.optsOutOfCors(null));
        assertTrue(filter.optsOutOfCors(new OptedOutResource()));
    }

    /**
     * Given a resource annotated {@link NoCors}
     * When a browser sends the cross-origin preflight for one of its paths
     * Then the preflight answer carries no cross-origin headers either
     *
     * <p>The preflight is not answered by the resource: Jersey generates an {@code OPTIONS} method
     * for every path that has none, and the object that serves it is a Jersey class, not the
     * annotated resource. Checking only the matched resource instance therefore let the default
     * {@code Access-Control-*} headers out on the preflight, telling a browser on another origin
     * that the real request is welcome. Runs through a real Jersey application so the generated
     * {@code OPTIONS} method is the one under test.</p>
     */
    @Test
    public void test_preflightToOptedOutResource_getsNoCorsHeaders() {
        final ContainerResponse response = send(HttpMethod.OPTIONS, "/opted-out/action");

        assertEquals(200, response.getStatus());
        assertNull("A preflight to a @NoCors resource must not be told cross-origin is allowed",
                response.getHeaderString(ALLOW_ORIGIN));
    }

    /**
     * Given a resource annotated {@link NoCors}
     * When the request itself arrives
     * Then it carries no cross-origin headers, as before
     */
    @Test
    public void test_requestToOptedOutResource_getsNoCorsHeaders() {
        final ContainerResponse response = send(HttpMethod.GET, "/opted-out/action");

        assertEquals(200, response.getStatus());
        assertNull(response.getHeaderString(ALLOW_ORIGIN));
    }

    /**
     * Given a resource that has said nothing about CORS
     * When a browser sends the preflight, and then the request
     * Then both carry dotCMS's default cross-origin headers, unchanged
     *
     * <p>Keeps the preflight fix additive: only resources that asked to be exempt lose their
     * headers.</p>
     */
    @Test
    public void test_preflightAndRequestToOrdinaryResource_keepCorsHeaders() {
        assertEquals("*", send(HttpMethod.OPTIONS, "/ordinary/action")
                .getHeaderString(ALLOW_ORIGIN));
        assertEquals("*", send(HttpMethod.GET, "/ordinary/action")
                .getHeaderString(ALLOW_ORIGIN));
    }

    private static final String ALLOW_ORIGIN = "Access-Control-Allow-Origin";

    /** Served the way most of dotCMS is: no opinion about CORS. */
    @Path("/ordinary")
    public static class OrdinaryEndpoint {

        /**
         * @return a fixed body
         */
        @GET
        @Path("/action")
        @Produces(MediaType.TEXT_PLAIN)
        public String action() {
            return "ordinary";
        }
    }

    /** Opted out of cross-origin headers, like the inference family. */
    @NoCors
    @Path("/opted-out")
    public static class OptedOutEndpoint {

        /**
         * @return a fixed body
         */
        @GET
        @Path("/action")
        @Produces(MediaType.TEXT_PLAIN)
        public String action() {
            return "opted-out";
        }
    }

    /**
     * The production filter with its configuration replaced by the shipped default, so the test
     * does not depend on {@code api.cors.*} properties being loaded.
     */
    private static final class DefaultHeadersCorsFilter extends CorsFilter {

        /**
         * @param mapping ignored: every resource gets the same headers
         * @return the default {@code Access-Control-Allow-Origin: *}
         */
        @Override
        protected List<String[]> getHeaders(final String mapping) {
            return List.<String[]>of(new String[]{ALLOW_ORIGIN, "*"});
        }
    }

    /**
     * Sends one request from another origin through an in-memory Jersey application holding the
     * two test resources and the CORS filter.
     *
     * @param method the HTTP method
     * @param path   the request path
     * @return the response Jersey produced, after every response filter ran
     */
    private static ContainerResponse send(final String method, final String path) {
        final ApplicationHandler application = new ApplicationHandler(
                new ResourceConfig(OrdinaryEndpoint.class, OptedOutEndpoint.class)
                        .register(new DefaultHeadersCorsFilter()));
        final ContainerRequest request = new ContainerRequest(
                URI.create("http://localhost/"),
                URI.create("http://localhost" + path),
                method,
                null,
                new MapPropertiesDelegate(),
                application.getConfiguration());
        request.header("Origin", "https://other-origin.example");
        if (HttpMethod.OPTIONS.equals(method)) {
            request.header("Access-Control-Request-Method", HttpMethod.GET);
        }
        try {
            return application.apply(request).get();
        } catch (final InterruptedException | ExecutionException e) {
            throw new IllegalStateException("The in-memory request failed", e);
        }
    }
}
