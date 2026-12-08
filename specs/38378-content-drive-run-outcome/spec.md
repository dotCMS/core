# Issue Resolution Specification: Content Drive: verify run start time after the queue wake-up, stop losing a run's outcome, and finish moving its browser storage

**Feature Branch**: `issue-38378-content-drive-run-outcome`

**Created**: 2026-12-07

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: https://github.com/dotCMS/core/issues/38378

**Input**: User description: "Issue 38378 as rewritten: confirm a Content Drive run starts promptly now that the job queue wakes an idle worker on job creation, find any other place a run still waits, and stop the Drive from losing a run's outcome when its completion event is missed or arrives during a page reload."

**Differences from the issue text**: This spec replaces two parts of the issue. The issue proposes a new endpoint listing the user's runs; this spec needs no backend change, because the Drive remembers its own runs in browser storage. On load it keeps its existing active-run reads and uses the existing job status read only for a remembered run those reads do not return. And this spec adds a part the issue does not have: moving the Drive's remaining browser storage to the shared typed storage, which landed after the issue was written.

## Problem Statement *(mandatory)*

Content Drive starts long operations as background runs; bulk upload, folder copy, folder delete and CSV import are the run types this spec covers. The user sees a status toast for each run, and the toast ends only when the run's completion event reaches the browser over the events websocket. Nothing else ever settles it.

Two situations lose the outcome in the Drive:

1. **The completion event never arrives**, because the events socket was disconnected when it was sent: an open socket receives the event, but a socket that reconnects afterwards is not sent it again. The toast keeps spinning until the user reloads the page.
2. **The run finishes while the page is reloading.** On load, the Drive asks the server for the runs still in progress (one active-run read per run type) and takes those back, so a run still in progress after a reload already comes back with its toast. A run that finished meanwhile is not in that answer, so it is never restored and its summary (what was created, what failed and why) is never shown.

For bulk upload, folder copy and folder delete, the outcome is not lost entirely: each also writes a lasting notification when it finishes, which the user can open from the notifications menu. CSV import sends only the event, so for an import the outcome is lost.

Separately, runs used to wait up to 30 seconds to start after a quiet period, because idle job-queue workers back off between polls and nothing woke them when a job was created. The job queue now wakes an idle worker on the node where a job is created (commit `8285e5df657`, merged with PR #38054), keeping the backoff as the fallback. The time from submit to start has not been measured since, and two other possible delays were found but not measured: all job queues share the same workers on a node, and a completion event sent from another cluster node reaches the browser only after that node's next poll of the system events table.

Finally, the shared typed browser storage (`DOT_STORAGE`, issue #38880) moved only the UVE palette over, and left three gaps in Content Drive:

- **The remembered view (list or card) is shared by everyone using the browser.** The Drive keeps it per screen in `localStorage` under `dotcms.content-drive.view-type.<portletId>`, so one user's choice becomes the next user's default on a shared machine.
- **The last bundle used is read and written directly in `sessionStorage`** under `lastSelectedBundle`. Legacy push-publishing scripts and a JSP read and write the same key with the same JSON shape, so the key cannot change.
- **The Drive's "New" content-type picker now follows the UVE palette's saved layout.** The storage change removed the switch that kept the picker out of the palette's saved preferences. The picker was cards only; an author who chose list view in the UVE palette now gets a list in the Drive's picker too.

**Severity / Impact**: Medium. Any Content Drive author running a background operation can be affected. The run itself completes on the server, but the Drive shows a toast that never ends, which reads as a hang, or shows nothing for a run that finished during a reload. For CSV imports the author has no other way to see the outcome.

## Reproduction *(mandatory)*

**Environment**: Current `main` (including the job-queue wake-up), any browser, any site, default configuration, single node unless a step says otherwise.

**Steps to Reproduce**:

*Missed completion event*

1. Open Content Drive and start a background run large enough to take several seconds, for example a CSV import or an upload of many files.
2. While it is in progress, make the events websocket drop so that it is disconnected when the run finishes (for example, block the socket's URL in the browser's developer tools, or restart the server's network connection), then let it reconnect.
3. Wait for the socket to report it is connected again.

*Run finishing during a reload*

1. Open Content Drive and start a background run large enough to take several seconds.
2. Reload the page before the run finishes, so the run finishes while the page loads.
3. Wait for the Drive to finish loading.

*Start time*

1. Leave the instance idle for at least a minute, so the job-queue workers have backed off.
2. Start a background run and note the time.
3. Compare the job's created and started times (job table) with when the toast settles.

*Browser storage gaps*

1. As one user, switch the Drive to card view. Log out, log in as another user on the same browser, and open the Drive.
2. Open the UVE palette, switch it to list view, then open the Drive's "New" dialog.

**Expected Behavior**:

- After the socket reconnects, the toast settles with the run's outcome, as if the event had arrived.
- After the reload, the Drive shows the finished run's summary, once.
- On the node that accepted it, a run starts within 1 to 2 seconds of being submitted.
- The second user gets their own remembered view, or the default; the Drive's "New" dialog shows cards whatever the UVE palette's layout.

**Actual Behavior**:

- Missed event: the toast keeps spinning until the page is reloaded.
- Reload: a run still in progress comes back, as it should. A run that finished during the reload shows no toast and no summary in the Drive.
- Start time: not measured since the wake-up fix; up to 30 seconds before it.
- The second user opens in the first user's card view; the "New" dialog shows a list.

**Reproducibility**: The two outcome cases reproduce every time the timing in the steps is met. The start time is to be measured.

## Scope of Investigation *(mandatory)*

- **Affected area**: Content Drive background runs and the Drive's browser storage (admin UI). Run state is read through the existing job-queue REST API; the job queue's worker scheduling and the system events delivery are measured only.
- **Suspected surface**: Modern, and frontend only. The Drive is the Angular `dot-content-drive` portlet and its data-access services; run state comes from the existing per-job status read in `com.dotcms.rest.api.v1.job`. No backend or legacy `com.dotmarketing.*` code is expected to change.
- **Related known decisions**:
  - The job queue's idle backoff (1 second doubling up to 30 seconds) limits how often idle workers poll the database, so it stays as it is. The wake-up fix shortens the wait for a job created on the same node, and leaves polling as the fallback.
  - System events are delivered at least once, and may be delivered more than once, so a consumer must handle a repeat (`SystemEventsAPI` contract, `docs/backend/SYSTEM_EVENTS.md`).
  - The job status read already limits a non-admin user to their own jobs. The Drive restores in-progress runs from the per-queue active-run reads, only the author's own except folder delete, which marks folders busy for every author's deletes because those folders are in use either way.
  - Browser storage in core-web goes through the shared typed storage, `DOT_STORAGE` in `@dotcms/data-access` (`docs/frontend/BROWSER_STORAGE.md`), which keeps per-user values under the signed-in user, rejects bad stored data, and lets every reader follow changes made in another tab. It was introduced by issue #38880 and is on `main`.
  - A 5-second poll for CSV import runs was removed from PR #38054 on purpose: no run type should get its own fallback, and run state should not be polled on a timer.
  - The plan consults `dotCMS/platform-adrs` formally.

## Root-Cause Hypothesis

- **Missed event**: the Drive treats the completion event as its only signal that a run ended. The node where a run finishes sends the event straight to the sockets open on it, and other nodes send it to theirs on their next poll; a socket that was closed at that moment is never sent it. The Drive does not check its tracked runs when the socket comes back, so a missed event is never made up for.
- **Reload**: the Drive keeps the runs it tracks only in memory, so a reload forgets them. The on-load restore asks the server only for runs still in progress; a finished run is still on the server (finished jobs keep their state and result), but nothing asks for it.
- **Start time**: the main cause, workers sleeping through their backoff, is fixed. Any remaining delay is expected to come from workers busy with other queues' runs, or from the poll interval when the run finishes on another node. This is to be measured, not assumed.

## Fix Scope & Non-Goals *(mandatory)*

**In scope**:

- Measuring and recording the submit-to-start time on an idle server, and the time from a run finishing to its toast settling, including a run that finishes on another node.
- **Remembering tracked runs in the browser.** When the user starts a run, the Drive records it in `localStorage`, under the current user, as an entry declared in the shared typed storage (`DOT_STORAGE`), never through direct `localStorage` access. `localStorage` rather than `sessionStorage`, because a record must outlive the tab: a run started in one tab, or before the browser was closed, still shows its outcome the next time this user opens the Drive in this browser, whereas `sessionStorage` is lost when the tab closes and is never seen by another tab. When the Drive shows the run's outcome, it removes the record. A record is therefore exactly a run whose outcome this user has not yet been shown in this browser.
- **On load, both sources together.** The Drive keeps its active-run reads as they are and also reads its records, then matches them by job:
  - a recorded run that the active reads return is still in progress: it is tracked as today and its record stays, with no extra request;
  - a recorded run that the active reads do not return is read with the existing per-job status read, and that answer decides: a finished run shows its outcome and its record is removed; a run still in progress is tracked as today; a run the server no longer knows is dropped. Missing from the active reads does not by itself mean finished: a failed active read answers with no runs, each read returns at most 100 runs per run type, and a run in a non-terminal failed or abandoned state is filtered out of it;
  - a run the active reads return without a record (started in another browser or tab, or before this change) is tracked as today and is not recorded.
- **When the events socket reconnects**, doing the same for every run the Drive is tracking, so a run that finished while the socket was down settles with its outcome. "Reconnects" means a `connected` status that follows `reconnecting` or `closed`; the first connection and the value `status$()` replays to a new subscriber do not count.
- **Rules the recovery follows:**
  - *Where records live*: one per-user entry in `DOT_STORAGE` holding the records by job id, of a kind that is never evicted when storage is full (a `preference`), so a record is never silently lost. A record holds what the Drive needs to show the outcome without the event: the job id, the run type and whatever the run's toast shows (for example an import's file name), and nothing else; where the status answer carries a display detail, the plan prefers reading it from there over storing it. The remembered view is likewise one per-user entry holding the view by screen (`portletId`).
  - *Which runs are recorded*: every covered run the user starts, except CSV import previews (`cmd` `preview`), which belong to the import dialog; only import publish runs are recorded.
  - *Reading a status answer*: a run in an in-progress state (`PENDING`, `RUNNING`, `CANCEL_REQUESTED`, `CANCELLING`, the states `isJobInProgress` counts) keeps being tracked. Any other state settles the run exactly as its completion event would, with the same outcome and the same handling of each state. A 404 drops the record. Any other failure (network, 5xx, 401, 403) keeps the record and changes nothing until the next load or reconnect.
  - *One settle path*: settling from a status read goes through the same handling as the completion event: folder busy marks are lifted, held completions are released, and the run is added to its type's already-reported list, so a late or repeated event afterwards is ignored.
  - *Runs tracked without a record* (restored from the active reads): on reconnect they get the same status read and settle the same way, showing what a restored run shows today.
  - *Login As*: while an admin is logged in as someone else, records are neither read nor written. The shared storage would otherwise hand back the admin's own records, which the impersonated user's status reads would answer with 404.
  - *Several tabs*: a tab removes the record when it shows the outcome, so a tab that loads afterwards does not show it again. Tabs open while the run finishes are not coordinated: each tab that is tracking the run may show its outcome, as each tab does today for a run it restored.
  - *Request count*: on load, one status read per record the active reads did not return. Records are only the user's own unseen runs, so this is accepted without a cap.
  - *The "New" picker*: the plan decides where the cards-only switch lives (the Drive's dialog, or an option of the shared palette list); either way the Drive's picker must never write the palette's saved layout.
- Showing each outcome once per tab, even when the reconnect check and a late or repeated completion event both report it, and never again in a tab loaded after the outcome was shown.
- **Moving the Drive's remaining browser storage to the shared typed storage:**
  - the remembered view per screen becomes a per-user entry in `DOT_STORAGE`. Users start from the default once: the old key is not read, migrated or deleted, as the storage guide prescribes;
  - the last bundle used becomes a `contract` entry for the `lastSelectedBundle` key in `sessionStorage`, with its name and JSON shape unchanged, so the legacy push-publishing code keeps sharing it;
  - the Drive's "New" content-type picker shows cards whatever layout the UVE palette has saved, and still shares the palette's saved sort.
- After this, the Drive has no direct `localStorage` or `sessionStorage` access left, so the storage lint rule reports nothing in it.

**Explicitly out of scope / non-goals**:

- A new REST endpoint, or any other backend change.
- Showing a finished run's outcome in a browser other than the one that started it. Runs still in progress keep coming back in any browser through the existing active-run reads, which stay as they are (including folder delete's busy marks for every author's deletes).
- Recovering after a reload a run started during Login As. Records are neither read nor written during Login As (see the rules above), so such a run behaves as it does today: its outcome shows only if its event arrives.
- Making `lastSelectedBundle` per user. It stays one key shared by everyone using the tab, so users taking turns in one tab may see the previous user's last bundle preselected, as today.
- Coordinating Drive tabs that are open at the same time. A record removed by one tab is not shown again by a tab loaded later, but two tabs open while a run finishes may each show its outcome.
- Changing, lowering or removing the job queue's idle backoff, or reading run state on a timer.
- Waking workers on other cluster nodes. Only revisit if the measurement shows a delay that needs it.
- Changing worker pool sizing or queue priorities. If the measurement shows that busy workers or the cross-node poll cause delays, that becomes a separate ticket.
- Making the events socket replay missed events in general.
- Changing what any run type does or reports, including adding a notification to CSV import; only how the Drive learns the outcome changes.
- Moving other screens' browser storage, including the shared add-to-bundle component in `libs/ui` that also uses `lastSelectedBundle`. It can adopt the same contract entry in its own change.
- Bulk refresh runs (the `bulkRefreshContentlets` queue). They also end their toast only on the completion event, but the outcome matters less: leaving the Drive and coming back already shows the refreshed content.

## Regression Risk *(mandatory)*

- **Blast radius**:
  - The Drive's run tracking for every covered run type: toasts, folder busy marks, and the handling that holds a completion until the Drive starts tracking its job. A run must never be settled twice in one tab, whether by the reconnect check and then a late event, or by a repeated event; a tab loaded after another tab showed the outcome must not show it again.
  - Browser storage shared by everyone using the same browser: records must be kept per user, so one user never sees another's runs.
  - Requests: the new reads happen only on page load and on socket reconnect, never on a timer. On load, a status read is made only for a recorded run the active reads did not return; on reconnect, one per tracked run.
  - The view each screen opens in: the order the Drive resolves it from (the URL, then the remembered view, then the custom tool's default, then the table) must stay the same; only where the remembered view is kept changes.
  - Push publishing from legacy screens: the `lastSelectedBundle` key and its JSON shape must stay exactly as they are, or the legacy dialogs stop preselecting the last bundle.
  - The UVE palette: forcing cards in the Drive's picker must not change the palette's own saved layout.
- **Backward compatibility**: No REST, schema or index changes, so a rollback only stops the recovery. A rollback leaves the records in browser storage unread, which is harmless. Each user's remembered view resets to the default once; after a rollback, the old shared key is still there and is read again.
- **Data considerations**: None on the server. Records in browser storage are removed when their outcome is shown or the server no longer knows the run.

## Acceptance & Verification *(mandatory)*

- **AC-001**: The submit-to-start time on an idle server is measured and recorded on the issue. If a run does not start within 1 to 2 seconds on the node that accepted it, the measurement says where the time goes and that work moves to its own ticket.
- **AC-002**: The time from a run finishing to its toast settling is measured and recorded, for a run finishing on the node serving the user's socket and, when a two-node cluster is available, for one finishing on another node; without one, the issue records that the cross-node case was not measured.
- **AC-003**: For every covered run type, a run whose completion event was missed while the events socket was disconnected settles with its outcome once the socket reconnects, without a reload.
- **AC-004**: For every covered run type, a run that finished during a page reload shows its outcome after the reload.
- **AC-005**: An outcome the Drive has already shown is not shown again after a reload.
- **AC-006**: Runs still in progress at load are restored as they are today, including folder-delete busy marks. A recorded run that the active reads return is tracked without a status read and keeps its record; a run the active reads return without a record is tracked but not recorded.
- **AC-007**: A user never sees a run recorded by another user in the same browser.
- **AC-008**: In one tab, a run is settled exactly once, even when the reconnect check and a late or repeated completion event both report it. A tab loaded after another tab showed the outcome does not show it again.
- **AC-009**: A recorded run the server no longer knows is dropped, not retried on every load.
- **AC-010**: Nothing reads run state on a timer: after the load reads, no status read happens until the socket reconnects. No backend code changes, and the job queue's idle backoff is unchanged.
- **AC-015**: A status answer is handled by the rules above: an in-progress state keeps tracking, any other state settles the run as its completion event would (busy marks lifted, run marked as reported), a 404 drops the record, and any other failure keeps it. During Login As no record is read or written, and an import preview is never recorded.
- **AC-011**: The Drive's remembered view is kept per user: a second user on the same browser opens in their own remembered view or the default, never the first user's. The view still resolves from the URL first, then the remembered view, then the custom tool's default, then the table.
- **AC-012**: The last bundle used is kept under `lastSelectedBundle` in `sessionStorage` with the same JSON shape: a bundle picked in the Drive is preselected in the legacy push-publishing dialog, and the other way round.
- **AC-013**: The Drive's "New" dialog shows content types as cards whatever layout the UVE palette has saved, and opening it does not change that saved layout.
- **AC-014**: The Drive has no direct `localStorage` or `sessionStorage` access left; the storage lint rule reports no warning in it.
- **Verification method**:
  - Spectator specs in the Drive store and its data-access services: recording a run on start and removing it once its outcome is shown; on load, matching records against the active reads (a recorded run still active is tracked with no status read, a recorded run not active is read and then settled, tracked or dropped by its status, including when the active read failed, an active run without a record is tracked and not recorded); settling on reconnect, and not on the first connection or the replayed status; settling once against a repeated event and a late event after a status read; a record removed by one tab not shown by a tab loaded later; no status read after load without a reconnect (fake timers advanced); each status answer (in progress, finished, 404, other failure); no records read or written during Login As; import previews not recorded; records kept per user; dropping a run the server no longer knows.
  - Spectator specs for the storage moves: the remembered view read and written per user, with the resolution order unchanged; the last bundle read and written under the unchanged key and shape; the "New" dialog rendering cards with a saved list layout.
  - Lint: the core-web lint run reports no storage warning in the Drive.
  - Manual: the reproduction steps above for each covered run type, the "already shown" reload, the two measurements (recorded on the issue), the two-user view check, and the last bundle carried between the Drive and a legacy push-publishing dialog.

## Assumptions

- A finished job's status read returns everything its completion event carries for the summary (counts, per-item failures and reasons). The import event is built from the job's result, so for imports this is expected to hold; for upload, copy and delete it is not yet checked. The plan checks it per run type first. Where the status read lacks part of the summary, that run type settles with the outcome the status does carry (succeeded or failed, with its counts) rather than staying unsettled, and still needs no backend change.
- The existing per-job status read (`GET /api/v1/jobs/{jobId}/status`) answers with the job, including its result, for the user who created it, and answers 404 once the job no longer exists.
- "Shown" means the Drive displayed the run's outcome to the user (the toast settled with its result), not that the user dismissed it.
