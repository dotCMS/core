# Issue Resolution Specification: Push Publishing receiver bypasses workflow on ingest

**Feature Branch**: `20261207-184850-push-publish-receiver-workflow`

**Created**: 2026-12-07

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [dotCMS/core#35837](https://github.com/dotCMS/core/issues/35837)

**Input**: User description: "35837"

## Problem Statement *(mandatory)*

When a Push Publishing bundle is ingested on a receiver, the receiver publishes, unpublishes
and archives content by calling the content API directly, with workflow disabled. The content
ends up in the right live/working state, but its workflow step is never updated: content is
live on the receiver while the UI still shows the step it had when it was first received
(for example "Draft"). Workflow side effects (notifications, indexing actionlets, integrations)
are silently skipped as well. The same happens in reverse for push-removal (unpublish/archive).

**Severity / Impact**: High per the issue. Every push-publishing customer is affected; the
step shown on the receiver is wrong until someone manually re-runs a workflow action on each
item, which is not feasible at scale. A customer reported it via Freshdesk ticket #37387.

## Reproduction *(mandatory)*

**Environment**: Two dotCMS environments with Push Publishing configured (sender and receiver),
enterprise license, content type with the default system workflow scheme.

**Steps to Reproduce**:

1. On the sender, create a content item and leave it in the "Draft" workflow step.
2. On the sender, run the Publish workflow action; the content becomes live, step "Published".
3. Push-publish the content to the receiver.
4. On the receiver, confirm the content is live on the front end.
5. On the receiver, open the content item in the back-end UI and read its workflow step.

**Expected Behavior**: When the receiver is configured to do so, the workflow step on the
receiver matches the content's state (a live item shows the step the content type's default
Publish action leads to).

**Actual Behavior**: The content is live but the workflow step is still the draft step.

**Reproducibility**: Always, for any content received through a bundle. The issue also reports
the same root cause in the cascade page-publish path of a single environment.

## Scope of Investigation *(mandatory)*

- **Affected area**: Push Publishing (receiver-side content ingest) and Workflow.
- **Suspected surface**: Legacy and enterprise. The receiver handler lives in the enterprise
  source (`dotCMS/src/enterprise/.../publishing/remote/handler/ContentHandler.java`); workflow
  firing is in `com.dotmarketing.portlets.workflows.business.WorkflowAPIImpl` and
  `ESContentletAPIImpl` (modern/legacy mix). Confirmed during planning.
- **Related known decisions**: None known yet. The plan consults `dotCMS/platform-adrs`.

## Root-Cause Hypothesis

`ContentHandler` marks every received contentlet with `DISABLE_WORKFLOW` and then calls
`contentletAPI.publish`, `unpublish` and `archive` directly (and writes the version info
itself), so the workflow engine, which is what records the step, never runs. The cascade
page-publish path has the same shape: `PublishContentActionlet` sets `WORKFLOW_IN_PROGRESS` on
related content before publishing, and `ESContentletAPIImpl` skips workflow when that flag is
present.

**Decisions (Operator, 2026-12-08)**:

- No actionlet is skipped on the receiver. The default action runs with all its actionlets;
  nothing is added to the actionlet contract (a "sender-side only" marker is a follow-up).
  Receiver admins who enable the flag accept that the default action's actionlets run there.
- The cascade page-publish path is out of scope; it gets its own follow-up issue.
- Removals that destroy content stay as they are. Only unpublish, archive and unarchive fire
  the default action.
- The default action is resolved and fired as the system user, which is the user the receiver
  handler already runs as. Delivering the same live version again issues no publish on the
  receiver, so nothing fires and nothing warns; a new version pushed while the default action is
  not offered from the content's step falls back with a warning. If the workflow does offer the
  action again, it runs again, which the receiver admin who enables the flag accepts.

## Fix Scope & Non-Goals *(mandatory)*

**In scope**:

- A new opt-in configuration flag, name `FEATURE_FLAG_PUSH_PUBLISH_USE_DEFAULT_WORKFLOW_ON_RECEIVER`,
  default off, so receivers behave exactly as today unless it is enabled.
- With the flag on, the receiver lets the content API resolve and fire the content type's default
  action for the applicable system action (`PUBLISH`, `UNPUBLISH`, `ARCHIVE`, `UNARCHIVE`), by
  lifting the receiver's "workflow disabled" marker for those four state changes. The content API
  uses the same resolution as `PUT /api/v1/workflow/actions/default/fire/{systemAction}` and fires
  the action through the workflow API. The default action is only used when it is available from
  the content's current step; the state change runs on the receiver's own version of the content.
- If the content type has no default action for that system action, it is not available from
  the content's current step, or the system user is not allowed to fire it, the receiver falls back to today's direct call and logs a warning.

**Explicitly out of scope / non-goals**:

- Changing receiver behaviour when the flag is off.
- Changing the sender side or the bundle format.
- Repairing the step of content that was already received before the flag was enabled.
- Rewriting the legacy receiver handler beyond the branch that fires the action.
- The cascade page-publish path (follow-up issue).
- Skipping "sender-side only" actionlets, and any change to the actionlet contract (follow-up).
- Firing a workflow action when the pushed removal destroys the content.

## Regression Risk *(mandatory)*

- **Blast radius**: Every content type received through Push Publishing when the flag is on;
  actionlets that notify, call external APIs or push-publish again (loops, duplicate
  notifications); the live/working version state and the version info the handler saves.
- **Backward compatibility**: Flag defaults off, so existing receivers do not change. No change
  to the actionlet contract, so a revert undoes the fix (two-way door).
- **Data considerations**: No schema or index change expected. Content already received keeps
  its current step.

## Acceptance & Verification *(mandatory)*

- **AC-001**: With the flag on, pushing a live content item to a receiver leaves it live with
  the workflow step that the content type's default Publish action leads to; pushing an
  unpublish, archive or unarchive does the same for the matching default action.
- **AC-002**: With the flag off (default), receiver behaviour is unchanged: state is the same
  as before and no workflow action is fired.
- **AC-003**: With the flag on and no default action configured for the system action, or it
  not available from the content's current step (or the system user not allowed to fire it), the content is still published, unpublished, archived
  or unarchived directly and a warning is logged.
- **AC-004**: With the flag on, the default action runs with all its actionlets; none are
  skipped; a test actionlet in the default action leaves a marker (for example a workflow
  comment) proving it ran. A pushed removal that destroys the content behaves as it does today.
- **AC-005**: A bundle with several contents, languages or content types does not change the
  state or step of content it does not contain.
- **AC-006**: Ingesting the same bundle a second time leaves the content in the same state and
  step as after the first ingest, with no error and no loop. Delivering the same live version
  again issues no publish on the receiver, so no default action fires and no warning is logged.
  A new version pushed while the default action is not available from the content's current step
  falls back to the direct call with a warning (AC-003) and the actionlets do not run. If the
  workflow does offer the action from that step, it runs, which is accepted and documented for
  the flag.
- **Verification method**: Integration tests extending the existing
  `ContentHandlerTest` (`-Dit.test=ContentHandlerTest`) for AC-001 to AC-006, plus a manual
  two-environment check of the reproduction steps.

## Assumptions

- Receivers run with an enterprise license, as the handler already requires.
- The default-action resolution already used by the REST fire endpoint can be reused as is,
  with the system user as the actor.
- The flag is read from configuration at ingest time, not per bundle or per push.
