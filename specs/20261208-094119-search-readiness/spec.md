# Issue Resolution Specification: Keep Search readiness independent of node stats

**Feature Branch**: `issue-38920-lightweight-search-readiness-spec`

**Created**: 2026-12-08

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38920](https://github.com/dotCMS/core/issues/38920)

**Input**: One slow OpenSearch node caused all dotCMS pods to fail readiness even though the cluster was answering lightweight requests.

## Problem Statement

Search readiness asks every search node for statistics. A single node that fails to return stats can keep dotCMS out of service even when Search itself is reachable.

**Severity / Impact**: A Cloud incident took all six application pods out of rotation and caused load-balancer 503s.

## Reproduction

**Environment**: dotCMS Cloud with Amazon OpenSearch 1.3 and the Elasticsearch readiness check enabled.

**Steps to Reproduce**:

1. Have a search domain answer authenticated cluster health requests promptly while one member takes longer than the readiness deadline to return node stats.
2. Let the dotCMS Search readiness check run through its configured failure tolerance.
3. Request `/dotmgt/readyz` while the other readiness checks pass.

**Expected Behavior**: A slow diagnostic request alone does not fail readiness.

**Actual Behavior**: `/_nodes/stats` returned HTTP 200 after 30.05 seconds, past the 30-second framework deadline. `/dotmgt/readyz` returned 503. The lightweight authenticated health request returned 200 in 42 ms from the same pod to the same endpoint.

**Reproducibility**: Requires a stats request that exceeds the readiness deadline; no persistent schema or data issue is needed.

## Scope of Investigation

- **Affected area**: Search dependency readiness and recovery in `com.dotcms.health`.
- **Suspected surface**: `ElasticsearchHealthCheck` invokes the diagnostic cluster stats API. Check the configured Search client across supported migration modes during planning.
- **Related work**: [#33244](https://github.com/dotCMS/core/issues/33244) tracks event-driven integration and naming separately.

## Root-Cause Hypothesis

The readiness check waits for a diagnostic request that fans out across the cluster. Its runtime is determined by the slowest node, not by whether the configured Search backend can answer a lightweight request.

## Fix Scope & Non-Goals

**In scope**:

- Use a bounded, lightweight request that does not collect stats from every node. Use the configured, authenticated Search client and its existing permissions.
- Verify the change on one Cloud pod before expanding the rollout.

**Explicitly out of scope / non-goals**:

- Removing node stats from diagnostics, changing liveness, switching to `/alive`, or changing health-check names, modes, defaults, or failure tolerance.
- Reworking the event manager or the framework timeout path, or repairing the underlying OpenSearch node.

## Regression Risk

- **Blast radius**: Search readiness determines whether pods receive traffic. The check must not mistake an unreachable backend for a healthy one, or introduce a new permission requirement that drains healthy pods.
- **Backward compatibility**: Preserve the existing probe URLs, response contract, and `DOT_HEALTH_CHECK_ELASTICSEARCH_MODE` behavior, including `DISABLED` as a rollback option.
- **Data considerations**: Read-only check; no indexing, migrations, or data changes.

## Acceptance & Verification

- **AC-001**: With the Search readiness check enabled and other checks passing, a slow or unavailable `/_nodes/stats` does not make `/dotmgt/readyz` return 503 if the lightweight request succeeds. The readiness request completes or fails within its configured deadline, using the app's existing permissions.
- **AC-002**: In `PRODUCTION` mode, an unavailable Search backend causes readiness to fail after the existing tolerance; readiness recovers when Search responds again. `/dotmgt/livez` remains unaffected.
- **AC-003**: On one Cloud canary pod, verify stable `/dotmgt/readyz`, successful uncached page rendering, and a successful Search request before expanding the rollout. If verification fails, stop the rollout and restore the prior check mode.
- **Verification method**: In a controlled environment, exercise a successful lightweight request with slow node stats, then make Search unreachable and restore it. Observe readiness and liveness throughout. Validate the normal request path on the Cloud canary separately; do not induce an outage in production.

## Assumptions

- The readiness probe checks Search availability, not every shard or diagnostic endpoint.
- The Cloud canary can run with the Search check enabled without changing the shared load-balancer probe or the other pods.
