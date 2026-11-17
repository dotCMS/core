# dotCMS Core agent guide

## Project overview

dotCMS Core is a universal CMS with a Java/Tomcat server for content management, rendering, REST and GraphQL, and an Angular admin UI served at `/dotAdmin`. The root Maven reactor assembles the server and packages the frontend WAR built by the Nx workspace. Local Docker stacks run PostgreSQL and OpenSearch. The Java code still has Elasticsearch integration as part of the staged search migration. [Architecture overview](docs/core/ARCHITECTURE_OVERVIEW.md) · [Search migration](docs/backend/SEARCH_API_MIGRATION.md)

## Repository layout

| Path | Start here for |
| --- | --- |
| `dotCMS/src/main/java/com/dotcms/` | Current feature packages, JAX-RS resources, GraphQL, content types, publishing, storage and auth |
| `dotCMS/src/main/java/com/dotmarketing/` | Active legacy business APIs, workflow and contentlets, `APILocator`, configuration, logging and database tools |
| `dotCMS/src/main/webapp/`, `dotCMS/src/main/resources/` | JSP, Dojo, Velocity, OpenAPI, localization and runtime defaults |
| `core-web/apps/dotcms-ui/`, `core-web/libs/` | Admin shell, feature portlets, shared UI, data access, models, editors and public SDKs |
| `dotCMS/src/test/`, `dotcms-integration/`, `dotcms-postman/` | Java unit tests, Docker-backed integration tests and Postman/Newman API collections |
| `core-web/apps/dotcms-ui-e2e/`, `test-jmeter/` | Playwright browser tests and JMeter performance tests |
| `tools/dotcms-cli/`, `osgi-base/`, `independent-projects/`, `examples/` | Quarkus/Picocli CLI, OSGi bundles, standalone plugins and SDK examples |
| `pom.xml`, `parent/`, `bom/`, `build-parent/`, `nodejs-parent/` | Reactor and shared Maven dependencies, plugins and build configuration |
| `justfile`, `environments/`, `docker/`, `.github/`, `scripts/` | Local recipes, environment overrides, images and Compose examples, CI and validation scripts |

Read the closest `AGENTS.md` and scope-specific guide before editing. Use the docs index and root Claude guide to find the maintained rules for your change. Check executable configuration for exact versions, flags and targets. [Docs index](docs/README.md) · [Root CLAUDE.md](CLAUDE.md) · [Nx workspace guide](core-web/AGENTS.md) · [Admin UI guide](core-web/apps/dotcms-ui/AGENTS.md) · [Frontend standards](docs/frontend/README.md) · [REST guide](dotCMS/src/main/java/com/dotcms/rest/CLAUDE.md)

## Tech stack and setup

- From the root, use `sdk env install` and `nvm use` with the JDK and Node pinned in `.sdkmanrc` and `.nvmrc`. Core targets Java 25 through `dotcms.core.compiler.release` in `parent/pom.xml`. The CLI has its own lower `maven.compiler.release`.
- Use `./mvnw` and the recipes in `justfile`. Have Docker running when building the application image or using Docker-backed recipes. Import the root `pom.xml` in IntelliJ for Java work.
- For direct frontend work, run `pnpm install` from `core-web/`. The package manager pin lives in `package.json`, pnpm settings in `pnpm-workspace.yaml`, and resolutions in `pnpm-lock.yaml`. The workspace uses Angular, TypeScript, Nx, PrimeNG, Tailwind CSS, NgRx, Vitest and Playwright. Run Nx through `pnpm nx`. [Backend setup](dotBackendOnboarding.md) · [Frontend guide](core-web/CLAUDE.md)

## Build commands

| Task | Command |
| --- | --- |
| Core plus reactor dependencies | `./mvnw install -pl :dotcms-core -am -DskipTests` |
| Rebuild core and dependencies for Java tests without building the image | `just build-core-with-deps` |
| Clean full build with images, skipping tests | `just build` |
| Clean full build without images or tests | `just build-no-docker` |
| Build the frontend WAR through Maven | `just build-core-web` |
| Build the admin UI directly | `pnpm nx build dotcms-ui` from `core-web/` |

Use `-am` when the selected Maven module needs sibling artifacts. Install the relevant reactor artifacts before standalone module tests. Rebuild with Docker enabled and recreate the container to exercise backend changes in a running server. [Maven build guide](docs/backend/MAVEN_BUILD_SYSTEM.md) · [Docker build guide](docs/infrastructure/DOCKER_BUILD_PROCESS.md)

## Local development and debugging

- After building the image, run `just dev-run-fixed` from the root for HTTP 8080, HTTPS 8443 and management 8090. Use `just dev-wait-ready` to poll `/dotmgt/readyz` and `just dev-stop` when finished. For an already published image, see the [single-node Compose example](docker/docker-compose-examples/single-node/README.md).
- Run `pnpm nx serve dotcms-ui` from `core-web/` for live reload at `http://localhost:4200/dotAdmin`. The proxy targets `http://localhost:8080` by default and accepts `DOTCMS_PROXY_TARGET` or `DOT_BE_PORT`. [Dev proxy](core-web/apps/dotcms-ui/proxy-dev.conf.mjs)
- Use `just dev-run-debug-suspend` and attach a JVM debugger to port 5005. For IDE integration tests, `just test-integration-ide` starts PostgreSQL and search services for the test JVM, and `just test-integration-stop` tears them down. Browser tests need an application server. [Backend debugging](dotBackendOnboarding.md#debugging)
- Runtime property defaults live in `dotCMS/src/main/resources/dotmarketing-config.properties` or the relevant domain properties file. Use `DOT_*` environment overrides and consult `environments/dev/user-dev.properties.example` for local Maven/Docker overrides. Treat volume-cleaning recipes as data resets. [Configuration patterns](docs/backend/CONFIGURATION_PATTERNS.md) · [Local override example](environments/dev/user-dev.properties.example)

## Architecture and coding standards

- **Java.** Put new feature code in `com.dotcms.<feature>`, typically with `.business` APIs and `.model` types. Preserve compatibility in `com.dotmarketing`. Use `APILocator` for existing service APIs and follow the documented CDI/Weld pattern for new managed components. Favor immutable models, dotCMS domain exceptions with the original cause, and Javadoc on new or edited methods. Use `Config`, `Logger` and `UtilMethods`. Follow nearby style and the Java IDE profiles under `docs/styleguide/`. [Java standards](docs/backend/JAVA_STANDARDS.md)
- **API and data.** Start in `com.dotcms.rest.api` or the feature's own `.rest` package. Keep request/auth handling in the resource, business logic in service APIs, and persistence in the data layer. Use `WebResource.InitBuilder` for REST request setup, bind SQL parameters with `DotConnect`, and follow the existing transaction boundaries. Validate input, enforce permissions and keep sensitive data out of logs. [REST patterns](docs/backend/REST_API_PATTERNS.md) · [Database patterns](docs/backend/DATABASE_PATTERNS.md) · [Backend security](docs/backend/SECURITY_BACKEND.md)
- **Angular.** Put new portlets in `core-web/libs/portlets/` and keep shared UI, data services and models in their corresponding libraries. Use standalone components with `dot-` selectors, OnPush, template control flow blocks, signal inputs and `inject()`. Keep feature state and data fetching in the NgRx SignalStore. Follow the shared HTTP error and localization patterns. Use Tailwind and PrimeNG tokens and the documented form markup. Keep import boundaries and avoid circular dependencies. [Component architecture](docs/frontend/COMPONENT_ARCHITECTURE.md) · [Angular standards](docs/frontend/ANGULAR_STANDARDS.md) · [Styling standards](docs/frontend/STYLING_STANDARDS.md)

## Test commands and expectations

Run Maven and Just commands from the root and pnpm commands from `core-web/`. Replace example class, project and collection names with the affected targets.

| Test | Command |
| --- | --- |
| One Java unit test class | `./mvnw test -pl :dotcms-core -Dtest=MyTest` |
| One Java integration test class | `./mvnw verify -pl :dotcms-integration -Dcoreit.test.skip=false -Dmaven.build.cache.enabled=false -Dit.test=com.dotcms.example.MyTest` |
| One Postman collection | `just test-postman ai` |
| One frontend project or test name | `pnpm nx test dotcms-ui` or `pnpm nx run dotcms-ui:test -t 'test name'` |
| One Vitest spec file | `pnpm nx test sdk-events -- src/lib/impressions/tracker.spec.ts` (path relative to the Nx project) |
| Affected frontend tests | `pnpm nx affected -t test --exclude='tag:skip:test'` |
| Browser tests | `pnpm nx e2e dotcms-ui-e2e --ui` for local debugging, or `just test-e2e` for Maven/Docker CI parity |

- Match Java unit test packages to production code. Reuse the neighboring JUnit and Mockito setup. Surefire writes reports under `dotCMS/target/surefire-reports/` and supports `-Dmaven.surefire.debug`. [Backend unit tests](docs/testing/BACKEND_UNIT_TESTS.md)
- During local integration work, target a class and confirm a positive test count in `dotcms-integration/target/failsafe-reports/*.txt`. Failsafe can return success without running tests when caching is enabled or a method filter misses a custom runner. Clean up test-created data and use `*Test` or `*IntegrationTest` names.
- Register new integration classes with `just add-it-test <TestClass> <Suite>`. Choose `Junit5Suite1` for JUnit 5 first, then `OpenSearchUpgradeSuite` for tests requiring a live OpenSearch cluster. For other classes, use the fastest `MainSuite*` reported by `just suite-timings` and attach the timing output and run links to the PR. Ask the developer if timing data is unavailable. Added methods stay with their existing class. [Integration tests and suite registration](docs/testing/INTEGRATION_TESTS.md)
- For Angular tests, use `@openng/spectator/vitest`, `byTestId()`, `setInput()` and shared test fixtures. Exercise visible behavior. For Playwright, use shared page objects and REST helpers to create and clean up test data. [Frontend testing](docs/frontend/TESTING_FRONTEND.md) · [Playwright AGENTS.md](core-web/apps/dotcms-ui-e2e/AGENTS.md)

## Common workflows and things to avoid

- **REST contract changes.** Update Java OpenAPI annotations with the actual response schema, run `./mvnw compile -pl :dotcms-core -am -DskipTests`, and include the generated `dotCMS/src/main/webapp/WEB-INF/openapi/openapi.yaml` diff. Avoid hand-editing the generated spec. Review rollback impact for database, search-index and public API changes. [REST patterns](docs/backend/REST_API_PATTERNS.md) · [Rollback risks](docs/core/ROLLBACK_UNSAFE_CATEGORIES.md)
- **Dependencies and settings.** Manage core Java dependency versions in `bom/application/pom.xml` and build plugin configuration in `parent/pom.xml`. Keep versions out of managed module dependency declarations. Use `FeatureFlagName` for flags and document the default in the constant's Javadoc. [Maven build guide](docs/backend/MAVEN_BUILD_SYSTEM.md) · [Feature flags](docs/backend/CONFIGURATION_PATTERNS.md#feature-flags)
- **Legacy changes.** Keep improvements scoped to the code you touch. Prefer platform utilities and APIs over raw system configuration reads, console logging, and deprecated APIs in new code. Keep detailed standards in the relevant `docs/` guide. [Progressive enhancement](docs/core/PROGRESSIVE_ENHANCEMENT.md)
- **Spec-Kit work.** Follow the documented spec approval, planning, implementation and convergence flow. Check the constitution for the test-first requirements. [Spec-Kit quick start](docs/core/SPEC_KIT_QUICK_START.md) · [Constitution](.specify/memory/constitution.md)

## Pull requests and CI

- Use an issue-numbered branch such as `issue-12345-short-description`. Write descriptive individual commits and a Conventional Commit PR title such as `fix(content): preserve field validation`, since the title becomes the squash commit. Use `Fixes #12345` to close the issue or `Refs #12345` to leave it open. The PR template asks for proposed changes, tests, translations, security implications and relevant screenshots. External contributions require the Contributor Agreement. [Git workflow](docs/core/GIT_WORKFLOWS.md) · [PR template](.github/pull_request_template.md) · [Contributing](CONTRIBUTING.md)
- GitHub Actions validates PRs and merge groups, then runs trunk integration on `main` and scheduled nightly validation. Use `.github/filters.yaml` for job selection and `.github/test-matrix.yml` for concrete test commands. Integration test registration, documentation reachability and workflow lint have dedicated checks. [Workflows](.github/workflows/README.md) · [CI pipeline](docs/core/CICD_PIPELINE.md)
- Frontend validation runs affected ESLint, Prettier and a diff-scoped strict TypeScript/Angular check. Backend architectural rules are checked by `CodingStandardsArchTest`. [Frontend strict gate](core-web/tools/scripts/strict-gate/README.md) · [Java architecture test](dotCMS/src/test/java/com/dotcms/architecture/CodingStandardsArchTest.java)
- Official CalVer releases are dispatched from `main` and create `release-<version>` branches and `v<version>` tags. LTS validation runs on `release-*` pushes and manual dispatch. The published GA Docker tracks are `latest`, `standard` and `trailing`. [Release workflow](.github/workflows/cicd_6-release.yml) · [LTS workflow](.github/workflows/cicd_5-lts.yml) · [Release tracks](README.md#release-tracks)

## Useful commands

| Check or discovery | Command |
| --- | --- |
| List local recipes | `just --list` |
| Check Maven dependencies | `./mvnw dependency:tree -pl :dotcms-core` |
| Check integration suite registration | `python3 scripts/it-suites.py check` |
| Check documentation reachability and links | `python3 scripts/validate-docs-reachability.py --strict --links` |
| Discover Nx projects and resolved targets | `pnpm nx show projects` and `pnpm nx show project dotcms-ui --json` |
| Lint and check formatting | `pnpm nx lint dotcms-ui` and `pnpm nx format:check --base=origin/main` |
| Type-check the admin UI | `pnpm nx typecheck dotcms-ui` |
| Apply Prettier formatting | `pnpm nx format:write` |

Run Nx commands in `core-web/`. Use [the docs index](docs/README.md) for specialized workflows.
