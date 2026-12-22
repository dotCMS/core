# Issue Resolution Specification: Wait for the PR Docker build context

**Feature Branch**: `issue-38380-pr-image-wait-spec`

**Created**: 2026-12-17

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [Multi-architecture PR images (#38380)](https://github.com/dotCMS/core/issues/38380)

**Input**: “Should the tag wait for the build to finish?”

## Problem Statement

Applying `PR: docker image` during a build can produce a green check but no image.
Developers have to notice the missing image and rerun the publisher.

**Severity / Impact**: Blocks testing the PR image until someone retries publication.

## Reproduction

**Environment**: GitHub Actions, an internal dotCMS/core PR that builds a Docker context.

1. Push a commit to a PR without the image label.
2. Apply the label while the build is running, before it uploads `docker-build-context`.
3. Let the build finish without pushing another commit or reapplying the label.

**Expected Behavior**: The publisher waits for the current commit's context and
publishes both image tags without waiting for unrelated tests.

**Actual Behavior**: On [PR #39075](https://github.com/dotCMS/core/pull/39075),
the [first attempt](https://github.com/dotCMS/core/actions/runs/50137919173/job/154602347109)
reported success at 19:25 UTC but skipped the push. The [build](https://github.com/dotCMS/core/actions/runs/50137286779)
uploaded the context at 19:30. A [manual rerun](https://github.com/dotCMS/core/actions/runs/50137919173/job/154606507366)
published the same commit (`c719b79`).

**Reproducibility**: Depends on whether the publisher checks before the upload.

## Scope of Investigation

- **Affected area**: Label-triggered PR image publication in GitHub Actions.
- **Suspected surface**: The shared image publisher, not the Java application.
- **Related behavior**: Both entry points share [per-PR publication and stale commit protection](../../.github/workflows/README.md#pr-docker-images-and-cloud-control).

## Root-Cause Hypothesis

The label workflow checks for the artifact once. The PR workflow uses the labels
present when it started. Neither retries when the artifact becomes available.

## Fix Scope & Non-Goals

**In scope**: Wait for a usable context for the requested commit. Distinguish a
pending build from a failed build, a timeout and a superseded commit.

**Non-goals**: Starting another build, changing who can publish, changing Docker
tags or platforms, or changing Cloud Control provisioning.

## Regression Risk

- **Blast radius**: A stale request could delay a newer commit or overwrite its image.
- **Backward compatibility**: Preserve immediate publication for existing contexts
  and the direct build-to-publisher path for commits on labeled PRs.
- **Data considerations**: No application data or schema changes.

## Acceptance & Verification

- **AC-001**: Applying the label before upload publishes the current commit's
  AMD64 and ARM64 image under both existing tags without manual intervention.
- **AC-002**: If a usable context already exists for that commit, publication starts
  without a retry delay. Never substitute a different commit's context.
- **AC-003**: If the build ends without a usable context (failure, cancellation
  or missing upload), fail the publisher with the commit and reason. If the context remains unavailable
  past a documented time limit, fail with a timeout. Do not announce an image.
- **AC-004**: If the PR head changes during the wait, stop the old request
  without pushing or announcing an image. The newer commit can publish normally.
- **Verification method**: Cover delayed and immediate availability, terminal
  failure, timeout and a changed head with offline workflow checks. Repeat the
  reproduction on an internal PR and verify the tag digests match on Docker Hub.

## Assumptions

The build context is sufficient to start publication. The rest of the PR checks
can still be running.
