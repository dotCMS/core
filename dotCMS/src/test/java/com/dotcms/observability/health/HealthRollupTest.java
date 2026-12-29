package com.dotcms.observability.health;

import static com.dotcms.observability.health.CheckStatus.DEGRADED;
import static com.dotcms.observability.health.CheckStatus.DOWN;
import static com.dotcms.observability.health.CheckStatus.SWITCHED_OFF;
import static com.dotcms.observability.health.CheckStatus.UNKNOWN;
import static com.dotcms.observability.health.CheckStatus.UP;
import static org.junit.Assert.assertEquals;

import java.util.List;
import org.junit.Test;

/**
 * The overall status of a node: the most serious status among switched-on checks, in the order
 * DOWN, DEGRADED, UNKNOWN, UP, with switched-off checks never counted (FR-005, research R-22).
 * A switched-on check that has not run yet is passed in as UNKNOWN.
 */
public class HealthRollupTest {

    /**
     * Given Scenario: every switched-on check is UP.
     * Expected Result: the node is UP.
     */
    @Test
    public void testOverall_WhenAllUp_ShouldBeUp() {
        assertEquals(UP, HealthRollup.overall(List.of(UP, UP, UP)).status());
    }

    /**
     * Given Scenario: each more serious status present beside less serious ones.
     * Expected Result: the most serious wins, in the order DOWN, DEGRADED, UNKNOWN, UP.
     */
    @Test
    public void testOverall_ShouldTakeTheMostSeriousStatus() {
        assertEquals(DOWN, HealthRollup.overall(List.of(UP, DEGRADED, UNKNOWN, DOWN)).status());
        assertEquals(DEGRADED, HealthRollup.overall(List.of(UNKNOWN, UP, DEGRADED)).status());
        assertEquals(UNKNOWN, HealthRollup.overall(List.of(UP, UNKNOWN, UP)).status());
    }

    /**
     * Given Scenario: a switched-on check that has not run yet among UP checks.
     * Expected Result: it counts as UNKNOWN, so the node is UNKNOWN rather than UP.
     */
    @Test
    public void testOverall_WhenACheckHasNotRun_ShouldBeUnknown() {
        assertEquals(UNKNOWN, HealthRollup.overall(List.of(UP, UNKNOWN)).status());
    }

    /**
     * Given Scenario: UP checks and a switched-off check.
     * Expected Result: the switched-off check does not count; the node is UP.
     */
    @Test
    public void testOverall_WhenACheckIsSwitchedOff_ShouldNotCountIt() {
        assertEquals(UP, HealthRollup.overall(List.of(UP, SWITCHED_OFF, UP)).status());
    }

    /**
     * Given Scenario: no check is switched on (all switched off, or none at all).
     * Expected Result: the node is UNKNOWN.
     */
    @Test
    public void testOverall_WhenNoCheckIsSwitchedOn_ShouldBeUnknown() {
        assertEquals(UNKNOWN, HealthRollup.overall(List.of(SWITCHED_OFF, SWITCHED_OFF)).status());
        assertEquals(UNKNOWN, HealthRollup.overall(List.of()).status());
    }

    /**
     * Given Scenario: two UP, one DEGRADED, one DOWN, one not run and two switched off.
     * Expected Result: five switched on, three needing attention (every switched-on check that
     * is not UP) and two switched off.
     */
    @Test
    public void testOverall_ShouldCountSwitchedOnAttentionAndSwitchedOff() {
        final OverallHealth overall = HealthRollup.overall(
                List.of(UP, UP, DEGRADED, DOWN, UNKNOWN, SWITCHED_OFF, SWITCHED_OFF));

        assertEquals(5, overall.switchedOnCount());
        assertEquals(3, overall.attentionCount());
        assertEquals(2, overall.switchedOffCount());
    }

    /**
     * Given Scenario: only UP checks and a switched-off one.
     * Expected Result: nothing needs attention.
     */
    @Test
    public void testOverall_WhenAllSwitchedOnAreUp_ShouldNeedNoAttention() {
        final OverallHealth overall = HealthRollup.overall(List.of(UP, UP, SWITCHED_OFF));

        assertEquals(2, overall.switchedOnCount());
        assertEquals(0, overall.attentionCount());
        assertEquals(1, overall.switchedOffCount());
    }
}
