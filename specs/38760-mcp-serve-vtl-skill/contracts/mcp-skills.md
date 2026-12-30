# Contract: MCP messages the server must answer

**Date**: 2026-12-01 | **Plan**: [../plan.md](../plan.md)

Transport: stdio, one JSON-RPC 2.0 message per line. Protocol version used by the tests:
`2025-06-18`. The shapes below are what `xmcp` 1.13.0 emits for the MCP Skills extension
(`io.modelcontextprotocol/skills`, beta) and what `src/smoke/server-boot.spec.ts` asserts. The
extension is in beta, so a later `xmcp` release may change them; the smoke test is what will say
so.

In every exchange, stderr stays empty and the process does not exit (FR-004).

## 1. `initialize`

Request:

```json
{ "jsonrpc": "2.0", "id": 1, "method": "initialize",
  "params": { "protocolVersion": "2025-06-18",
              "capabilities": { "extensions": { "io.modelcontextprotocol/skills": {} } },
              "clientInfo": { "name": "<client>", "version": "<v>" } } }
```

Response must satisfy (FR-005):

- no `error`;
- `result.protocolVersion` is present;
- `result.capabilities.extensions["io.modelcontextprotocol/skills"]` is present;
- `result.capabilities.resources` is present.

## 2. `tools/list`

Response must satisfy (FR-002): `result.tools[].name`, sorted, equals exactly

```text
download_assets, execute, page_create, page_place_content, page_verify, search, upload_assets
```

## 3. `skills/list`

Request: `{ "jsonrpc": "2.0", "id": 2, "method": "skills/list" }`

Response must satisfy (FR-006, FR-007):

- no `error`, and no `result.nextCursor` (one skill, one page);
- `result.skills` contains an entry with `uri` equal to
  `skill://dot-ui-vtl-migration/SKILL.md`;
- that entry's `frontmatter.name` is `dot-ui-vtl-migration`, and its `frontmatter.name` and
  `frontmatter.description` equal the frontmatter of the `SKILL.md` in the repository;
- that entry's `resources[].uri`, sorted, equals exactly:

```text
skill://dot-ui-vtl-migration/SKILL.md
skill://dot-ui-vtl-migration/reference/instance-migration.md
skill://dot-ui-vtl-migration/reference/migration-guide.md
skill://dot-ui-vtl-migration/scripts/vtl_migration.py
```

Each `resources[]` entry carries `uri`, `digest` (`sha256:<hex>`) and `size` (bytes).

## 4. `resources/read`

Request, once per manifest `uri`:

```json
{ "jsonrpc": "2.0", "id": 3, "method": "resources/read",
  "params": { "uri": "skill://dot-ui-vtl-migration/scripts/vtl_migration.py" } }
```

Response must satisfy (FR-008, FR-010):

- no `error`;
- the bytes of `result.contents[0]` (`text` as UTF-8, or `blob` as base64) have a SHA-256 equal
  to the manifest `digest` and a length equal to the manifest `size`;
- those bytes contain none of the forbidden references listed in
  [../data-model.md](../data-model.md).

## 5. What the server never does

- It does not execute `scripts/vtl_migration.py` (FR-009). The contract offers no method for it.
- It does not contact another repository to produce any of the above (FR-013, FR-014).

## Not part of this contract

Prompts, resource templates, Tasks, Elicitation and file uploads. `paths.prompts` and
`paths.resources` stay `false` in `xmcp.config.ts`.
