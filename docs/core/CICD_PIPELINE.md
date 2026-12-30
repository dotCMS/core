# CI/CD Pipeline Implementation

## Overview

This document provides technical implementation details for the dotCMS CI/CD pipeline built on GitHub Actions. It covers pipeline architecture, security implementation, troubleshooting, and development patterns.

## Pipeline Architecture

### Workflow Interdependency Model
```
PR Created → cicd_1-pr.yml → Merge Queue → cicd_2-merge-queue.yml → 
Merge to Main → cicd_3-trunk.yml → cicd_4-nightly.yml
                    ↓
All workflows → cicd_post-workflow-reporting.yml

Manual Trigger: cicd_5-lts.yml (LTS releases)

Mondays and Thursdays: cicd_scheduled_release.yml → cicd_6-release.yml (also manual)
```

### File Structure
```
.github/
├── workflows/
│   ├── cicd_1-pr.yml           # PR validation
│   ├── cicd_2-merge-queue.yml  # Merge queue validation
│   ├── cicd_3-trunk.yml        # Post-merge processing
│   ├── cicd_4-nightly.yml      # Nightly builds
│   ├── cicd_5-lts.yml          # LTS releases (manual)
│   ├── cicd_6-release.yml      # Releases (scheduled or manual)
│   ├── cicd_scheduled_release.yml  # Starts a release on Mondays and Thursdays
│   ├── cicd_comp_*.yml         # Reusable components
│   ├── cicd_post-workflow-reporting.yml  # Status aggregation
│   └── legacy-*.yml            # Legacy workflows (deprecated)
├── actions/
│   └── core-cicd/
│       ├── prepare-runner/     # Runner environment setup
│       ├── setup-java/         # Java installation
│       └── maven-job/          # Maven build orchestration
├── docs/                       # Pipeline documentation
└── filters.yaml                # Change detection patterns
```

## Workflow Components

### Main Pipeline Workflows

#### 1. PR Workflow ([`cicd_1-pr.yml`](.github/workflows/cicd_1-pr.yml))
**Purpose**: Comprehensive PR validation with zero-trust security

**Key Features**:
- Conditional execution based on file changes
- No secrets in PR context (security isolation)
- Calls reusable components for build, test, and security analysis

**Example trigger and security**:
```yaml
on:
  pull_request:
    branches: [main, master]
    
permissions:
  contents: read
  checks: write
  pull-requests: write
```

#### 2. Merge Queue Workflow ([`cicd_2-merge-queue.yml`](.github/workflows/cicd_2-merge-queue.yml))
**Purpose**: Final validation before merge to main branch

**Key Features**:
- Comprehensive test suite for stability validation
- Artifact generation for downstream reuse
- Runs all tests (may be optimized in future)

#### 3. Trunk Workflow ([`cicd_3-trunk.yml`](.github/workflows/cicd_3-trunk.yml))
**Purpose**: Post-merge processing and deployment preparation

**Key Features**:
- Artifact reuse from merge queue build
- CLI native binary building
- Deployment to trunk environment
- SDK library publishing

### Reusable Components

#### Initialize Phase ([`cicd_comp_initialize-phase.yml`](.github/workflows/cicd_comp_initialize-phase.yml))
**Purpose**: Change detection and build planning

**Key Features**:
- Uses `dorny/paths-filter@v3` with `.github/filters.yaml`
- Outputs boolean flags for backend, frontend, build, test
- Determines what needs to be built/tested based on file changes

#### Build Phase ([`cicd_comp_build-phase.yml`](.github/workflows/cicd_comp_build-phase.yml))
**Purpose**: Maven builds and artifact generation

**Key Features**:
- Uses custom `.github/actions/core-cicd/maven-job` action
- Conditional artifact generation based on inputs
- Handles both development and production builds

#### Test Phase ([`cicd_comp_test-phase.yml`](.github/workflows/cicd_comp_test-phase.yml))
**Purpose**: Orchestrates various test suites

**Key Features**:
- Takes the matrix from [`cicd_comp_test-matrix.yml`](.github/workflows/cicd_comp_test-matrix.yml), which callers run beside the build so it is off the critical path
- JVM unit tests with Java 21
- Integration tests with `-Pcoreit` profile
- Frontend tests using Nx and pnpm
- E2E tests (conditional)
- Matrix strategy for parallel execution

## Security Implementation

### Zero-Trust PR Model
```yaml
# PR workflows have NO access to secrets
on:
  pull_request:
    branches: [main, master]
    
# No secrets block in PR workflows
# Sensitive operations moved to post-workflow reporting
```

### Permission Management
```yaml
# Explicit minimal permissions
permissions:
  contents: read        # Required for checkout
  checks: write         # Required for test results
  pull-requests: write  # Required for PR comments
  # No other permissions unless explicitly needed
```

### Input Validation
```yaml
# User input validation pattern
env:
  USER_INPUT: ${{ github.event.pull_request.title }}
run: |
  # Validate input format
  if [[ "$USER_INPUT" =~ ^[a-zA-Z0-9\ \-\_\.]+$ ]]; then
    echo "Processing: $USER_INPUT"
  else
    echo "Invalid input format"
    exit 1
  fi
```

### Action Security
```yaml
# Pin actions to specific versions
- uses: actions/checkout@v4              # ✅ Pinned version
- uses: actions/setup-java@v4            # ✅ Pinned version
- uses: dorny/paths-filter@v3            # ✅ Pinned version

# Never use master/main references
- uses: some-action@master               # ❌ Security risk
```

## Change Detection System

### Filter Configuration (`.github/filters.yaml`)

`.github/filters.yaml` defines **15 filters**. Read the file rather than trusting a copy — the
patterns move as the module layout does. The ones that gate work:

| Filter | Gates |
|---|---|
| `build` | whether a build runs at all |
| `backend` | integration and Postman suites |
| `jvm_unit_test` | the JVM unit-test job |
| `frontend` | frontend build and tests |
| `cli` | CLI build and tests |
| `sdk_libs`, `sdk_package_shapes` | SDK builds and the package-shape validation |
| `examples` | example apps |
| `full_build_test` | forces the full path; anchored into **both** `backend` and `frontend` |
| `area_backend`, `area_frontend`, `area_cli`, `area_sdk`, `area_documentation`, `area_cicd` | PR area labels, not test selection — mapped to label names in `.github/area-labels.yml` and applied by `cicd_comp_pr-area-labeler.yml` |

Two things about these are easy to get wrong:

- **`backend` is not "Java source changed".** It matches CI's own definition of what needs backend
  verification — `bom/**`, `build-parent/**`, `core-web/pom.xml`, `dotcms-postman/**`,
  `e2e/**`, the component workflows themselves, and non-CSS/JS webapp resources.
- **`full_build_test` is small and anchored, not a trigger list.** It is `.sdkmanrc` and the two
  `.nvmrc` files, pulled into **both** `backend` (`filters.yaml:40`) and `frontend`
  (`filters.yaml:45`) via a YAML anchor. So changing a toolchain pin matches `backend` directly —
  and therefore `jvm_unit_test` and `build`, which include it — not only the frontend path.

### Change Detection Usage

Filters are evaluated **once**, in the `changes` job of `cicd_comp_initialize-phase.yml`
(`dorny/paths-filter`, pinned by SHA, reading `.github/filters.yaml`). Individual workflows do not
run paths-filter themselves — they read the result.

That job exposes two workflow outputs:

- `filters` — a JSON object of every filter result, read with `fromJSON()`
- `changes` — a JSON array of the filter names that matched, used for PR area labelling

Downstream jobs gate on the JSON object. Real examples from `cicd_1-pr.yml`:

```yaml
  # Build only when the build filter matched and no reusable artifact was found
  if: fromJSON(needs.initialize.outputs.filters).build == 'true'
      && needs.initialize.outputs.found_artifacts == 'false'

  # Test matrix inputs (the `test-matrix` job, cicd_comp_test-matrix.yml) — note several suites gate on the same backend filter
  with:
    jvm_unit_test: ${{ fromJSON(needs.initialize.outputs.filters).jvm_unit_test == 'true' }}
    integration:   ${{ fromJSON(needs.initialize.outputs.filters).backend == 'true' }}
    postman:       ${{ fromJSON(needs.initialize.outputs.filters).backend == 'true' }}
```

Change detection can be switched off per-run: `initialize-phase` takes a `change-detection` input,
and `enabled` is what makes the checkout and paths-filter steps run at all.

Which suites run inside the test phase is a separate question, answered by
`.github/test-matrix.yml` — see [Integration Tests](../testing/INTEGRATION_TESTS.md) and
[Backend Unit Tests](../testing/BACKEND_UNIT_TESTS.md).

A test type runs only when the caller passes its selector (`jvm_unit_test`, `cli`, `frontend`,
`postman`, `integration`, `e2e`, the `condition_input` of each type in
`test-matrix.yml`) as `true` to `cicd_comp_test-matrix.yml`. `run-all-tests` does **not** switch
on a selector the caller leaves out: a `workflow_call` boolean that is not passed arrives as
`false`, which cannot be told apart from an explicit `false`, and a `false` selector turns its
type off. So a caller that wants everything (the nightly, a trunk dispatch) passes every selector
it wants as `true`. What `run-all-tests: true` adds is a guarantee: if the matrix comes out empty,
the matrix job fails instead of the run silently testing nothing, which is how the nightly ran
zero tests for weeks (#38336).

## Artifact Management

### Artifact Generation
```yaml
# Generate artifacts for reuse
- name: Upload Build Artifacts
  uses: actions/upload-artifact@v4
  with:
    name: maven-repo
    path: |
      target/
      dotCMS/target/
    retention-days: 7
```

### Artifact Consumption
```yaml
# Download artifacts from previous workflow
- name: Download Build Artifacts
  uses: actions/download-artifact@v4
  with:
    name: maven-repo
    path: ./
```

### Artifact Strategy
- **Maven Dependencies**: Cached between runs
- **Build Outputs**: Uploaded as artifacts for reuse
- **Test Results**: Stored for reporting
- **Docker Images**: Published to registry

## Caching Strategy

### Maven Cache
```yaml
- name: Cache Maven dependencies
  uses: actions/cache@v4
  with:
    path: ~/.m2/repository
    key: ${{ runner.os }}-maven-${{ hashFiles('**/pom.xml') }}
    restore-keys: |
      ${{ runner.os }}-maven-
```

### Node Cache
```yaml
- name: Setup Node.js
  uses: actions/setup-node@v4
  with:
    node-version-file: 'core-web/.nvmrc'
    cache: 'pnpm'
    cache-dependency-path: 'core-web/pnpm-lock.yaml'
```

### Nx Remote Cache

Maven invokes Nx for frontend builds and tests. The shared build/test workflows use:

- Organization/repository variable `NX_SELF_HOSTED_REMOTE_CACHE_SERVER`: the HTTPS cache server URL.
- Organization/repository secret `NX_SELF_HOSTED_REMOTE_CACHE_ACCESS_TOKEN`: its writer access token.
- Repository variable `NX_SELF_HOSTED_REMOTE_CACHE_READ_SERVER`: `https://nx-cache-read.dotcms.dev`, the public GET-only endpoint for PRs (including forks). No secret is needed.

Organization settings must grant this repository access to both. The token is explicitly forwarded
through reusable workflow calls, not placed in Maven arguments or committed files.

Remote reads and writes are enabled for merge-queue builds, trunk runs on `main`/`master`, nightly
runs from `main`, and LTS runs on protected `release-*` branches. Only the frontend test matrix job
receives the credentials. Feature-branch dispatches and arbitrary-ref deployment/release workflows
receive no token. PR frontend builds/tests use only the public reader URL; the reusable workflows
explicitly clear the writer token even if a caller accidentally supplies it. No secret is added to PR callers.

Caddy allows only cache GETs on the reader and injects backend authentication privately. Writes are
blocked at Caddy with **403**, including requests supplying valid writer credentials. Nx 23.3.1 treats
PUT 403 as a benign read-only result; PUT 405 fails cache-miss builds. Cached artifacts and terminal
output are publicly readable by known/derived hash: never cache secrets or private output. The owner
approved this public-read posture. Storage remains private and only trusted workflows populate it.

Missing writer URL/token disables the shared HTTP cache for trusted jobs; missing reader URL disables
it for PR jobs, with no fallback to writer credentials. The build workflow passes the URL through
`maven-job`'s `nx-remote-cache-server` input, selected at Maven execution time; an empty input preserves
the existing artifact-backed localhost cache when available. Builds with `save-nx-cache=true` prefer
localhost so main's push and scheduled nightly keep refreshing that fallback. Other builds prefer the
shared server. Frontend test jobs do not start the localhost server.
Set `BUILD_CACHE_DISABLED=true` to disable Maven's remote cache and the shared Nx HTTP cache, including
PR reads. The `CI : No Build Cache` PR label also disables the shared Nx HTTP cache for that PR's builds
and frontend tests. The pre-existing localhost build cache and Nx's local cache are unchanged.

Workflow wiring regression checks: `bash .github/workflows/tests/nx-remote-cache.test.sh`.

### Docker Cache
```yaml
- name: Build Docker image
  uses: docker/build-push-action@v5
  with:
    context: .
    push: true
    tags: dotcms/dotcms:latest
    cache-from: type=gha
    cache-to: type=gha,mode=max
```

## Monitoring and Reporting

### Status Aggregation
```yaml
# Post-workflow reporting
name: Post-Workflow Reporting
on:
  workflow_run:
    workflows: [
      "PR Validation",
      "Merge Queue Validation",
      "Trunk Processing"
    ]
    types: [completed]
    
jobs:
  aggregate-status:
    runs-on: ubuntu-latest
    steps:
      - name: Aggregate Results
        run: |
          echo "Workflow: ${{ github.event.workflow_run.name }}"
          echo "Status: ${{ github.event.workflow_run.conclusion }}"
          echo "URL: ${{ github.event.workflow_run.html_url }}"
```

### Slack Integration
```yaml
# Slack notifications with secrets
- name: Slack Notification
  uses: 8398a7/action-slack@v3
  with:
    status: ${{ job.status }}
    webhook_url: ${{ secrets.SLACK_WEBHOOK_URL }}
    channel: '#guild-dev-pipeline'
```

## Troubleshooting Guide

### Common Issues

#### 1. Workflow Not Triggering
**Diagnosis:**
```bash
# Check workflow syntax
yamllint .github/workflows/your-workflow.yml

# Verify trigger conditions
git log --oneline -5  # Check recent commits
```

**Solution:**
- Verify file is in `.github/workflows/`
- Check trigger conditions match event
- Ensure no syntax errors in YAML

#### 2. Tests Being Skipped
**Diagnosis:**
```yaml
# Add debug output
- name: Debug Change Detection
  run: |
    echo "Backend: ${{ needs.initialize.outputs.backend }}"
    echo "Frontend: ${{ needs.initialize.outputs.frontend }}"
    echo "Changed files: ${{ steps.filter.outputs.changes }}"
```

**Solution:**
- Update `.github/filters.yaml` to include missing paths
- Check conditional logic in job definitions
- Verify change detection is working correctly

#### 3. Artifact Issues
**Diagnosis:**
```yaml
# Debug artifact information
- name: Debug Artifacts
  run: |
    echo "Artifact run ID: ${{ needs.initialize.outputs.artifact-run-id }}"
    echo "Expected artifact: maven-repo"
```

**Solution:**
- Verify artifact names match exactly
- Check artifact retention period
- Ensure artifacts are generated before consumption

#### 4. Permission Errors
**Diagnosis:**
```yaml
# Check permissions
permissions:
  contents: read
  packages: write  # Add if needed
  deployments: write  # Add if needed
```

**Solution:**
- Add required permissions to workflow
- Use secrets for sensitive operations
- Move privileged operations to post-workflow reporting

### Performance Optimization

#### Parallel Execution
```yaml
# Run jobs in parallel
jobs:
  backend-tests:
    runs-on: ubuntu-latest
    # Runs in parallel with frontend-tests
    
  frontend-tests:
    runs-on: ubuntu-latest
    # Runs in parallel with backend-tests
```

#### Matrix Strategy
```yaml
# Test multiple configurations
strategy:
  matrix:
    java: [11, 17, 21]
    os: [ubuntu-latest, windows-latest]
  fail-fast: false
```

#### Conditional Execution
```yaml
# Skip unnecessary work
build:
  needs: initialize
  if: needs.initialize.outputs.build == 'true'
  runs-on: ubuntu-latest
```

## Development Patterns

### Adding New Tests
1. **Update Test Phase**: Modify `cicd_comp_test-phase.yml` (or `.github/test-matrix.yml` for which suites run)
2. **Add Change Detection**: Update `.github/filters.yaml`
3. **Test Locally**: Validate changes work as expected

### Modifying Build Process
1. **Update Build Phase**: Modify `cicd_comp_build-phase.yml`
2. **Update Maven Job**: Modify `.github/actions/core-cicd/maven-job`
3. **Test Changes**: Use core-workflow-test repository

### Security Changes
1. **Never in PR Context**: Use post-workflow reporting
2. **Minimal Permissions**: Add only required permissions
3. **Input Validation**: Validate all external input

## Integration with dotCMS Development

### Java Integration
- **Build System**: Uses [Maven Build System](../backend/MAVEN_BUILD_SYSTEM.md)
- **Code Standards**: Follows [Java Standards](../backend/JAVA_STANDARDS.md)
- **Testing**: Integrates with Maven test lifecycle

### Angular Integration
- **Build System**: Uses Nx workspace
- **Standards**: Follows [Angular Standards](../frontend/ANGULAR_STANDARDS.md)
- **Testing**: Integrates with Spectator testing

### Docker Integration
- **Build Process**: Multi-stage Docker builds
- **Caching**: Layer caching for performance
- **Deployment**: Container deployments to environments

## Best Practices

### ✅ Always Do
- Use reusable workflow components
- Implement proper change detection
- Follow security patterns
- Cache dependencies appropriately
- Monitor workflow performance

### ❌ Never Do
- Put secrets in PR workflows
- Use default permissions
- Hardcode values
- Duplicate workflow logic
- Ignore security warnings

## Support and Maintenance

### Getting Help
- **Primary**: `#guild-dev-pipeline` Slack channel
- **Documentation**: Comprehensive guides in `/docs`
- **GitHub Issues**: Bug reports and feature requests

### Maintenance Tasks
- **Weekly**: Security scan review
- **Monthly**: Performance optimization
- **Quarterly**: Architecture review

## Location Information
- **Main Workflows**: `.github/workflows/cicd_*.yml`
- **Reusable Components**: `.github/workflows/cicd_comp_*.yml`
- **Custom Actions**: `.github/actions/core-cicd/`
- **Change Detection**: `.github/filters.yaml`
- **Documentation**: `docs/core/CICD_PIPELINE.md`