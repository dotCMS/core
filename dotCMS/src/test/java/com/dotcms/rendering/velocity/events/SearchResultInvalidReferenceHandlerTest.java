package com.dotcms.rendering.velocity.events;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.domain.NeutralSearchFixtures;
import com.dotmarketing.util.Logger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.app.VelocityEngine;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The Velocity handler that warns when a template reads a member of a search result that does not
 * exist, typically an Elasticsearch member the neutral types do not cover (#38914, spec FR-014 and
 * FR-015). It registers the same way as the handlers already listed in {@code system.properties}.
 */
public class SearchResultInvalidReferenceHandlerTest {

    private static final String HANDLER = "com.dotcms.rendering.velocity.events.SearchResultInvalidReferenceHandler";

    private static VelocityEngine engineWithHandler() {
        final Properties props = new Properties();
        props.setProperty("eventhandler.invalidreferences.class", HANDLER);
        return NeutralSearchFixtures.newEngine(props);
    }

    /** One captured {@code Logger.warnEvery} call. */
    private record Warning(String key, String message) {
    }

    /** Renders {@code vtl} and returns the output plus every {@code Logger.warnEvery} call. */
    private static String renderCapturing(final VelocityEngine engine, final String template, final String vtl,
            final Map<String, Object> vars, final List<Warning> warnings) {
        try (MockedStatic<Logger> logger = mockStatic(Logger.class)) {
            logger.when(() -> Logger.warnEvery(any(Class.class), anyString(), anyString(), anyInt()))
                    .thenAnswer(inv -> {
                        warnings.add(new Warning(inv.getArgument(1), inv.getArgument(2)));
                        return null;
                    });
            return NeutralSearchFixtures.render(engine, template, vtl, vars);
        }
    }

    private static HttpServletRequest request(final String uri, final String queryString) {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getQueryString()).thenReturn(queryString);
        return request;
    }

    /**
     * Method to test: {@code SearchResultInvalidReferenceHandler.invalidGetMethod}
     * Given Scenario: a page template reads {@code $resp.profileResults}, which the neutral response
     *          does not have, once loud and once quiet ({@code $!}), with a query and a request
     *          carrying a query string in the context.
     * ExpectedResult: the render does not fail and prints what Velocity prints for any unresolved
     *          reference (the text, or nothing when quiet); a warning names the member, the type,
     *          the template, the line and the page path, and carries neither the query nor the
     *          request's query string.
     */
    @Test
    public void testInvalidGetMethod_WhenSearchResultMemberMissing_ShouldWarnWithLocation() {
        final List<Warning> warnings = new ArrayList<>();
        final String output = renderCapturing(engineWithHandler(), "legacy-page.vtl",
                "first: $resp.profileResults\nsecond: [$!resp.profileResults]",
                Map.of("resp", NeutralSearchFixtures.fullResponse(),
                        "q", "{\"query\":{\"term\":{\"secretfield\":\"secretvalue\"}}}",
                        "request", request("/products/list", "token=secretvalue")),
                warnings);

        assertEquals("first: $resp.profileResults\nsecond: []", output);
        assertFalse("expected a warning", warnings.isEmpty());
        final String message = warnings.get(0).message();
        assertTrue(message, message.contains("profileResults"));
        assertTrue(message, message.contains("ContentSearchResponse"));
        assertTrue(message, message.contains("legacy-page.vtl"));
        assertTrue(message, message.contains("line 1"));
        assertTrue(message, message.contains("/products/list"));
        assertTrue("the warning must start with the grep prefix: " + message,
                message.startsWith(SearchResultInvalidReferenceHandler.LOG_PREFIX + " "));
        assertEquals("[VTL-COMPAT]", SearchResultInvalidReferenceHandler.LOG_PREFIX);
        for (final Warning w : warnings) {
            assertFalse("the warning must not carry query text: " + w, w.toString().contains("secret"));
        }
    }

    /**
     * Method to test: {@code SearchResultInvalidReferenceHandler.invalidGetMethod}, the page path it logs.
     * Given Scenario: the request URI carries a path parameter with the session id, as Tomcat does
     *          when cookies are off: {@code /products/list;jsessionid=ABC123}.
     * ExpectedResult: the warning names the page as {@code /products/list} and never carries the
     *          session id.
     */
    @Test
    public void testInvalidGetMethod_WhenUriCarriesSessionId_ShouldLogPathWithoutIt() {
        final List<Warning> warnings = new ArrayList<>();
        renderCapturing(engineWithHandler(), "legacy-page.vtl", "$resp.profileResults",
                Map.of("resp", NeutralSearchFixtures.fullResponse(),
                        "request", request("/products/list;jsessionid=ABC123", null)),
                warnings);

        assertFalse("expected a warning", warnings.isEmpty());
        for (final Warning w : warnings) {
            assertFalse("the warning must not carry the session id: " + w, w.toString().contains("ABC123"));
            assertFalse("the warning must not carry path parameters: " + w, w.toString().contains("jsessionid"));
        }
        assertTrue(warnings.get(0).message(), warnings.get(0).message().contains("(page /products/list)"));
    }

    /**
     * Method to test: {@code SearchResultInvalidReferenceHandler.invalidGetMethod} on a member that
     * exists only as a record accessor without the {@code get} prefix.
     * Given Scenario: a template reads {@code $resp.aggregationTree}; the response has an
     *          {@code aggregationTree()} accessor but no {@code getAggregationTree()}, and Velocity's
     *          property syntax cannot call a bare accessor.
     * ExpectedResult: the reference renders unresolved and the handler warns about it.
     */
    @Test
    public void testInvalidGetMethod_WhenOnlyBareAccessorExists_ShouldWarn() {
        final List<Warning> warnings = new ArrayList<>();
        final String output = renderCapturing(engineWithHandler(), "legacy-page.vtl", "$resp.aggregationTree",
                Map.of("resp", NeutralSearchFixtures.fullResponse()), warnings);

        assertEquals("$resp.aggregationTree", output);
        assertFalse("expected a warning for a bare accessor Velocity cannot read", warnings.isEmpty());
        assertTrue(warnings.get(0).message(), warnings.get(0).message().contains("aggregationTree"));
    }

    /**
     * Method to test: {@code SearchResultInvalidReferenceHandler.invalidMethod}
     * Given Scenario: a template calls a method a neutral hit does not have:
     *          {@code $hit.getProfile()}.
     * ExpectedResult: the render does not fail and a warning names the method and the hit type.
     */
    @Test
    public void testInvalidMethod_WhenSearchResultMethodMissing_ShouldWarn() {
        final List<Warning> warnings = new ArrayList<>();
        renderCapturing(engineWithHandler(), "legacy-page.vtl", "$hit.getProfile()",
                Map.of("hit", NeutralSearchFixtures.fullHit()), warnings);

        assertFalse("expected a warning", warnings.isEmpty());
        assertTrue(warnings.get(0).message(), warnings.get(0).message().contains("getProfile"));
        assertTrue(warnings.get(0).message(), warnings.get(0).message().contains("SearchHit"));
    }

    /**
     * Method to test: the rate-limit key the handler passes to {@code Logger.warnEvery}.
     * Given Scenario: the same missing member read twice on one line, and once on another line.
     * ExpectedResult: the two reads on one line share a key (warned once per period), the other
     *          line gets its own key (every place that breaks is reported at least once).
     */
    @Test
    public void testWarningKey_ShouldBePerMemberTemplateAndLine() {
        final List<Warning> warnings = new ArrayList<>();
        renderCapturing(engineWithHandler(), "legacy-page.vtl",
                "$!resp.profileResults $!resp.profileResults\n$!resp.profileResults",
                Map.of("resp", NeutralSearchFixtures.fullResponse()), warnings);

        assertEquals(3, warnings.size());
        assertEquals(warnings.get(0).key(), warnings.get(1).key());
        assertNotEquals(warnings.get(0).key(), warnings.get(2).key());
    }

    /**
     * Method to test: the handler on objects that are not search results.
     * Given Scenario: unresolved references on a string and on a missing variable.
     * ExpectedResult: no warning: the handler stays out of every other template, and the output is
     *          what Velocity prints without it.
     */
    @Test
    public void testInvalidReference_WhenNotASearchResult_ShouldNotWarn() {
        final List<Warning> warnings = new ArrayList<>();
        final String output = renderCapturing(engineWithHandler(), "other.vtl",
                "$text.nosuch|$nosuchvar|$!nosuchvar.member",
                Map.of("text", "plain"), warnings);

        assertEquals("$text.nosuch|$nosuchvar|", output);
        assertTrue("no warning expected, got " + warnings, warnings.isEmpty());
    }
}
