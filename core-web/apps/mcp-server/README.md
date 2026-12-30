# dotCMS MCP Server

The dotCMS MCP (Model Context Protocol) Server enables AI assistants to interact directly with dotCMS content management capabilities. Built with [xmcp](https://xmcp.dev), this server provides sandbox-isolated code execution for exploring the dotCMS REST API specification and executing authenticated API calls.

### When to Use It:

-   Building AI-powered content management workflows
-   Automating content creation and publishing processes
-   Creating intelligent content discovery and search experiences
-   Developing AI assistants that need to understand your content structure
-   Implementing automated content operations and bulk updates

### Key Benefits:

-   **Conversational Content Management**: Ask AI to create, edit, and publish content using natural language instead of navigating through admin interfaces
-   **Intelligent Content Discovery**: Let AI understand your content structure and help you find, organize, and manage content across your site
-   **Automated Publishing Workflows**: Have AI handle content approval, publishing, and archiving based on your business rules
-   **Smart Content Creation**: Generate content that follows your existing content types and field requirements automatically
-   **Bulk Content Operations**: Process multiple pieces of content at once through simple AI conversations
-   **Developer Productivity**: Generate code components, forms, and integrations based on your actual dotCMS content structure

## Table of Contents

-   [Prerequisites & Setup](#prerequisites--setup)
    -   [Get a dotCMS Environment](#get-a-dotcms-environment)
    -   [Create a dotCMS API Token](#create-a-dotcms-api-token)
-   [Quickstart](#quickstart)
-   [Agent Skills](#agent-skills)
-   [Available Tools](#available-tools)
    -   [Search](#search)
    -   [Execute](#execute)
-   [Development](#development)
    -   [Local Development Setup](#local-development-setup)
    -   [Project Structure](#project-structure)
    -   [Development Commands](#development-commands)
    -   [Contributing Guidelines](#contributing-guidelines)
-   [Security Best Practices](#security-best-practices)
-   [dotCMS Support](#dotcms-support)
-   [How To Contribute](#how-to-contribute)
-   [Licensing Information](#licensing-information)

## Prerequisites & Setup

### Get a dotCMS Environment

#### Version Compatibility

-   **Recommended**: dotCMS Evergreen
-   **Minimum**: dotCMS v24.4
-   **Best Experience**: Latest Evergreen release

#### Environment Setup

**For Production Use:**

-   ☁️ [Cloud hosting options](https://www.dotcms.com/pricing) - managed solutions with SLA
-   🛠️ [Self-hosted options](https://dev.dotcms.com/docs/current-releases) - deploy on your infrastructure

**For Testing & Development:**

-   🧑🏻‍💻 [dotCMS demo site](https://demo.dotcms.com/dotAdmin/#/public/login) - perfect for trying out the MCP server
-   📘 [Learn how to use the demo site](https://dev.dotcms.com/docs/demo-site)

**For Local Development:**

-   🐳 [Docker setup guide](https://github.com/dotCMS/core/tree/main/docker/docker-compose-examples/single-node-demo-site)
-   💻 [Local installation guide](https://dev.dotcms.com/docs/quick-start-guide)

### Create a dotCMS API Token

> [!WARNING]
> This MCP server requires an API token with **write permissions** for Content Types, Content, and Workflows. Only use tokens with the minimum required permissions and secure them properly.

This integration requires an API Token with content management permissions:

1. Go to the **dotCMS admin panel**
2. Click on **System** > **Users**
3. Select the user (with proper permissions) you want to create the API Token for
4. Go to **API Access Key** and generate a new key

For detailed instructions, please refer to the [dotCMS API Documentation](https://dev.dotcms.com/docs/rest-api-authentication).

## Configuration

Before setting up the MCP server, you need these environment variables to connect to your dotCMS instance:

### Environment Variables

| Variable           | Required | Description                        | Example |
| ------------------ | -------- | ---------------------------------- | ------- |
| `DOTCMS_URL`  | ✅       | Your dotCMS instance URL           | `https://demo.dotcms.com` |
| `AUTH_TOKEN` | ✅       | API authentication token (created in [setup step](#create-a-dotcms-api-token)) | `your-api-token-here` |
| `SANDBOX_TIMEOUT`  | ❌       | Sandbox execution timeout in ms (default: 45000) | `45000` |
| `DEBUG`            | ❌       | When set to any truthy value, emits diagnostic logs to stderr (e.g. context cache load events) | `1` |


## Quickstart

Get up and running with the dotCMS MCP Server in minutes.

The server runs on both **Node.js** (≥22.12, the version xmcp 1.10.2 and later require) and **Bun** — the correct sandbox implementation is selected automatically at runtime.

### The short way

```bash
npx dotcms agent setup
```

One command mints and verifies a token, writes this server into your editor's own configuration, and confirms the server starts. The [dotCMS skills](#agent-skills) come with the server, so there is nothing else to install. It covers Claude Code, Cursor, VS Code (Copilot), Codex, Antigravity, Devin and OpenCode — merging into whatever configuration you already have rather than replacing it.

The manual steps below remain accurate, and are what to reach for when you want to see exactly what is written, or you are configuring an editor the command does not cover.

### Claude Desktop Setup

Add the MCP server to your Claude Desktop configuration file. The configuration file location varies by operating system:

- **macOS**: `~/Library/Application Support/Claude/claude_desktop_config.json`
- **Windows**: `%APPDATA%\Claude\claude_desktop_config.json`

**Using npx (Node.js):**

```json
{
    "mcpServers": {
        "dotcms": {
            "command": "npx",
            "args": ["-y", "@dotcms/mcp-server"],
            "env": {
                "DOTCMS_URL": "https://your-dotcms-instance.com",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

**Using bunx (Bun):**

```json
{
    "mcpServers": {
        "dotcms": {
            "command": "bunx",
            "args": ["@dotcms/mcp-server"],
            "env": {
                "DOTCMS_URL": "https://your-dotcms-instance.com",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

### Cursor IDE Setup

Add the MCP server to your Cursor configuration. Open Cursor Settings and navigate to "Features" > "Model Context Protocol" or create/edit the configuration file:

**Using npx (Node.js):**

```json
{
    "mcpServers": {
        "dotcms": {
            "command": "npx",
            "args": ["-y", "@dotcms/mcp-server"],
            "env": {
                "DOTCMS_URL": "https://your-dotcms-instance.com",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

**Using bunx (Bun):**

```json
{
    "mcpServers": {
        "dotcms": {
            "command": "bunx",
            "args": ["@dotcms/mcp-server"],
            "env": {
                "DOTCMS_URL": "https://your-dotcms-instance.com",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

### Start Using

1. **Restart** your AI assistant (Claude Desktop or Cursor)
2. **Start creating**: Ask the AI to create content, manage workflows, or generate code

Example interactions:
```
You: "Create a new blog post about AI in content management"
AI: [Searches the API spec, then executes the appropriate API calls]

You: "Show me all my content types"
AI: [Discovers and displays your content schemas]

You: "Generate a React component for my Product content type"
AI: [Analyzes your Product fields and generates a complete component]
```

## Agent Skills

This server gives an agent access to dotCMS, and it also serves the skills that teach the agent to use dotCMS well. In dotCMS a missing piece renders blank with **HTTP 200**, never an error, so a successful response is no proof that anything rendered. The skills teach the agent dotCMS's building blocks, and every build path in them ends in a verify step.

| Skill | What it does |
| --- | --- |
| **`dotcms-best-practices`** | Reference for doing any single task correctly: create a content type, page, template or container; place content; write VTL; connect a headless Next.js frontend; or debug a page that renders blank. Indexed by intent, so the agent loads only the file for the task at hand. |
| **`dotcms-create-sites`** | Plans and builds a complete site in two phases: an interview that writes `PLAN.md` and `DESIGN.md`, then a build that hands off to `dotcms-best-practices` and repeats a verify-and-fix loop until every page type renders. |
| **`dot-ui-vtl-migration`** | Migrates a legacy Dojo/Dijit custom field template to the modern `DotCustomFieldApi`, keeping the original code as the fallback for the old editor. |

`dotcms-best-practices` and `dotcms-create-sites` support VTL-rendered and headless (Next.js) delivery.

### Getting the Skills

There is nothing to install. The server serves its skills through the [MCP Skills extension](https://modelcontextprotocol.io/extensions/skills/overview), so an agent whose client supports the extension finds them as soon as it connects to this server, and always gets the version that matches the server.

Clients load skills from MCP servers only once they support the extension. See the [client support matrix](https://modelcontextprotocol.io/extensions/client-matrix). In Claude Code, MCP skills need v2.1.331 or later and are off for Team and Enterprise sign-ins until the organization turns them on ([details](https://code.claude.com/docs/en/mcp#use-skills-from-mcp-servers)).

## Available Tools

The dotCMS MCP Server provides tools that enable comprehensive content management through AI:

### Search

**Tool**: `search`

**Purpose**: Explore the dotCMS REST API specification using JavaScript code that runs in an isolated sandbox.

The `spec` global contains the filtered OpenAPI spec — `$ref`-based, with a `paths` object and a `components.schemas` map. Request/response `.schema` values are usually `$ref`s (e.g. `{ $ref: '#/components/schemas/PageView' }`); call `resolveRef(schemaOrName, depth)` to expand them at a bounded depth. Output is hard-capped (~25k chars), so return only what you need.

```javascript
// List all available endpoint paths
return Object.keys(spec.paths)

// Find endpoints related to content types
return Object.entries(spec.paths)
  .filter(([path]) => path.includes('contenttype'))
  .map(([path, methods]) => ({ path, methods: Object.keys(methods) }))

// Resolve a request-body schema one level deep
return resolveRef(spec.paths['/api/v1/contenttype'].post.requestBody.content['application/json'].schema, 1)
```

### Execute

**Tool**: `execute`

**Purpose**: Execute authenticated API calls against your dotCMS instance using JavaScript code in an isolated sandbox.

```javascript
// List content types
const result = await api.request({ path: '/api/v1/contenttype' })
return result

// Search content with Elasticsearch
const result = await api.request({
  method: 'POST',
  path: '/api/v1/es/search',
  body: { query: 'contentType:webPageContent +languageId:1' }
})
return pick(result.contentlets, ['identifier', 'title', 'modDate'])
```

**Helper utilities available**: `pick(arr, fields)`, `table(arr)`, `count(arr, field)`, `sum(arr, field)`, `first(arr, n)`

### Download Assets

**Tool**: `download_assets`

**Purpose**: Download a dotCMS asset folder to the MCP server filesystem while returning only a small JSON manifest.

```json
{
    "path": "/application/themes/travel",
    "dest": "/absolute/local/path/themes/travel",
    "recursive": true,
    "overwrite": "skip",
    "include": "*.vtl,*.scss"
}
```

A folder is searched on the one site its path names (`//host/...`), or the default site for a plain path, so same-named folders on other sites never mix in. `kind` (`auto`, `asset`, `folder`) says whether `path` is one asset or a folder. The default `auto` guesses from the extension, and tries the other reading when the first finds nothing: a folder named `v1.2` or an asset named `robots` still works. The tool enumerates file assets with `/api/content/_search`, downloads bytes with `/api/v2/assets/{identifier}` through the server-side runtime, writes files under `dest`, and preserves relative folder structure. File bytes are not returned to the model. Each file streams to disk, so memory stays flat whatever its size, and lands under a temporary name renamed into place once complete, so a broken transfer leaves no partial file.

### Upload Assets

**Tool**: `upload_assets`

**Purpose**: Upload a local directory to dotCMS file assets using `/api/v2/assets/publish` or `/api/v2/assets/save`.

```json
{
    "src": "/absolute/local/path/themes/travel",
    "dest": "//demo.dotcms.com/application/themes/travel",
    "include": "*.vtl,*.scss",
    "publish": true,
    "verify": true
}
```

The upload destination must be host-qualified. When `publish` and `verify` are true, the tool checks live status with `/api/v1/content/{identifier}` and retries publish for files that did not become live.

**Limits:** a file over 100 MB is reported as a failure without being read, and the rest still upload. More than 1,000 files (after `include`) is refused before anything is sent, and so is a `src` whose walk passes 20,000 entries, matched or not. Each file is held in memory once while it is sent, because `fetch` buffers request bodies, so the 100 MB limit also bounds the server's memory per upload.

### Pre-loaded Instance Context

Both `search` and `execute` automatically pre-load a minimal snapshot of the connected dotCMS instance and inject it into the sandbox as globals. The AI does not need to make discovery calls before doing work.

Available globals in both tools:

| Global         | Shape                                                                  | Source                  |
| -------------- | ---------------------------------------------------------------------- | ----------------------- |
| `contentTypes` | `{ id, name, variable, baseType, host?, folder? }[]`                   | `/api/v1/contenttype`   |
| `sites`        | `{ identifier, hostname, isDefault, archived }[]`                      | `/api/v1/site`          |
| `languages`    | `{ id, languageCode, countryCode, language, country, isoCode }[]`      | `/api/v2/languages`     |
| `currentUser`  | `{ userId, email, givenName?, surname?, admin, roles? } \| null`       | `/api/v1/users/current` |

```javascript
// No round trip needed to find a content type by variable
const blog = contentTypes.find(c => c.variable === 'Blog')

// Resolve the default site without an extra call
const defaultSite = sites.find(s => s.isDefault)
```

**How it works**

- Context is loaded fresh at the start of every tool call, and nothing carries over between calls. A content type, site or language added elsewhere, or by an earlier `execute` call, is in the globals of the very next call.
- Within one call it loads once, and every read in that call shares the same snapshot.
- Each endpoint loads independently — a failure in one (e.g. `contentTypes`) yields an empty array for that global, but the others still populate. The server logs each failed load to stderr (`onContextError` in `src/lib/tools.ts`), so an empty global is never silent to whoever runs it.
- Auth is handled by the main thread; the loader uses the same authenticated `api` adapter as `execute`.

**Known limitations**

- Every call pays for the four context reads before its code runs.
- The globals are a snapshot from the start of the call: a change the same `execute` call makes is not reflected in them. Re-read from the API within the call when you need post-mutation state.
- The content type list is capped at 200 entries per load.


## Development

### Local Development Setup

For developers who want to contribute or modify the MCP server:

#### 1. Clone and Setup

```bash
# Clone the dotCMS repository
git clone https://github.com/dotCMS/core.git
cd core/core-web

# Install dependencies
pnpm install

# Build the server. The build regenerates the OpenAPI spec first (via dependsOn) — by
# default from https://demo.dotcms.com; see "Building against a local dotCMS instance" below.
pnpm nx build mcp-server
```

> [!NOTE]
> Files are located in `core-web/apps/mcp-server` (tools/config) and `core-web/libs/sdk/ai` (runtime primitives + spec). We use [Nx monorepo](https://nx.dev/).

#### Refreshing the OpenAPI Spec

The processed spec lives at `libs/sdk/ai/src/generated/spec.json`. It is **build-generated and git-ignored** — the `build`/`serve`/`test` targets regenerate it via `dependsOn`, so you rarely run this by hand. The source is resolved in this order: an explicit CLI arg, then `DOTCMS_SPEC_URL`, then `${DOTCMS_URL}/api/openapi.json`, then the demo instance.

```bash
# Defaults to https://demo.dotcms.com/api/openapi.json
pnpm nx run sdk-ai:generate-spec

# Override with a different instance — CLI arg (URL or local file path):
pnpm nx run sdk-ai:generate-spec -- http://localhost:8080/api/openapi.json
pnpm nx run sdk-ai:generate-spec -- ./openapi.json
```

There is nothing to commit — the spec is regenerated at build time. CI builds it from the demo instance by default.

#### Building against a local dotCMS instance

The `search` tool exposes whatever endpoints are in the bundled `spec.json`, so to describe your **local** instance you must regenerate the spec as part of the build.

> [!IMPORTANT]
> Don't run `generate-spec` and then `build` as two separate steps. The `build` target re-runs `generate-spec` itself (via `dependsOn`), and with no source set it falls back to the demo instance — overwriting the spec you just generated. Pass the source so the build's own `generate-spec` uses it.

Set `DOTCMS_SPEC_URL` — it's an environment variable, so it flows into the `generate-spec` task that `build` runs automatically (a CLI `--` arg would not). One command:

```bash
# Regenerate the spec from your local instance AND build, in one step
DOTCMS_SPEC_URL=http://localhost:8080/api/openapi.json pnpm nx build mcp-server

# Then run it against the same instance (provide a local API token)
npx @modelcontextprotocol/inspector \
  -e DOTCMS_URL=http://localhost:8080 \
  -e AUTH_TOKEN=your-local-api-token \
  node dist/apps/mcp-server/stdio.js
```

> [!NOTE]
> The spec source (what `search` describes) and `DOTCMS_URL` (where the tools send requests at
> runtime) are separate. Point them at the same instance so the spec matches what the API serves.
> If `DOTCMS_URL` is already exported in your shell, `generate-spec` will reuse it
> (`${DOTCMS_URL}/api/openapi.json`) and you can drop `DOTCMS_SPEC_URL` entirely.

#### 2. Use MCP Inspector for debug

After a successful build:

```bash
npx @modelcontextprotocol/inspector -e DOTCMS_URL=https://demo.dotcms.com -e AUTH_TOKEN=the-api-token node dist/apps/mcp-server/stdio.js
```

#### 3. Use Local Build in AI Assistants

The built server works with both `node` and `bun` — the correct sandbox is selected automatically.

**Using Node.js:**
```json
{
    "mcpServers": {
        "dotcms": {
            "command": "node",
            "args": ["/path/to/dotcms/core/core-web/dist/apps/mcp-server/stdio.js"],
            "env": {
                "DOTCMS_URL": "your-dotcms-url",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

**Using Bun:**
```json
{
    "mcpServers": {
        "dotcms": {
            "command": "bun",
            "args": ["/path/to/dotcms/core/core-web/dist/apps/mcp-server/stdio.js"],
            "env": {
                "DOTCMS_URL": "your-dotcms-url",
                "AUTH_TOKEN": "your-api-token"
            }
        }
    }
}
```

### Project Structure

```
apps/mcp-server/                  # MCP server (thin xmcp host)
├── src/
│   ├── skills/                   # Agent skills served over the MCP Skills extension
│   │   ├── dot-ui-vtl-migration/   # Migrate legacy custom field VTL to DotCustomFieldApi
│   │   ├── dotcms-best-practices/  # Do any single dotCMS task correctly, and verify it
│   │   └── dotcms-create-sites/    # Plan and build a complete site
│   ├── tools/                    # One 3-line file per tool — xmcp loads every module here
│   │   ├── search.ts
│   │   ├── execute.ts
│   │   ├── page_create.ts
│   │   ├── page_place_content.ts
│   │   ├── page_verify.ts
│   │   ├── upload_assets.ts
│   │   └── download_assets.ts
│   ├── lib/
│   │   └── tools.ts              # Reads the env, adapts @dotcms/ai/tools to xmcp
│   └── smoke/
│       └── server-boot.spec.ts   # Boots the built bundle over stdio
├── xmcp.config.ts                # xmcp bundler configuration
├── vite.config.mts               # Test configuration (Vitest)
└── project.json                  # Nx project configuration

libs/sdk/ai/                      # @dotcms/ai — where the tools actually live
├── scripts/
│   └── generate-spec.ts          # OpenAPI spec processor (run by build/serve/test)
├── src/
│   ├── tools/                    # @dotcms/ai/tools — the tool set this server registers
│   │   ├── README.md             # What goes where — start here
│   │   ├── definitions/          # The tools: name, description, input schema, handler
│   │   ├── operations/           # The dotCMS work behind them, and each one's endpoint list
│   │   └── toolkit/              # How any tool is built and run
│   ├── runtime.ts                # @dotcms/ai/runtime — createRuntime()
│   ├── adapter/                  # @dotcms/ai/adapter — authenticated HTTP, instance context
│   ├── sandbox/                  # @dotcms/ai/sandbox — dual-runtime worker sandbox
│   ├── spec/                     # @dotcms/ai/spec — the OpenAPI spec loader
│   └── generated/
│       └── spec.json             # Build-generated, git-ignored
└── project.json                  # Nx project configuration
```

### Key Architecture Patterns

**xmcp Framework**: The server uses [xmcp](https://xmcp.dev) for MCP protocol handling:
-   Tools are auto-discovered from `src/tools/`
-   Each tool exports `schema`, `metadata`, and a default handler function
-   Built with rspack for optimized bundling

**Sandbox Isolation**: Code execution is sandboxed using Workers with dual-runtime support:
-   **Bun**: Uses native Web Workers (`Blob` + `URL.createObjectURL`)
-   **Node.js**: Uses `worker_threads` (`new Worker(code, { eval: true })`)
-   Runtime is detected automatically via `typeof globalThis.Bun`
-   API tokens are never exposed to sandbox code
-   Configurable timeout prevents runaway execution
-   Adapter pattern bridges sandbox ↔ main thread for API calls

**Build-time Spec Processing**: The OpenAPI spec is pre-processed at build time:
-   `generate-spec` target filters to relevant endpoints, keeps request/response `$ref`s, and prunes `components.schemas` to just the referenced schemas
-   Output is a compact JSON embedded in the bundle
-   Reduces runtime overhead and MCP response size

### Development Commands

```bash
# Build for production (regenerates the spec from demo by default; see local-build section)
pnpm nx build mcp-server

# Development mode (with hot reload)
pnpm nx serve mcp-server

# Lint the code
pnpm nx lint mcp-server

# Run all tests
pnpm nx test mcp-server

# Run tests in watch mode
pnpm nx test mcp-server --watch

# Refresh the OpenAPI spec (git-ignored; regenerated by build/serve/test via dependsOn)
# Defaults to https://demo.dotcms.com/api/openapi.json
pnpm nx run sdk-ai:generate-spec
```

### Contributing Guidelines

The tools themselves live in [`@dotcms/ai/tools`](../../libs/sdk/ai/README.md#ready-made-tools--dotcmsaitools), so every host gets them, not just this server. When adding a new MCP tool:

1. Define it and its factory in `libs/sdk/ai/src/tools/definitions/` with `defineTool` and `createTool`, export the factory from `libs/sdk/ai/src/tools/index.ts`, and test it there
2. Add `src/tools/<tool_name>.ts` here — `xmcpTool(yourTool)`, like the existing ones
3. Add the name to the expected tool list in `src/smoke/server-boot.spec.ts`
4. Never put a spec file under `src/tools/` — xmcp loads every module there as a tool

## Security Best Practices

### API Token Security

-   **Principle of Least Privilege**: Only grant permissions required for your use case
-   **Environment Variables**: Never hardcode tokens in source code
-   **Token Rotation**: Regularly rotate API tokens
-   **Monitoring**: Monitor API usage for unusual patterns
-   **HTTPS Only**: Always use HTTPS for dotCMS connections
-   **Sandbox Isolation**: API tokens are injected by the main thread and never exposed to sandbox code

## dotCMS Support

We offer multiple channels to get help with the dotCMS MCP Server:

-   **GitHub Issues**: For bug reports and feature requests, please [open an issue](https://github.com/dotCMS/core/issues/new/choose) in the GitHub repository
-   **Community Forum**: Join our [community discussions](https://community.dotcms.com/) to ask questions and share solutions
-   **Documentation**: Visit our [developer documentation](https://dev.dotcms.com/) for detailed guides

When reporting issues, please include:

-   MCP server version and build information
-   dotCMS version and environment details
-   AI assistant being used (Claude, Cursor, etc.)
-   Minimal reproduction steps
-   Expected vs. actual behavior
-   Relevant log output

## How To Contribute

GitHub pull requests are the preferred method to contribute code to dotCMS. We welcome contributions to the dotCMS MCP Server! If you'd like to contribute, please follow these steps:

1. Fork the repository [dotCMS/core](https://github.com/dotCMS/core)
2. Create a feature branch (`git checkout -b feature/amazing-mcp-feature`)
3. Make your changes in the `apps/mcp-server` directory
4. Add tests for new functionality
5. Run the test suite (`pnpm nx test mcp-server`)
6. Commit your changes (`git commit -m 'Add amazing MCP feature'`)
7. Push to the branch (`git push origin feature/amazing-mcp-feature`)
8. Open a Pull Request

## Licensing Information

dotCMS is available under either the [Business Source License 1.1 (BSL)](https://www.dotcms.com/bsl) or a commercial license.

Under the BSL, dotCMS can be used at no cost by individual developers, small businesses or agencies under $5M in total finances, and by larger organizations in non-production environments. Every BSL release automatically converts to GPL v3 four years after its release date. For full terms and FAQs, visit [dotcms.com/bsl](https://www.dotcms.com/bsl) and [dotcms.com/bsl-faq](https://www.dotcms.com/bsl-faq).

Production use in larger organizations, along with access to managed cloud, SLAs, support, and enterprise capabilities, is available under a commercial license from dotCMS. For details on commercial plans, features, and support options, see [dotcms.com/pricing](https://www.dotcms.com/pricing).
