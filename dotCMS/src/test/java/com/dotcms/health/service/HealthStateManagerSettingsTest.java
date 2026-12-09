package com.dotcms.health.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.health.checks.cdi.ElasticsearchHealthCheck;
import com.dotcms.health.model.HealthCheckSettings;
import com.dotcms.health.util.HealthCheckBase;
import com.dotmarketing.util.Config;
import java.util.HashMap;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Each registered check's read-only settings, as the portlet and {@code GET /api/v1/health/settings}
 * show them: whether it is switched off, which probes count it, whether failures are reported as
 * Degraded, and the tolerance that decides when a failure shows as Down (FR-007, data-model 2.5).
 */
public class HealthStateManagerSettingsTest {

    private static final String[] TOUCHED_PROPERTIES = {
            "health.check.liveness-check.mode",
            "health.check.readiness-check.mode",
            "health.check.elasticsearch.mode",
            "health.check.liveness-check.tolerance.enabled",
            "health.check.readiness-check.tolerance.enabled",
            "health.check.liveness-check.liveness.tolerance.minutes",
            "health.check.liveness-check.readiness.tolerance.minutes",
            "health.check.readiness-check.readiness.tolerance.minutes",
            "health.check.liveness-check.use.different.liveness.tolerance",
            "health.check.liveness-check.max.consecutive.failures",
            "health.check.readiness-check.max.consecutive.failures"
    };

    private final Map<String, String> previous = new HashMap<>();
    private HealthStateManager healthStateManager;

    @Before
    public void setUp() {
        for (final String key : TOUCHED_PROPERTIES) {
            previous.put(key, Config.getStringProperty(key, null));
        }
        healthStateManager = new HealthStateManager();
    }

    @After
    public void tearDown() {
        healthStateManager.shutdown();
        previous.forEach(Config::setProperty);
    }

    /**
     * Given Scenario: a check that counts for the liveness probe only, with separate liveness
     * tolerance on, a 2-minute liveness tolerance and 4 consecutive failures allowed.
     * Expected Result: the settings name it a liveness check, not a readiness check, with the
     * liveness tolerance in seconds and the configured failure count.
     */
    @Test
    public void testSettings_WhenLivenessCheckWithSeparateTolerance_ShouldUseLivenessTolerance() {
        Config.setProperty("health.check.liveness-check.use.different.liveness.tolerance", "true");
        Config.setProperty("health.check.liveness-check.liveness.tolerance.minutes", "2");
        Config.setProperty("health.check.liveness-check.readiness.tolerance.minutes", "1");
        Config.setProperty("health.check.liveness-check.max.consecutive.failures", "4");
        healthStateManager.registerHealthCheck(new TestCheck("liveness-check", true, false));

        final HealthCheckSettings settings = settingsOf("liveness-check");

        assertEquals("liveness-check", settings.name());
        assertTrue(settings.liveness());
        assertFalse(settings.readiness());
        assertFalse(settings.switchedOff());
        assertFalse(settings.failuresReportedAsDegraded());
        assertTrue(settings.toleranceEnabled());
        assertEquals(120, settings.toleranceSeconds());
        assertEquals(4, settings.maxConsecutiveFailures());
    }

    /**
     * Given Scenario: a liveness check with separate liveness tolerance switched off.
     * Expected Result: the readiness tolerance applies, so that is the one reported.
     */
    @Test
    public void testSettings_WhenSeparateLivenessToleranceOff_ShouldUseReadinessTolerance() {
        Config.setProperty("health.check.liveness-check.use.different.liveness.tolerance", "false");
        Config.setProperty("health.check.liveness-check.liveness.tolerance.minutes", "2");
        Config.setProperty("health.check.liveness-check.readiness.tolerance.minutes", "1");
        healthStateManager.registerHealthCheck(new TestCheck("liveness-check", true, false));

        assertEquals(60, settingsOf("liveness-check").toleranceSeconds());
    }

    /**
     * Given Scenario: a readiness check with a 1-minute readiness tolerance and tolerance switched off.
     * Expected Result: it is a readiness check, the readiness tolerance is reported and tolerance
     * is reported as off.
     */
    @Test
    public void testSettings_WhenReadinessCheckWithToleranceOff_ShouldSayToleranceOff() {
        Config.setProperty("health.check.readiness-check.readiness.tolerance.minutes", "1");
        Config.setProperty("health.check.readiness-check.tolerance.enabled", "false");
        Config.setProperty("health.check.readiness-check.max.consecutive.failures", "3");
        healthStateManager.registerHealthCheck(new TestCheck("readiness-check", false, true));

        final HealthCheckSettings settings = settingsOf("readiness-check");

        assertFalse(settings.liveness());
        assertTrue(settings.readiness());
        assertFalse(settings.toleranceEnabled());
        assertEquals(60, settings.toleranceSeconds());
        assertEquals(3, settings.maxConsecutiveFailures());
    }

    /**
     * Given Scenario: a check whose mode is DISABLED in configuration.
     * Expected Result: it is still listed, as switched off.
     */
    @Test
    public void testSettings_WhenCheckDisabled_ShouldBeSwitchedOff() {
        Config.setProperty("health.check.readiness-check.mode", "DISABLED");
        healthStateManager.registerHealthCheck(new TestCheck("readiness-check", false, true));

        assertTrue(settingsOf("readiness-check").switchedOff());
    }

    /**
     * Given Scenario: the search check, which forces monitor mode.
     * Expected Result: its failures are reported as Degraded, whatever its configured mode.
     */
    @Test
    public void testSettings_WhenCheckRunsInMonitorMode_ShouldReportFailuresAsDegraded() {
        Config.setProperty("health.check.elasticsearch.mode", "PRODUCTION");
        healthStateManager.registerHealthCheck(new ElasticsearchHealthCheck() {
            @Override
            protected CheckResult performCheck() {
                return new CheckResult(true, 0, "Search available");
            }
        });

        final HealthCheckSettings settings = settingsOf("elasticsearch");

        assertTrue(settings.failuresReportedAsDegraded());
        assertFalse(settings.switchedOff());
    }

    /**
     * Given Scenario: two checks registered.
     * Expected Result: there is one settings entry per registered check.
     */
    @Test
    public void testSettings_WhenTwoChecksRegistered_ShouldListBoth() {
        healthStateManager.registerHealthCheck(new TestCheck("liveness-check", true, false));
        healthStateManager.registerHealthCheck(new TestCheck("readiness-check", false, true));

        assertEquals(2, healthStateManager.settings().size());
    }

    private HealthCheckSettings settingsOf(final String name) {
        return healthStateManager.settings().stream()
                .filter(settings -> settings.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no settings for " + name));
    }

    /** A check that always passes, counted for the probes it is told to. */
    private static final class TestCheck extends HealthCheckBase {

        private final String name;
        private final boolean liveness;
        private final boolean readiness;

        TestCheck(final String name, final boolean liveness, final boolean readiness) {
            this.name = name;
            this.liveness = liveness;
            this.readiness = readiness;
        }

        @Override
        protected CheckResult performCheck() {
            return new CheckResult(true, 0, "ok");
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean isLivenessCheck() {
            return liveness;
        }

        @Override
        public boolean isReadinessCheck() {
            return readiness;
        }
    }
}
