package com.dotcms.rest.api;

import com.dotcms.inference.rest.ChatCompletionsResource;
import com.dotcms.inference.rest.EmbeddingsResource;
import com.dotcms.inference.rest.ImagesResource;
import com.dotcms.inference.rest.ModelsResource;
import com.dotcms.rest.annotation.NoCors;
import com.dotcms.mock.request.DotCMSMockRequest;
import com.dotcms.mock.response.DotCMSMockResponse;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.servlet.ServletContainer;
import org.junit.Test;

import javax.servlet.ServletConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.ws.rs.GET;
import javax.ws.rs.HttpMethod;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
        final RecordingResponse response = send(HttpMethod.OPTIONS, "/opted-out/action");

        assertEquals(200, response.getStatus());
        assertNull("A preflight to a @NoCors resource must not be told cross-origin is allowed",
                response.getHeader(ALLOW_ORIGIN));
    }

    /**
     * Given a resource annotated {@link NoCors}
     * When the request itself arrives
     * Then it carries no cross-origin headers, as before
     */
    @Test
    public void test_requestToOptedOutResource_getsNoCorsHeaders() {
        final RecordingResponse response = send(HttpMethod.GET, "/opted-out/action");

        assertEquals(200, response.getStatus());
        assertNull(response.getHeader(ALLOW_ORIGIN));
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
                .getHeader(ALLOW_ORIGIN));
        assertEquals("*", send(HttpMethod.GET, "/ordinary/action")
                .getHeader(ALLOW_ORIGIN));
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
     * two test resources and the CORS filter, served by Jersey's own servlet container as dotCMS
     * serves its REST API.
     *
     * @param method the HTTP method
     * @param path   the request path
     * @return the response as the servlet container received it, after every response filter ran
     */
    private static RecordingResponse send(final String method, final String path) {
        final ServletContainer container = new ServletContainer(
                new ResourceConfig(OrdinaryEndpoint.class, OptedOutEndpoint.class)
                        .register(new DefaultHeadersCorsFilter()));
        final DotCMSMockRequest request = new DotCMSMockRequest() {
            @Override
            public String getContextPath() {
                return "";
            }
        };
        request.setMethod(method);
        request.setServerName("localhost");
        request.setRequestURI(path);
        request.setRequestURL(new StringBuffer("http://localhost" + path));
        request.setServletPath("");
        request.setContent("");
        request.addHeader("Origin", "https://other-origin.example");
        if (HttpMethod.OPTIONS.equals(method)) {
            request.addHeader("Access-Control-Request-Method", HttpMethod.GET);
        }
        final RecordingResponse response = new RecordingResponse();
        try {
            container.init(servletConfig());
            try {
                container.service(request, response);
            } finally {
                container.destroy();
            }
        } catch (final ServletException | IOException e) {
            throw new IllegalStateException("The in-memory request failed", e);
        }
        return response;
    }

    /**
     * @return the configuration of a servlet with no init parameters, in a context with none
     */
    private static ServletConfig servletConfig() {
        final ServletContext context = mock(ServletContext.class);
        when(context.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        final ServletConfig config = mock(ServletConfig.class);
        when(config.getServletContext()).thenReturn(context);
        when(config.getInitParameterNames()).thenReturn(Collections.emptyEnumeration());
        return config;
    }

    /** Plays the servlet container: keeps the status and the headers Jersey sets. */
    private static final class RecordingResponse extends DotCMSMockResponse {

        private final Map<String, String> headers = new HashMap<>();
        private int status;

        /**
         * @param status the status Jersey sets
         */
        @Override
        public void setStatus(final int status) {
            this.status = status;
        }

        /**
         * @param status the status Jersey sets
         * @param reason ignored
         */
        @Override
        public void setStatus(final int status, final String reason) {
            this.status = status;
        }

        /**
         * @return the status Jersey set
         */
        @Override
        public int getStatus() {
            return status;
        }

        /**
         * @param name  the header name
         * @param value its value
         */
        @Override
        public void setHeader(final String name, final String value) {
            headers.put(name, value);
        }

        /**
         * @param name  the header name
         * @param value its value
         */
        @Override
        public void addHeader(final String name, final String value) {
            headers.put(name, value);
        }

        /**
         * @param name the header name
         * @return whether Jersey set it
         */
        @Override
        public boolean containsHeader(final String name) {
            return headers.containsKey(name);
        }

        /**
         * @param name the header name
         * @return the value Jersey set, or null when it set none
         */
        @Override
        public String getHeader(final String name) {
            return headers.get(name);
        }
    }
}
