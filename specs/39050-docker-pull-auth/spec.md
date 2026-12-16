# Authenticate Docker Hub pulls for the Initial Artifact Build

- **Issue**: [#39050](https://github.com/dotCMS/core/issues/39050)
- **Branch**: `issue-39050-docker-pull-auth-spec`
- **Created**: 2026-12-16
- **Status**: Draft

## Problem

Maven succeeded on [#39049](https://github.com/dotCMS/core/actions/runs/49895361829/job/153779512317),
but Docker Hub returned 401 for both base images when CI built the test
image. [Another build](https://github.com/dotCMS/core/actions/runs/49896711041/job/153772297876)
hit a 429 for failed login attempts. Neither error proves a pull quota was
exhausted. The initial build does not supply Docker Hub credentials.

## User scenarios and verification

### Build a same-repository PR without sharing credentials (P1)

With pull credentials configured, trusted CI fetches the public Ubuntu
and dotCMS Java bases. The PR runner can build the test image from those
images even when anonymous Docker Hub pulls fail. It receives neither the
login nor a copy of the authenticated runner's Docker configuration.

### Keep builds working without secrets (P1)

Forks and builds missing either credential keep the existing anonymous
path. If Docker Hub rejects configured credentials, report that failure
without printing the credentials or retrying with a publishing token.

## Requirements

- Use the existing `DOCKER_USERNAME` and a dedicated read-only
  `DOCKER_PULL_TOKEN`. Never use `DOCKER_TOKEN` for this purpose.
- Keep the login in a trusted job that does not execute PR code. Only
  public base images may cross into the PR build. Never accept a PR-supplied
  registry, repository, Dockerfile or command in that job.
- Match the selected Java version, Ubuntu version and runner architecture.
  Do not reuse an image for a different version or let PRs replace trusted
  images. Preserve the [Java base publication rules](../38629-corretto-java-base/spec.md).

## Success criteria

1. A same-repository PR builds and saves its test image with the expected
   bases and no anonymous request for either prepared image. Verify the
   image digests and build output, not just a successful login.
2. A fork and a run without the pull token skip login. Neither requires a
   new secret to start the build.
3. With invalid credentials, CI identifies the failed pull without exposing
   secrets. No registry credential appears in PR job inputs, logs or artifacts.

## Legacy considerations

This changes CI image preparation only. It does not change the application,
the published images, release credentials or who can publish images.
