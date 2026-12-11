package com.dotcms.observability.health;

/**
 * The node's overall health.
 *
 * @param status           the most serious status among switched-on checks; UNKNOWN when none is switched on
 * @param switchedOnCount  checks that are switched on
 * @param attentionCount   switched-on checks that are not UP
 * @param switchedOffCount checks that are switched off
 */
public record OverallHealth(CheckStatus status, int switchedOnCount, int attentionCount, int switchedOffCount) {
}
