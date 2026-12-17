# Feature Specification: Serve the VTL Migration Skill from the dotCMS MCP Server

**Feature Branch**: `cursor/38760-mcp-skills-spike-0a13`

**Created**: 2026-12-01

**Status**: Draft

**Type**: New Feature (spike)

**Issue**: [Spike: serve the dot-ui-vtl-migration skill from the dotCMS MCP server via the MCP Skills extension (#38760)](https://github.com/dotCMS/core/issues/38760)

**Input**: User description: "Prove that configuring the dotCMS MCP server is enough for a client to get the VTL custom-field migration skill and use it, by serving the skill through the MCP Skills extension. Keep the result as a draft spike. An implementation spike already exists as PR dotCMS/core#38771."

## Background

The dotCMS MCP server (`@dotcms/mcp-server`) gives AI clients seven tools for working with a
dotCMS instance. It serves tools only.

The VTL custom-field migration skill teaches an AI client how to convert a legacy Dojo/Dijit
custom field to the modern custom-field API. Today a user gets that skill in one of two ways:
copying a skill folder into their project by hand, or installing a separate plugin. Both are a
second setup step, on top of configuring the MCP server, and both leave a copy on disk that goes
stale.

The MCP Skills extension (`io.modelcontextprotocol/skills`, beta) lets a server publish skills,
including their bundled scripts, next to its tools. A client discovers them when it connects. The
server only distributes the files: a bundled script runs on the client, and only after the user
explicitly approves it.

This is a spike. Its output is evidence (a working draft and a recorded result), not a released
capability.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Existing MCP server users keep working after the upgrade (Priority: P1)

A developer already uses the dotCMS MCP server for its seven tools. Serving skills requires a
major upgrade of the framework the server is built on. After that upgrade, the developer's
existing setup behaves exactly as before: the same seven tools, the same way of launching the
server, no new noise on the connection.

**Why this priority**: The upgrade affects everyone who runs the server, whether or not they
ever use a skill. If it breaks or changes the tools, the spike has done harm before it has
proved anything.

**Independent Test**: Build the server, start it the way a client does, and list its tools. The
list is exactly the seven tools that existed before, and nothing else.

**Acceptance Scenarios**:

1. **Given** the upgraded server is built, **When** a client connects and lists the tools,
   **Then** it receives exactly `download_assets`, `execute`, `page_create`,
   `page_place_content`, `page_verify`, `search` and `upload_assets`.
2. **Given** the upgraded server, **When** its build, lint and test checks run, **Then** all
   three pass.
3. **Given** a client that speaks to the server over standard input and output, **When** the
   server starts, **Then** it writes nothing to that channel except protocol messages.

---

### User Story 2 - A client discovers the skill just by connecting (Priority: P1)

A developer configures the dotCMS MCP server in their AI client and does nothing else. The VTL
migration skill appears in the client, identified as coming from the dotCMS server. No folder was
copied and no plugin was installed.

**Why this priority**: This is the claim the spike exists to prove. Every other story depends
on it.

**Independent Test**: Connect a client to the built server and ask what skills it offers. The
VTL migration skill is listed with its description and its files, and every file can be fetched
intact.

**Acceptance Scenarios**:

1. **Given** a client connects to the built server, **When** the connection is established,
   **Then** the server announces that it supports the skills extension and that it serves
   resources.
2. **Given** a connected client, **When** it asks for the list of skills, **Then** it receives
   one skill, addressed as `skill://dot-ui-vtl-migration/SKILL.md`, whose list of files includes
   the skill instructions, the two reference documents and the migration script.
3. **Given** the list of files for the skill, **When** the client fetches each one, **Then** the
   content it receives matches the size and the checksum the server declared for that file.
4. **Given** a developer using Claude Code connected to a locally built server and a dotCMS
   instance, **When** they look at the available skills, **Then** the VTL migration skill shows
   up as coming from the dotCMS server.

---

### User Story 3 - Migrate a single custom field with no script (Priority: P2)

A developer pastes one legacy custom-field template into their AI client and asks for it to be
migrated. They get back a single block they can paste into the Custom Field: the migrated code
for the new editor, and the original code untouched as the fallback for the old editor. Nothing
runs on their machine.

**Why this priority**: This is the mode every client can use, including clients that cannot run
code. It proves the served skill is usable, not just listed.

**Independent Test**: With the skill coming only from the server, paste a legacy field and ask
for the migration. The reply is one inline result and no script was run.

**Acceptance Scenarios**:

1. **Given** Claude Code connected to the local build, with no copy of the skill on disk,
   **When** the developer pastes a legacy custom field and asks for the migration, **Then** the
   reply is a single inline result: migrated code inside
   `#if( $structures.isNewEditModeEnabled() )` and the original code unchanged inside `#else`.
2. **Given** the same request, **When** the client produces the result, **Then** it does not run
   the bundled script and does not ask to run it.

---

### User Story 4 - Dry-run a migration of every legacy field on an instance (Priority: P3)

A developer asks their AI client to dry-run the migration of every legacy custom field on the
connected dotCMS instance. The client asks for approval before it runs the bundled script, reads
everything it needs from the instance through the MCP server's tools, and writes nothing to the
instance.

**Why this priority**: It is the largest unknown. This path has never been run against a live
instance, and it only works in clients that can run code. A recorded failure here is still a
useful spike result.

**Independent Test**: In Claude Code, connected to the local build and a dotCMS instance, ask
for a whole-instance dry run and record what happened at each step.

**Acceptance Scenarios**:

1. **Given** Claude Code connected to the local build and a dotCMS instance, **When** the
   developer asks for a dry run of the whole instance, **Then** the client asks for explicit
   approval before it runs the bundled script.
2. **Given** the developer approves, **When** the script runs, **Then** it runs with a plain
   Python 3 interpreter and needs nothing else installed, no credentials and no network access.
3. **Given** the dry run is in progress, **When** the client reads content types, field bodies
   or files from the instance, **Then** every read goes through the MCP server's tools.
4. **Given** the dry run finishes or fails, **When** the developer reports the result, **Then**
   the pull request records the transcript and names the step that failed, if any.
5. **Given** a dry run, **When** it completes, **Then** nothing on the instance has changed.

---

### User Story 5 - The served skill is self-contained and clean (Priority: P2)

A maintainer of the MCP server needs to trust what the server hands to clients. The point of the
feature is that the skill lives inside the MCP server and that is all there is to it: the copy in
the server is the one that ships, it is reviewed like any other file in the repository, and
neither building nor running the server depends on any other repository. That copy must never
tell a client to use a credential, an extra tool or a file path that only exists inside the
dotCMS core repository.

**Why this priority**: A served file that mentions a token or a local path is wrong for every
client that receives it. And a server that has to consult another repository to know what its
own skill contains has not delivered the "configure the server and you are done" promise.

**Independent Test**: Add a forbidden reference to one served file and run the server's checks:
they fail and name the file. Build the server with every other code repository unreachable: the
skill is still built in and served complete.

**Acceptance Scenarios**:

1. **Given** the served files, **When** the checks run, **Then** they fail if any served file
   refers to `uv`, `DOTCMS_TOKEN`, `BASE_URL`, REST basic authentication, or a path local to the
   dotCMS core repository.
2. **Given** a machine with no access to any other code repository, **When** the server is built
   and started, **Then** no step of the build fails on the skill, and the skill is served
   complete.
3. **Given** the pull request for the spike, **When** a reviewer reads it, **Then** it states
   that the copy inside the MCP server is the one that ships and that it is not compared against
   any other copy.

---

### Edge Cases

- The copy of the skill in the agent-toolkit repository, or the hand-copied folder, changes
  later. Nothing happens here: the served copy is independent, and bringing a change across is a
  deliberate, reviewed edit to the files in the MCP server.
- The server is built with no access to other code repositories. Nothing about the skill is
  fetched from elsewhere, so the skill cannot be the reason a build fails. (The build's existing
  step that reads the dotCMS API description from a dotCMS instance is unrelated and unchanged.)
- The skills extension enforces rules on a skill's name and description (the name must equal the
  skill's folder name, and the description has a 1024-character limit). The served skill
  satisfies both, or the server does not build.
- A client that cannot run code (for example a chat client with no local execution) connects.
  It gets the single-field mode only. The whole-instance mode is not available to it.
- A client that can run code has no Python 3 interpreter. The whole-instance mode cannot run;
  the single-field mode still works.
- The user declines to approve the bundled script. Nothing runs, and the single-field mode still
  works.
- The developer has another copy of the skill on disk (the hand-copied folder or the plugin) in
  the same session. The skill may then come from disk, so the manual checks must be run without
  those copies.
- A file that is not a tool is placed where the server looks for tools. The server's existing
  guard still rejects it after the upgrade.

## Requirements *(mandatory)*

### Functional Requirements

**Upgrade without regression**

- **FR-001**: The MCP server MUST be built on a version of its framework that can serve skills
  through the MCP Skills extension (xmcp 1.10.0 or later).
- **FR-002**: The MCP server MUST continue to expose exactly the seven existing tools, with no
  tool added, removed or renamed.
- **FR-003**: The server's build, lint and test checks MUST pass after the upgrade.
- **FR-004**: When launched over standard input and output, the server MUST NOT write anything
  to that channel other than protocol messages.

**Serving the skill**

- **FR-005**: On connection, the server MUST declare support for the MCP Skills extension and
  for resources.
- **FR-006**: The server MUST list one skill, addressed as
  `skill://dot-ui-vtl-migration/SKILL.md`.
- **FR-007**: The skill's list of files MUST contain the skill instructions, its reference
  documents and the migration script, and no other file.
- **FR-008**: For every file in that list, the content the server returns MUST match the size
  and checksum the server declares for it.
- **FR-009**: The server MUST only distribute the skill's files. It MUST NOT run the bundled
  script itself.

**Content of the served skill**

- **FR-010**: No served file may refer to `uv`, `DOTCMS_TOKEN`, `BASE_URL`, REST basic
  authentication, or a path local to the dotCMS core repository. An automated check MUST fail
  when one does.
- **FR-011**: The served skill MUST direct the client to do all reading from, and writing to, a
  dotCMS instance through the MCP server's tools.
- **FR-012**: The bundled script MUST need only a Python 3 interpreter and its standard library:
  no additional installer, no credentials and no network access.

**Source of truth**

- **FR-013**: The copy of the skill inside the MCP server MUST be the one that ships. Building,
  testing and running the server MUST NOT fetch the skill, or compare it, against the
  agent-toolkit repository or any other copy.
- **FR-014**: The server MUST build and serve the skill complete with no network access to
  another repository.
- **FR-015**: The pull request MUST record that source-of-truth decision and the reason for it.

**Evidence**

- **FR-016**: Automated tests MUST cover the tool list, the declared capabilities, the skill
  listing, the per-file size and checksum, and the forbidden references, against the built
  server started the way a client starts it.
- **FR-017**: The pull request MUST record the result of the two manual checks (single field,
  and whole-instance dry run) with their transcripts, and name the step that failed, if any.

### Out of Scope

- Moving the migration script into the server as a tool, so that no client needs Python. This
  is a follow-up.
- Serving any other skill.
- The other new MCP capabilities: Tasks, Elicitation and File Uploads.
- Any change to the migration logic.
- Removing the skill from the hand-copied folder or from the agent-toolkit plugin.
- Publishing the server to npm.

### Key Entities

- **Skill**: A named set of instructions an AI client can load, with a description that tells
  the client when to use it. Here: the VTL custom-field migration skill.
- **Skill file list (manifest)**: The files that make up a skill, each with an address, a size
  and a checksum, so a client can verify what it received.
- **Bundled script**: A program shipped inside the skill. It runs on the client's machine, never
  on the server, and only after the user approves it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A developer who has only configured the dotCMS MCP server sees the VTL migration
  skill in their client with zero additional setup steps (no folder copied, no plugin
  installed).
- **SC-002**: The server offers exactly seven tools before and after the change: zero added,
  zero removed, zero renamed.
- **SC-003**: 100% of the files in the skill's file list are returned with the declared size and
  checksum.
- **SC-004**: Zero served files contain a forbidden reference (an extra installer, a token name,
  an instance URL variable, REST basic authentication, or a core-local path).
- **SC-005**: A single legacy field is migrated in one reply, with zero scripts run.
- **SC-006**: A whole-instance dry run makes zero changes to the instance, asks for approval
  before any script runs, and its outcome is recorded step by step, whether it succeeds or
  fails.
- **SC-007**: The server builds and serves the skill with zero requests to any other repository.
- **SC-008**: A reviewer can tell from the pull request alone which copy of the skill is the one
  that ships.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: The dotCMS MCP server, a recent part of the product, not a
  legacy area. The skill it will serve is about legacy content: custom fields written against
  the old Dojo/Dijit editor API. This feature distributes the skill; it does not change what the
  skill does or how custom fields behave.
- **Backward-compatibility expectations**: Everyone running the MCP server must keep the seven
  tools and the same way of launching it. One compatibility change is expected: the published
  server needs Node 22.12 or newer, because the upgraded build toolchain does. The hand-copied
  skill folder and the agent-toolkit plugin keep working and are not deprecated here.
- **Known related decisions**: The custom-field migration work this builds on (#38007, #36078,
  #37699, #37768) and the MCP-driven version of the skill in dotCMS/agent-toolkit#1. The MCP
  Skills extension is in beta, so its contract can still change. The plan will consult
  `dotCMS/platform-adrs`.

## Assumptions

- The implementation already exists as a draft (pull request #38771). This spec is written
  after it, to state what the spike must prove, so the usual order (spec approved, then tests,
  then code) does not apply as written. How to reconcile that with the test-first rule is for
  the developer to decide before planning.
- The skill's content was taken once from the MCP-driven version in dotCMS/agent-toolkit and
  adapted to be served: its name equals its folder name (`dot-ui-vtl-migration`), its description
  fits the 1024-character limit, and it has no reference to files in the dotCMS core repository.
  From then on the copy in the MCP server stands on its own (decided by the developer on
  2026-12-01): the point is that the skill is inside the MCP server, and nothing more.
- The other copies (the hand-copied folder and the agent-toolkit plugin) may differ from the
  served one over time. Keeping them aligned is not part of this spike.
- The draft pull request (#38771) currently compares the served files against agent-toolkit on
  every build. Under this spec that comparison and its pinned-version record are removed.
- The framework version actually adopted is 1.13.0, not the 1.10.0 minimum, because of the
  workspace's seven-day waiting period for newly released packages.
- The two manual checks are run by the developer in Claude Code, against a real dotCMS instance,
  with no other copy of the skill available in that session.
- The whole-instance flow may fail. Three things are unproven: whether a file can be downloaded
  by its path, whether a multipart publish works through the tools, and whether the list of
  content types the client gets is complete. A recorded failure satisfies the spike.
- Clients without code execution are expected to get the single-field mode only. That is an
  accepted limit of the spike, not a defect.
