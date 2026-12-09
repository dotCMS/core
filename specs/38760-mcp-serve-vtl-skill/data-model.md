# Data Model: Serve the VTL Migration Skill from the dotCMS MCP Server

**Date**: 2026-12-01 | **Plan**: [plan.md](./plan.md)

Nothing is stored in a database. The "data" is a directory of files in the repository and the
shape in which the built server presents them to a client.

## Skill (on disk)

One directory under `core-web/apps/mcp-server/src/skills/`. The directory name is the skill's
identity.

| Field | Value for this feature | Rule |
|-------|------------------------|------|
| Directory | `dot-ui-vtl-migration` | Becomes the host part of every address: `skill://dot-ui-vtl-migration/...` |
| `SKILL.md` frontmatter `name` | `dot-ui-vtl-migration` | Must equal the directory name, or the server does not build |
| `SKILL.md` frontmatter `description` | 1008 characters | At most 1024 characters, or the server does not build |
| `SKILL.md` body | The migration instructions | Must direct all instance I/O through the MCP tools (FR-011) |

## Skill files

Exactly four. Adding or removing one changes what the smoke test expects (FR-007).

| Path inside the skill | Role | Approx. size |
|-----------------------|------|--------------|
| `SKILL.md` | Instructions and entry point | 23 KB |
| `reference/instance-migration.md` | Whole-instance procedure | 13 KB |
| `reference/migration-guide.md` | API mapping reference | 57 KB |
| `scripts/vtl_migration.py` | Bundled script. Python 3, standard library only. Runs on the client after user approval; never run by the server or the build (FR-009, FR-012) | 44 KB |

**Content rule for every file (FR-010)**: no reference to `uv` (as a whole word),
`DOTCMS_TOKEN`, `BASE_URL`, REST basic authentication (`Authorization: Basic`, `HTTPBasicAuth`),
or a core-local path (`.claude/skills`, `core-web/`, `dotCMS/src`, `dotCMS/core`,
`migrate_custom_fields`, `apps/mcp-server/`).

## Skill entry (as served)

What one item of the `skills/list` result looks like. See
[contracts/mcp-skills.md](./contracts/mcp-skills.md) for the messages.

| Field | Meaning |
|-------|---------|
| `uri` | `skill://dot-ui-vtl-migration/SKILL.md` |
| `frontmatter.name` | Same as the file's frontmatter |
| `frontmatter.description` | Same as the file's frontmatter |
| `resources[]` | The manifest: one entry per skill file |

## Manifest entry (as served)

| Field | Meaning | Rule |
|-------|---------|------|
| `uri` | `skill://dot-ui-vtl-migration/<path inside the skill>` | One per file, four in total |
| `digest` | `sha256:<hex>` of the file's bytes | Must equal the SHA-256 of what `resources/read` returns for that `uri` (FR-008) |
| `size` | Byte length | Must equal the byte length of what `resources/read` returns (FR-008) |

## Relationships

```text
MCP server ──serves──> 7 tools            (unchanged)
           └─serves──> 1 skill ──has──> 4 manifest entries ──each resolves to──> 1 resource
```

## Removed by this plan

The spike had two more entities. Both go away with the decision that the server's copy stands
alone (research decision 1):

- **Source pin**: the agent-toolkit commit the files were taken from
  (`scripts/skill-upstream.json`).
- **Allowed edit**: a recorded text replacement between that commit's files and the served ones.

## State

None. The skill is static for the life of a build. There are no transitions.
