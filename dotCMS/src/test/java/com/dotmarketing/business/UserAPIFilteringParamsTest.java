package com.dotmarketing.business;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Map;
import org.junit.Test;

/**
 * Tests how {@link UserAPI.FilteringParams.Builder#build(Map)} turns the account-status extra param into the
 * {@link UserAPI.FilteringParams#active()} flag that the users list query filters by.
 */
public class UserAPIFilteringParamsTest {

    private static UserAPI.FilteringParams buildWithStatus(final Object status) {
        return new UserAPI.FilteringParams.Builder().build(Map.of(UserAPI.FilteringParams.STATUS_PARAM, status));
    }

    /**
     * Method to test: {@link UserAPI.FilteringParams.Builder#build(Map)}
     * Given Scenario: The status extra param is {@code active}.
     * ExpectedResult: {@code active()} is {@code true}.
     */
    @Test
    public void build_statusActive_filtersActiveUsers() {
        assertEquals(Boolean.TRUE, buildWithStatus("active").active());
    }

    /**
     * Method to test: {@link UserAPI.FilteringParams.Builder#build(Map)}
     * Given Scenario: The status extra param is {@code inactive}, in any letter case.
     * ExpectedResult: {@code active()} is {@code false}.
     */
    @Test
    public void build_statusInactive_filtersInactiveUsers() {
        assertEquals(Boolean.FALSE, buildWithStatus("inactive").active());
        assertEquals(Boolean.FALSE, buildWithStatus("INACTIVE").active());
    }

    /**
     * Method to test: {@link UserAPI.FilteringParams.Builder#build(Map)}
     * Given Scenario: The extra params carry no status.
     * ExpectedResult: {@code active()} is {@code null}: the list is not filtered by status.
     */
    @Test
    public void build_noStatus_doesNotFilter() {
        assertNull(new UserAPI.FilteringParams.Builder().build(Map.of()).active());
    }

    /**
     * Method to test: {@link UserAPI.FilteringParams.Builder#build(Map)}
     * Given Scenario: The status extra param is a value that is neither active nor inactive.
     * ExpectedResult: {@link IllegalArgumentException}, instead of silently becoming an inactive-only filter.
     */
    @Test(expected = IllegalArgumentException.class)
    public void build_unknownStatus_isRejected() {
        buildWithStatus("foo");
    }
}
