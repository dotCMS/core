package com.dotcms.rest.api.v1.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.featureflag.FeatureFlagName;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.dotcms.rest.exception.BadRequestException;
import com.dotcms.rest.api.v1.drive.export.ContentDriveExportHelper;
import com.dotmarketing.util.Config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.Response;
import java.util.Map;
import java.util.Set;
import java.util.List;

/**
 * Unit tests for {@link ConfigurationResource}.
 *
 * <p>This class is the single home for all unit-level assertions about
 * {@code ConfigurationResource}. Add new test methods here as new behaviour
 * is introduced.
 *
 * <p>Integration-level tests (requiring a running dotCMS instance) live in
 * {@code dotcms-integration/.../ConfigurationResourceTest.java}.
 */
public class ConfigurationResourceTest {

    private static final String FLAG = FeatureFlagName.FEATURE_FLAG_UVE_TOGGLE_LOCK;
    private static final String UNDEFINED_FLAG = FeatureFlagName.FEATURE_FLAG_UVE_STYLE_EDITOR;
    private static final String NON_FLAG_KEY = "EMAIL_SYSTEM_ADDRESS";
    /** The UVE Experiments entry-point switch introduced by #37005. */
    private static final String EXPERIMENTS_PORTLET_FLAG =
            FeatureFlagName.FEATURE_FLAG_EXPERIMENTS_PORTLET;
    // A key guaranteed never to appear in WHITE_LIST (fixed UUID-shaped string).
    private static final String UNLISTED_KEY = "TEST_KEY_THAT_WILL_NEVER_BE_WHITELISTED_a1b2c3d4";

    private WebResource webResource;
    private ConfigurationResource resource;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private MockedStatic<Config> mockedConfig;

    // ── Setup / teardown ──────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        // Open the Config mock BEFORE constructing ConfigurationResource so that
        // any static initializer that calls Config (WHITE_LIST, and
        // ObfuscationUtil.CUSTOM_PATTERN via isOnBlackList) receives a safe
        // default instead of null.  Without this, Pattern.compile(null) inside
        // ObfuscationUtil throws NullPointerException on first class load.
        //
        // Default answer: return the caller-supplied default (second argument)
        // for any getStringProperty / getStringArrayProperty call that is not
        // individually stubbed by a test.
        mockedConfig = mockStatic(Config.class);
        mockedConfig.when(() -> Config.getStringProperty(anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(1));
        mockedConfig.when(() -> Config.getStringArrayProperty(anyString(), any(String[].class)))
                .thenAnswer(inv -> inv.getArgument(1));

        webResource = mock(WebResource.class);
        resource = new ConfigurationResource(webResource);
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);

        final InitDataObject initData = mock(InitDataObject.class);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(initData);
    }

    @AfterEach
    void tearDown() {
        ObservabilityFeature.setEnabledForTesting(null);
        mockedConfig.close();
    }

    // ── Truthy variants (AC: "true", "True", "TRUE", " true ", "1" → true) ──

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to lowercase {@code "true"}.
     * Expected result: Response contains the normalised string {@code "true"}.
     */
    @Test
    void getConfigVariables_flagSetToLowercaseTrue_returnsNativeBooleanTrue() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("true");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("true", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to capitalized {@code "True"} —
     *   the customer-reported reproduction case.
     * Expected result: Response contains the normalised string {@code "true"}.
     */
    @Test
    void getConfigVariables_flagSetToCapitalizedTrue_returnsNativeBooleanTrue() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("True");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("true", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to all-caps {@code "TRUE"}.
     * Expected result: Response contains the normalised string {@code "true"}.
     */
    @Test
    void getConfigVariables_flagSetToUppercaseTrue_returnsNativeBooleanTrue() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("TRUE");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("true", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to {@code " true "} with surrounding whitespace.
     * Expected result: Response contains the normalised string {@code "true"} — whitespace is trimmed.
     */
    @Test
    void getConfigVariables_flagSetToTrueWithWhitespace_returnsNativeBooleanTrue() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn(" true ");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("true", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to the numeric shorthand {@code "1"}.
     * Expected result: Response contains the normalised string {@code "true"}.
     */
    @Test
    void getConfigVariables_flagSetToNumericOne_returnsNativeBooleanTrue() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("1");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("true", entity.get(FLAG));
    }

    // ── Falsy variants (AC: "false", "False", "FALSE", " false ", "0", "" → false) ──

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to lowercase {@code "false"}.
     * Expected result: Response contains the normalised string {@code "false"}.
     */
    @Test
    void getConfigVariables_flagSetToLowercaseFalse_returnsNativeBooleanFalse() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("false");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("false", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to all-caps {@code "FALSE"}.
     * Expected result: Response contains the normalised string {@code "false"}.
     */
    @Test
    void getConfigVariables_flagSetToUppercaseFalse_returnsNativeBooleanFalse() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("FALSE");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("false", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to the numeric shorthand {@code "0"}.
     * Expected result: Response contains the normalised string {@code "false"}.
     */
    @Test
    void getConfigVariables_flagSetToNumericZero_returnsNativeBooleanFalse() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("0");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("false", entity.get(FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag is set to an empty string.
     * Expected result: Response contains the normalised string {@code "false"}.
     */
    @Test
    void getConfigVariables_flagSetToEmptyString_returnsNativeBooleanFalse() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("false", entity.get(FLAG));
    }

    // ── NOT_FOUND sentinel ────────────────────────────────────────────────────

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag key is not defined anywhere on the server
     *   ({@code Config.getStringProperty} returns {@code null}).
     * Expected result: Response contains the literal string {@code "NOT_FOUND"}, never a boolean —
     *   the frontend uses this sentinel to apply its own enabled-by-default opt-out logic.
     */
    @Test
    void getConfigVariables_flagNotDefined_returnsNotFoundSentinel() {
        mockedConfig.when(() -> Config.getStringProperty(UNDEFINED_FLAG, null)).thenReturn(null);

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, UNDEFINED_FLAG));

        assertEquals("NOT_FOUND", entity.get(UNDEFINED_FLAG));
    }

    // ── Unrecognised value ────────────────────────────────────────────────────

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: A boolean feature flag has an unrecognized value such as {@code "enabled"}.
     * Expected result: Response contains the normalised string {@code "false"} — safe default preserved.
     */
    @Test
    void getConfigVariables_flagSetToUnrecognizedValue_returnsNativeBooleanFalse() {
        mockedConfig.when(() -> Config.getStringProperty(FLAG, null)).thenReturn("enabled");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(request, response, FLAG));

        assertEquals("false", entity.get(FLAG));
    }

    // ── Whitelist filtering ───────────────────────────────────────────────────

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: The caller requests a key that is not on the whitelist.
     * Expected result: The key is absent from the response — it is silently excluded.
     */
    @Test
    void getConfigVariables_keyNotOnWhitelist_isExcludedFromResponse() {
        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, UNLISTED_KEY));

        assertFalse(entity.containsKey(UNLISTED_KEY));
    }

    // ── Non-boolean whitelisted key ───────────────────────────────────────────

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: The caller requests a whitelisted key that is not a boolean feature flag
     *   (e.g. {@code EMAIL_SYSTEM_ADDRESS}).
     * Expected result: The raw string value is returned unchanged — boolean coercion is not applied
     *   to non-flag keys.
     */
    @Test
    void getConfigVariables_nonFlagWhitelistedKey_returnsRawStringValue() {
        final String testAddress = "admin@example.com";
        mockedConfig.when(() -> Config.getStringProperty(NON_FLAG_KEY, "NOT_FOUND")).thenReturn(testAddress);

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, NON_FLAG_KEY));

        assertEquals(testAddress, entity.get(NON_FLAG_KEY));
    }

    // ── FEATURE_FLAG_EXPERIMENTS_PORTLET (#37005) ─────────────────────────────

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: {@code FEATURE_FLAG_EXPERIMENTS_PORTLET} is requested at its shipped default
     *   of {@code "false"} ({@code dotmarketing-config.properties}).
     * Expected result: Response contains the normalised string {@code "false"} — a string, not a
     *   JSON boolean, despite the {@code BOOLEAN_FEATURE_FLAGS} name. The frontend's
     *   {@code === 'true'} comparison then resolves the UVE Experiments entry point to the legacy
     *   per-page screens (FR-013, FR-016).
     */
    @Test
    void getConfigVariables_experimentsPortletFlagSetToFalse_returnsNormalisedFalseString() {
        mockedConfig.when(() -> Config.getStringProperty(EXPERIMENTS_PORTLET_FLAG, null))
                .thenReturn("false");

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, EXPERIMENTS_PORTLET_FLAG));

        assertEquals("false", entity.get(EXPERIMENTS_PORTLET_FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: An operator has turned {@code FEATURE_FLAG_EXPERIMENTS_PORTLET} on.
     * Expected result: Response contains the normalised string {@code "true"} (FR-012, FR-021).
     */
    @Test
    void getConfigVariables_experimentsPortletFlagSetToTrue_returnsNormalisedTrueString() {
        mockedConfig.when(() -> Config.getStringProperty(EXPERIMENTS_PORTLET_FLAG, null))
                .thenReturn("true");

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, EXPERIMENTS_PORTLET_FLAG));

        assertEquals("true", entity.get(EXPERIMENTS_PORTLET_FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: {@code FEATURE_FLAG_OBSERVABILITY_PORTLET} is requested while the node's
     *   cached answer is on. The key must be on the whitelist.
     * Expected result: the normalised string {@code "true"}.
     */
    @Test
    void getConfigVariables_observabilityPortletFlagOn_returnsTrueString() {
        final String flag = FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET;
        ObservabilityFeature.setEnabledForTesting(true);

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, flag));

        assertEquals("true", entity.get(flag));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: the node started with the Observability feature off, and the property now
     *   reads {@code true} (changed without a restart).
     * Expected result: the endpoint answers {@code "false"}, the cached answer the backend
     *   endpoints use, not the live property, so the UI and the backend agree.
     */
    @Test
    void getConfigVariables_observabilityPortletCachedOffLiveOn_returnsCachedFalse() {
        final String flag = FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET;
        ObservabilityFeature.setEnabledForTesting(false);
        mockedConfig.when(() -> Config.getStringProperty(flag, null)).thenReturn("true");

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, flag));

        assertEquals("false", entity.get(flag));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: the cached answer is on and the property now reads {@code false}, asked
     *   for with the {@code boolean:} prefix.
     * Expected result: a native JSON boolean {@code true}, the cached answer.
     */
    @Test
    void getConfigVariables_observabilityPortletCachedOnLiveOffBooleanPrefix_returnsCachedTrue() {
        final String flag = FeatureFlagName.FEATURE_FLAG_OBSERVABILITY_PORTLET;
        ObservabilityFeature.setEnabledForTesting(true);
        mockedConfig.when(() -> Config.getBooleanProperty(flag, false)).thenReturn(false);

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, "boolean:" + flag));

        assertEquals(true, entity.get(flag));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: {@code FEATURE_FLAG_EXPERIMENTS_PORTLET} is requested and IS on the
     *   whitelist, whatever its value.
     * Expected result: The key is PRESENT in the response.
     *
     * <p>This is the anti-silent-omission assertion. A key omitted from {@code WHITE_LIST} is not
     * an error — it is dropped from the response, the frontend's {@code getKey} substitutes the
     * {@code NOT_FOUND} sentinel, and the switch reads as <b>enabled</b>: the exact inverse of
     * FR-013, with nothing logged anywhere. This test fails loudly in that case, where the two
     * value tests above would keep passing on the flag's own stubbed value.
     */
    @Test
    void getConfigVariables_experimentsPortletFlagIsWhitelisted_isPresentInResponse() {
        mockedConfig.when(() -> Config.getStringProperty(EXPERIMENTS_PORTLET_FLAG, null))
                .thenReturn("false");

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, EXPERIMENTS_PORTLET_FLAG));

        assertTrue(entity.containsKey(EXPERIMENTS_PORTLET_FLAG),
                "FEATURE_FLAG_EXPERIMENTS_PORTLET must be in WHITE_LIST, or the frontend reads the "
                        + "switch as enabled by default (FR-013 inverted)");
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: {@code FEATURE_FLAG_EXPERIMENTS_PORTLET} is not defined on the server at all.
     * Expected result: The {@code "NOT_FOUND"} sentinel — which the frontend treats as
     *   <b>enabled</b>.
     *
     * <p>Pinned deliberately: this is <i>why</i> the explicit {@code false} in
     * {@code dotmarketing-config.properties} is required rather than decorative. Declaring the
     * switch without shipping a value would deliver it on (FR-013).
     */
    @Test
    void getConfigVariables_experimentsPortletFlagNotDefined_returnsNotFoundSentinel() {
        mockedConfig.when(() -> Config.getStringProperty(EXPERIMENTS_PORTLET_FLAG, null))
                .thenReturn(null);

        final Map<String, Object> entity = entityMap(
                resource.getConfigVariables(request, response, EXPERIMENTS_PORTLET_FLAG));

        assertEquals("NOT_FOUND", entity.get(EXPERIMENTS_PORTLET_FLAG));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: Both the entry-point switch and the feature-wide experiments kill-switch are
     *   requested in one call, set to opposite values.
     * Expected result: Each key carries its own value — the two are independent (FR-014, FR-015a).
     *
     * <p>The pairing that matters: "new portlet entry point off, experiments still serving to
     * visitors" must be expressible. If the two ever collapse onto one property, this fails.
     */
    @Test
    void getConfigVariables_experimentsPortletFlagAndKillSwitch_areIndependent() {
        mockedConfig.when(() -> Config.getStringProperty(EXPERIMENTS_PORTLET_FLAG, null))
                .thenReturn("false");
        mockedConfig.when(() -> Config.getStringProperty(FeatureFlagName.FEATURE_FLAG_EXPERIMENTS, null))
                .thenReturn("true");

        final Map<String, Object> entity = entityMap(resource.getConfigVariables(
                request, response,
                EXPERIMENTS_PORTLET_FLAG + "," + FeatureFlagName.FEATURE_FLAG_EXPERIMENTS));

        assertEquals("false", entity.get(EXPERIMENTS_PORTLET_FLAG));
        assertEquals("true", entity.get(FeatureFlagName.FEATURE_FLAG_EXPERIMENTS));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static Map<String, Object> entityMap(final Response response) {
        return (Map<String, Object>) ((ResponseEntityView) response.getEntity()).getEntity();
    }

    // ── set: provisioning keys ───────────────────────────────────────────────

    /**
     * A request that names a key the server reads from the environment or the properties file
     * only is refused as a whole, however the key is spelled.
     */
    @Test
    void rejectProvisioningKeys_provisioningKeyInAnySpelling_throwsBadRequest() {
        for (final String key : new String[]{"REMOTE_CALL_ALLOW_IPV6", "remote_call_allow_ipv6",
                "DOT_TEMP_RESOURCE_BY_URL_ADMIN_ONLY"}) {
            assertThrows(BadRequestException.class,
                    () -> ConfigurationResource.rejectProvisioningKeys(List.of(NON_FLAG_KEY, key)), key);
        }
    }

    /**
     * Other keys, an empty request and a missing key set pass the check.
     */
    @Test
    void rejectProvisioningKeys_otherKeys_passes() {
        ConfigurationResource.rejectProvisioningKeys(List.of(NON_FLAG_KEY, "REMOTE_CALL_TIMEOUT"));
        ConfigurationResource.rejectProvisioningKeys(List.of());
        ConfigurationResource.rejectProvisioningKeys(null);
    }
    // ── CONTENT_DRIVE_EXPORT_MAX_SELECTED_ITEMS (#37900) ─────────────────────

    /**
     * Method to test: {@link ConfigurationResource#whiteList}
     * Given scenario: An installation sets its own {@code CONFIGURATION_WHITE_LIST}, which replaces
     *   the defaults and leaves the export's selection limit out.
     * Expected result: The selection limit is still readable, so the Export button and the server
     *   never disagree about it (FR-004a); the configured keys are kept.
     */
    @Test
    void whiteList_customList_stillExposesTheExportSelectionLimit() {
        final Set<String> allowed = ConfigurationResource.whiteList(new String[] {"CHARSET"});

        assertTrue(allowed.contains(ContentDriveExportHelper.MAX_SELECTED_ITEMS_KEY));
        assertTrue(allowed.contains("CHARSET"));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: The Content Drive export's selection limit is configured to 5.
     * Expected result: The key is whitelisted and returned as set, so the Export button can read the
     * same limit the server enforces.
     */
    @Test
    void getConfigVariables_contentDriveExportSelectionLimit_isReturned() {
        final String key = ContentDriveExportHelper.MAX_SELECTED_ITEMS_KEY;
        // Non-flag keys are read with "NOT_FOUND" as the default, as EMAIL_SYSTEM_ADDRESS is
        mockedConfig.when(() -> Config.getStringProperty(key, "NOT_FOUND")).thenReturn("5");

        final Map<String, Object> entity =
                entityMap(resource.getConfigVariables(request, response, key));

        assertEquals("5", entity.get(key));
    }

    /**
     * Method to test: {@link ConfigurationResource#getConfigVariables}
     * Given scenario: {@code FEATURE_FLAG_UVE_CANVAS} is requested, off (as shipped) and on.
     * Expected result: the normalised strings {@code "false"} and {@code "true"}. The key must always be in
     *   the response, because the frontend reads a missing flag as enabled.
     */
    @Test
    void getConfigVariables_uveCanvasFlag_returnsItsValue() {
        final String flag = FeatureFlagName.FEATURE_FLAG_UVE_CANVAS;
        for (final String value : new String[] {"false", "true"}) {
            mockedConfig.when(() -> Config.getStringProperty(flag, null)).thenReturn(value);

            assertEquals(value, entityMap(resource.getConfigVariables(request, response, flag)).get(flag));
        }
    }
}
