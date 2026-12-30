# Feature Specification: Optional JSON Log Format with ECS Field Names

**Feature Branch**: `issue-38947-json-log-format`

**Created**: 2026-12-09

**Status**: Draft

**Type**: New Feature

**Input**: dotCMS can write its application log as one JSON object per line, with field names from the Elastic
Common Schema (ECS), so that log collectors read the fields directly instead of parsing text. One setting turns it
on; it is off by default (dotCMS/core#38947).

## Background

dotCMS writes its application log as plain text lines, to standard output and, in the Docker image, also to a log
file (`dotcms.log`). A log collector (for example Grafana Alloy, an OpenTelemetry collector, Fluent Bit or an
operator's own forwarder) has to parse those lines with patterns to get the time, level, logger and message out of
them, and a stack trace spreads over many physical lines that the collector must stitch back together with
multi-line rules. Those patterns break when the text format changes, and a missed multi-line rule splits one error
into dozens of unrelated records.

This feature adds an optional JSON format for the same entries. Each entry becomes one JSON object on one line, with
field names from ECS, a schema that log collectors and search tools already understand. A stack trace stays inside
its entry. Nothing about what is logged, or when, changes: only the way each entry is written.

It fits with two pieces of related work:

- The structured audit events stream (dotCMS/core#38764) writes one JSON object per line with ECS 9.4 field names and
  `event.dataset` set to `dotcms.audit`. Application log lines in the same shape let one collector pipeline handle
  both streams, told apart by that one field. It also removes a known difficulty recorded in that plan: on standard
  output, an audit line can today follow an unfinished piece of a long text application line on the same physical
  line, so a collector cannot recognise audit lines by their start. Writing JSON alone does not change that, because
  a long line reaches standard output in pieces; this feature also requires each JSON application line to reach
  standard output in one uninterrupted write (FR-020), so that with the format on every line the logging system writes
  there is a whole JSON object that starts a physical line.
- The Observability portlet's Log viewer (dotCMS/core#38932) shows a node's recent log entries. Today it copies each
  entry from the logging system as it is logged and holds the copies in memory. On a node that writes its log file in
  the JSON format, the viewer reads its entries from that file instead, so one structured output serves both outside
  collectors and the viewer, and the node keeps no second copy in memory. On every other node the in-memory capture
  stays, unchanged, so the viewer works whichever format is chosen.

The roles used below are:

- **Platform operator**: the person who deploys and configures dotCMS and its log collection, for a self-hosted
  installation or a hosted environment.
- **Log consumer**: anyone who reads the collected logs in a search or monitoring tool, such as a developer, a support
  engineer or an on-call engineer.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Turn on JSON logs and have a collector read the fields (Priority: P1)

As a platform operator, I set one setting and restart, and from the first line onward the application log on standard
output and in the log file is written as one JSON object per line, so that my collector reads the time, level,
logger and message as fields without any parsing pattern.

**Why this priority**: This is the feature. Every other story refines it.

**Independent Test**: Start dotCMS with the setting on, use the product briefly, stop it, and feed standard output
and the log file to a JSON line parser. Every line written by the logging system parses as one JSON object carrying
the fields listed under Key Entities, and the values match the entries that were logged.

**Acceptance Scenarios**:

1. **Given** the setting is on, **When** dotCMS starts, **Then** the first entry the logging system writes, and every
   entry after it, is one JSON object on one line on standard output.
2. **Given** the setting is on and the installation writes a log file, **When** entries are logged, **Then** the log
   file receives the same JSON lines.
3. **Given** a JSON line, **When** a collector reads it, **Then** it finds the time as `@timestamp`, the level as
   `log.level`, the logger as `log.logger`, the message as `message`, the thread as `process.thread.name`, and the
   ECS version as `ecs.version`.
4. **Given** the setting is on, **When** an administrator changes a logger's level at runtime (for example through the
   Observability portlet or the existing logging tools), **Then** entries keep being written as JSON.
5. **Given** the setting is on, **When** the operator reads the product documentation, **Then** it says how to turn
   the format on, which destinations it applies to, and shows a sample line with every field explained.

---

### User Story 2 - A stack trace stays inside its own entry (Priority: P1)

As a log consumer, I see an error and its stack trace as one record in my search tool, so that I can read the whole
failure in one place and count errors correctly.

**Why this priority**: Split stack traces are the main reason text logs are hard to collect, and errors are the
entries people search for most.

**Independent Test**: With the setting on, log an error with an exception that has a cause and a suppressed
exception, and log a message that contains line breaks. Each produces exactly one line, and the line holds the whole
message and stack trace.

**Acceptance Scenarios**:

1. **Given** an entry logged with an exception, **When** it is written, **Then** the line carries the exception's type
   as `error.type`, its message as `error.message`, and the full stack trace, including every cause and suppressed
   exception, as `error.stack_trace`, all inside the same JSON object.
2. **Given** a message containing line breaks, tabs or other control characters, **When** it is written, **Then** they
   are escaped inside the JSON string and the entry is still one physical line.
3. **Given** the stack-trace filtering an installation has configured today (framework packages collapsed to a
   "suppressed lines" note), **When** an exception is written as JSON, **Then** the same filtering applies to
   `error.stack_trace`.

---

### User Story 3 - Off by default, and turning it off restores text (Priority: P1)

As a platform operator who does not turn the setting on, I see no change at all after upgrading, and as one who did
turn it on, I can return to text output by turning it off and restarting.

**Why this priority**: Most installations, and every collector already set up for the text format, depend on the
current output. Changing it silently would break their log collection.

**Independent Test**: Start the new release without the setting and compare its output with the previous release's
output for the same start-up: the lines have the same format. Then turn the setting on, restart, turn it off, restart,
and confirm text output returns.

**Acceptance Scenarios**:

1. **Given** the setting is absent, **When** dotCMS runs, **Then** standard output and the log file are written
   exactly in today's text formats, including any custom patterns the installation sets through the existing logging
   environment variables.
2. **Given** the setting was on, **When** it is turned off and dotCMS restarts, **Then** output returns to the text
   format with no other action needed.
3. **Given** the setting has a value that is not recognised (for example a misspelling), **When** dotCMS starts,
   **Then** the output stays in text format and one warning at start names the value that was ignored and the values
   that are accepted.

---

### User Story 4 - Tell lines from several nodes, and from the audit stream, apart (Priority: P2)

As a log consumer looking at logs collected from a cluster, I can see which node and which release wrote each line,
and I can separate application log lines from audit event lines with one field, so that one collector pipeline
handles everything.

**Why this priority**: Combined logs from several nodes are the normal case in a hosted cluster, but a single-node
installation gets full value from Stories 1 to 3 without this.

**Independent Test**: Run two nodes with the setting on and the audit stream's standard-output copy on, collect both
nodes' standard output into one place, and filter by node name, by release and by dataset.

**Acceptance Scenarios**:

1. **Given** lines from several nodes in one place, **When** a consumer filters on `service.node.name`, **Then** they
   see only one node's lines; `service.version` names the release that wrote each line.
2. **Given** application log lines and audit event lines on the same standard output, **When** a collector routes on
   `event.dataset`, **Then** application lines carry `dotcms.log` and audit lines carry `dotcms.audit`.
3. **Given** a node writes both streams, **When** the two are compared, **Then** every field present in both
   (`@timestamp` format, `ecs.version`, `service.node.name`, `service.version`) has the same name and, for the same
   node and start, the same value.
4. **Given** the setting is on and audit lines are also written to standard output, **When** long application entries
   with large stack traces are written at the same time as audit lines, **Then** every physical line on standard
   output written by the logging system is one whole JSON object, so a collector can match audit lines from the start
   of a line.

---

### User Story 5 - A custom logging configuration is left alone (Priority: P2)

As a platform operator who supplies my own logging configuration file, I keep exactly the output my file defines,
whether or not the setting is present, so that this feature can never override choices I made deliberately.

**Why this priority**: Fewer installations do this, but for them an unexpected change in output would be a
regression they did not ask for.

**Independent Test**: Start dotCMS with an installation-supplied logging configuration and the setting on, and
confirm the output is exactly what the supplied configuration defines.

**Acceptance Scenarios**:

1. **Given** an installation that replaces the shipped logging configuration with its own, **When** the setting is on,
   **Then** the output is defined only by the installation's configuration.
2. **Given** an installation that wants JSON with its own configuration, **When** its operator reads the
   documentation, **Then** it describes what the shipped configuration does when the setting is on, so they can
   reproduce it in their own file.

---

### User Story 6 - The Log viewer reads the JSON log file (Priority: P2)

As an administrator of a node that writes JSON logs, I use the Observability portlet's Log viewer with the same
filters, paging, following and download as before, while the node reads the entries from its log file instead of
holding a copy of each one in memory.

**Why this priority**: The viewer already works without this. The gain is one source for the viewer and the collectors
and less memory used on each node, and it needs Stories 1 and 2 first.

**Independent Test**: Start a node from the Docker image with the setting on and the Observability feature on, write a
known set of entries large enough to make the log file roll, and use each filter, paging, following and download in
the Log viewer. The entries shown are exactly the matching ones, and no capture is attached to the logging system.
Restart with the setting off and confirm that the viewer shows new entries from the in-memory capture.

**Acceptance Scenarios**:

1. **Given** the node writes a JSON log file, **When** the administrator opens the Log viewer, **Then** it shows the
   newest entries from that file, and the in-memory capture is not attached.
2. **Given** the setting is off and the shipped logging configuration is in use, **When** the administrator opens the
   Log viewer, **Then** it shows entries from the in-memory capture, exactly as it does without this feature.
3. **Given** the administrator is following new entries, **When** the log file rolls, **Then** the viewer keeps
   following, with no entry repeated and none left out.
4. **Given** the log file rolled a moment ago and the new file is nearly empty, **When** the administrator opens the
   Log viewer, **Then** it also shows the entries that are now in the archived files.
5. **Given** the node writes a JSON log file and has restarted, **When** the administrator opens the Log viewer,
   **Then** the entries written before the restart are still shown, as long as the log files are still there.
6. **Given** an installation with its own logging configuration, **When** that configuration writes no log file in the
   product's JSON format, **Then** the Log viewer uses the in-memory capture, whatever the setting says.

---

### Edge Cases

- **Very long messages and stack traces**: a value longer than its maximum length (see FR-016 and Assumptions) is cut
  at that length, never in the middle of a character, and the line lists the names of the fields that were cut. The
  entry is still written. Without a bound a single entry could exceed what collectors accept for one record.
- **Characters that are not valid text or are control characters**: unpaired surrogate characters are replaced with
  the Unicode replacement character; control characters, including line breaks and the Unicode line and paragraph
  separators, are escaped. The line is valid JSON, in valid UTF-8, and never contains a raw line break before its end.
- **Messages that contain JSON or look like log lines**: the text is written as an escaped string value of `message`.
  It is never merged into the line's own fields, so a message cannot add, replace or forge fields.
- **Exceptions with causes and suppressed exceptions**: all of them appear in `error.stack_trace`, in the same order
  and with the same filtering as the text format. `error.type` and `error.message` describe the outermost exception.
- **An exception whose message or description cannot be produced**: if reading the exception's message, or rendering
  the stack trace, fails, the entry is still written with what could be read and a note that the rest could not.
- **Message arguments or thread context values that cannot be turned into text**: a value whose conversion to text
  fails, or that refers back to itself, is replaced with a short placeholder; the rest of the entry is written.
- **Thread context values (MDC)**: dotCMS and plugins can attach key and value pairs to the current thread (push
  publishing does this today for the bundle and endpoint). These appear under `labels`, one string per key, so they
  can never collide with or replace an ECS field. Keys that are not valid field names are written with the invalid
  characters replaced.
- **Asynchronous logging**: dotCMS writes log entries on a background thread. The values on each line (time, thread
  name, message, thread context) are those at the moment the entry was logged, not the moment it was written, exactly
  as with the text format. What happens when the background queue is full is unchanged.
- **Output that does not go through the logging system**: text the Java runtime or the servlet container prints
  directly to standard output (for example before the web application starts) is not changed by this feature. The
  documentation tells operators that their collector must tolerate an occasional line that is not JSON.
- **Entries logged during start-up, before the product's configuration has loaded**: these are written as JSON too,
  because the setting is read before logging starts. Every field that is always present has its value from the first
  line.
- **The setting placed where logging cannot read it**: a value set in the properties files or in the System table has
  no effect, because logging starts before those are read. The documentation says where the setting must be placed.
- **The node name cannot be determined**: the field carries `unknown`, the same fallback the audit stream uses.
- **The log file still holds text lines from before the format was turned on**: the file is continued, not replaced, so
  older lines are text. The Log viewer ignores them, so entries written while the format was text are not shown. The
  documentation says so, and tells operators that a collector reading the file meets those older lines once.
- **The Log viewer reads while a line is being written**: the unfinished last line is left out until it is complete,
  and is then shown once. An unfinished line left by an abrupt stop is never completed: it is counted as unreadable,
  together with the line the next start joins to it.
- **The log file becomes unreadable while the node runs** (for example it was deleted or its permissions changed): the
  Log viewer says that the log file cannot be read, which is different from saying that there are no entries. It does
  not switch to the in-memory capture by itself, because the capture holds nothing from before the switch.
- **The current log file can be read but an archive cannot** (for example it is damaged, or an installation compresses
  its archives in a way the viewer does not read): the entries that can be read are shown, and the Log viewer says that
  older ones could not be read.
- **An entry never reaches the log file** (for example the disk is full): the Log viewer cannot show it. The in-memory
  capture would have.
- **Some nodes of a cluster write JSON and others text**, as during a rolling restart: each node answers from its own
  source, and the view of every node together shows them all.

## Requirements *(mandatory)*

### Functional Requirements

**Switching the format**

- **FR-001**: The product MUST offer one setting that chooses between the text format (today's output) and the JSON
  format for the application log. The setting MUST default to the text format.
- **FR-002**: The setting MUST be readable before the product's own configuration has loaded, so that it applies from
  the first entry written at start. It MUST be settable as an environment variable and as a Java system property. When
  both are set, the Java system property wins.
- **FR-003**: The setting MUST apply to every destination the shipped logging configuration writes to: standard output
  and, where the installation writes one, the log file. Both destinations use the same format.
- **FR-004**: Accepted values MUST be matched without regard to letter case or surrounding spaces. Any other value
  MUST leave the text format in place and produce one warning at start that names the ignored value and the accepted
  values.
- **FR-005**: The setting MUST be read once, at start. Changing it MUST require a restart, and changing logger levels
  at runtime MUST NOT change the format.
- **FR-006**: With the setting absent or set to text, the output on every destination MUST be identical in format to
  the previous release, including the patterns, stack-trace filtering and control-character handling an installation
  sets through the existing logging environment variables.
- **FR-007**: An installation that supplies its own logging configuration in place of the shipped one MUST NOT have
  its output changed by the setting, whatever its value.

**Line format**

- **FR-008**: In the JSON format, each log entry MUST be written as exactly one JSON object followed by a single
  `\n`, with no other text before or after it on that line. Each line MUST begin with `{"@timestamp":"`, as audit file
  lines do, so one anchored rule serves both streams.
- **FR-009**: Field names MUST follow the Elastic Common Schema 9.4, written as nested objects (for example
  `{"log":{"level":"INFO"}}`), the same version and form the audit events stream uses. Every line MUST carry
  `ecs.version` with the value `9.4.0`.
- **FR-010**: Every line MUST carry `@timestamp` (the time the entry was logged, in UTC, with exactly three fraction
  digits and a `Z`, the same format as the audit stream), `log.level`, `log.logger`, `message` and
  `process.thread.name`.
- **FR-011**: Every line MUST carry `event.dataset` with the value `dotcms.log`, so application log lines are told
  apart from audit event lines (`dotcms.audit`) by one field.
- **FR-012**: Every line MUST carry `service.node.name` and `service.version`. For the same node and start, their
  values MUST equal those the audit events stream writes: the node name is the audit node name when it is set as an
  environment variable `DOT_AUDIT_EVENTS_NODE_NAME`, otherwise the host name read once at start, otherwise `unknown`,
  cut to 64 characters as the audit stream does; the version is the running release. The documentation MUST say that a
  node name set only in a properties file is not seen by the application log, so it must be set in the environment for
  both streams to agree.
- **FR-013**: An entry logged with an exception MUST carry `error.type` (the outermost exception's class name),
  `error.message` (its message, when it has one) and `error.stack_trace` (the full trace including every cause and
  suppressed exception), with the same stack-trace filtering the text format applies.
- **FR-014**: Thread context values attached to an entry MUST be written under `labels`, one string value per key, and
  MUST NOT appear anywhere else in the line. An entry with no thread context values MUST NOT carry `labels`.
- **FR-015**: Every string value MUST be escaped so that no value can end the line, start a new line, or add or change
  any other field. Unpaired surrogate characters MUST be replaced with U+FFFD, and the line MUST be valid UTF-8.
- **FR-016**: `message`, `error.message` and `error.stack_trace` MUST each be cut at a maximum length, measured in
  Unicode code points and never splitting a code point, and each `labels` value, `log.logger` and
  `process.thread.name` at shorter maximums. A whole line, after escaping, MUST NOT exceed 64 KiB, matching the audit
  stream; if the per-field maximums alone would not keep it within that bound, values are cut further until it fits.
  When any value is cut, the line MUST carry `dotcms.log.truncated_fields`, an array of the dotted names of the cut
  fields (for example `["error.stack_trace","labels.bundle_id"]`).
- **FR-017**: Where a field exists in both the application log and the audit stream, its name, JSON type and value
  format MUST be the same in both.

**Robustness and performance**

- **FR-018**: A value that cannot be turned into text or serialised (a failing conversion, a value that refers to
  itself, an exception whose message cannot be read) MUST NOT stop the entry being written: the value is replaced with
  a placeholder and every other field is written.
- **FR-019**: If an entry cannot be written as JSON for any reason not covered by FR-018, the product MUST still write
  that entry, as a minimal JSON line carrying every always-present field, with `message` set to a note that the entry
  could not be written in full, rather than drop it.
- **FR-020**: In the JSON format, each application log line MUST reach standard output as one uninterrupted write, so
  that no other output written through the logging system (including the audit stream's standard-output copy) can land
  inside it and every such line starts at the start of a physical line. The text format's write path is not changed.
- **FR-021**: Writing an entry in the JSON format MUST NOT be more than 1.5 times as costly as writing the same entry
  in the text format (see SC-005), and MUST NOT change how entries are queued, ordered or dropped by asynchronous
  logging.

**Documentation**

- **FR-022**: The product documentation MUST state how to turn the format on and where the setting must be placed (and
  that the properties files and the System table do not work for it), which destinations it covers, that a custom
  logging configuration is not affected, every field with its meaning, the maximum lengths, that container runtimes
  split lines longer than 16 KiB into partial records which collectors reading container output must reassemble (and
  how), how to route application and audit lines apart, that with the JSON format on collectors should match audit
  lines only at the start of a line (an application message containing the audit pattern is escaped and cannot be
  mistaken for one, which is not true of the text format), at least one sample line with and one without a stack
  trace, and where the Observability portlet's Log viewer takes its entries from in each format and what differs
  between the two (FR-023 to FR-030).

**The Observability portlet's Log viewer**

These requirements apply while the Observability feature is on. Its filters, paging, following, download and access
rules are those of `specs/38932-observability-portlet/spec.md` (FR-046 to FR-053 there) and are the same for both
sources. "The JSON log file" means a log file that the product's own JSON format (FR-008 to FR-019) is written to, that
receives the root logger's entries, and that logging was able to open when the logging configuration was applied. When
a configuration has more than one, it is the first one listed for the root logger.

- **FR-023**: When the logging configuration in use writes a JSON log file, the Log viewer MUST read its entries from
  that file, and the in-memory capture MUST NOT be attached to the logging system or hold entries. In every other case
  the Log viewer MUST use the in-memory capture exactly as it does without this feature: when the format is text, when
  the configuration writes only to standard output, and when an installation's own configuration writes no JSON log
  file. The choice MUST be made at start, and again if the logging configuration is replaced while the node runs. When
  the source changes, an open Log viewer MUST replace the entries it shows with the newest ones from the new source and
  MUST NOT continue from a position in the old one. The in-memory capture then starts with no earlier entries.
- **FR-024**: From the JSON log file, the Log viewer MUST cover the newest entries up to the same entry limit as the
  in-memory capture (25,000 by default), reading at most 64 MiB of uncompressed log lines (or the higher limit the plan
  sets, see Assumptions), whichever is reached first. These are the entries the node "holds" for the counts, filters and download of the Log viewer. The node MUST NOT keep
  entries in memory between requests, and the memory used for reading MUST stay within a fixed limit however many
  administrators use the Log viewer at once.
- **FR-025**: When the current log file has fewer entries than FR-024 allows, the Log viewer MUST continue into the
  archived log files, newest first. A roll, at any moment, MUST NOT make an entry appear twice or go missing while the
  file that holds it still exists.
- **FR-026**: While following, a new entry MUST be shown within 5 seconds of being logged, with the shipped logging
  configuration and the asynchronous logging the start script selects; where logging holds lines back before writing
  them, they are shown once they reach the file. The number of matching entries, the number held, the number that could
  not be read (FR-028) and the time of the earliest one MUST be exact for the range of FR-024 when the viewer is opened
  or a filter changes, and while following MAY be up to 30 seconds old. If entries left that range, or were removed with
  an old archive, before they could be read, the viewer MUST say that entries were missed, and how many when that is
  known.
- **FR-027**: The time, level, logger name, thread, message and stack trace shown for an entry MUST be those its line
  carries. The stack trace therefore has the filtering of FR-013, and text is cut at the lengths of FR-016 rather than
  at the in-memory capture's 10,000 characters. An entry whose message or stack trace is named in
  `dotcms.log.truncated_fields` MUST say that it was shortened.
- **FR-028**: An unfinished last line MUST NOT be shown until it is complete. Lines that are not application log lines
  in the JSON format MUST be ignored. A line that starts as one (FR-008) but cannot be read MUST be left out and
  counted among the entries the viewer says it does not hold, and MUST NOT stop the lines after it being shown.
- **FR-029**: When the JSON log file can no longer be read, the Log viewer MUST say so, distinctly from having no
  entries to show. When only an archive cannot be read, it MUST show the other entries and say that older ones could
  not be read.
- **FR-030**: Reading MUST NOT change, lock or delay the writing of the log file. The files to read MUST be determined
  only by the logging configuration, never by anything in a request.

### Out of Scope

- **Shipping logs**: sending logs anywhere other than standard output and the log file, or bundling or configuring a
  collector.
- **Changing what is logged**: messages, levels, loggers, the set of entries, and the default log levels stay as they
  are. Rewriting existing log statements to add structured fields is separate work.
- **The audit events stream**: its content, file and settings belong to dotCMS/core#38764. This feature only keeps
  the shared fields identical and gives application lines their own dataset.
- **A setting in the admin interface or an API**: the format is chosen when the installation is deployed, like other
  logging settings. No portlet, System table entry or REST endpoint changes it.
- **Choosing a different format per destination**: one setting covers standard output and the log file together.
- **Making JSON the default**, for dotCMS Cloud or elsewhere: a later decision once collectors are set up for it.
- **Other output formats** (for example logfmt or other schemas) and tracing fields such as trace or span ids.
- **Other log files**: files written by separately configured loggers, if an installation adds any, are covered only
  if they use the shipped configuration's destinations.
- **Removing the Log viewer's in-memory capture**: it stays as the source on every node that writes no JSON log file.
- **Searching further back in the Log viewer than FR-024 allows**: whole files stay with the Maintenance portlet's log
  file viewer.

### Key Entities

- **Application log line**: one JSON object per log entry, with these fields (dotted names are paths in nested
  objects):
  - `@timestamp` (always): the time the entry was logged, UTC, three fraction digits, `Z`.
  - `ecs.version` (always): `9.4.0`.
  - `event.dataset` (always): `dotcms.log`.
  - `log.level` (always): the level, for example `INFO` or `ERROR`.
  - `log.logger` (always): the full logger name.
  - `message` (always): the formatted message; may be empty.
  - `process.thread.name` (always): the thread that logged the entry.
  - `service.node.name` (always): the node, identical to the audit stream's value.
  - `service.version` (always): the running release, identical to the audit stream's value.
  - `error.type`, `error.message`, `error.stack_trace` (when an exception was logged; `error.message` only when the
    exception has a message).
  - `labels.<key>` (when thread context values are present): one string per key.
  - `dotcms.log.truncated_fields` (when any value was cut): the names of the cut fields.
- **Format setting**: one value, read once at start from the environment or a Java system property, choosing text
  (default) or JSON for the shipped logging configuration.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With the setting on, 100% of the lines the logging system writes to standard output and to the log file
  during a run from start to orderly stop, including the product's own start-up and shutdown entries, parse as exactly
  one JSON object each and carry every always-present field.
- **SC-002**: A collector configured only to parse JSON lines, with no text pattern and no multi-line rule, recovers
  the time, level, logger, message and complete stack trace of 100% of entries in a test of at least 1,000 entries,
  of which at least 100 carry exceptions with causes and suppressed exceptions.
- **SC-003**: With the setting absent, the output of a start-up and a fixed sequence of logged entries differs from
  the previous release's output for the same sequence only in the times and the content of the messages, never in
  format.
- **SC-004**: In a test of at least 10,000 entries that includes every edge case above (very long values, control
  characters, invalid characters, messages containing JSON, values that cannot be converted to text, exceptions whose
  message cannot be read), 0 entries are lost and 100% of lines are valid JSON.
- **SC-005**: Writing 100,000 entries with messages of 100 to 200 characters, 1% carrying an exception with one cause
  and 40 frames, takes at most 1.5 times as long per entry in the JSON format as in the text format, measured
  synchronously on the same machine; under the same load test, run 5 times per format, median and 95th-percentile
  request time differ by no more than 2%.
- **SC-006**: With 16 threads each writing 1,000 entries whose stack traces exceed 64 KiB before cutting, while audit
  events are written to standard output at the same time at no less than 100 per second, 0 lines on standard output
  written by the logging system fail to parse as one whole JSON object.
- **SC-007**: For a node that writes both streams and whose audit node name, if any, is set as the environment
  variable `DOT_AUDIT_EVENTS_NODE_NAME`, the shared fields (`@timestamp` format, `ecs.version`, `service.node.name`,
  `service.version`) have the same values in 100% of the compared lines of the same start.
- **SC-008**: An operator who has not used the feature before can turn it on and confirm a parsed sample line in under
  10 minutes using only the product documentation.
- **SC-009**: With a known set of 20,000 entries, with messages and stack traces averaging up to 1,000 characters
  together, spread over the current JSON log file and at least one archive, each Log viewer filter and each combination
  tested shows exactly the matching entries within 2 seconds.
- **SC-010**: With 1,000 entries written each second for one minute while the Log viewer follows, and the log file
  rolling at least once, every entry is either shown exactly once or counted as skipped; all 60,000 entries are in the
  log files; and the node's median and 95th-percentile request times are within 5% of the same run without the Log
  viewer open.
- **SC-011**: On a node that writes a JSON log file, the logging system has no Log viewer capture attached in 100% of
  checks made after start, after a logger level change and after the logging configuration is replaced by one that also
  writes a JSON log file. On a node that writes no JSON log file, the capture is attached in 100% of the same checks.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: the shipped logging configuration, which in a plain installation writes text to
  standard output only, and the configuration the Docker image installs at every container start, which writes text to
  standard output and to a rolling `dotcms.log` file. Both take their text patterns and stack-trace filtering from
  environment variables today (the `CMS_LOG4J_*` variables), which is also the existing way logging settings are
  passed before the product's configuration loads; the new setting follows that route. The servlet container's start
  script selects asynchronous logging for the whole process, and this feature keeps that.
- **Backward-compatibility expectations**: with the setting absent nothing changes, including installations that set
  custom text patterns. Installations that replace the shipped logging configuration with their own (for example by
  pointing the container at a different configuration file) keep their output whatever the setting says. When the
  setting is on, the text pattern variables no longer apply to the destinations written as JSON, and the documentation
  says so. In the JSON format, stack-trace filtering comes from `CMS_LOG4J_STACK_FILTER`; filtering written only into
  a custom pattern does not carry over, and the documentation says so. The Maintenance portlet's log file viewer shows
  the log file as it is written, so with the setting on it shows JSON lines. The Observability portlet's Log viewer
  changes source only on a node that writes a JSON log file (FR-023). Its filters and existing API fields stay the
  same; the API gains only ways to say that a file cannot be read (FR-029) and that the number of missed entries is not
  known (FR-026). What differs is that stack traces are filtered and text is cut as in the file (FR-027), entries from
  before a restart stay readable, and an entry the file does not receive is not shown. Rollback is turning the setting
  off and restarting, which restores text output; a release rollback needs nothing either, since the setting stores
  nothing and older releases ignore it. No data, schema or index changes, and only additions to the API.
- **Known related decisions**: the audit events plan (dotCMS/core#38764) fixes ECS 9.4 with `ecs.version` on every
  line, `event.dataset` to separate streams, `service.node.name` from the host name rather than the per-start server
  id, one JSON object per line with escaped line breaks, settings read once at start, and that a value which cannot be
  serialised never stops a line being written (availability before completeness). This feature follows each of those
  for consistency. The same plan's open question about audit lines not starting a physical line on standard output
  (its Q-09) is resolved for installations that turn this format on, by FR-020 rather than by the JSON format alone.
  The plan phase will consult `dotCMS/platform-adrs`.

## Assumptions

- **Setting name**: proposed as the environment variable `DOT_LOG_FORMAT` and the Java system property
  `dotcms.log.format` (the conventional lower-case form for system properties), with values `text` (default) and
  `json`; the system property wins when both are set, as a `-D` option given to one start overrides the
  environment. It is a choice between formats rather than a feature toggle or a security
  default, so neither the `FEATURE_FLAG_` constant convention nor the `<AREA>_..._ENABLED` convention fits; and the
  `FeatureFlagName` constants are read through the product's configuration, which loads after logging. The `DOT_`
  prefix keeps the name consistent with how the product's configuration reads environment variables, so the same name
  can also be reported by the product once it has started. The plan decides the final name.
- **One setting for both destinations**: a collector reads either standard output or the file, rarely both, and two
  settings would multiply the combinations to document and test. A developer who wants readable output locally simply
  leaves the setting off.
- **Dataset value**: `dotcms.log` follows the ECS logging libraries' convention of `<service>.log` for application
  logs, and sits beside `dotcms.audit`.
- **Maximum lengths**: proposed so that a whole line, after escaping, is at most 64 KiB, matching the audit stream:
  8,192 code points for `message`, 32,768 for `error.stack_trace`, 4,096 for `error.message`, 1,024 for each `labels`
  value, 1,024 for `log.logger` and 256 for `process.thread.name`. Container runtimes split lines longer than 16 KiB
  into partial records (Docker json-file, containerd); collectors that read container output must reassemble partial
  lines, and the documentation says how. The text format has no limit today; the plan confirms the values against
  real stack traces from a running node.
- **Node name**: the audit stream lets an operator set the node name; the application log uses the same value only
  when it is set as the environment variable `DOT_AUDIT_EVENTS_NODE_NAME`, since the properties files are not readable
  when logging starts (FR-012). The plan decides how the value is read.
- **ECS version**: 9.4.0, matching the audit stream; the two move together if either changes.
- **Dependency on the audit events stream**: the audit-related scenarios (User Story 4, FR-012's node-name override,
  FR-020, SC-006, SC-007) are verified once the audit events stream (dotCMS/core#38764) is available; until then the
  shared fields are checked against that stream's wire-format contract, and the rest of this feature ships
  independently.
- **Character encoding**: lines are valid UTF-8. Whether characters outside ASCII are written as escapes, as the audit
  stream does, is left to the plan, since both forms are valid JSON and parse identically.
- **Log level names**: written as the logging system names them (`TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`, `FATAL`),
  which ECS allows, since `log.level` holds the level as the source wrote it.
- **The Log viewer in the Observability portlet** (dotCMS/core#38932): the official Docker image always writes
  `dotcms.log` beside standard output, so with the setting on there is always a file to read there. The in-memory
  capture remains because the text format is the default. The 64 MiB of FR-024 is meant to leave room for 20,000
  entries of 1,000 characters with their field names and escaping. The plan confirms that, and the 2 seconds of SC-009,
  by measurement, for text outside ASCII too, and raises the limit or writes such characters unescaped if 20,000
  entries do not fit.
- **The logging library in use already supports JSON output through an optional module that is not a dependency
  today**; adding a module for this, or writing the format another way, is a plan decision.
