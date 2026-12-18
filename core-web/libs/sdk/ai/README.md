# @dotcms/ai

Every other CMS hands an AI a *fixed menu of tools* — it can only do what the vendor pre-built. `@dotcms/ai` does the opposite: the model writes code, and the runtime runs it in a sandbox against the whole dotCMS API, with auth and policy owned in one place. The ceiling isn't a tool list; it's the API itself.

You bring whatever drives it — a model, an agent framework, an automation tool like n8n. This is the execution layer beneath them: no LLM inside, it only runs the code, safely.

It's also the layer dotCMS's own MCP server and first-party agents run on. We ship on it, not just publish it.

### Governed by construction

Safety isn't a setting you turn on; it's the shape of the runtime:

- **Your token never enters the sandbox.** Auth is injected on the host side; the executing code cannot read it.
- **Adapters are the only way out.** Sandbox code reaches the network/host *only* through an adapter you grant — direct `fetch`/`require`/`process.env` are removed.
- **You decide the surface.** An allow-list (or typed `defineAdapter` operations) bounds what any code — model-written or not — can reach. Expose `scan` and `read`; never expose `delete`. The allow-list judges the path that is actually requested, after dot-segments and encoded dots resolve, so `/allowed/../elsewhere` cannot slip past it. It also matches whole path segments: allowing `/api/v1/content` allows that endpoint and everything under it, not `/api/v1/contenttype`. An entry that is not an absolute path (`''`, blank, relative) throws when the runtime or tool is created, so a typo fails closed instead of opening the API; `'/'` is the explicit way to allow every path.

## Install

```bash
npm install @dotcms/ai
```

## Which SDK Version Should I Use?

dotCMS SDKs are published in lockstep with dotCMS itself: every `@dotcms/*` package ships at the **exact same version number** as the dotCMS release it was built for (e.g. dotCMS `26.7.14-1` → `@dotcms/client@26.7.14-1`, `@dotcms/react@26.7.14-1`, and so on).

**Simple rule of thumb: use the SDK version that matches your dotCMS instance's version.**

You don't have to upgrade the SDK every time dotCMS releases a new version (or vice versa). Most releases don't change anything the SDKs rely on, so an older SDK usually keeps working fine against a newer dotCMS instance. Occasionally, though, a release does include a real breaking change — and if your SDK is older than that point, it will stop working correctly.

You don't need to track this yourself: your dotCMS instance always knows the oldest SDK version it still supports, and the SDK checks itself against it automatically. If you're using an SDK that's too old, you'll see a clear warning in your console telling you to upgrade.

**Recommendation:** pin your SDKs to the same version as your dotCMS instance, and only bump them when you upgrade dotCMS — or when the console tells you to.

> **On an LTS release?** LTS releases don't currently get their own matching SDK version. Until that's addressed, use the SDK version published for the closest regular release at or before your LTS version.
>
> Want more background on how dotCMS releases and support windows work? See [Release & Support Lifecycle](https://dev.dotcms.com/docs/release-support-lifecycle).

## The front door — one runtime, two verbs

```ts
import { createRuntime } from '@dotcms/ai/runtime';

const dotcms = createRuntime({
    url,          // dotCMS instance URL
    token,        // dotCMS auth token — NEVER enters the sandbox
    allow,        // optional allow-list/policy (string[] of paths, matched with everything under them; or a predicate)
    sessionId,    // context-cache + isolation key
    includeSpec,  // inject the `spec` global for the search use case
    timeout       // sandbox wall-clock timeout (ms)
});

await dotcms.request(opts);   // DIRECT — you write the call. No worker.
await dotcms.run(code);       // SANDBOXED — a model wrote `code`.
```

**The one rule that keeps the surface small:** `request` is the default. `run` is only for code you did **not** write (a model did). If you write the call yourself, you never need `run`. `run(code)` is implemented *as* "spin a worker whose `api.request` forwards to `dotcms.request`" — the two verbs share one adapter, one auth path, one allow-list, one error model, and cannot drift.

## Package topology — one package, subpaths as seams

| Subpath | Audience | Contains | Generic? |
|---|---|---|---|
| `@dotcms/ai/runtime` | Most callers — the front door | `createRuntime`, `defineAdapter`, errors | dotCMS-wired |
| `@dotcms/ai/sandbox` | Power users / custom adapters | `createSandbox`, `defineAdapter`, `Executor`, types, errors | **fully generic, lint-enforced** |
| `@dotcms/ai/adapter` | Power users | `dotcmsAdapter`, `requestCore`, context loading + cache | dotCMS-specific |
| `@dotcms/ai/spec` | The search use case | the OpenAPI spec (opt-in; keeps the ~500KB off the default path) | dotCMS-specific |
| `@dotcms/ai/tools` | Hosts building their own MCP server or agent | one factory per tool (`searchTool`, `executeTool`, `pageCreateTool`, …), and the operations behind them (`createPage`, `placeContent`, `verifyPage`, `uploadAssets`, `downloadAssets`) | dotCMS-specific, **top layer, lint-enforced** |
| `@dotcms/ai/browser` | A page served by dotCMS (dotAdmin) | `searchTool` and `executeTool` on a Web Worker sandbox, `dotcmsConnection` for session auth, `loadLiveSpec`, `whitelistPolicy` | dotCMS-specific, **no Node built-ins, no bundled spec** |

`@dotcms/ai` is a pure namespace — there is no bare import; everything is reached through a subpath. It is an **umbrella** for growth: future AI surfaces (RAG, embeddings, custom agents, harness) land as new subpaths under the same package.

The layers only point one way: `tools` builds on `runtime`, which builds on `adapter` and `sandbox`. Lint rules keep `sandbox` free of dotCMS code, and keep everything beneath `tools` from importing it, so a bare `@dotcms/ai/runtime` import never pulls in the tool descriptions or `node:fs`.

`browser` is the same tools on a different platform. What differs between Node and a page (how code is sandboxed, whether a `url` file field can be downloaded, whether a spec is bundled) is injected, not imported: `runtime`, `tools` and `sandbox` keep their Node defaults, and `browser` supplies its own. A spec in this package walks the browser entry's import graph and fails if it reaches a Node built-in, the bundled spec or `@dotcms/ai/tools`.

## Ready-made tools — `@dotcms/ai/tools`

The same seven tools dotCMS's own MCP server ships, packaged for yours. You bring the host (an MCP server, an agent loop, a workflow node); the tools bring the tuned descriptions, the validated input schemas and the sharp-edge handling behind each one.

| Factory | Tool name | What it does | Read-only | Resolves to |
|---|---|---|---|---|
| `searchTool` | `search` | Model-written JS explores the bundled OpenAPI spec | yes | `{ result: string }` |
| `executeTool` | `execute` | Model-written JS calls the dotCMS API in the sandbox | no | `{ result: string }` |
| `pageCreateTool` | `page_create` | Creates and publishes a page, creating its folder first so the URL cannot collapse | no | `CreatePageManifest` |
| `pagePlaceContentTool` | `page_place_content` | Places contentlets into page slots without wiping the slots it didn't touch | no | `PagePlaceContentManifest` |
| `pageVerifyTool` | `page_verify` | Renders a page and diagnoses empty slots, swallowed VTL errors and stale cache | yes | `VerifyPageManifest` |
| `uploadAssetsTool` | `upload_assets` | Uploads a local directory into dotCMS as file assets | no | `UploadAssetsManifest` |
| `downloadAssetsTool` | `download_assets` | Streams dotCMS file assets to a local directory | no | `DownloadAssetsManifest` |

Create one **connection**, the dotCMS instance and identity the tools act as, then call a factory for each tool you want, passing the connection. Most tool packages in the AI SDK ecosystem work this way.

```ts
import { generateText } from 'ai';
import { dotcmsConnection, pageCreateTool, pageVerifyTool, searchTool } from '@dotcms/ai/tools';

const dotcms = dotcmsConnection({ url: 'https://demo.dotcms.com', token });

const result = await generateText({
    model,
    prompt: 'Create a /books page and check that it renders',
    tools: {
        search: searchTool(dotcms),
        page_create: pageCreateTool(dotcms),
        page_verify: pageVerifyTool(dotcms)
    }
});
```

Each tool is a plain object — `name`, `title`, `description`, `inputSchema` (Zod), `annotations` (MCP's read-only/destructive/idempotent/open-world hints), `execute` and `toModelOutput` — shaped the way the Vercel AI SDK and the MCP TypeScript SDK expect. Every result is an object, as Google ADK requires. The package depends on none of them.

**The connection.** You supply the URL and token; the tools never go looking for them. Either value may be a string or a resolver. A resolver is read on every call, which covers rotating tokens, secrets managers, and hosts that read their own configuration lazily:

```ts
const dotcms = dotcmsConnection({
    url: 'https://demo.dotcms.com',
    token: () => secrets.get('dotcms-token'),     // string | () => string | undefined | Promise<…>
    onCall: (event) => tracer.record(event),       // optional: fired around every request
    onContextError: (label, error) => log(label, error),
    onResolveError: (field, error) => log(`dotCMS ${field} resolver failed`, error)
});
```

A connection holds no state and makes no request. A host serving many users, such as a remote MCP server with per-user OAuth or an agent with one session per user, creates one connection per session with that user's token, and builds its tools from it.

**Tool options** describe the tool, not the caller. They go in the factory's second argument:

```ts
const tools = {
    page_create: pageCreateTool(dotcms),
    page_verify: pageVerifyTool(dotcms, { requestTimeout: 10_000 }),
    execute: executeTool(dotcms, { allow: ['/api/v1/content', '/api/content/_search'] })
};
```

You never tell a tool which endpoints to call — each tool owns that, and **enforces** it. Every fixed-purpose tool declares exactly the endpoints it calls, method and path, and any other request is refused with a `POLICY` failure before it reaches the wire. `page_create` knows it needs folders, content types and the workflow fire endpoint, so you don't have to list them and can't break it by leaving one out. A bug in `page_verify`, or a page path shaped to climb elsewhere, still can't get past the render and site endpoints. This covers `search` too: its sandbox gets the same `api` adapter as `execute`, and its allow-list (the context reads, nothing else) is what makes it read-only.

The exception is `execute`, where the *model* chooses the endpoints. `executeTool` takes `allow`, the same allow-list `createRuntime` takes, to bound what the model's code can reach. The context reads behind the `sites` / `contentTypes` / `languages` / `currentUser` globals are always permitted, `GET` only, so a narrow list never silently empties them.

| Option | Tools | Default |
|---|---|---|
| `allow` | `executeTool` | none — the model's code may call any endpoint the token allows (the other tools are always limited to their own endpoints) |
| `timeout` | `executeTool` | 45000 ms sandbox wall-clock |
| `includeStacks` | `executeTool` | false — host stack traces are withheld from the model |
| `requestTimeout` | page and asset tools | 30000 ms per request; for the asset tools that is per file, transfer included |
| `root` | asset tools — **required** | none — the local directory the model's `src` / `dest` must stay inside, symlinks resolved |
| `maxFileBytes` | `uploadAssetsTool` | 100 MB — a larger file fails before it is read; the rest still upload. `Infinity` lifts it |
| `maxFiles` | `uploadAssetsTool` | 1,000 — more files (after `include`) is a `VALIDATION` failure before anything is sent. `Infinity` lifts it |
| `maxScannedEntries` | `uploadAssetsTool` | 20,000 — the walk of `src` stops there, matched by `include` or not, as a `VALIDATION` failure. `Infinity` lifts it |

**The asset tools need a `root`.** `uploadAssetsTool` and `downloadAssetsTool` touch the local disk, with paths the model chooses. Without a boundary, a hosted server's `upload_assets` would read any directory the process can (and serve it back through dotCMS), and `download_assets` would write into any directory it can. Name the workspace the model may use:

```ts
uploadAssetsTool(dotcms, { root: '/srv/agent-workspace' })
downloadAssetsTool(dotcms, { root: '/srv/agent-workspace' })
```

Paths are compared after symlinks resolve: a link inside the root that points out of it is refused, and so is a download that would write through a symlink. `root: '/'` is the explicit whole-disk choice, for a local agent acting as its own user. The dotCMS MCP server uses it.

**File size.** The two directions differ:

- **Downloads stream.** Each file's bytes go from the response straight to disk, a chunk at a time, so memory stays flat whatever the file's size (measured: a 200 MB asset with under 40 MB of growth). A file lands under a temporary name and is renamed into place only once complete, so a broken transfer never leaves a partial file or damages the one it was replacing.
- **Uploads hold each file in memory once.** The file is opened as a disk-backed Blob and never copied or base64-encoded by the tool, but `fetch` gathers a request body into memory before sending it: measured on Node 22, a 1 GB file costs about 1 GB. Files go one at a time, so a batch costs its largest file, not its total. Because the model chooses `src`, `uploadAssetsTool` enforces limits by default: `maxFileBytes` (100 MB, which is also the upload's memory bound), `maxFiles` (1,000) and `maxScannedEntries` (20,000 entries walked, so a vast `src` with a narrow `include` is not walked to the end). The direct `uploadAssets` operation is unbounded unless you pass the same options.

Both directions are also bounded by `requestTimeout`, which covers each file's whole transfer: raise it for large files on a slow link.

**`execute` never throws.** It validates the input against `inputSchema` (it comes from the model, so this is the trust boundary), runs the tool, and resolves to the result in the table above — or to a `ToolFailure`: `{ ok: false, code, retryable, error, status? }`. The `retryable` flag is there because a model cannot `instanceof` its way through a failure; it needs to be told whether trying again can help. `isToolFailure(result)` tells the two apart. `code` is a `ToolFailureCode`, one of `VALIDATION`, `POLICY`, `HTTP`, `NETWORK`, `TIMEOUT`, `ABORT`, `SANDBOX`, `RUNTIME`, `CONFIGURATION` or `UNKNOWN`, so a host that switches on it gets completion, and a misspelt code does not compile.

**Typed input, and a type for lists.** Each factory returns a `DotCMSTool` whose `execute` input is typed from its own schema: calling `pageVerifyTool(dotcms).execute({ path: 42 })` is a compile error, and your editor completes the fields. That is a convenience for code you write; the run-time check above still applies, because what a model sends was never type-checked. To hold tools with different schemas in one list or map, and call whichever the model picked, type it `AnyDotCMSTool[]`: its `execute` takes `unknown`, and every tool is assignable to it.

**No I/O at creation.** Neither `dotcmsConnection` nor a factory does any I/O; the connection is resolved and checked on each call. The one exception is your own static configuration: an `allow` entry for `executeTool` that is not a path throws when the tool is created, because it is a security boundary. So a host started before its credentials exist still boots and lists its tools, and every call answers with a `CONFIGURATION` failure instead of the host crashing. That covers an empty value, a resolver returning `undefined`, and a resolver that throws. When a resolver throws, the model is told only that the connection could not be resolved. A secrets manager's error can carry paths, key names or hostnames, so the real error reaches you only through the connection's `onResolveError` hook; the returned failure does not carry it. Each call also builds a fresh runtime, so instance context (sites, content types, languages) is never stale from one call to the next.

**A rejected token fails the call.** Loading that context degrades per read: a read that fails is reported to `onContextError` and its global is left empty. The exception is when dotCMS refuses every context read with 401/403: the token itself is not accepted, so the call fails with an authentication error instead of running against empty globals. `loadDotCMSContext` from `@dotcms/ai/adapter` throws an `HttpError` in that case.

**What the model sees.** Each tool decides how its results reach the model. `search`/`execute` declare a text form, and the rest are shown as structured JSON (so is any failure). In the AI SDK, the tool's `toModelOutput` is picked up automatically. A text-only transport such as MCP calls the tool's own `toText(result)`, which applies the same rule: code text unescaped, everything else pretty-printed JSON.

**Register each tool under its `name`.** The descriptions refer to their siblings by these names ("use the `search` tool first", "prefer `page_create`"). A tool registered under another name still works, but the model is pointed at one that does not exist.

### With the MCP TypeScript SDK

The tool object is already a valid `registerTool` config. All that's left is MCP's text envelope:

```ts
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { dotcmsConnection, pageVerifyTool, searchTool, type AnyDotCMSTool } from '@dotcms/ai/tools';

const dotcms = dotcmsConnection({ url, token });
const server = new McpServer({ name: 'my-server', version: '1.0.0' });
const tools: AnyDotCMSTool[] = [searchTool(dotcms), pageVerifyTool(dotcms)];

for (const tool of tools) {
    server.registerTool(tool.name, tool, async (args) => ({
        content: [{ type: 'text', text: tool.toText(await tool.execute(args)) }]
    }));
}
```

### With Google ADK

ADK's `FunctionTool` takes the Zod schema directly as `parameters`:

```ts
import { FunctionTool, LlmAgent } from '@google/adk';
import { dotcmsConnection, pageVerifyTool, searchTool, type AnyDotCMSTool } from '@dotcms/ai/tools';

const dotcms = dotcmsConnection({ url, token });
const tools: AnyDotCMSTool[] = [searchTool(dotcms), pageVerifyTool(dotcms)];

const agent = new LlmAgent({
    model: 'gemini-flash-latest',
    name: 'dotcms_agent',
    instruction: 'Help authors manage their dotCMS site.',
    tools: tools.map(
        (t) =>
            new FunctionTool({
                name: t.name,
                description: t.description,
                parameters: t.inputSchema,
                execute: (input) => t.execute(input)
            })
    )
});
```

The schemas are Zod 4. Your framework and `@dotcms/ai` must resolve the **same** Zod install, which a normal install does. If you pin a second copy, TypeScript will reject `inputSchema` where the framework expects its own Zod type.

### With a framework that takes JSON Schema

The Anthropic and OpenAI SDKs, n8n and others take JSON Schema rather than Zod. Render it from the **input** side, so fields with a default stay optional. Otherwise the model is told it must send every one of them:

```ts
import { z } from 'zod';
import { dotcmsConnection, pageVerifyTool, searchTool, type AnyDotCMSTool } from '@dotcms/ai/tools';

const dotcms = dotcmsConnection({ url, token });
const tools: AnyDotCMSTool[] = [searchTool(dotcms), pageVerifyTool(dotcms)];
const definitions = tools.map((t) => ({
    name: t.name,
    description: t.description,
    input_schema: z.toJSONSchema(t.inputSchema, { io: 'input' })
}));

// …when the model asks for a tool:
const result = await tools.find((t) => t.name === block.name)?.execute(block.input);
```

### Choosing the surface

The surface is exactly what you import and register. Expose `search` and `page_verify` (the two read-only tools), and the model cannot create or delete anything — both are held to `GET`s by their own allow-lists, not just by their annotations. Each fixed-purpose tool can only reach its own endpoints. `execute` is the open-ended one, so bound it with `allow`, or leave it out.

### The operations behind the tools

The tools are formatting on top of typed operations, which are exported too. They are the direct path, the tool-level counterpart of `request()`: use them when **you** write the call. Typed options go in, a typed manifest comes out, and errors are thrown from the one hierarchy above.

```ts
import { createRuntime } from '@dotcms/ai/runtime';
import { createPage, placeContent, verifyPage } from '@dotcms/ai/tools';

const dotcms = createRuntime({ url, token });

const page = await createPage({ dotcms, site: 'demo.dotcms.com', urlPath: '/books', title: 'Books', template: templateId });
await placeContent({ dotcms, path: page.fullPath, site: 'demo.dotcms.com', slots: [{ slot: 1, contentlets: [bookId] }] });
const report = await verifyPage({ dotcms, path: page.fullPath, site: 'demo.dotcms.com' });
```

A runtime from `createRuntime` has no per-request deadline, unlike the one each tool call builds — pass a `signal` to `request` if you need one. `uploadAssets` and `downloadAssets` read and write the local file system, so they need Node or Bun.

## In the browser — `@dotcms/ai/browser`

For an agent that runs in a page dotCMS itself serves, such as a dotAdmin screen. The tools are the same `search` and `execute` the MCP server uses; the differences are where the code runs, how requests authenticate and where the spec comes from.

```ts
import {
    createRequestBudget,
    dotcmsConnection,
    executeTool,
    LIVE_SPEC_PATH,
    loadLiveSpec,
    searchTool,
    whitelistPolicy
} from '@dotcms/ai/browser';

// One for the conversation: 20 requests per tool call, 50 per user message by default.
const budget = createRequestBudget();

const connection = dotcmsConnection({
    url: location.origin,
    auth: 'session',
    // Reads go through; anything else waits for the user's Allow / Deny, with what it would send.
    beforeRequest: (request) => request.method === 'GET' || askTheUser(request),
    budget
});

// For each user message, before the agent loop answers it:
budget.startTurn();

const spec = loadLiveSpec((path) => fetch(path, { credentials: 'same-origin' }).then((r) => r.json()));

const tools = {
    search: searchTool(connection, { spec: () => spec }),
    execute: executeTool(connection, { allow: whitelistPolicy })
};
```

- **Session auth.** `auth: 'session'` sends no `Authorization` header and no `Origin`, and fetches with `credentials: 'same-origin'`: the user's session cookie is the credential, so the page holds no token. Of the headers the code passes, only `Accept`, `Content-Type`, `Accept-Language`, `If-Match` and `If-None-Match` go out (matched case-insensitively, `SESSION_HEADERS`); the request still goes without the others, and `run` adds a `[WARN]` line to the logs naming them so the model does not retry blindly. Token auth is unchanged: every caller header passes except `Authorization`, which is always the token, and it still refuses an empty token.
- **Sandbox.** Model-written code runs in a Web Worker inside a hidden `<iframe sandbox="allow-scripts">`. Without `allow-same-origin` the frame has an opaque origin, so the code has no cookie and no storage of the page's, and the frame's own Content-Security-Policy (`SANDBOX_FRAME_CSP`, inherited by its workers) denies every network request and every string-to-code path (`eval`, `Function`, timer strings). The code is compiled into the worker script rather than evaluated. Before anything starts, the page refuses code that calls `import(` (with any whitespace, line terminator, block, line or HTML-like comment before the parenthesis), and parses the code as an async function body without calling it, so a syntax error comes back as the `SyntaxError` and code that closes the wrapper to run outside it is refused. A page whose policy forbids eval skips that parse. As a second layer the worker also loses `Worker`, `SharedWorker`, `caches`, `indexedDB`, `BroadcastChannel`, `WebSocket`, `WebTransport`, `EventSource`, `XMLHttpRequest`, `fetch`, `importScripts`, `navigator.sendBeacon`, `navigator.serviceWorker`, `eval` and the function constructors. The page accepts messages only from that frame's window, and removes the frame when the code finishes, times out or is stopped, which ends the worker; a runaway loop runs in the worker, so the page stays responsive. The code reaches dotCMS only through `api.request`, which the page answers. The page's own policy must allow a `srcdoc` frame with an inline script: dotAdmin's back-end policy (`frame-ancestors 'self'; object-src 'none'`) does.
- **Runtime spec.** There is no bundled spec. `loadLiveSpec(fetchJson)` reads the instance's own `/api/openapi.json` (`LIVE_SPEC_PATH`) and filters it with the same whitelist the build uses (about 1.2 MB in, 165 paths and 480 KB out for the committed `openapi.yaml`, under 10 ms to filter). Pass it to `searchTool` as `spec`: an object, or a function the tool calls when it needs one. Fetch it once and keep it.
- **Whitelist.** `whitelistPolicy` is the request policy that matches the spec's filter: a path the spec would not list is refused before any request leaves. Give it to `executeTool` as `allow`. Its entries match whole path segments, the same way an `allow` list does: `/api/v1/site` admits `/api/v1/site/{id}` but not the rule engine under `/api/v1/sites/...`, and `/api/v1/users` admits the users endpoints. Impersonation (`/api/v1/users/loginas`, `logoutas`, `loginAsData`) and site switching (`/api/v1/site/switch` and everything under it) are excluded. A path is judged the way the server routes it: trailing and repeated slashes are dropped and each segment is percent-decoded before matching, so `/api/v1/users/loginas/` and `/api/v1/users/login%61s` are refused too, and the exclusions ignore case. A path with a matrix parameter (`;`), a backslash, an encoded `/`, a `.` or `..` segment, a malformed escape, or a query or fragment left in it is refused outright.
- **Approval.** `beforeRequest(request)` is asked about each request the policy let through, just before it is sent. Resolve `true` to send it; `false` fails it with a `PolicyError` the code can read, saying the user denied it. While it is pending, the sandbox's timeout is paused, so a person deciding does not time the code out. Which requests need a person is the host's choice.
- **What the approval sees.** `request` (`RequestToApprove`) is `{ method, path, query?, body? }`, settled exactly as the request will go out, so what the user approves is what is sent. `path` is resolved. `query` holds every query parameter, from the path's own query string and the `query` option together, each value already a string (a name given twice maps to an array). `body` is `{ type: 'json', value }`, the JSON that is sent parsed back (a `Date` is already its string, an `undefined` property already gone), or `{ type: 'multipart', fields }`, where a text field is its value and a file is described as `{ file, type, size }` (or `{ file, type, url }` when it would be downloaded), never its bytes. Each is absent when nothing is sent, which includes every GET and HEAD body. A host that reads only `method` and `path` works as before. A request that could never be sent (`body` and `formData` together, a malformed file field) fails with a `ValidationError` before anyone is asked.
- **Request budget.** `budget: createRequestBudget({ perCall, perTurn })` caps the requests model code makes through `api.request`: `perCall` per `execute` or `search` call, `perTurn` across all calls between two `budget.startTurn()`. The defaults are `DEFAULT_REQUESTS_PER_CALL` (20) and `DEFAULT_REQUESTS_PER_TURN` (50); `Infinity` turns one off, and any other value that is not a positive whole number throws. Every request the code asks for counts, including one the policy refuses or the user denies (a malformed path fails before it is counted). The one over a limit fails with a `PolicyError` (code `POLICY`) before the policy, the user or `fetch` sees it, and its message names the limit and its value, so the model can batch or narrow instead of looping. The budget is checked on the host, outside the worker the model's code runs in. The runtime's own reads of the instance context and direct `request()` calls are not counted. Without a `budget` nothing is capped, so the MCP server and other hosts behave as before. A runtime takes the same option: `createRuntime({ ..., budget })`, with `createRequestBudget` also exported from `@dotcms/ai/runtime`.
- **Cancel.** `execute(input, { abortSignal })` stops the worker and any request in flight when the signal aborts, and the call returns `AbortError: Execution was cancelled`. The AI SDK passes the agent loop's signal there. A page should also deny any approval still pending when it cancels.
- A `url` file field cannot be downloaded from a page; send the content as base64 `data` instead.

`dotcmsConnection` takes an optional second argument that replaces parts of the browser platform, for a test where there is no `Worker`: `dotcmsConnection(config, { createSandbox })`.

## Custom, typed operations — `defineAdapter`

Instead of permitting paths on a generic `request`, expose **named operations** an LLM can call by name, with Zod-validated input and a declared output contract. This is the governed path in practice — the model sees `scan`, not `/api/**`:

```ts
import { defineAdapter, createSandbox } from '@dotcms/ai/sandbox';
import { z } from 'zod';

const a11y = defineAdapter({
    name: 'a11y',
    methods: {
        scan: {
            description: 'Scan a page URL; returns axe findings',
            input:  z.object({ url: z.string().url() }),
            output: z.object({ findings: z.object({ violations: z.array(z.any()) }).loose() }),
            handler: ({ url }, { request }) =>
                request({ method: 'POST', path: '/api/v1/page-scanner/a11y/check', body: { url } })
        }
    }
});

const sandbox = createSandbox({
    adapters: [a11y],
    timeout: 120_000,
    request: (opts) => dotcms.request(opts) // host capability; the runtime provides one
});
await sandbox.run(`return (await a11y.scan({ url: 'https://demo.dotcms.com/' })).findings.violations;`);
```

- **`input` is mandatory** — it is the *trust* boundary (args come from model code; validate before the handler runs).
- **`output` is required for any model-facing adapter** — it is the *tool-contract* boundary (the result schema the LLM plans against; becomes the auto-generated tool definition). Use **loose/passthrough** output schemas so a new REST field doesn't break the contract. Adapters *without* `output` are typed as not model-exposable and are withheld from the auto-generated tool descriptions (`describeAdapterForLLM`).

## Error model

A single typed hierarchy, surfaced identically from `request()` and `run()` (one `requestCore`): `ValidationError`, `PolicyError`, `HttpError` (carries status + body), `NetworkError` (no response at all: refused, reset, DNS), `TimeoutError`, `AbortError`, `SandboxError`, `RuntimeError` — all subclasses of `DotCMSError`, each with a stable `code` and a serializable `toJSON()`. The model-facing string an MCP tool builds is *formatting on top of* this model — in `@dotcms/ai/tools` that formatting is the `ToolFailure` every tool resolves to on failure, which adds the `retryable` flag a model needs to decide whether to try again.

```ts
import { isDotCMSError, HttpError } from '@dotcms/ai/runtime';
try { await dotcms.request({ path: '/api/v1/site' }); }
catch (e) { if (e instanceof HttpError) console.error(e.status, e.body); }
```

## Threat model — capability confinement, NOT adversarial isolation

The governance above is **capability confinement for trusted code generators** — it stops your own model from doing something it shouldn't, not an attacker from breaking out.

- **Stops accidental egress:** `fetch`/`XMLHttpRequest`/`WebSocket`/`EventSource`/`sendBeacon` throw; `require` removed; dynamic `import()` is blocked at the source level (so `import('node:fs')`/`import('node:net')` can't re-open host access); `process.env` emptied; worker spawned with `env:{}`.
- **Stops runaway cost:** wall-clock timeout, `resourceLimits` memory/stack caps, and an `AbortSignal` threaded to adapter calls so a timeout aborts in-flight host work.
- **Does NOT stop hostile code** on Node and Bun. User code runs via `new AsyncFunction(code)` in the same V8 isolate as the worker harness — hostile code can reach shared globals, and the `import()` block is a source-level guard (not hardened against deliberate obfuscation). The intended threat is "our own model hallucinates a `DELETE` or an infinite loop," not "an attacker submits malicious JS." The browser sandbox is the exception: there the boundary is the browser's own (an opaque-origin frame under a policy that denies network), because the model reads content an attacker can write and runs with the user's session; see "Sandbox" under `@dotcms/ai/browser`.

**If you must run genuinely untrusted code, bring your own process/microVM isolation.**

## Support matrix

- **Node** ≥ 20, **Bun** (native Web Workers). Both worker backends behave identically.
- **Browsers** with Web Workers and blob URLs, through `@dotcms/ai/browser` only. The other subpaths assume Node or Bun.
- **OpenAPI spec ↔ server version:** `@dotcms/ai/spec` is generated from the `openapi.yaml` this repository's backend commits (see "Regenerating the spec"). It is a filtered snapshot, not a live contract. A host that talks to a different server version can pass `searchTool` that server's own spec instead, as `@dotcms/ai/browser` does with `loadLiveSpec`.
- **Semver:** subpaths are part of the public API; a breaking change to any subpath is a major.

## Regenerating the spec

`src/generated/spec.json` is **build-generated and git-ignored**: it is not committed. The `build` and `test` targets run `sdk-ai:generate-spec` first (through `dependsOn`), so you rarely run it by hand; do so to refresh the local copy or inspect the output.

```bash
# Reads the backend's committed dotCMS/src/main/webapp/WEB-INF/openapi/openapi.yaml; no server needed
pnpm nx run sdk-ai:generate-spec

# Or another local OpenAPI YAML file (a path, not a URL)
pnpm nx run sdk-ai:generate-spec -- /path/to/openapi.yaml
```

The script reads YAML only and never fetches. It filters the spec to the endpoints in `ALLOWED_PREFIXES`, less `EXCLUDED_PATTERNS` (both in `src/spec/transform.ts`, the same code `loadLiveSpec` and `whitelistPolicy` use), keeps request/response `$ref`s, and prunes `components.schemas` to the schemas those endpoints reference. Keeping `$ref`s rather than dereferencing dedupes shared schemas and keeps the file near 500 KB. The output is compact JSON, machine-read only: use `jq` to inspect it. The `sdk-ai` cache key includes a hash of `openapi.yaml`, so a backend change to it rebuilds the spec.

## Commands

```bash
pnpm nx run sdk-ai:build                       # Build (ESM + CJS, dual)
pnpm nx run sdk-ai:test                        # Run tests
pnpm nx run sdk-ai:lint                        # Lint src + scripts
pnpm nx run sdk-ai:generate-spec -- <yaml-path>   # Refresh spec.json
```
