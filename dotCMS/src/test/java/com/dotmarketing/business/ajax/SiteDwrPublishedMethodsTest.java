package com.dotmarketing.business.ajax;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link HostAjax}: loading one site by its identifier is served by the
 * {@code /v1/site/{siteId}} REST endpoint, not by DWR.
 */
class SiteDwrPublishedMethodsTest {

    /**
     * The legacy site selectors load the selected site from {@code /v1/site/{siteId}}. DWR
     * publishes every public method of the class, so the single-site lookup may not remain on it.
     */
    @Test
    void singleSiteLookupIsNotPublishedThroughDwr() {
        final Set<String> published = Arrays.stream(HostAjax.class.getMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
        assertFalse(published.contains("fetchByIdentity"),
                "the single-site lookup is still published by HostAjax");
    }
}
