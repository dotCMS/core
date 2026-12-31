# Feature Specification: Observability Portlet

**Feature Branch**: `issue-38932-observability-portlet`

**Created**: 2026-12-08

**Status**: Draft

**Type**: New Feature

**Input**: An admin-only Observability portlet that shows system health, a small set of key metrics and the
audit stream status, and lets administrators change log levels and turn on timed log profiles for one feature
area at a time (dotCMS/core#38932).

## Background

An administrator who wants to know how a dotCMS installation is running has nowhere in the product to look.
Most of the information is already collected: the product runs a set of health checks, collects runtime metrics
for an external monitoring system, and can change logger levels at runtime. None of it has a screen.
Administrators ask dotCMS support instead, and administrators on dotCMS Cloud cannot see the external monitoring
at all.

The recent log-level cleanup moved many per-request and per-item messages from INFO to DEBUG. The default log is
much quieter, but diagnosing a specific problem now starts with turning DEBUG back on for the right parts of the
product, and knowing which of several hundred classes are involved in, for example, signing in or saving content
is the hard part. Today that can only be done by calling an API by hand, and setting a level on a package name
through that API has no effect on the classes in the package.

The roles used below are:

- **Administrator**: a dotCMS user with the CMS Administrator role. The only person who can use this portlet.
- **Support engineer**: a dotCMS support person working with an administrator, who needs the administrator to
  collect diagnostic output.
- **Running node**: a node of the cluster whose regular heartbeat to the cluster is current. "Every node" in this
  specification means every running node.

The Maintenance portlet is the existing place for similar tools, and it is hard to use: one page holds eight
unrelated tools, there is no summary of whether anything is wrong, it uses browser pop-ups for confirmation,
statuses are shown by icon colour alone, failures in its log viewer are silent, and it does not say which node
a value comes from. This portlet is held to a higher usability standard, set out in the requirements below.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - See at a glance whether the installation is healthy (Priority: P1)

As an administrator, I open Observability and immediately see whether anything is wrong, which checks need
attention and why, so that I can decide whether to act without reading logs or calling support.

**Why this priority**: It answers the first question anyone asks about a running system, it uses data the
product already produces, and it is the screen every other story hangs from.

**Independent Test**: Open the portlet on a node where every check passes, then on a node where the search
cluster is unreachable. The first screen states the overall status in words, names the failing check and its
message, and says which node it describes and when the data was taken.

**Acceptance Scenarios**:

1. **Given** every health check on the node passes, **When** the administrator opens the portlet, **Then** the
   first screen says in one line that all checks are healthy, with the number of checks, the node's name and
   when the data was last updated.
2. **Given** one check is degraded, **When** the administrator opens the portlet, **Then** the overall status is
   "Degraded", the screen says "1 of N checks needs attention", and that check is listed with its message.
3. **Given** the administrator opens the Health section, **When** it loads, **Then** every health check the node
   reports is listed with its status, message, error text, when it last ran and how long it took, sorted with the
   most serious first.
4. **Given** a check failed a moment ago, **When** the administrator looks at it, **Then** the screen shows when
   the check last ran and explains that a failure is reported only after it has persisted for a short tolerance
   period.
5. **Given** the administrator wants fresh results, **When** they choose to re-run the checks, **Then** the
   current results stay on screen with a progress indication until the new results replace them.

---

### User Story 2 - Turn on detailed logging for one area while diagnosing a problem (Priority: P1)

As an administrator, often while working with dotCMS support, I turn on a named log profile such as "Sign-in
and authentication" for a limited time, so that the log contains the detail needed to diagnose a problem in that
area, without having to know which classes are involved and without leaving detailed logging on by mistake.

**Why this priority**: It is the main new capability, and the log-level cleanup made it necessary: the detail
that used to be in the log by default now has to be turned on deliberately.

**Independent Test**: On a cluster of two nodes, turn on the "Sign-in and authentication" profile for 30 minutes,
sign in on each node and confirm the log of each node shows the area's DEBUG output. Turn the profile off and
confirm the output stops on both nodes and every logger is back to its previous level.

**Acceptance Scenarios**:

1. **Given** no profile is on, **When** the administrator chooses a profile and the default duration and confirms,
   **Then** every logger in that profile logs at DEBUG on every running node, and the portlet shows the profile as
   on, who turned it on and the time remaining.
2. **Given** a profile is on, **When** its time runs out, **Then** every logger it changed returns to exactly the
   level it had before, on every node, with no action from anyone.
3. **Given** a profile is on, **When** any administrator turns it off, **Then** the loggers return to their
   previous levels on every node. If the administrator turning it off is not the one who turned it on, they are
   first asked to confirm, and the confirmation names who turned it on and when.
4. **Given** a profile is on, **When** a node restarts or a new node joins the cluster before the profile ends,
   **Then** that node applies the profile for the time that remains.
5. **Given** a node cannot be reached when a profile is turned on, **When** the request completes, **Then** the
   administrator is told how many nodes confirmed and which did not, instead of being told it succeeded.
6. **Given** a profile is on, **When** the administrator moves to any section of the portlet, **Then** a notice
   above the sections shows that detailed logging is on, for which area, by whom and for how long, with a way to
   turn it off.

---

### User Story 3 - Read the key metrics of the node (Priority: P2)

As an administrator, I see a small set of current figures for the node (database connections, requests and
errors, response time, sessions, memory, search and cache), so that I can tell whether the node is under strain
and where.

**Why this priority**: Health says whether something is broken; metrics say whether the node is struggling. Both
are needed to diagnose, but health comes first.

**Independent Test**: Send a known number of requests to one node over one minute, then open the Metrics section
on that node. The request rate shown is within 10% of the rate sent, and every figure says what period it covers.

**Acceptance Scenarios**:

1. **Given** the node is serving traffic, **When** the administrator opens the Metrics section, **Then** each
   figure in the agreed set is shown with its unit and the period it covers.
2. **Given** a figure the node does not report, **When** it would be shown, **Then** the screen says it is not
   reported, and never shows zero in its place.
3. **Given** metrics collection is switched off in the node's configuration, **When** the administrator opens the
   section, **Then** it says that metrics collection is switched off and how to switch it on, or, on an
   installation whose configuration the administrator cannot change, that they should contact dotCMS support.

---

### User Story 4 - Change the level of any logger (Priority: P2)

As an administrator, I find a logger by name and change its level, or set a level for a whole package, so that I
can collect detail that no shipped profile covers, or quieten a logger that is too noisy.

**Why this priority**: Profiles cover the common areas; individual levels cover everything else. Experts and
support engineers need it, but most administrators will use profiles.

**Independent Test**: Set the level of a package to DEBUG for 15 minutes. A class in that package that was logging
at INFO now logs at DEBUG on every node, and at the end of the 15 minutes it is back at INFO.

**Acceptance Scenarios**:

1. **Given** the administrator types part of a logger's name, **When** results appear, **Then** each logger shows
   its current level and whether that level is its own, comes from a profile, was set by a person, or is
   inherited.
2. **Given** the administrator sets a level on a package name, **When** the change applies, **Then** every class
   in that package and below it uses the new level, including classes that start logging later.
3. **Given** the administrator sets a logger to a more detailed level than INFO, **When** they confirm, **Then**
   they choose a duration in the same way as for a profile, and the logger returns to its previous level when the
   time ends.
4. **Given** the administrator changes a level by mistake, **When** they choose Undo, which stays available for at
   least 10 seconds, **Then** the previous level is restored on every node.

---

### User Story 5 - Know who changed logging and when (Priority: P2)

As an administrator or support engineer, I can see every change to log levels and profiles made through the
portlet or the logger-level API, who made it and when,
so that an unexpectedly verbose log can be explained and nobody is surprised by a change someone else made.

**Why this priority**: Changing log levels affects disk use, performance and what is written to the log. Today
nothing records who changed a level.

**Independent Test**: Have two administrators each turn on a profile and change one logger. The Logging section
lists the four changes with who, what, when and until when, and the same history is visible from a different node.

**Acceptance Scenarios**:

1. **Given** an administrator turns a profile on or off, extends it, or changes a logger level, **When** the
   change is made, **Then** it is recorded with who made it, what changed, when, and until when.
2. **Given** a profile ends by itself, **When** it ends, **Then** that is recorded too.
3. **Given** the audit events stream is available, **When** any of these changes is made, **Then** it is also
   recorded as an audit event.

---

### User Story 6 - See the audit stream's status (Priority: P3)

As an administrator, I see how many audit events the node has written, dropped and failed to write since it
started, so that I know whether the audit stream my monitoring system relies on is complete.

**Why this priority**: The audit events stream is being built separately (dotCMS/core#38764). This section shows
its counts once it exists.

**Independent Test**: Before the audit stream exists, the section says it is not available in this version. After
it exists, the counts shown match the counts the stream reports.

**Acceptance Scenarios**:

1. **Given** the audit events stream is not part of the release, **When** the administrator opens the section,
   **Then** it says the audit stream is not available in this version.
2. **Given** the audit stream is available, **When** the administrator opens the section, **Then** it shows the
   written, dropped and failed counts for the node since it started, and draws attention to any non-zero dropped
   or failed count.

---

### User Story 7 - See any node's health and figures (Priority: P3)

As an administrator of a cluster, I choose which node's health and metrics I see, so that I can find out which node
is in trouble without signing in to each one.

**Why this priority**: Sessions are tied to one node, so the earlier stories show the health and metrics of the
node the administrator is connected to. Logging changes already need every node to confirm them (User Story 2);
this story adds a choice of node to the Health and Metrics sections, which can follow.

**Independent Test**: On a three-node cluster with one node's search connection broken, choosing that node in the
Health section shows it as degraded. With one node stopped, choosing it shows it as not answering, not as down.

**Acceptance Scenarios**:

1. **Given** a cluster of several nodes, **When** the administrator chooses a node in the Health or Metrics section,
   **Then** that section shows the chosen node's health or figures and names the node.
2. **Given** the chosen node does not answer within a few seconds, **When** the section is shown, **Then** the node
   is marked as not answering, and the other nodes can still be chosen.

---

### User Story 8 - Read and filter the node's logs (Priority: P2)

As an administrator or support engineer, I can read the node's recent log entries in the portlet and narrow them by
level, logger name, text and time, so that I can find the entries that matter, especially while a profile is on,
without leaving the portlet or reading the server's files.

**Why this priority**: Turning on detailed logging is only half of diagnosing a problem; the output then has to be
read. Today that means the Maintenance portlet's viewer, which shows a whole file with no filtering, or access to the
server. The existing viewer keeps working in the meantime, so this story follows the P1 stories.

**Independent Test**: Write a known set of entries at several levels from several loggers, including one with a stack
trace. Filtering by level, by logger name and by text each shows exactly the matching entries, with the stack trace
kept with its entry.

**Acceptance Scenarios**:

1. **Given** the node has written log entries, **When** the administrator opens the Log viewer, **Then** the most
   recent entries are shown, newest last, each with its time, level, logger and message, and new entries appear as
   they are written while following is on.
2. **Given** entries at several levels, **When** the administrator chooses WARN, **Then** only entries at WARN or
   above are shown, and the number of matching entries is stated.
3. **Given** a profile is on, **When** the administrator chooses to view its output, **Then** the Log viewer opens
   filtered to the package and class names that profile covers.
4. **Given** an entry with a stack trace, **When** a filter matches the entry, **Then** its whole stack trace is shown
   with it.
5. **Given** the administrator has filtered the entries, **When** they choose Download, **Then** they get the entries
   currently shown as a text file.
6. **Given** the node writes its log only to standard output and to no file, **When** the administrator opens the Log
   viewer, **Then** the recent entries are still shown.

---

### User Story 9 - Read the logs of every node together (Priority: P3)

As an administrator of a cluster, I can read the recent log entries of every node in one list ordered by time, each
labelled with its node, with the same filters, so that I can follow a problem that moves between nodes.

**Why this priority**: It needs every node to answer the request, which is more work than reading one node, and it can
share its mechanism with User Story 7. It can ship after User Story 8.

**Independent Test**: On a three-node cluster, write a known entry on each node within the same second. The combined
view shows all three in time order, labelled with their nodes. With one node stopped, that node is listed as not
answering and the entries of the other nodes are shown.

**Acceptance Scenarios**:

1. **Given** a cluster of several nodes, **When** the administrator chooses all nodes in the Log viewer, **Then**
   entries from every running node are shown in one list ordered by time, each with its node name, and the filters
   apply to all of them.
2. **Given** one node does not answer within 5 seconds, **When** the list is shown, **Then** that node is marked as
   not answering, and the entries of the other nodes are shown.

---

### Edge Cases

- **Two profiles share a logger.** The logger stays at DEBUG until the last profile that includes it ends, and
  then returns to the level it had before the first one began.
- **A person changes a logger that a profile is holding.** The person's change wins, and when the profile ends it
  does not change that logger back. The portlet says so when the change is made.
- **A profile is turned on again while it is on.** The administrator is offered to extend it instead. The end time
  can never be later than the maximum duration after the profile was first turned on.
- **A node was down when a profile ended.** When it starts, it does not apply the profile.
- **A node misses the request to turn a profile off.** It still returns its loggers to their previous levels at
  the profile's end time.
- **The logging configuration is reloaded on a node while a profile is on.** The profile is applied again within
  60 seconds rather than ending silently.
- **Node clocks differ.** A profile ends on each node by that node's clock; nodes are expected to keep their clocks
  synchronised, as the cluster already requires.
- **The session expires while the portlet is open.** Automatic refreshing stops, and the next request takes the
  administrator to the sign-in page. A change that was refused is not partly applied.
- **A non-administrator is given the portlet in a layout.** They see a message that the portlet needs the CMS
  Administrator role, and the portlet requests no data.
- **A health check is switched off in configuration.** It is listed as switched off, not hidden.
- **The node has just started.** Figures that need two readings to calculate a rate show "not enough data yet"
  until the second reading.
- **An administrator tries to set the root logger, or any logger to TRACE or ALL.** They are asked to confirm,
  with a note that log volume may be very high.
- **The Indexing and reindexing profile is turned on during a reindex.** The profile shows a high-volume warning
  before it is turned on.
- **A person sets a timed level on a logger that a profile holds, and the person's time ends first.** The logger
  returns to the state it had before the person's change, so it stays at DEBUG until the profile ends.
- **An administrator tries to quieten the security, admin or activity log lines**, directly or by changing a parent
  package or the root logger. The change is refused for those loggers, and the portlet says why.
- **A turn-off reaches a node before the turn-on it reverses.** The node still ends in the state of the latest
  change.
- **The Log viewer is following while a high-volume profile is on.** If entries arrive faster than they can be shown,
  the viewer shows the most recent entries and says how many it skipped. The log itself loses nothing.
- **The administrator looks for an entry older than the node holds.** The viewer states how many entries it holds and
  the time of the earliest one. Reading whole log files stays with the existing viewer in the Maintenance portlet.
- **The node restarts.** Entries written before the restart are no longer in the Log viewer, except on a node that
  reads them from a JSON log file (FR-046), where they stay readable while the files are still there.
- **An entry is below its logger's level.** It is not written, so it is not in the Log viewer either; the
  minimum-level filter only narrows what was written. To see DEBUG entries, the administrator turns on a profile or
  sets the level first, and the Log viewer says this when the filter asks for a level lower than the logger writes.

## Requirements *(mandatory)*

### Functional Requirements

**Access and structure**

- **FR-001**: The portlet and every request it makes MUST be available only to users with the CMS Administrator
  role, including when the portlet has been added to a layout used by other roles.
- **FR-002**: A signed-in user without the CMS Administrator role who opens the portlet MUST see a message that
  it needs that role, and the portlet MUST request no data for them.
- **FR-003**: The portlet MUST have six sections, in this order: Overview (the default), Health, Metrics,
  Logging, Log viewer and Audit stream. Each section MUST have its own address, so that reloading the page or
  opening a shared link shows the same section, and switching sections MUST NOT add to the breadcrumb trail.
- **FR-004**: Every section that shows node data MUST name the node it describes and say when its data was last
  updated.

**Overview and Health**

- **FR-005**: The overall status MUST be the most serious status among the node's checks that are switched on, in
  the order Down, Degraded, Unknown, Up, and MUST be stated in words with the number of checks that need attention.
  A check switched off in configuration MUST NOT count toward the overall status.
- **FR-006**: The Overview MUST list only the checks that are not Up, and MUST show the headline figures from the
  Metrics section, a summary of logging changes in effect, a summary of the audit stream, and a direct way to
  turn on a log profile. A headline figure that is not reported, or metrics collection that is switched off, MUST
  be shown as FR-013 describes, never as zero.
- **FR-007**: The Health section MUST list every check the node reports with its status, message, error text, when
  it last ran, how long it took, whether it can affect the node's readiness or liveness, and whether its failures
  are reported as Degraded instead of Down. Checks switched off in configuration MUST be listed as switched off.
- **FR-008**: The Health section MUST sort checks with the most serious first, and MUST let the administrator
  filter by name and show only checks that need attention.
- **FR-009**: The portlet MUST re-run the health checks only when the administrator asks, never on a timer. The
  node's own scheduled health checks continue as they do today.
- **FR-010**: The Health section MUST explain that a check's failure is reported only after it has lasted for the
  check's tolerance period.

**Metrics**

- **FR-011**: The Metrics section MUST show, for the node: database connections in use, the maximum, and requests
  waiting for a connection; requests per minute; the share of requests that ended in a server error and in a
  client error; requests in progress; average response time; active sessions; memory used and available; time
  spent in garbage collection; whether the search cluster can be reached and its state; the cache hit rate; and
  the number of cache invalidations between nodes that were dropped or failed.
- **FR-012**: Rates and averages presented as current MUST cover a recent interval that is stated on screen. A
  figure accumulated since the node started MUST be labelled "since start", and a value computed from totals since
  the node started MUST NOT be labelled as a current rate or average. The node MUST keep the readings needed for
  the stated interval itself, so that a current rate is shown as soon as the section opens on a node that has been
  running longer than that interval.
- **FR-013**: A figure the node does not report, or cannot read, MUST be shown as not reported, never as zero. A
  real zero and a value that could not be read MUST be distinguishable. If metrics collection is switched off on
  the node, the section MUST say so.
- **FR-014**: Opening or refreshing the portlet, including reading another node, MUST NOT re-run the health
  checks or add work to the database, the search cluster or shared storage beyond reading values the nodes already
  hold. Showing health and metrics MUST NOT require the monitoring port to be reachable from outside the node.

**Refreshing**

- **FR-015**: The Overview, Health, Metrics and Audit stream sections MUST refresh themselves every 30 seconds while
  the browser tab is visible, pause while it is hidden, and refresh once when it becomes visible again. Each MUST
  also have a labelled Refresh action. A refresh, timed or chosen, MUST only read values the node already holds,
  and MUST NOT re-run the health checks; only the separate re-run action in FR-009 does that.
- **FR-016**: A refresh MUST keep the current data on screen while it runs, MUST NOT start while another refresh of
  the same section is in progress, and when it fails MUST say the data is out of date and how old it is, without
  opening a dialog.

**Log profiles**

- **FR-017**: The product MUST ship these log profiles: Sign-in and authentication (including single sign-on, API
  tokens, account lockout and WebDAV sign-in); Saving content; Workflow; Push publishing; Indexing and reindexing;
  Search queries; Cache invalidation between nodes; Scheduled jobs. Each MUST have a name, a sentence describing
  what it covers, the number of loggers it changes and an expected log volume of low, moderate or high. The
  administrator MUST be able to see the package and class names a profile changes before turning it on, and in the
  record of changes.
- **FR-018**: Each profile MUST be defined by package names wherever possible. An automated check MUST fail when a
  profile names a package or class that does not exist, or a package that contains no DEBUG output.
- **FR-019**: No profile may include the loggers that write the existing security, admin and activity log lines,
  and an automated check MUST enforce this.
- **FR-020**: Turning on a profile MUST ask for a duration, with 30 minutes as the default, 30 minutes, 1 hour and
  2 hours as choices, a custom value of at least 1 minute, and a maximum of 4 hours. There is no choice at the
  maximum; a duration above 2 hours is set through the custom value. The confirm action MUST state
  the chosen duration, and a value below the minimum or above the maximum MUST be refused with an explanation.
- **FR-021**: A profile with a high expected volume MUST show a warning before it is turned on.
- **FR-022**: A profile MUST set its loggers to DEBUG on every running node within 15 seconds of being turned on.
  Each node MUST confirm that it applied the change, and the administrator MUST be told how many nodes confirmed,
  and which did not, instead of a plain success. Each node MUST end in the state of the latest change, whatever
  order the notifications of changes reach it.
- **FR-023**: When a profile ends, by its time running out or by being turned off, each logger it changed MUST
  return on every node to exactly the state it had before the profile began, including having no level of its own,
  unless FR-032 says another profile or a person's change still holds that logger.
- **FR-024**: A profile MUST end on every node at its end time even if that node missed the request to turn it
  off. A node that starts or joins while a profile is on MUST apply it for the time that remains, and a node that
  starts after it ended MUST NOT apply it. If a node's logging configuration is reloaded while a profile is on, the
  node MUST apply the profile again within 60 seconds.
- **FR-025**: An administrator MUST be able to extend a profile that is on, but its end time MUST NOT be more than
  the maximum duration after it was first turned on. Extending a profile changes the end time of the change already
  in effect rather than starting a new one, and each extension is recorded under FR-034 with who extended it and
  the old and new end times. For FR-022 and FR-024, an extension counts as the latest change to that profile, and
  every node uses the new end time.
- **FR-026**: Any administrator MUST be able to turn off any profile. Turning off a profile someone else turned on
  MUST first ask for confirmation, naming who turned it on and when.
- **FR-027**: Before the Sign-in and authentication profile ships, every DEBUG message it turns on MUST be reviewed
  and corrected so that none writes a password, a token or part of one, a session identifier or another
  credential to the log. The review MUST be repeated whenever that profile's definition changes or a DEBUG message
  is added or changed in a package it covers, and an automated check MUST catch the common forms of such output.

**Individual logger levels**

- **FR-028**: The Logging section MUST let the administrator find any logger by part of its name and set a level
  for a logger, a package or a class that has not yet logged. For each logger it MUST show the current level and
  whether that level is its own, comes from a profile, was set by a person, or is inherited.
- **FR-029**: A level set on a package MUST apply to every class in that package and below it, including classes
  that start logging later. The existing logger-level API MUST behave the same way.
- **FR-030**: Setting a logger to a more detailed level than INFO through the portlet MUST ask for a duration in
  the same way as a profile, and MUST be undone at the end of it. Such a timed change MUST be applied again by a
  node that restarts or joins before it ends, in the same way as a profile (FR-024). A change that makes a logger
  less detailed lasts until it is changed back or the node restarts, is not applied by nodes that start later, and
  the portlet MUST say so when it is made, with a note that a lasting change belongs in the logging configuration.
  Setting the root logger, or any logger to TRACE or ALL, MUST first ask for confirmation with a note about log
  volume.
- **FR-031**: A level change, whether made in the portlet or through the logger-level API, MUST apply on every
  running node and MUST report nodes that did not confirm. A change made in the portlet MUST be reversible with Undo
  for at least 10 seconds after it is made.
- **FR-032**: Profiles and individual changes MUST follow these rules when they meet: a logger shared by two
  profiles stays changed until the last of them ends; a person's change to a logger held by a profile wins, and
  that profile does not change the logger back when it ends; when a person's timed change ends, the logger returns
  to the state it had before that change, so a logger a profile still holds stays at DEBUG until the profile ends.

**Visibility and record of changes**

- **FR-033**: While any profile is on, or any logger has a level set through the portlet, a notice above the
  sections MUST show it on every section, with the area, who made the change, the time remaining (or "until
  restart" for a change with no duration) and a way to turn it off.
- **FR-034**: Every change to logging made through the portlet or the logger-level API, and every profile that
  ends by itself, MUST be recorded with who made it, what changed, when, and until when. The Logging section MUST
  show the changes of at least the last 30 days, the same on every node.
- **FR-035**: When the audit events stream (dotCMS/core#38764) is available, each change in FR-034 MUST also be
  recorded as an audit event.
- **FR-036**: Changing log levels or profiles MUST NOT affect the audit events stream or the existing security,
  admin and activity log lines. The portlet and the logger-level API MUST refuse any change to the loggers that
  write those lines, and a change to a parent package or to the root logger MUST NOT lower what those lines
  write.

**Audit stream**

- **FR-037**: The Audit stream section MUST show the written, dropped and failed counts for the node since it
  started, as reported by the audit events stream, and MUST draw attention to a non-zero dropped or failed count.
  Until that stream is part of the release, it MUST say the audit stream is not available in this version.

**Other nodes**

- **FR-038**: This requirement belongs to User Story 7 (P3) and may ship after the other stories; until it does,
  Health and Metrics show the node the administrator is connected to. On a cluster, the Health and Metrics sections
  MUST let the administrator choose which running node they show, the connected node by default, and MUST mark a
  chosen node that does not answer within 5 seconds of being asked as not answering, not as down. Health checks can
  be re-run only on the connected node. The Overview always shows the connected node.

**Usability and accessibility**

- **FR-039**: Every status MUST be shown as a word together with an icon whose shape differs by status, never by
  colour alone.
- **FR-040**: Every visible text, including units, relative times, status words and health check names, MUST be
  translatable. Numbers, dates and times MUST be formatted for the user's locale, and a relative time such as
  "2 minutes ago" MUST show the exact time on hover and on keyboard focus.
- **FR-041**: Every section MUST have a distinct loading, empty and error state, and a part of a section that fails
  MUST NOT stop the other parts from showing.
- **FR-042**: Every action MUST be reachable from the keyboard in a logical order. Dialogs MUST keep focus inside
  them, close with Escape and return focus to the control that opened them. Every control shown only as an icon
  MUST have an accessible name.
- **FR-043**: The time remaining on a profile MUST NOT be announced to screen readers every second; only turning on,
  turning off, and five minutes remaining are announced.
- **FR-044**: Confirmations and messages MUST use the product's own dialogs and notifications, never browser
  pop-ups.
- **FR-045**: Health checks and loggers MUST be shown by a readable name first, with the technical name beside it
  and a way to copy it.

**Log viewer**

- **FR-046**: The Log viewer section MUST show the most recent log entries the node has written, held within a fixed
  memory limit that does not grow with traffic. The limit MUST hold at least the last 20,000 entries of typical size,
  meaning entries whose message and stack trace together average up to 1,000 characters; larger entries reduce how
  many are held. A message or stack trace longer than 10,000 characters MUST be shortened when it is held, and the
  entry MUST say it was shortened. The section MUST hold every entry the node's logging writes, whichever destinations
  the logging configuration sends it to, with the shipped configuration and with a changed one, and whether or not the
  node writes a log file. It MUST always state how many entries it holds and the time of the earliest one, and if the
  node ever fails to hold an entry, it MUST say how many entries were not held and when. On a node that writes its log
  file in the JSON format (dotCMS/core#38947), the entries come from that file instead of being held in memory: the
  entries the node "holds" are then the newest ones in its log files, within the limits, cut lengths, age of the counts
  while following (also for FR-048) and handling of unreadable lines in `specs/38947-json-log-format/spec.md` (FR-023
  to FR-030 there), and an entry the logging configuration does not send to that file is not shown.
- **FR-047**: Each entry MUST show its time, level, logger name, thread and message, and an entry's stack trace MUST
  stay with it. Times MUST be shown in the administrator's time zone with milliseconds. Entry text MUST be shown
  exactly as written, never interpreted as formatting or markup, and a message that contains line breaks MUST stay one
  entry, visibly marked as continuing.
- **FR-048**: The administrator MUST be able to filter entries by minimum level, by one or more logger or package
  names or part of one, by text in the message or stack trace without regard to case, and by time range. Filters MUST
  combine, MUST apply to new entries as they arrive, and the number of matching entries MUST be shown. The filters
  MUST be part of the section's address, so that a shared link shows the same view.
- **FR-049**: The Log viewer MUST be able to follow new entries as they are written and to pause following. Resuming
  MUST show the entries written while paused that the node still holds. Following MUST pause while the browser tab is
  hidden and resume, as after a pause, when it becomes visible again. If entries arrive faster than they can be shown,
  the viewer MUST show the most recent ones and state how many it skipped.
- **FR-050**: From an active profile, from a level change and from an entry in the record of changes, the
  administrator MUST be able to open the Log viewer filtered to the names that change covers, in one click.
- **FR-051**: The administrator MUST be able to download, as a text file, every held entry that matches the current
  filters, each with its time and offset from UTC, level, logger, thread, node, message and stack trace.
- **FR-052**: Holding and reading entries MUST NOT change what is written to the log and MUST NOT make writing it wait
  (see SC-013). When the viewer cannot keep up, entries are dropped from the viewer only, never from the log.
- **FR-053**: This requirement belongs to User Story 9 (P3) and may ship after the other stories. The Log viewer MUST
  be able to show the entries of every running node together, ordered by time and labelled with their node, with the
  same filters. A node that does not answer within 5 seconds MUST be marked as not answering, and the entries of the
  other nodes MUST still be shown. The whole view MUST be shown within 10 seconds however many nodes there are, and
  the choice of all nodes MUST be part of the section's address.

### Out of Scope

- Storing metric history or drawing charts over time.
- Alerting or notifications outside the portlet, including a notice of active profiles outside the portlet.
- Reading or downloading whole log files, and searching entries older than the node holds (FR-046). The existing log
  viewer in the Maintenance portlet remains for that.
- Storing log entries, or shipping them to other systems.
- Profiles defined by administrators, and profiles that use a level other than DEBUG.
- Showing individual audit events. That needs the product to store them and is a later addition to the audit
  events feature.
- Changes to what the health checks measure, to the probes used by container platforms, or to the Network and
  Maintenance portlets.

### Key Entities

- **Health check result**: One check's status (Up, Degraded, Down, Unknown or switched off), message, error, when it
  last ran, how long it took, and whether it can affect readiness or liveness.
- **Metric**: A named figure for one node with its unit and the period it covers, or a marker that it is not
  reported.
- **Log profile**: A named set of package and class names for one feature area, with a description, the number of
  loggers it changes and an expected volume. Shipped with the product.
- **Logging change**: A profile turned on, or a level set on one name, with who made it, when, the level, the end
  time and its state (active, ended by time, turned off). Extending it changes its end time, and each extension is
  kept in the record of changes. Shared by every node.
- **Record of changes entry**: One entry per action on logging (turned on, extended, turned off, ended by time,
  level set), with who, when, what changed and the end time (the old and new end times for an extension). Kept for
  at least 30 days and the same on every node.
- **Previous level**: For each node and each name a change touched, the state it had before, so it can be restored
  exactly.
- **Log entry**: One entry the node wrote to its log, with its time, level, logger name, thread, message, stack trace
  and node. Held in memory on the node that wrote it, or read from that node's JSON log file (FR-046); the portlet
  never stores it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On a screen of 1280 by 800, an administrator can tell whether every health check on the node passes
  from the first screen of the portlet, without scrolling or clicking.
- **SC-002**: An administrator can turn on a profile with the default duration in at most three clicks from the
  Overview and at most two from the Logging section, and turn off an active profile in at most two clicks from any
  section.
- **SC-003**: On a two-node cluster, within 15 seconds of a profile being turned on, both nodes log the area's DEBUG
  output; within 15 seconds of its end time, both nodes' loggers are back to their previous state. This holds when
  one node is restarted while the profile is on, and when the turn-off request is not delivered to one node.
- **SC-004**: Setting DEBUG on a package makes 100% of the classes under it log at DEBUG, checked against at least
  three classes in different sub-packages.
- **SC-005**: With a known load of 600 requests in one minute on one node, the requests per minute shown is between
  540 and 660. With the request statistics made unreadable, the request figures show not reported, not 0.
- **SC-006**: An automated accessibility check reports no WCAG 2.1 AA violations in any section, in each of its
  loading, loaded, empty and error states.
- **SC-007**: No visible text in the portlet is untranslated.
- **SC-008**: A user without the CMS Administrator role receives no node data from any request the portlet makes,
  in 100% of tested cases, including when the portlet is in their layout.
- **SC-009**: The automated check of profile definitions passes for every shipped profile, and fails when a
  profile names a package that has been removed.
- **SC-010**: Every change to logging made in a test run appears in the record of changes with the correct person,
  time and end time, on every node.
- **SC-011**: Attempts to set the loggers of the security, admin and activity log lines, their parent packages or
  the root logger to WARN, ERROR or OFF leave those lines written in 100% of tested cases.
- **SC-012**: With a known set of 20,000 entries of typical size (FR-046) held on a node, each filter in FR-048 and
  each combination tested shows exactly the matching entries, stack traces included, within 2 seconds.
- **SC-013**: With a profile writing 1,000 entries a second for one minute under a fixed request load, all 60,000
  entries are written to the log with the Log viewer following, and the node's median and 95th-percentile request
  times are within 5% of the same run without the Log viewer open.
- **SC-014**: On a three-node cluster, entries written on every node within the same second all appear in the combined
  view in time order, labelled with their nodes.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: The logger-level API changes in four ways: a level set on a package name now applies
  to the classes in it, where today it has no effect on them; changes to the loggers of the security, admin and
  activity log lines are refused; changes made through it are recorded; and its answer reports which nodes confirmed
  the change (FR-031), where today it sends the change to the other nodes and reports success without waiting for
  them. The health API gains read-only information for each check: whether it is switched off (today a switched-off
  check reports Up), whether it takes part in readiness and liveness, whether its failures are reported as Degraded,
  and its tolerance period. Its existing fields and the probes used by container platforms are unchanged. Some
  existing metric sources report zero when a value cannot be read, and must report that distinctly (FR-013). The
  Network portlet and the Maintenance portlet, including its log viewer, are unchanged; the new Log viewer section
  holds recent entries in memory on each node and reads no log files, except on a node that writes its log file in the
  JSON format, where it reads that file (FR-046).
- **Backward-compatibility expectations**: Existing calls to the logger-level API keep working with the same request
  and the same existing answer fields, and a call that names a single class changes the same logger as before. The
  change for package names is noted in the release notes. The record of logging changes is new stored data that older
  releases ignore. Levels changed at runtime are not stored in the logging configuration, so a rollback that restarts
  the nodes returns every logger to its configured level. The portlet ships as an opt-in Beta, added to a layout by an
  administrator, so an upgrade does not change any existing menu.
- **Rollback safety** (`docs/core/ROLLBACK_UNSAFE_CATEGORIES.md`): the record of logging changes and of active
  profiles is new stored data in a new table, which the decision card rates safe. The logger-level API change is a
  REST contract change (M-3): a call with a package name now changes every class under it, and the answer adds which
  nodes confirmed while keeping its existing fields. If a release is rolled back while a profile is active, the older
  release ignores the stored state, so the affected loggers stay at DEBUG on each node until that node restarts.
- **Known related decisions**: Logger level changes are already sent to every node (dotCMS/core#26125); this spec adds
  confirmation from each node. The rules for choosing log levels are in `docs/backend/LOG_LEVELS.md`. The audit events
  stream and its counts are specified in `specs/38764-audit-events/spec.md`. The Network portlet spec
  (`specs/37803-network-portlet/spec.md`) set the pattern for admin screens that show node state, which this portlet
  follows. The plan phase will consult `dotCMS/platform-adrs`.

## Assumptions

- The portlet ships first as an opt-in Beta named "Observability (Beta)", like the Network Beta, and is added to
  the default menu in a later release.
- Sessions are tied to one node, so the Overview, Health, Metrics and Log viewer sections describe the node the
  administrator is connected to unless another is chosen. Seeing other nodes (User Stories 7 and 9) can ship after
  the other stories.
- Profile durations default to 30 minutes with a maximum of 4 hours. These are product defaults that can be
  revisited after use.
- Only the profiles the product ships are available in the first release, and they use DEBUG only.
- A change made through the portlet is temporary when it makes logging more detailed. A permanent change belongs in
  the logging configuration file.
- Node clocks are synchronised, as the cluster already requires.
- The record of logging changes keeps at least 30 days; older records may be removed.
- The Log viewer holds recent entries in memory on each node, or reads them from the node's JSON log file when it
  writes one (FR-046). It is a diagnostic view, not a log store, and does not
  replace shipping logs to another system.
