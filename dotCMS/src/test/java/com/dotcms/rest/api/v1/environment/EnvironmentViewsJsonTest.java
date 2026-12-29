package com.dotcms.rest.api.v1.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The JSON the Publishing Environments dialog reads from {@code GET /api/v1/environments} and
 * {@code GET /api/v1/environments/{id}/endpoints/_status}. The frontend binds to these exact field
 * names, so the views must keep them whatever type backs them.
 */
class EnvironmentViewsJsonTest {

    private final ObjectMapper mapper = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();

    /**
     * Given: a listing with one environment, one user who can send and one endpoint
     * When:  it is written as JSON
     * Then:  every object carries the field names the dialog reads, nulls included.
     */
    @Test
    void listing_keepsTheFieldNamesTheDialogReads() throws Exception {
        final EnvironmentsListingView listing = EnvironmentsListingView.builder()
                .canRequestToken(true)
                .environments(List.of(EnvironmentManagementView.builder()
                        .id("env-1")
                        .name("Prod")
                        .pushMode("PUSH_TO_ONE")
                        .whoCanSend(List.of(WhoCanSendView.builder().id("role-1").name("Ana").type("USER").build()))
                        .endpoints(List.of(EndpointManagementView.builder()
                                .id("ep-1")
                                .name("receiver")
                                .protocol("https")
                                .address("receiver.example.com")
                                .port("443")
                                .enabled(true)
                                .hasKey(true)
                                .build()))
                        .build()))
                .build();

        final JsonNode json = mapper.readTree(mapper.writeValueAsString(listing));

        assertEquals(Set.of("canRequestToken", "environments"), names(json));
        final JsonNode environment = json.get("environments").get(0);
        assertEquals(Set.of("id", "name", "pushMode", "whoCanSend", "endpoints"), names(environment));
        assertEquals(Set.of("id", "name", "type"), names(environment.get("whoCanSend").get(0)));
        final JsonNode endpoint = environment.get("endpoints").get(0);
        assertEquals(Set.of("id", "name", "protocol", "address", "port", "enabled", "hasKey", "properties"),
                names(endpoint));
        assertTrue(endpoint.get("hasKey").asBoolean());
        assertTrue(endpoint.get("properties").isNull());
        assertEquals(listing, mapper.readValue(mapper.writeValueAsString(listing), EnvironmentsListingView.class));
    }

    /**
     * Given: the status of an endpoint whose receiver refused the key
     * When:  it is written as JSON
     * Then:  it carries the field names the Status column reads.
     */
    @Test
    void status_keepsTheFieldNamesTheStatusColumnReads() throws Exception {
        final EndpointStatusView status = EndpointStatusView.builder()
                .endpointId("ep-1").status("FAILED").reason("TOKEN_INVALID").checkedAt("2026-12-15T00:00:00Z")
                .build();

        final JsonNode json = mapper.readTree(mapper.writeValueAsString(status));

        assertEquals(Set.of("endpointId", "status", "reason", "checkedAt"), names(json));
        assertEquals("TOKEN_INVALID", json.get("reason").asText());
        assertEquals(status, mapper.readValue(mapper.writeValueAsString(status), EndpointStatusView.class));
    }

    /**
     * Given: each REST view of the Publishing Environments API
     * When:  its type is inspected
     * Then:  it is a Java record, as REST_API_PATTERNS asks of new views.
     */
    @ParameterizedTest
    @ValueSource(classes = {EndpointManagementView.class, EndpointStatusView.class,
            EnvironmentManagementView.class, EnvironmentsListingView.class, WhoCanSendView.class})
    void views_areRecords(final Class<?> view) {
        assertTrue(view.isRecord(), view.getSimpleName() + " is a record");
    }

    private static Set<String> names(final JsonNode node) {
        final Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
