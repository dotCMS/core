package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.metrics.MetricPeriod;
import com.dotcms.observability.metrics.MetricState;
import com.dotcms.observability.metrics.MetricUnit;
import com.dotcms.observability.metrics.MetricsCollection;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.Test;

/**
 * Checks the JSON shape of the metrics answer, which the portlet and the API documentation read as
 * ISO-8601 date-time strings, the same as the health answer.
 */
public class MetricsViewJsonTest {

    private static final ObjectMapper MAPPER = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();

    /**
     * Given Scenario: a metrics answer with a figure taken from a health check.
     * Expected Result: generatedAt and the figure's asOf are ISO-8601 strings, not epoch numbers.
     */
    @Test
    public void testMetricsView_ShouldSendTimesAsIsoStrings() {
        final Instant generatedAt = Instant.parse("2026-12-17T19:40:24Z");
        final Instant asOf = Instant.parse("2026-12-17T19:40:00Z");
        final MetricView figure = new MetricView("search.reachable", false, MetricState.OK, null, "GREEN",
                MetricUnit.STATE, MetricPeriod.AS_OF_CHECK, null, asOf);
        final MetricsView view = new MetricsView(new NodeView("a1b2c3d4", "dotcms-node-1"), generatedAt,
                MetricsCollection.ENABLED, false, List.of(figure));

        final JsonNode json = MAPPER.valueToTree(view);

        assertTrue(json.get("generatedAt").isTextual());
        assertEquals("2026-12-17T19:40:24Z", json.get("generatedAt").asText());
        final JsonNode metric = json.get("metrics").get(0);
        assertTrue(metric.get("asOf").isTextual());
        assertEquals("2026-12-17T19:40:00Z", metric.get("asOf").asText());
    }

    /**
     * Given Scenario: a figure that does not come from a health check.
     * Expected Result: its asOf is JSON null.
     */
    @Test
    public void testMetricView_WithoutAsOf_ShouldSendNull() {
        final MetricView figure = new MetricView("http.requests.perMinute", true, MetricState.NOT_REPORTED, null,
                null, MetricUnit.PER_MINUTE, MetricPeriod.LAST_INTERVAL, null, null);

        assertTrue(MAPPER.valueToTree(figure).get("asOf").isNull());
    }
}
