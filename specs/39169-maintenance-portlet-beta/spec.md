# Feature Specification: Maintenance portlet (Beta)

- **Feature Branch**: `issue-39169-maintenance-portlet-beta-spec`
- **Created**: 2026-12-29
- **Status**: Draft
- **Type**: New Feature
- **Input**: [Implementation task #39169](https://github.com/dotCMS/core/issues/39169) · [Epic #34740](https://github.com/dotCMS/core/issues/34740) · [Spike audit #39168](https://github.com/dotCMS/core/issues/39168#issuecomment-8188833839) · [Decisions D1–D5](https://github.com/dotCMS/core/issues/39168#issuecomment-8190039034) · [Scope changes](https://github.com/dotCMS/core/issues/39169#issuecomment-8190039877) · Design: `https://claude.ai/artifact/4ATLUQn8vN1XosoYzg2Nns` (internal)

Administrators keep a dotCMS instance healthy from the Maintenance portlet. They use it to flush caches, rebuild the search index, export data, clean old data, read logs, capture thread dumps, sign users out and check scheduled jobs. The current portlet is built on the old Dojo admin UI. This feature delivers the same tools in the current admin UI as an opt-in **Maintenance (Beta)** portlet, reshaped per the new design. The Dojo portlet stays as it is, so an administrator can switch back without a code change.

**Rule for every behaviour not spelled out here:** keep what the Dojo portlet does today, unless the design asks for something different.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Opt in to the Beta and reach every tab (Priority: P1)

An administrator adds **Maintenance (Beta)** to a menu section from System → Tools and opens it. The portlet shows seven tabs: Cache, Index, Tools, Log Files, Threads, Logged Users and System Jobs. Each tab has its own address, so a reload or a shared link opens the same tab. A user without the CMS Administrator role, or without access to this portlet, sees a clear "no access" message instead of the tools. Every action is refused for them on the server.

**Why this priority**: nothing else can be reached without it, and it is the security boundary for the whole portlet.

**Independent Test**: add the Beta portlet to a layout as an admin, open each tab by its address and reload it. Repeat as a back-end user who is not an admin, and as an admin without the portlet in any layout. Confirm the message and the server refusal.

**Acceptance Scenarios**:

1. **Given** an admin with **Maintenance (Beta)** checked into a section, **When** they open it, **Then** the Cache tab shows and the seven tabs are listed in the design's order.
2. **Given** the admin is on the Log Files tab, **When** they reload the page, **Then** the Log Files tab is still selected.
3. **Given** a back-end user who is not an admin but has the portlet in their layout, **When** they open it, **Then** they see a no-access message, no maintenance data loads, and every maintenance request made with their session is refused as unauthorized.
4. **Given** an admin with only **Maintenance (Beta)** in their layouts, not the Dojo **Maintenance**, **When** they use any tab, **Then** every request succeeds. Access to either portlet is enough.
5. **Given** the Beta portlet is removed from the layout and **Maintenance** is added back, **When** the admin opens it, **Then** the Dojo portlet works unchanged.

---

### User Story 2 - Inspect, tune and flush caches (Priority: P1)

The Cache tab shows the server's memory (total available, allocated, filled, free) and one table of cache regions across every cache provider. The admin can:
- search the table by region name;
- narrow it by provider, which also reveals that provider's statistics;
- choose the row density and which columns are visible;
- sort the table by region name;
- flush one region, or every cache at once.

A memory region's maximum size and time to live can be edited. The change is saved as a configuration override. By default it is also applied straight away by emptying that region; the admin can untick that option, and then the change applies at the region's next flush or at restart.

**Why this priority**: flushing caches is the most common maintenance action, and the size/TTL editor is the main new capability of the design.

**Independent Test**: on a running instance:
- filter by provider and search;
- edit a memory region with "Apply now" on, and check that the new limit is in force and the region is marked as edited;
- edit another with "Apply now" off, and check that its entries are kept;
- reset one to its default;
- flush one region, then all caches.

**Acceptance Scenarios**:

1. **Given** the Cache tab, **When** it loads, **Then** the four memory figures and a table with one row per region per provider are shown. Columns: Region, Configured, Provider, Size. Rows are sorted by region name, and the table is paginated with a rows-per-page choice.
2. **Given** the table, **When** the admin filters to Memory only, **Then** only memory rows remain and the Load, Hits, Hit rate, Load time avg. and Evictions columns appear. **When** they filter to H2/Disk only, **Then** Bytes written, Avg. write size, Total size and Size per object appear instead.
3. **Given** the table, **When** the admin opens the table settings, **Then** they can switch between Compact and Comfortable rows and show or hide every column except Region. Columns are grouped General / Memory stats / H2/Disk stats.
4. **Given** the admin types in search, **When** no region matches, **Then** a "no regions match" empty state is shown. **Given** Redis is selected but not configured, **Then** an empty state explains that this provider has no regions.
5. **Given** a memory region, **When** the admin opens Edit, **Then** a dialog shows:
   - the region's current maximum size;
   - the time to live with a Seconds / Minutes / Hours unit. Empty means no expiry, stored as an explicit no-expiry value, because several regions ship with a TTL (for example the query and API token caches) that would otherwise still apply;
   - the configuration keys that will be written;
   - an "Apply now (empties the region)" option, checked by default.
6. **Given** the edit dialog with "Apply now" checked, **When** the admin saves, **Then** the override is stored, the region is emptied on every node so the new limit takes effect across the cluster at once, a confirmation is shown, and the row shows the new configured value with an **Edited** tag.
7. **Given** the edit dialog with "Apply now" unchecked, **When** the admin saves, **Then** the override is stored and the region keeps its entries on every node. The dialog has told them the change applies on each node at that region's next flush there, or at restart.
8. **Given** an edited region, **When** the admin chooses Reset to default, **Then** both overrides are removed and the region returns to its configured default size and TTL. The dialog says so, without predicting the values; for some regions the default is a TTL, not no expiry. After the reset, the row and the confirmation show the values now in force. The "Apply now" option is honoured the same way, and the **Edited** tag disappears.
9. **Given** a region whose limit is also set by an environment variable, **When** the admin opens Edit, **Then** the dialog warns that the environment value wins over any override.
10. **Given** a region that cannot be tuned from here (non-memory providers, and the system region, which reads only environment variables), **Then** no Edit action is offered for it.
11. **Given** any row, **When** the admin flushes it and confirms, **Then** that region (the row's cache group) is emptied in every provider and on every node, and the outcome is reported. Other groups of the same cache keep their entries. **When** they choose Flush all caches and confirm, **Then** every region is emptied and the outcome is reported.
12. **Given** the memory section, **When** the admin presses Refresh, **Then** the memory figures, the statistics and the "updated" time are refreshed.

---

### User Story 3 - Rebuild and manage the search index (Priority: P1)

The Index tab lets the admin:
- reindex the whole content index, or one content type;
- delete one content type from the index and reindex it;
- follow a running full reindex, and stop it, or stop it and make the new index active;
- optimize the index and flush the search caches;
- deal with failed reindex records;
- manage each index from a row menu.

Every index shows its status and its health as text plus colour.

**Why this priority**: a broken or stale index makes content invisible on the site, and this is the only screen to fix it.

**Independent Test**: on a running instance:
- reindex one content type, then the whole index;
- watch progress and stop a reindex with each option;
- optimize, then flush search caches;
- activate, deactivate, clear, close, open and delete an index from the menu;
- retry, clear and download failed records.

**Acceptance Scenarios**:

1. **Given** the Index tab, **When** "Rebuild whole index" is selected, **Then** Reindex is available and "Delete then reindex" is disabled. **When** one content type is selected, **Then** both are available.
2. **Given** one content type is selected, **When** the admin chooses Delete then reindex, **Then** a confirmation is asked first, then that type is removed from the index and reindexed. Reindex for one type does the same without asking, as today.
3. **Given** a full reindex is running, **Then**:
   - the tab shows that it is in progress, with items done / total, the elapsed time and a progress bar;
   - Reindex is disabled;
   - Stop and "Stop and make active" are offered;
   - the state updates by itself until the reindex ends, and the index list then refreshes.
4. **Given** a running full reindex, **When** the admin chooses Stop, **Then** it ends without switching indices. **When** they choose "Stop and make active", **Then** it ends and the new index becomes active.
5. **Given** the tab, **When** the admin chooses Optimize, or Flush search caches, **Then** the action runs and its outcome is reported.
6. **Given** failed reindex records exist, **Then** a section shows how many there are, with Retry, Clear and Download:
   - Download saves the records as a JSON file.
   - Retry re-queues them and reports how many. While a full reindex is running, Retry is refused with an explanation.
   - Clear asks for confirmation first.
7. **Given** the indices table, **Then** each row shows:
   - status: an Active or Building tag, a Closed tag, or "—";
   - alias name, created date, document count, replicas and size;
   - health as a coloured dot plus the text Healthy, Degraded or Critical.

   A footer legend explains the three health states.
8. **Given** the row menu of an open index, **Then** Activate, Deactivate and Clear are offered, plus Close and Delete only when the index is not active. **Given** a closed index, **Then** only Open and Delete are offered.
9. **Given** any menu action, **Then** it is confirmed when the Dojo portlet confirms it: activate, deactivate, clear and delete. A delete confirmation shows the document count. **When** the action finishes, **Then** the list refreshes.

---

### User Story 4 - Export data, clean data and restart (Priority: P2)

The Tools tab groups three kinds of work:
- **Export:** download assets, a database dump, or a starter ZIP (data only, or data plus assets).
- **Data maintenance:**
  - fix asset inconsistencies, showing when it last ran;
  - drop asset versions older than a date;
  - clean unused asset files, showing progress until done;
  - delete content by identifier;
  - clear the push-publishing history.
- **Restart:** stop dotCMS on this node or across the cluster, after explicit confirmation.

**Why this priority**: important but used less often than the cache and index tools. Restart is high-impact, so it needs care rather than speed.

**Independent Test**: on a running instance:
- trigger each download and confirm a file is produced;
- run each data-maintenance action and check the reported result;
- on a disposable environment, run Restart for one node and then for the cluster.

**Acceptance Scenarios**:

1. **Given** the Export card, **When** the admin chooses Download assets, Data only or Data + assets, **Then** the browser downloads the file. The database dump is offered only on PostgreSQL. Before downloading it, the portlet checks that the dump tool is available and explains if it is not.
2. **Given** Fix asset inconsistencies, **Then** its row shows when it last ran (or "never"). **When** the admin runs it and confirms, **Then** it runs in the background, the row shows it is working, and the result is reported. Starting it while a run is already active is refused with an explanation.
3. **Given** Drop old asset versions, **When** the admin picks a date, runs it and confirms, **Then** versions older than that date are removed. Live and working versions are never removed. The number removed, or the reason it stopped, is reported.
4. **Given** Clean assets, **When** the admin runs it and confirms, **Then** it runs in the background with progress (analyzed / deleted / total) until it finishes. Opening the tab while a run is active shows that run's progress. No cleaning mode is offered.
5. **Given** Delete content, **When** the admin enters comma-separated identifiers and confirms, **Then** that content is deleted and the result (deleted count and any errors) is reported. Input with characters that cannot be part of an identifier is rejected before sending.
6. **Given** Delete pushed assets history, **When** the admin confirms, **Then** the history is cleared and the outcome is reported.
7. **Given** the Restart card, **Then**:
   - Restart dotCMS stays disabled until "I understand dotCMS will be unavailable while it restarts" is checked;
   - checking "Restart every node in the cluster" reveals a rolling delay in seconds, defaulting to the instance's configured delay (60 unless changed), accepted from 0 to 6000;
   - the copy explains that dotCMS stops, and comes back only if its environment restarts it.
8. **Given** the admin confirms Restart without the cluster option, **Then** only this node stops. **Given** the cluster option, **Then** the nodes stop one after another, spaced by the rolling delay. A single action never triggers both.
9. **Given** a restart is already in progress, **Then** the card shows "restarting" with the time it started and a Force option, instead of the normal controls.
10. **Given** the instance does not allow shutdown from the console, **Then** the card is disabled and says why.

---

### User Story 5 - Read and follow log files (Priority: P2)

The Log Files tab lets the admin:
- pick a log file and watch its newest lines arrive live;
- keep the view pinned to the newest line;
- show only lines that contain some text;
- download the file from this server or from every node in the cluster;
- open the same viewer in a separate window without the admin chrome.

**Why this priority**: logs are the first stop when diagnosing a problem.

**Independent Test**: open a log, produce new log lines and see them arrive. Toggle Follow, filter, switch files, download from this node and from the cluster, and open the separate window.

**Acceptance Scenarios**:

1. **Given** the Log Files tab, **Then** the file list shows the files the server allows to be tailed. **When** the admin selects one, **Then** its latest lines appear and new lines stream in live.
2. **Given** Follow is on, **When** new lines arrive, **Then** the view stays at the newest line. **When** Follow is off, **Then** the view stays where the admin scrolled.
3. **Given** text in the filter, **Then** only lines containing it are shown. Clearing the filter shows every line again.
4. **Given** a file is streaming, **When** the admin selects another file, **Then** the previous stream is closed before the new one starts.
5. **Given** a selected file, **When** the admin chooses Download, **Then** they can save it from this server or as one archive from all cluster nodes.
6. **Given** a selected file, **When** the admin opens it in a new window, **Then** a window opens on the same file with the same viewer, without the admin navigation.
7. **Given** log lines that contain markup or script, **Then** they are shown as plain text and never interpreted.

---

### User Story 6 - Sign users out (Priority: P2)

The Logged Users tab lists every active back-end session on this node. Each row shows the user (avatar, name, email, and "(you)" for the admin's own session), user ID, remote address and when the session started. Sessions can be sorted newest first. The admin can sign out one session, or every session except their own.

**Why this priority**: needed when an account is compromised or before maintenance work. It is used rarely, but it matters when it is.

**Independent Test**: sign in as a second user in another browser. Sign that session out and confirm only it ends. Then sign out all users and confirm the admin stays signed in.

**Acceptance Scenarios**:

1. **Given** the tab, **Then** each active session is a row, and the Started column shows relative time ("28 minutes ago"). The list is sorted newest first and can be re-sorted by Started.
2. **Given** the search box, **When** the admin types a name or email, **Then** only matching sessions remain.
3. **Given** the admin's own session, **Then** it is marked "(you)" and offers no Sign out.
4. **Given** another session, **When** the admin chooses Sign out and confirms, **Then** only that session ends and the list refreshes.
5. **Given** Sign out all users, **When** the admin confirms, **Then** every session except the admin's ends, and the outcome is reported.

---

### User Story 7 - Capture a thread dump (Priority: P3)

The Threads tab shows the system startup time and the current and peak thread counts. It lets the admin capture a thread dump, with or without system threads, and copy it.

**Why this priority**: a diagnostic tool for slow or stuck servers, mostly used by support.

**Independent Test**: capture a dump with system threads hidden and again with them shown, and copy it to the clipboard.

**Acceptance Scenarios**:

1. **Given** the tab, **Then** the three stat cards are shown, Refresh updates them, and the dump area shows an empty state explaining what a dump is for.
2. **Given** "Hide system threads" is on, the default, **When** the admin captures threads, **Then** a dump without system threads appears in a monospace pane. It is formatted like a standard Java thread dump, including lock and deadlock details.
3. **Given** a dump is shown, **When** the admin toggles "Hide system threads", **Then** the dump is captured again with the new setting.
4. **Given** a dump, **When** the admin chooses Copy, **Then** the full dump text is on the clipboard and a confirmation is shown.

---

### User Story 8 - Review scheduled system jobs (Priority: P3)

The System Jobs tab lists every scheduled system job, sorted by next run, and lets the admin search it. A job that failed to load can be deleted.

**Why this priority**: read-mostly information, consulted occasionally.

**Independent Test**: open the tab, search for a job, and on a test instance with a broken job, delete it.

**Acceptance Scenarios**:

1. **Given** the tab, **Then** each job shows its class name (monospace), group, next run (or "Running"), misfire policy and the Durable, Stateful and Sequential flags as Yes / No. Sequential shows the job's volatile flag, as the Dojo portlet does under the same label; the server has no separate sequential value. The rows are sorted by next run.
2. **Given** the search box, **When** the admin types, **Then** only jobs whose name or group match remain. Refresh reloads the list.
3. **Given** a job that failed to load, **Then** its row shows the error and offers Delete. **When** the admin confirms, **Then** the job is removed and the list refreshes.

---

### Edge Cases

- **Server unreachable or a request fails:** the tab shows an error with a way to retry. Destructive actions never report success they did not get.
- **Restart from this node:** a cluster restart started here makes this node stop first. The portlet must not suggest the action failed when the connection drops.
- **Large downloads (asset ZIPs, database dumps):** they stream straight to the browser and don't freeze the page.
- **A cache region that has never been used** does not appear in the statistics. The table lists only what the server reports.
- **Editing a cache limit to an empty TTL** stores an explicit no-expiry value, so a TTL shipped for that region no longer applies. An empty or zero size is rejected.
- **A very long log file, or a fast-growing one:** the viewer stays responsive (FR-022).
- **Two administrators act at once** (for example both start Clean assets): the second is refused with an explanation, never queued silently.
- **Sessions on other cluster nodes** are not listed (FR-026).

## Requirements *(mandatory)*

### Functional Requirements

**Access and registration**
- **FR-001**: The product MUST offer an opt-in **Maintenance (Beta)** portlet that administrators can add to a menu section. It MUST NOT be added to any default layout or by any upgrade.
- **FR-002**: The Dojo **Maintenance** portlet MUST stay registered and unchanged, including its known defects.
- **FR-003**: Every maintenance operation the Beta uses MUST accept a user who has access to either the Dojo or the Beta portlet. It MUST still require the CMS Administrator role, and MUST refuse everyone else as unauthorized.
- **FR-004**: The Beta MUST check access before loading any data, and MUST show a no-access message to users who fail it.
- **FR-005**: Each of the seven tabs MUST have its own address that survives a reload. The tabs MUST appear in this order: Cache, Index, Tools, Log Files, Threads, Logged Users, System Jobs.
- **FR-006**: Every destructive action MUST ask for confirmation, and every action MUST report its outcome.

**Cache**
- **FR-007**: The Cache tab MUST show memory figures and a single table of every region the server reports, one row per region per provider. It MUST support search by region name, a multi-select provider filter with per-provider counts, sorting by region name, row density, column visibility and pagination.
- **FR-008**: Provider-specific statistic columns MUST appear when the filter is narrowed to that one provider.
- **FR-009**: Administrators MUST be able to set a memory region's maximum size and time to live (seconds, minutes or hours), and to reset both to default. The values MUST be stored as configuration overrides. An empty TTL MUST store an explicit no-expiry value. Reset MUST remove the overrides, so the region returns to its configured default size and TTL. The dialog MUST say so, and the values in force MUST be shown once the reset is done.
- **FR-010**: Saving or resetting MUST offer "Apply now (empties the region)", checked by default. Checked, the region is emptied on every node, so the new limit is in force across the cluster at once. Unchecked, the region keeps its entries and the dialog states that the change applies on each node at that region's next flush there, or at restart. The override itself is shared by every node either way.
- **FR-011**: A region with an active override MUST show an **Edited** tag. The dialog MUST warn when an environment setting overrides the region's limit, and regions that cannot be tuned from here MUST NOT offer Edit.
- **FR-012**: Administrators MUST be able to flush one region or all caches. A region flush MUST empty exactly that region (one cache group) in every provider and on every node, leaving other groups of the same cache untouched. "Apply now" uses the same flush.

**Index**
- **FR-013**: Administrators MUST be able to reindex all content or one content type, and to delete-then-reindex one content type (with confirmation). The content type list MUST include every content type the Dojo portlet lists.
- **FR-014**: A running full reindex MUST show progress (items done / total, elapsed time). It MUST disable Reindex, and offer Stop and "Stop and make active". The display MUST update until the reindex ends.
- **FR-015**: Administrators MUST be able to optimize the index and flush the search caches.
- **FR-016**: When failed reindex records exist, administrators MUST be able to see their count, retry them, clear them and download them as JSON.
- **FR-017**: The index list MUST show each index's status (Active, Building, Closed or none), alias, created date, document count, replicas, size and health (colour plus text), with a legend.
- **FR-018**: Each index MUST offer the Dojo portlet's actions under the same rules:
  - activate, deactivate and clear for open indices;
  - close and delete only for inactive open indices;
  - open and delete for closed indices;
  - delete always confirmed, with the document count.

**Tools**
- **FR-019**: Administrators MUST be able to download assets, a database dump (PostgreSQL only, after checking the dump tool is available) and a starter ZIP with or without assets.
- **FR-020**: Administrators MUST be able to run:
  - fix asset inconsistencies (showing the last run);
  - drop old versions before a date;
  - clean assets (showing live progress, and re-attaching to a run in progress);
  - delete content by identifier;
  - clear the push history.

  Each MUST report its result. A second run of a background job MUST be refused while one is active.
- **FR-021**: Restart MUST:
  - stay disabled until the unavailability checkbox is checked;
  - offer a cluster option with a rolling delay (0–6000 seconds, defaulting to the instance's configured delay);
  - send exactly one restart request per action;
  - show a "restart in progress" state with a Force option while a restart is pending;
  - be disabled, with an explanation, when the instance does not allow shutdown from the console.

**Log Files**
- **FR-022**: Administrators MUST be able to pick any log file the server allows. The portlet MUST show its tail live, with Follow and a "contains" filter. Switching files MUST close the previous stream. The viewer MUST keep a bounded number of lines on screen, so a long or fast-growing log does not slow the page.
- **FR-023**: Administrators MUST be able to download a log from this server or from all cluster nodes, and to open the viewer in a separate window without the admin navigation. That window MUST apply the same access rules.
- **FR-024**: Log content MUST always be displayed as plain text.

**Threads**
- **FR-025**: The Threads tab MUST show startup time and current and peak thread counts. It MUST capture a thread dump with system threads hidden (default) or shown, formatted like a standard Java thread dump, and copy it to the clipboard.

**Logged Users**
- **FR-026**: The Logged Users tab MUST list this node's active sessions with user, user ID, remote address and start time. It MUST be searchable by name or email, and sortable by start time (newest first by default). The tab MUST state that the list covers the node serving the request.
- **FR-027**: The session list MUST provide each session's start as a sortable point in time, in addition to the existing human-readable text. The existing text MUST stay, so current consumers are not affected.
- **FR-028**: Administrators MUST be able to sign out any session except their own, and to sign out all sessions except their own.

**System Jobs**
- **FR-029**: The System Jobs tab MUST list every scheduled system job sorted by next run, searchable, with its class, group, next run or "Running", misfire policy and the Durable, Stateful and Sequential flags (Sequential shows the volatile flag, as in Dojo). A job that failed to load MUST offer Delete.

**Server information**
- **FR-030**: The server MUST provide the Beta, read-only and under the same access rules, with: whether a restart is in progress and when it started, the configured rolling restart delay, and whether shutdown from the console is allowed. Existing responses MUST NOT change.

### Key Entities

- **Cache region**: a named cache within a provider (Memory, H2/Disk, Redis), with its current size, its configured limits (maximum entries, time to live, and whether they are overridden), and provider-specific statistics.
- **Cache override**: a stored configuration value for a region's maximum size or time to live. It can be shadowed by an environment setting.
- **Index**: a search index with an alias, creation time, active / building / closed state, document count, replicas, size and health.
- **Failed reindex record**: content that could not be indexed, with the reason and attempt count.
- **Maintenance job**: a background run of fix-assets or clean-assets, with its state, start and end times and result.
- **Session**: an active back-end session with its user, remote address, start time and whether it is the viewer's own.
- **Thread dump**: a snapshot of the server's threads, their state, stack and lock information.
- **System job**: a scheduled job with its class, group, next run, misfire policy, flags, and an error when it failed to load.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Every acceptance criterion of epic #34740 that this task owns is met. Those criteria are:
  - the Beta can be checked into a section and opens with the seven tabs;
  - each tab behaves as listed in the epic: Cache, Index, Tools, Restart, Log Files, Threads, Logged Users and System Jobs;
  - every maintenance operation refuses a user without the admin role or without the portlet, and the portlet does not render for them;
  - rolling back needs no code change.

  Each of the 30 functional requirements is demonstrated on a running instance during QA.
- **SC-002**: 100% of the maintenance operations the Beta uses refuse a non-admin, whatever portlets they hold, and accept an admin who has only the Beta portlet. A CMS Administrator has access to every portlet, so an admin is accepted even without either maintenance portlet in a layout.
- **SC-003**: An administrator can flush a single cache region in 3 clicks or fewer from opening the portlet, and change a region's limits in under 1 minute.
- **SC-004**: Every Dojo Maintenance feature is either available in the Beta or listed as deliberately dropped or deferred in the spike audit. A side-by-side check finds zero unlisted gaps.
- **SC-005**: New log lines appear in the viewer within 2 seconds of being written, and switching files leaves at most one open stream.
- **SC-006**: Removing the Beta from a layout and adding the Dojo portlet back restores the old screen with no code change, deployment or data migration.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: the Maintenance area of the back-end admin (caches, search index, data tools, logs, threads, sessions, scheduled jobs). It is part of the legacy admin surface. Its Dojo portlet, its server-side form actions and its remote-call handler stay in place and untouched. The Beta uses the newer maintenance services that the Dojo portlet already partly relies on.
- **Backward-compatibility expectations**:
  - The Dojo portlet keeps working, defects included. Its single-node shutdown also triggering a cluster shutdown is not fixed here.
  - Existing maintenance services keep their current responses. There are three additive server changes:
    - a session start time the list can sort on (FR-027);
    - read-only restart information: whether a restart is in progress and since when, the configured rolling delay, and whether shutdown from the console is allowed (FR-030). The Dojo portlet reads these inside the server page, so no service exposes them today.
    - the existing region flush also accepts a cache group name, the name the statistics table shows, and flushes only that group, cluster-wide. The display names it accepts today keep flushing the whole cache, as before (FR-010, FR-012).

    None changes an existing field or behaviour, so all three are safe to roll back.
  - Each service accepts the new portlet alongside the old one.
  - Nothing is deprecated by this feature. That happens in the swap task (#39172).
- **Known related decisions**:
  - Spike decisions D1–D5 on #39168:
    - D1: cache edit saves an override, with "Apply now" checked by default.
    - D2: two reindex actions, both kept.
    - D3: config override editing stays out of the Beta, and needs a new home before #39172.
    - D4: restart keeps the rolling delay, the in-progress state and Force.
    - D5: sortable session start time.
  - The design drops Delete Menu Cache, Search & Replace and the System Properties tab.
  - Earlier "-beta" portlets (Configuration, Network, Observability) set the registration pattern.
  - The plan will consult `dotCMS/platform-adrs`.

## Assumptions

- **Out of scope** (dropped by the design, or deferred in the spike audit):
  - System Properties, including config override editing (D3);
  - Delete Menu Cache and Search & Replace;
  - the index cluster-node stats dialog;
  - writing a backup ZIP to the server's disk;
  - the Dojo download options for old versions and maximum file size. Downloads use the server defaults, like the Dojo starter "Data only".
- The failed-records section, the per-index row menu and the delete confirmation are not drawn in the design. They are kept because the Dojo portlet has them.
- Cache statistics are displayed as the server reports them. Only region names are sortable, per the design.
- Session listing covers only the node serving the request, as today.
- Administrators reach the Beta only through an explicit opt-in. Non-admin users never need these tools.
- The design artifact is the visual source of truth for layout, copy and component choice. The Dojo portlet is the source of truth for behaviour the design does not show.
